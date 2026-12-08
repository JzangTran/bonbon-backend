package com.bonbon.backend.engagement.assistant.services;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.bonbon.backend.shared.exception.BusinessException;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What "Hỏi AI" keeps: every question with what it was about, where the answer came from and how long it took (no customer id), and
 * the answers administrators saved for questions that come up often. A saved answer is given, as written, whenever the same
 * question (folded) is asked again.
 */
@Service
public class AssistantRecordsService {

    private static final int TOP_QUESTIONS = 30;

    private final JdbcClient jdbc;
    private final Clock clock;

    AssistantRecordsService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Schema(name = "AssistantCount")
    public record Count(String name, long count) {
    }

    @Schema(name = "AssistantDayCount")
    public record Day(LocalDate day, long count) {
    }

    @Schema(name = "AssistantTopQuestion")
    public record TopQuestion(String question, String questionKey, AssistantIntent intent, long times, Instant lastAskedAt, boolean saved) {
    }

    @Schema(name = "AssistantUsage")
    public record Usage(int days, long total, Integer averageLatencyMs, Integer p90LatencyMs, List<Count> byIntent, List<Count> bySource,
            List<Day> perDay, List<TopQuestion> topQuestions) {
    }

    @Schema(name = "AssistantSavedAnswer")
    public record SavedAnswer(UUID id, String question, String answer, Instant updatedAt) {
    }

    void log(String question, AssistantIntent intent, AssistantSource source, long latencyMs, int dishCount) {
        String trimmed = question.strip().replaceAll("\\s+", " ");
        jdbc.sql("""
                insert into assistant.questions (asked_at, question, question_key, intent, source, latency_ms, dish_count)
                values (:at, :q, :key, :intent, :source, :ms, :dishes)""")
                .param("at", Timestamp.from(clock.instant())).param("q", trimmed.length() > 500 ? trimmed.substring(0, 500) : trimmed)
                .param("key", Folding.key(question)).param("intent", intent.name()).param("source", source.name())
                .param("ms", (int) Math.min(Integer.MAX_VALUE, Math.max(0, latencyMs))).param("dishes", dishCount).update();
    }

    Optional<String> savedAnswer(String question) {
        return jdbc.sql("select answer from assistant.saved_answers where question_key = :key").param("key", Folding.key(question))
                .query(String.class).optional();
    }

    /** The last {@code days} days (1 to 90): how much the assistant was asked, about what, how it answered and the most asked questions. */
    @Transactional(readOnly = true)
    public Usage usage(int days) {
        if (days < 1 || days > 90) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_RANGE", "Khoảng ngày từ 1 đến 90.");
        }
        Timestamp since = Timestamp.from(clock.instant().minus(Duration.ofDays(days)));
        record Totals(long total, Integer average, Integer p90) {
        }
        Totals totals = jdbc.sql("""
                select count(*), round(avg(latency_ms))::int, round(percentile_cont(0.9) within group (order by latency_ms))::int
                from assistant.questions where asked_at >= :since""").param("since", since)
                .query((rs, n) -> new Totals(rs.getLong(1), (Integer) rs.getObject(2), (Integer) rs.getObject(3))).single();
        List<Count> byIntent = counts("intent", since);
        List<Count> bySource = counts("source", since);
        List<Day> perDay = jdbc.sql("""
                select (asked_at at time zone 'Asia/Ho_Chi_Minh')::date as day, count(*) from assistant.questions
                where asked_at >= :since group by day order by day""").param("since", since)
                .query((rs, n) -> new Day(rs.getObject(1, LocalDate.class), rs.getLong(2))).list();
        List<TopQuestion> top = jdbc.sql("""
                select (array_agg(q.question order by q.asked_at desc))[1], q.question_key, (array_agg(q.intent order by q.asked_at desc))[1],
                       count(*), max(q.asked_at), bool_or(s.id is not null)
                from assistant.questions q left join assistant.saved_answers s on s.question_key = q.question_key
                where q.asked_at >= :since and q.question_key <> ''
                group by q.question_key order by count(*) desc, max(q.asked_at) desc limit :limit""")
                .param("since", since).param("limit", TOP_QUESTIONS)
                .query((rs, n) -> new TopQuestion(rs.getString(1), rs.getString(2), AssistantIntent.valueOf(rs.getString(3)), rs.getLong(4),
                        rs.getTimestamp(5).toInstant(), rs.getBoolean(6))).list();
        return new Usage(days, totals.total(), totals.average(), totals.p90(), byIntent, bySource, perDay, top);
    }

    private List<Count> counts(String column, Timestamp since) {
        return jdbc.sql("select " + column + ", count(*) from assistant.questions where asked_at >= :since group by 1 order by 2 desc")
                .param("since", since).query((rs, n) -> new Count(rs.getString(1), rs.getLong(2))).list();
    }

    @Transactional(readOnly = true)
    public List<SavedAnswer> savedAnswers() {
        return jdbc.sql("select id, question, answer, updated_at from assistant.saved_answers order by updated_at desc")
                .query((rs, n) -> new SavedAnswer(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getTimestamp(4).toInstant()))
                .list();
    }

    /** Saves the answer for this question, replacing the one saved for the same question (folded) if there was one. */
    @Transactional
    public SavedAnswer save(UUID adminId, String question, String answer) {
        String key = Folding.key(question);
        if (key.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_QUESTION", "Câu hỏi cần có chữ hoặc số.");
        }
        Instant now = clock.instant();
        UUID id = jdbc.sql("""
                insert into assistant.saved_answers (id, question_key, question, answer, updated_by, updated_at)
                values (:id, :key, :q, :a, :by, :now)
                on conflict (question_key) do update set question = excluded.question, answer = excluded.answer,
                    updated_by = excluded.updated_by, updated_at = excluded.updated_at
                returning id""")
                .param("id", UUID.randomUUID()).param("key", key).param("q", question.strip()).param("a", answer.strip())
                .param("by", adminId).param("now", Timestamp.from(now)).query(UUID.class).single();
        return new SavedAnswer(id, question.strip(), answer.strip(), now);
    }

    @Transactional
    public void deleteSaved(UUID id) {
        if (jdbc.sql("delete from assistant.saved_answers where id = :id").param("id", id).update() == 0) {
            throw BusinessException.notFound("SAVED_ANSWER_NOT_FOUND", "Không tìm thấy câu trả lời mẫu.");
        }
    }

    /** Forgets questions older than {@code retention}, a few thousand at a time; how many went. */
    @Transactional
    public int purgeOlderThan(Duration retention) {
        return jdbc.sql("""
                delete from assistant.questions where id in (
                    select id from assistant.questions where asked_at < :before limit 5000)""")
                .param("before", Timestamp.from(clock.instant().minus(retention))).update();
    }
}
