package com.afterframe.backend.identity;

import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class AdminOverviewController {
    private final JdbcClient jdbc;

    AdminOverviewController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/admin/overview")
    ResponseEntity<Overview> overview(@RequestParam Map<String, String> filters) {
        if (!filters.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Overview totals do not accept filters.");
        }
        var overview = jdbc.sql("""
                SELECT count(*) AS accounts,
                       count(*) FILTER (WHERE status = 'ACTIVE') AS active_accounts,
                       count(*) FILTER (WHERE status = 'DISABLED') AS disabled_accounts,
                       (SELECT count(*) FROM movies) AS films,
                       (SELECT count(*) FROM directors) AS directors,
                       (SELECT count(*) FROM user_movies WHERE status = 'WATCHED') AS viewing_records,
                       (SELECT count(*) FROM ai_request_ledger
                            WHERE started_at >= date_trunc('day', statement_timestamp(), 'UTC')) AS ai_requests_today
                FROM users
                """).query((row, index) -> new Overview(row.getLong("accounts"), row.getLong("active_accounts"),
                        row.getLong("disabled_accounts"), row.getLong("films"), row.getLong("directors"),
                        row.getLong("viewing_records"), row.getLong("ai_requests_today"))).single();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview);
    }

    record Overview(long accounts, long activeAccounts, long disabledAccounts, long films, long directors,
                    long viewingRecords, long aiRequestsToday) {}
}
