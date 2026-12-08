package com.bonbon.backend.shared.persistence;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.bonbon.backend.shared.exception.BusinessException;
import org.springframework.http.HttpStatus;

/**
 * The optional filters of an administrator's list, gathered into one {@code where} clause and its named parameters.
 * Every method ignores an empty value, so a list endpoint passes its query parameters straight through. Values are always bound,
 * never written into the SQL; only the column expressions, which come from the code, are.
 */
public final class SqlFilter {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    private final StringBuilder sql = new StringBuilder(" where true");
    private final Map<String, Object> params = new HashMap<>();
    private int next;

    /** A condition with no parameter, for a fixed part of the list such as its status tab. */
    public SqlFilter and(String condition) {
        sql.append(" and (").append(condition).append(')');
        return this;
    }

    /** {@code condition} uses {@code :p}, which is replaced by a fresh parameter bound to {@code value}; skipped when the value is null or blank. */
    public SqlFilter and(String condition, Object value) {
        if (value == null || value instanceof String s && s.isBlank() || value instanceof Collection<?> c && c.isEmpty()) {
            return this;
        }
        String name = "f" + next++;
        sql.append(" and (").append(condition.replace(":p", ":" + name)).append(')');
        params.put(name, value instanceof String s ? s.strip() : value);
        return this;
    }

    /** {@code ifTrue} when the flag is true, {@code ifFalse} when it is false, nothing when it is null. */
    public SqlFilter flag(Boolean value, String ifTrue, String ifFalse) {
        return value == null ? this : and(value ? ifTrue : ifFalse);
    }

    /** The day {@code from} and the days after it, in Vietnam time. */
    public SqlFilter from(String column, LocalDate from) {
        return from == null ? this : and(column + " >= :p", Timestamp.from(from.atStartOfDay(VIETNAM).toInstant()));
    }

    /** The day {@code to} and the days before it, in Vietnam time. */
    public SqlFilter to(String column, LocalDate to) {
        return to == null ? this : and(column + " < :p", Timestamp.from(to.plusDays(1).atStartOfDay(VIETNAM).toInstant()));
    }

    /** Both ends of a date range; a range that ends before it starts is refused rather than shown empty. */
    public SqlFilter between(String column, LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "Ngày kết thúc phải sau ngày bắt đầu.");
        }
        return from(column, from).to(column, to);
    }

    /** Any of {@code columns} contains {@code q}, ignoring case and Vietnamese accents; a number also matches {@code numberColumn} exactly. */
    public SqlFilter search(String q, String numberColumn, String... columns) {
        if (q == null || q.isBlank()) {
            return this;
        }
        String text = q.strip().replaceFirst("^#", "");
        String name = "f" + next++;
        StringBuilder any = new StringBuilder();
        for (String column : columns) {
            any.append(any.isEmpty() ? "" : " or ").append("unaccent(lower(coalesce(").append(column).append(", ''))) like unaccent(:").append(name).append(')');
        }
        if (numberColumn != null && text.matches("\\d{1,18}")) {
            any.append(any.isEmpty() ? "" : " or ").append(numberColumn).append(" = :").append(name).append('n');
            params.put(name + "n", Long.parseLong(text));
        }
        if (any.isEmpty()) {
            return this;
        }
        sql.append(" and (").append(any).append(')');
        params.put(name, "%" + text.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
        return this;
    }

    /** Refuses a value outside {@code allowed}, so a mistyped filter is an error and not a silently empty list. */
    public static String oneOf(String value, String field, String... allowed) {
        if (value == null || value.isBlank()) {
            return null;
        }
        for (String a : allowed) {
            if (a.equals(value)) {
                return value;
            }
        }
        throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_FILTER", "`" + field + "` chỉ nhận " + String.join(", ", allowed) + ".");
    }

    /** Refuses a range whose minimum is above its maximum. */
    public static void range(Number min, Number max, String field) {
        if (min != null && max != null && min.doubleValue() > max.doubleValue()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "Khoảng " + field + " không hợp lệ: giá trị nhỏ nhất lớn hơn giá trị lớn nhất.");
        }
    }

    public String sql() {
        return sql.toString();
    }

    public Map<String, Object> params() {
        return params;
    }
}
