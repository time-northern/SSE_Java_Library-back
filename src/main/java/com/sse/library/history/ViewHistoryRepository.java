package com.sse.library.history;

import java.math.BigInteger;
import java.util.List;
import com.sse.library.common.ApiException;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Profile("!bootstrap")
public class ViewHistoryRepository {
    private final JdbcTemplate jdbc;

    public ViewHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void record(BigInteger userId, BigInteger sourceId, String sourceType) {
        // Installed databases may lack the unique history index. The user row is a stable lock
        // even on the first visit, and a locking read sees newly committed history rows.
        var users = jdbc.queryForList("SELECT id FROM users WHERE id=? AND deleted_at IS NULL FOR UPDATE",
                BigInteger.class, userId);
        if (users.isEmpty()) {
            throw new ApiException(404, "用户不存在");
        }
        List<BigInteger> existing = jdbc.query("""
                SELECT id FROM view_histories
                WHERE user_id=? AND source_id=? AND source_type=?
                ORDER BY CASE WHEN deleted_at IS NULL THEN 0 ELSE 1 END, updated_at DESC, id DESC
                FOR UPDATE
                """, (rs, n) -> rs.getBigDecimal(1).toBigIntegerExact(), userId, sourceId, sourceType);
        if (existing.isEmpty()) {
            jdbc.update("""
                    INSERT INTO view_histories (user_id, source_id, source_type, updated_at)
                    VALUES (?, ?, ?, CURRENT_TIMESTAMP)
                    """, userId, sourceId, sourceType);
        } else {
            BigInteger id = existing.get(0);
            jdbc.update("UPDATE view_histories SET updated_at=CURRENT_TIMESTAMP, deleted_at=NULL WHERE id=?", id);
            jdbc.update("""
                    UPDATE view_histories SET deleted_at=CURRENT_TIMESTAMP
                    WHERE user_id=? AND source_id=? AND source_type=? AND id<>? AND deleted_at IS NULL
                    """, userId, sourceId, sourceType, id);
        }
    }
}
