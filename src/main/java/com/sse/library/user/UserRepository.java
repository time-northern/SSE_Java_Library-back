package com.sse.library.user;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Profile("!bootstrap")
public class UserRepository {

    private static final String SELECT_USER = """
            SELECT id, username, password, email, role, avatar, status, created_at
            FROM users WHERE deleted_at IS NULL
            """;

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<User> findById(BigInteger id) {
        return jdbc.query(SELECT_USER + " AND id = ?", this::mapUser, id).stream().findFirst();
    }

    public Optional<User> findByEmail(String email) {
        return jdbc.query(SELECT_USER + " AND email = ?", this::mapUser, email).stream().findFirst();
    }

    public boolean usernameTaken(String username, BigInteger exceptId) {
        return taken("username", username, exceptId);
    }

    public boolean emailTaken(String email, BigInteger exceptId) {
        return taken("email", email, exceptId);
    }

    private boolean taken(String column, String value, BigInteger exceptId) {
        // Column names are selected solely by the two methods above.
        String sql = "SELECT COUNT(*) FROM users WHERE " + column + " = ?";
        if (exceptId == null) {
            return jdbc.queryForObject(sql, Long.class, value) > 0;
        }
        return jdbc.queryForObject(sql + " AND id <> ?", Long.class, value, exceptId) > 0;
    }

    public List<User> search(String username, BigInteger userId) {
        StringBuilder sql = new StringBuilder(SELECT_USER + " AND status = 'active'");
        List<Object> arguments = new ArrayList<>();
        if (username != null && !username.isEmpty()) {
            sql.append(" AND username LIKE ?");
            arguments.add("%" + username + "%");
        }
        if (userId != null && userId.signum() != 0) {
            sql.append(" AND id = ?");
            arguments.add(userId);
        }
        return jdbc.query(sql.toString(), this::mapUser, arguments.toArray());
    }

    public List<User> listAll() {
        return jdbc.query(SELECT_USER, this::mapUser);
    }

    @Transactional
    public User create(String username, String passwordHash, String email, String avatar) {
        var keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement("""
                    INSERT INTO users (username, password, email, avatar, role, status)
                    VALUES (?, ?, ?, ?, 'user', 'active')
                    """, new String[]{"id"});
            statement.setString(1, username);
            statement.setString(2, passwordHash);
            statement.setString(3, email);
            statement.setString(4, avatar);
            return statement;
        }, keys);
        Number generated = keys.getKey();
        if (generated == null) {
            throw new DataRetrievalFailureException("User insert did not return an ID");
        }
        return findRequired(new BigInteger(generated.toString()));
    }

    public boolean updatePassword(BigInteger id, String email, String passwordHash) {
        return jdbc.update("""
                UPDATE users SET password = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND email = ? AND status = 'active' AND deleted_at IS NULL
                """, passwordHash, id, email) == 1;
    }

    @Transactional
    public User updateProfile(BigInteger id, String username, String email, String newAvatar, String previousAvatar) {
        int updated = jdbc.update("""
                UPDATE users SET username = COALESCE(?, username),
                    email = COALESCE(?, email), avatar = COALESCE(?, avatar),
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND status = 'active' AND deleted_at IS NULL
                    AND (? IS NULL OR COALESCE(avatar, '') = ?)
                """, username, email, newAvatar, id, newAvatar, previousAvatar);
        if (updated != 1) {
            throw new DataRetrievalFailureException("User profile update did not affect a row");
        }
        return findRequired(id);
    }

    @Transactional
    public User updateStatus(BigInteger id, String status) {
        int updated = jdbc.update("""
                UPDATE users SET status = ?, updated_at = CURRENT_TIMESTAMP
                WHERE id = ? AND deleted_at IS NULL
                """, status, id);
        if (updated != 1) {
            throw new DataRetrievalFailureException("User status update did not affect a row");
        }
        return findRequired(id);
    }

    private User findRequired(BigInteger id) {
        return findById(id).orElseThrow(() -> new DataRetrievalFailureException("User was not found after write"));
    }

    private User mapUser(ResultSet result, int rowNumber) throws SQLException {
        Timestamp created = result.getTimestamp("created_at");
        return new User(result.getBigDecimal("id").toBigIntegerExact(), result.getString("username"),
                result.getString("password"), result.getString("email"), text(result.getString("role")),
                text(result.getString("avatar")), text(result.getString("status")),
                created == null ? null : created.toLocalDateTime());
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
