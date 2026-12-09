package com.afterframe.backend.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@Profile("local-db & !wikidata-import")
class MemberProfiles {
    private final JdbcClient jdbc;

    MemberProfiles(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    MemberProfile read(long memberId) {
        return jdbc.sql("SELECT display_name, avatar_png IS NOT NULL AS has_avatar, preferred_locale FROM users WHERE id = :id")
                .param("id", memberId)
                .query((row, index) -> new MemberProfile(row.getString("display_name"), row.getBoolean("has_avatar"),
                        row.getString("preferred_locale")))
                .single();
    }
}
