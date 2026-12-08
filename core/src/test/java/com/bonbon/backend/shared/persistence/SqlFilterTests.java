package com.bonbon.backend.shared.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;

import com.bonbon.backend.shared.exception.BusinessException;
import org.junit.jupiter.api.Test;

class SqlFilterTests {

    @Test
    void emptyValuesAddNothing() {
        SqlFilter f = new SqlFilter().and("a = :p", null).and("b = :p", "  ").and("c in (:p)", List.of()).flag(null, "x", "y").between("t", null, null).search(" ", "n", "c");
        assertThat(f.sql()).isEqualTo(" where true");
        assertThat(f.params()).isEmpty();
    }

    @Test
    void eachValueGetsItsOwnBoundParameter() {
        SqlFilter f = new SqlFilter().and("a = :p", " x ").and("b >= :p", 3).flag(false, "on", "not on");
        assertThat(f.sql()).isEqualTo(" where true and (a = :f0) and (b >= :f1) and (not on)");
        assertThat(f.params()).containsEntry("f0", "x").containsEntry("f1", 3);
    }

    @Test
    void searchEscapesWildcardsAndMatchesANumberExactly() {
        SqlFilter f = new SqlFilter().search("#1582", "o.number", "o.name");
        assertThat(f.sql()).contains("unaccent(lower(coalesce(o.name, ''))) like unaccent(:f0)").contains("o.number = :f0n");
        assertThat(f.params()).containsEntry("f0n", 1582L);
        assertThat(new SqlFilter().search("50%_off", null, "c").params()).containsEntry("f0", "%50\\%\\_off%");
    }

    @Test
    void datesUseVietnamDaysAndRefuseABackwardRange() {
        SqlFilter f = new SqlFilter().between("t", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 1));
        assertThat(f.sql()).isEqualTo(" where true and (t >= :f0) and (t < :f1)");
        assertThat(((java.sql.Timestamp) f.params().get("f0")).toInstant()).isEqualTo(java.time.Instant.parse("2026-11-30T17:00:00Z"));
        assertThatThrownBy(() -> new SqlFilter().between("t", LocalDate.of(2026, 12, 2), LocalDate.of(2026, 12, 1))).isInstanceOf(BusinessException.class);
    }

    @Test
    void unknownChoicesAndInvertedRangesAreRefused() {
        assertThat(SqlFilter.oneOf("", "sort", "a")).isNull();
        assertThat(SqlFilter.oneOf("a", "sort", "a", "b")).isEqualTo("a");
        assertThatThrownBy(() -> SqlFilter.oneOf("z", "sort", "a")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> SqlFilter.range(5, 1, "amount")).isInstanceOf(BusinessException.class);
    }
}
