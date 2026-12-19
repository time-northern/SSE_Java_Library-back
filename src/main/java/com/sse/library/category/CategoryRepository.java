package com.sse.library.category;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import com.sse.library.common.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
public class CategoryRepository {
    private static final String SELECT = """
            SELECT id, name, is_course, description, parent_id, updated_at
            FROM categories WHERE deleted_at IS NULL
            """;
    private final JdbcTemplate jdbc;

    public CategoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Category(BigInteger id, String name, boolean isCourse, String description,
                           BigInteger parentId, LocalDateTime updatedAt) {}

    public List<Category> all() {
        return jdbc.query(SELECT + " ORDER BY id", this::map);
    }

    List<Category> lockAll() {
        return jdbc.query(SELECT + " ORDER BY id FOR UPDATE", this::map);
    }

    public Category require(BigInteger id) {
        return jdbc.query(SELECT + " AND id = ?", this::map, id).stream().findFirst()
                .orElseThrow(() -> new ApiException(404, "分类不存在"));
    }

    List<Category> named(String name, boolean match) {
        return jdbc.query(SELECT + (match ? " AND name LIKE ?" : " AND name = ?") + " ORDER BY id",
                this::map, match ? "%" + name + "%" : name);
    }

    List<BigInteger> documentMatches(String name) {
        return jdbc.query("""
                SELECT DISTINCT category_id FROM documents
                WHERE deleted_at IS NULL AND status = 'open' AND name LIKE ?
                """, (rs, n) -> rs.getBigDecimal(1).toBigIntegerExact(), "%" + name + "%");
    }

    record Counts(BigInteger id, long files, long reads, long postHeat) {}

    List<Counts> documentCounts() {
        return jdbc.query("""
                SELECT category_id, COUNT(*), COALESCE(SUM(read_counts), 0)
                FROM documents WHERE status = 'open' AND deleted_at IS NULL GROUP BY category_id
                """, (rs, n) -> new Counts(rs.getBigDecimal(1).toBigIntegerExact(),
                rs.getLong(2), rs.getLong(3), 0));
    }

    List<Counts> postCounts() {
        return jdbc.query("""
                SELECT d.category_id, COALESCE(SUM(p.like_count + p.collect_count + p.comment_count), 0)
                FROM documents d JOIN post_documents pd ON pd.document_id = d.id AND pd.deleted_at IS NULL
                JOIN posts p ON p.id = pd.post_id AND p.deleted_at IS NULL
                WHERE d.status = 'open' AND d.deleted_at IS NULL GROUP BY d.category_id
                """, (rs, n) -> new Counts(rs.getBigDecimal(1).toBigIntegerExact(), 0, 0, rs.getLong(2)));
    }

    void insert(String name, boolean course, String description, BigInteger parent) {
        jdbc.update("INSERT INTO categories (name,is_course,description,parent_id) VALUES (?,?,?,?)",
                name, course, description, parent);
    }

    void update(Category c) {
        jdbc.update("""
                UPDATE categories SET name=?, is_course=?, description=?, parent_id=?, updated_at=CURRENT_TIMESTAMP
                WHERE id=? AND deleted_at IS NULL
                """, c.name(), c.isCourse(), c.description(), c.parentId(), c.id());
    }

    void delete(String name) {
        if (jdbc.update("UPDATE categories SET deleted_at=CURRENT_TIMESTAMP WHERE name=? AND deleted_at IS NULL",
                name) == 0) {
            throw new ApiException(404, "分类不存在");
        }
    }

    private Category map(ResultSet rs, int row) throws SQLException {
        var parent = rs.getBigDecimal("parent_id");
        var updated = rs.getTimestamp("updated_at");
        return new Category(rs.getBigDecimal("id").toBigIntegerExact(), rs.getString("name"),
                rs.getBoolean("is_course"), Optional.ofNullable(rs.getString("description")).orElse(""),
                parent == null ? null : parent.toBigIntegerExact(),
                updated == null ? null : updated.toLocalDateTime());
    }
}
