package com.bonbon.backend.engagement.support.services;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.bonbon.backend.engagement.support.dto.ReportDtos;
import com.bonbon.backend.engagement.support.dto.ReportReasonDtos;
import com.bonbon.backend.shared.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reasons offered when reporting content. Admins add, rename, reorder and switch them off; "Khác" ({@code OTHER}) is not
 * stored, it is always offered last and needs a note. A reason switched off is no longer offered but stays valid on old reports.
 */
@Service
public class ReportReasonService {

    public static final String OTHER = "OTHER";
    public static final String OTHER_LABEL = "Khác";

    private final JdbcClient jdbc;
    private final Clock clock;

    ReportReasonService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** What a reporter picks from for this kind of content, then "Khác". */
    @Transactional(readOnly = true)
    public List<ReportReasonDtos.Option> options(String targetType) {
        if (targetType == null || !targetType.matches(ReportDtos.TARGETS)) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_TYPE", "Loại nội dung không hợp lệ.");
        }
        List<ReportReasonDtos.Option> options = new ArrayList<>(jdbc.sql("""
                select code, label from support.report_reasons where active and :type = any(applies_to) order by position, label""")
                .param("type", targetType).query((rs, n) -> new ReportReasonDtos.Option(rs.getString(1), rs.getString(2), false)).list());
        options.add(new ReportReasonDtos.Option(OTHER, OTHER_LABEL, true));
        return options;
    }

    /** Whether a new report may use this reason for this kind of content. */
    @Transactional(readOnly = true)
    public boolean allowed(String code, String targetType) {
        return OTHER.equals(code) || jdbc.sql("select count(*) from support.report_reasons where code = :c and active and :type = any(applies_to)")
                .param("c", code).param("type", targetType).query(Long.class).single() > 0;
    }

    /** The label of any reason, also one switched off; null for an unknown code. */
    @Transactional(readOnly = true)
    public String label(String code) {
        if (OTHER.equals(code)) {
            return OTHER_LABEL;
        }
        return jdbc.sql("select label from support.report_reasons where code = :c").param("c", code).query(String.class).optional().orElse(null);
    }

    @Transactional(readOnly = true)
    public List<ReportReasonDtos.Reason> all() {
        return jdbc.sql("select code, label, applies_to, position, active, created_at, updated_at from support.report_reasons order by position, label")
                .query((rs, n) -> new ReportReasonDtos.Reason(rs.getString(1), rs.getString(2), targets(rs.getArray(3)), rs.getInt(4), rs.getBoolean(5),
                        rs.getTimestamp(6).toInstant(), rs.getTimestamp(7).toInstant())).list();
    }

    @Transactional
    public ReportReasonDtos.Reason create(ReportReasonDtos.Create request) {
        if (OTHER.equals(request.code())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "RESERVED_CODE", "Mã OTHER dành cho lý do Khác.");
        }
        Timestamp now = Timestamp.from(clock.instant());
        int position = request.position() != null ? request.position()
                : jdbc.sql("select coalesce(max(position), 0) + 1 from support.report_reasons").query(Integer.class).single();
        int added = jdbc.sql("""
                insert into support.report_reasons (code, label, applies_to, position, created_at, updated_at)
                values (:code, :label, cast(:targets as text[]), :position, :now, :now) on conflict (code) do nothing""")
                .param("code", request.code()).param("label", request.label().strip()).param("targets", array(request.appliesTo()))
                .param("position", position).param("now", now).update();
        if (added == 0) {
            throw BusinessException.conflict("REASON_EXISTS", "Đã có lý do với mã này.");
        }
        return one(request.code());
    }

    @Transactional
    public ReportReasonDtos.Reason update(String code, ReportReasonDtos.Update request) {
        one(code);
        jdbc.sql("""
                update support.report_reasons set label = coalesce(:label, label), applies_to = coalesce(cast(:targets as text[]), applies_to),
                    position = coalesce(:position, position), active = coalesce(:active, active), updated_at = :now
                where code = :code""")
                .param("label", request.label() == null ? null : request.label().strip())
                .param("targets", request.appliesTo() == null ? null : array(request.appliesTo()))
                .param("position", request.position()).param("active", request.active()).param("now", Timestamp.from(clock.instant()))
                .param("code", code).update();
        return one(code);
    }

    private ReportReasonDtos.Reason one(String code) {
        return all().stream().filter(r -> r.code().equals(code)).findFirst()
                .orElseThrow(() -> BusinessException.notFound("REASON_NOT_FOUND", "Không tìm thấy lý do báo cáo."));
    }

    private static String array(List<String> targets) {
        return "{" + String.join(",", targets.stream().distinct().toList()) + "}";
    }

    private static List<String> targets(Array array) throws java.sql.SQLException {
        return Arrays.asList((String[]) array.getArray());
    }
}
