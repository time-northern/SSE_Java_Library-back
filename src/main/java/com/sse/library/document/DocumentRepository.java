package com.sse.library.document;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import com.sse.library.common.ApiException;
import com.sse.library.storage.OssStorage;
import com.sse.library.user.UserViews;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
public class DocumentRepository {
    private static final String SELECT = "SELECT d.* FROM documents d WHERE d.deleted_at IS NULL";
    private static final String TAG_MATCH = """
            EXISTS (SELECT 1 FROM document_tag dt JOIN tags t ON t.id=dt.tag_id AND t.deleted_at IS NULL
                    WHERE dt.document_id=d.id AND dt.deleted_at IS NULL AND t.tag_name LIKE ?)
            """;
    private final JdbcTemplate jdbc;
    private final OssStorage storage;

    public DocumentRepository(JdbcTemplate jdbc, OssStorage storage) {
        this.jdbc = jdbc;
        this.storage = storage;
    }

    Document require(BigInteger id, boolean lock) {
        return jdbc.query(SELECT + " AND d.id=?" + (lock ? " FOR UPDATE" : ""), this::map, id)
                .stream().findFirst().orElseThrow(() -> new ApiException(404, "文档不存在"));
    }

    BigInteger create(Document d) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO documents (type,name,book_isbn,author,uploader_id,category_id,cover,
                        introduction,create_year,status,read_counts,collections,url)
                    VALUES (?,?,?,?,?,?,?,?,?,?,0,0,?)
                    """, new String[]{"id"});
            Object[] args = {d.type(), d.name(), d.bookISBN(), d.author(), d.uploaderId(),
                    d.categoryId(), d.cover(), d.introduction(), d.createYear(), d.status(), d.url()};
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        }, keys);
        return new BigInteger(Objects.requireNonNull(keys.getKey()).toString());
    }

    void update(Document d) {
        jdbc.update("""
                UPDATE documents SET type=?, name=?, book_isbn=?, author=?, category_id=?, cover=?,
                    introduction=?, create_year=?, status=?, url=?, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND deleted_at IS NULL
                """, d.type(), d.name(), d.bookISBN(), d.author(), d.categoryId(), d.cover(),
                d.introduction(), d.createYear(), d.status(), d.url(), d.id());
    }

    void status(BigInteger id, String status) {
        jdbc.update("UPDATE documents SET status=?, updated_at=CURRENT_TIMESTAMP WHERE id=? AND deleted_at IS NULL",
                status, id);
    }

    void incrementReads(BigInteger id) {
        jdbc.update("""
                UPDATE documents SET read_counts=COALESCE(read_counts,0)+1, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND deleted_at IS NULL
                """, id);
    }

    List<Document> uploaded(BigInteger userId) {
        return jdbc.query(SELECT + " AND d.uploader_id=?", this::map, userId);
    }

    List<Document> all() {
        return jdbc.query(SELECT + " ORDER BY d.created_at DESC, d.id DESC", this::map);
    }

    List<Document> list(boolean suggest, BigInteger categoryId) {
        String sql = SELECT + " AND d.status='open'";
        if (categoryId != null && categoryId.signum() != 0) {
            return jdbc.query(sql + """
                    AND (d.category_id=? OR d.category_id IN
                        (SELECT id FROM categories WHERE parent_id=? AND deleted_at IS NULL))
                    """, this::map, categoryId, categoryId);
        }
        return jdbc.query(sql + (suggest ? " ORDER BY d.read_counts DESC, d.id DESC LIMIT 10"
                : " ORDER BY d.created_at DESC, d.id DESC"), this::map);
    }

    List<Document> search(BigInteger categoryId, String key, String typeOfKey, String type, String year) {
        StringBuilder sql = new StringBuilder(SELECT + " AND d.status='open'");
        List<Object> args = new ArrayList<>();
        if (categoryId != null) {
            sql.append(" AND d.category_id=?");
            args.add(categoryId);
        }
        if (type != null && !type.isEmpty() && !type.equals("null")) {
            sql.append(" AND d.type=?");
            args.add(type);
        }
        if (year != null && !year.isEmpty()) {
            sql.append(" AND d.create_year=?");
            args.add(year);
        }
        if (key != null && !key.isEmpty()) {
            String pattern = "%" + key + "%";
            String column = switch (typeOfKey == null ? "" : typeOfKey) {
                case "name" -> "d.name";
                case "author" -> "d.author";
                case "bookISBN" -> "d.book_isbn";
                case "introduction" -> "d.introduction";
                default -> null;
            };
            if (column != null) {
                sql.append(" AND ").append(column).append(" LIKE ?");
                args.add(pattern);
            } else if ("tag".equals(typeOfKey)) {
                sql.append(" AND ").append(TAG_MATCH);
                args.add(pattern);
            } else {
                sql.append(" AND (d.name LIKE ? OR d.author LIKE ? OR d.book_isbn LIKE ? OR d.introduction LIKE ? OR ")
                        .append(TAG_MATCH).append(")");
                args.addAll(Collections.nCopies(5, pattern));
            }
        }
        return jdbc.query(sql.toString(), this::map, args.toArray());
    }

    List<String> tags(BigInteger id) {
        return jdbc.queryForList("""
                SELECT t.tag_name FROM document_tag dt JOIN tags t ON t.id=dt.tag_id
                WHERE dt.document_id=? AND dt.deleted_at IS NULL AND t.deleted_at IS NULL ORDER BY dt.id
                """, String.class, id);
    }

    void replaceTags(BigInteger id, List<String> tags) {
        jdbc.update("UPDATE document_tag SET deleted_at=CURRENT_TIMESTAMP WHERE document_id=? AND deleted_at IS NULL", id);
        Set<BigInteger> seen = new HashSet<>();
        // Stable order for concurrent transactions creating overlapping tag sets.
        for (String name : new TreeSet<>(tags)) {
            jdbc.update("INSERT INTO tags (tag_name) VALUES (?) ON DUPLICATE KEY UPDATE tag_name=tag_name", name);
            // A locking read sees a tag inserted by another transaction after our snapshot began.
            BigInteger tagId = jdbc.queryForObject("SELECT id FROM tags WHERE tag_name=? AND deleted_at IS NULL FOR UPDATE",
                    BigInteger.class, name);
            if (seen.add(tagId)) {
                jdbc.update("INSERT INTO document_tag (document_id,tag_id) VALUES (?,?)", id, tagId);
            }
        }
    }

    List<DocumentViews.PostBrief> posts(BigInteger id) {
        return jdbc.query("""
                SELECT p.*, u.username, u.avatar FROM posts p
                JOIN post_documents pd ON pd.post_id=p.id AND pd.deleted_at IS NULL
                LEFT JOIN users u ON u.id=p.sender_id AND u.deleted_at IS NULL AND u.status='active'
                WHERE p.deleted_at IS NULL AND pd.document_id=?
                """, (rs, n) -> new DocumentViews.PostBrief(rs.getLong("comment_count"), text(rs.getString("content")),
                rs.getLong("like_count"), rs.getBigDecimal("id").toBigIntegerExact(), rs.getLong("collect_count"),
                storage.readUrl(rs.getString("avatar")), rs.getBigDecimal("sender_id").toBigIntegerExact(),
                Optional.ofNullable(rs.getString("username")).orElse("未知用户"),
                UserViews.formatTime(time(rs, "created_at")), text(rs.getString("title"))), id);
    }

    private Document map(ResultSet rs, int row) throws SQLException {
        return new Document(rs.getBigDecimal("id").toBigIntegerExact(), text(rs.getString("type")),
                text(rs.getString("name")), text(rs.getString("book_isbn")), text(rs.getString("author")),
                rs.getBigDecimal("uploader_id").toBigIntegerExact(), rs.getBigDecimal("category_id").toBigIntegerExact(),
                text(rs.getString("cover")), text(rs.getString("introduction")), text(rs.getString("create_year")),
                text(rs.getString("status")), rs.getInt("read_counts"), rs.getInt("collections"), text(rs.getString("url")),
                time(rs, "created_at"));
    }

    private static java.time.LocalDateTime time(ResultSet rs, String column) throws SQLException {
        var value = rs.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
