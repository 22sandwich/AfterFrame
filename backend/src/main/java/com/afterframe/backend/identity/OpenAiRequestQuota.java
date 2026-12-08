package com.afterframe.backend.identity;

import java.time.LocalDate;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@Profile("local-db & !wikidata-import & !bootstrap-admin")
final class OpenAiRequestQuota {
    private final JdbcClient jdbc;
    private final int dailyLimit;

    OpenAiRequestQuota(JdbcClient jdbc, @Value("${AFTERFRAME_OPENAI_DAILY_REQUEST_LIMIT:0}") int dailyLimit) {
        if (dailyLimit < 0) {
            throw new IllegalArgumentException("AFTERFRAME_OPENAI_DAILY_REQUEST_LIMIT must be zero or greater.");
        }
        this.jdbc = jdbc;
        this.dailyLimit = dailyLimit;
    }

    int defaultDailyLimit() {
        return dailyLimit;
    }

    void reserve(long memberId, int limit, LocalDate day) {
        int reserved = jdbc.sql("""
                INSERT INTO openai_request_usage (user_id, usage_day, request_count)
                VALUES (:memberId, :day, 1)
                ON CONFLICT (user_id) DO UPDATE
                SET usage_day = EXCLUDED.usage_day,
                    request_count = CASE WHEN openai_request_usage.usage_day < EXCLUDED.usage_day
                        THEN 1 ELSE openai_request_usage.request_count + 1 END
                WHERE openai_request_usage.usage_day < EXCLUDED.usage_day
                   OR (openai_request_usage.usage_day = EXCLUDED.usage_day
                       AND (:dailyLimit = 0 OR openai_request_usage.request_count < :dailyLimit))
                """)
                .param("memberId", memberId)
                .param("day", day)
                .param("dailyLimit", limit)
                .update();
        if (reserved == 0) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "You've reached your daily model request limit. It resets at 00:00 UTC. You can still use the manual runtime filter.");
        }
    }
}
