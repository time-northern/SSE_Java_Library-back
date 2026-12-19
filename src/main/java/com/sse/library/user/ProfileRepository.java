package com.sse.library.user;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
public class ProfileRepository {

    private static final String DOCUMENT_COLUMNS = """
            SELECT d.id, d.name, d.type, d.created_at, d.status,
                   COALESCE(c.name, '') AS category, d.collections, d.read_counts, d.cover
            FROM documents d
            LEFT JOIN categories c ON c.id = d.category_id AND c.deleted_at IS NULL
            """;

    private final JdbcTemplate jdbc;

    public ProfileRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<UserViews.DocumentBrief> collections(BigInteger userId) {
        return jdbc.query(DOCUMENT_COLUMNS + """
                JOIN favorites f ON f.source_id = d.id
                WHERE f.user_id = ? AND f.source_type = 'document'
                  AND f.deleted_at IS NULL AND d.deleted_at IS NULL
                ORDER BY f.id
                """, this::mapDocument, userId);
    }

    public List<UserViews.DocumentBrief> history(BigInteger userId) {
        return jdbc.query(DOCUMENT_COLUMNS + """
                JOIN view_histories h ON h.source_id = d.id
                WHERE h.user_id = ? AND h.source_type = 'document'
                  AND h.deleted_at IS NULL AND d.deleted_at IS NULL
                ORDER BY h.updated_at DESC, h.id DESC
                """, this::mapDocument, userId);
    }

    private UserViews.DocumentBrief mapDocument(ResultSet result, int rowNumber) throws SQLException {
        Timestamp created = result.getTimestamp("created_at");
        return new UserViews.DocumentBrief(result.getString("name"),
                result.getBigDecimal("id").toBigIntegerExact(), result.getString("type"),
                UserViews.formatTime(created == null ? null : created.toLocalDateTime()),
                result.getString("status"), result.getString("category"), result.getInt("collections"),
                result.getInt("read_counts"), result.getString("cover"));
    }
}
