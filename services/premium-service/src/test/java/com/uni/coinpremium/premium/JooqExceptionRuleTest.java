package com.uni.coinpremium.premium;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ArchitectureTest의 5번 규칙이 정말 실수를 잡는지 확인 (일부러 틀린 클래스를 넣어 본다)
 */
class JooqExceptionRuleTest {

    @Test
    @DisplayName("jOOQ 예외를 잡으면 규칙 위반, Spring 예외를 잡으면 통과")
    void detectsJooqCatch() {
        assertThat(violates(CatchesJooq.class)).isTrue();
        assertThat(violates(CatchesSpring.class)).isFalse();
    }

    private static boolean violates(Class<?> type) {
        return ArchitectureTest.jooqExceptionIsNotCaught
                .evaluate(new ClassFileImporter().importClasses(type))
                .hasViolation();
    }

    static class CatchesJooq {
        void run(Runnable query) {
            try {
                query.run();
            } catch (org.jooq.exception.DataAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    static class CatchesSpring {
        void run(Runnable query) {
            try {
                query.run();
            } catch (org.springframework.dao.DataAccessException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
