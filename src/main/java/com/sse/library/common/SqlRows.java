package com.sse.library.common;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

import com.sse.library.user.UserViews;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

/** JDBC helpers for existing unsigned IDs and legacy response timestamps. */
@Component
@Profile("!bootstrap")
public class SqlRows {
    private final JdbcTemplate jdbc;

    public SqlRows(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Row> query(String sql, Object... args) {
        return jdbc.queryForList(sql, args).stream().map(Row::new).toList();
    }

    public Optional<Row> find(String sql, Object... args) {
        return query(sql, args).stream().findFirst();
    }

    public Row require(int status, String message, String sql, Object... args) {
        return find(sql, args).orElseThrow(() -> new ApiException(status, message));
    }

    public int update(String sql, Object... args) { return jdbc.update(sql, args); }

    public boolean columnNullable(String table, String column) {
        return Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            var metadata = connection.getMetaData();
            String tablePattern = metadata.storesUpperCaseIdentifiers() ? table.toUpperCase(Locale.ROOT) : table;
            String columnPattern = metadata.storesUpperCaseIdentifiers() ? column.toUpperCase(Locale.ROOT) : column;
            try (var columns = metadata.getColumns(connection.getCatalog(), connection.getSchema(),
                    tablePattern, columnPattern)) {
                while (columns.next()) {
                    if (table.equalsIgnoreCase(columns.getString("TABLE_NAME"))
                            && column.equalsIgnoreCase(columns.getString("COLUMN_NAME"))) {
                        return columns.getInt("NULLABLE") == java.sql.DatabaseMetaData.columnNullable;
                    }
                }
            }
            throw new DataRetrievalFailureException("Required column metadata not found");
        }));
    }

    public long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
    }

    public BigInteger insert(String sql, Object... args) {
        var holder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, holder);
        return new BigInteger(Objects.requireNonNull(holder.getKey()).toString());
    }

    public record Row(Map<String, Object> values) {
        public BigInteger id(String field) {
            Object value = values.get(field);
            return value == null ? null : new BigDecimal(value.toString()).toBigIntegerExact();
        }
        public String text(String field) {
            Object value = values.get(field);
            return value == null ? "" : value.toString();
        }
        public long number(String field) {
            Object value = values.get(field);
            if (value instanceof Boolean b) return b ? 1 : 0;
            return value == null ? 0 : ((Number) value).longValue();
        }
        public LocalDateTime date(String field) {
            Object value = values.get(field);
            if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime();
            return (LocalDateTime) value;
        }
        public String time(String field) { return UserViews.formatTime(date(field)); }
    }

    public static Map<String,Object> object(Object... pairs) {
        Map<String,Object> result = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) result.put((String)pairs[i], pairs[i+1]);
        return result;
    }

    public static BigInteger id(BigInteger id) {
        if (id == null || id.signum() == 0) throw new ApiException(400, "参数解析失败");
        return ResourceId.parse(id.toString());
    }

    public static void self(BigInteger actual, BigInteger requested) {
        if (!actual.equals(requested)) throw new ApiException(401, "非用户本人，不允许访问");
    }

    public static void required(String text) {
        if (text == null || text.isEmpty()) throw new ApiException(400, "参数解析失败");
    }

    public static <T> List<T> nullable(List<T> values) { return values.isEmpty() ? null : values; }
}
