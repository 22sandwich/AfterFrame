package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Profile("local-db & !wikidata-import")
class MemberOnboarding {
    private final JdbcClient jdbc;
    private final ViewingRecords records;
    private final FilmJournal journal;

    MemberOnboarding(JdbcClient jdbc, ViewingRecords records, FilmJournal journal) {
        this.jdbc = jdbc;
        this.records = records;
        this.journal = journal;
    }

    boolean pending(long owner) {
        return jdbc.sql("SELECT onboarding_pending FROM users WHERE id = :owner")
                .param("owner", owner).query(Boolean.class).optional().orElse(false);
    }

    @Transactional
    void complete(long owner, List<Selection> selections) {
        if (selections == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Include your film selections or skip this step.");
        }
        int claimed = jdbc.sql("""
                UPDATE users SET onboarding_pending = false WHERE id = :owner AND onboarding_pending
                """).param("owner", owner).update();
        if (claimed == 0) return;

        var chosen = new HashSet<Long>();
        for (Selection selection : selections) {
            if (selection == null || selection.movieId() < 1 || selection.status() == null
                    || !chosen.add(selection.movieId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose one status per film.");
            }
            Integer rating = null;
            if (selection.rating() != null) {
                if (selection.status() != ViewingRecords.Status.WATCHED && selection.status() != ViewingRecords.Status.WATCHING) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mark a title watched or watching before rating it here.");
                }
                rating = IdentityInput.ratingHalfStars(selection.rating());
            }
            long movieId = selection.movieId();
            var existing = records.get(owner, movieId);
            if ((existing.isEmpty() || existing.get().status() != selection.status())
                    && records.save(owner, movieId, selection.status(), null).isEmpty()) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "A selected film is no longer in the catalog.");
            }
            if (rating != null && !journal.saveRating(owner, movieId, rating)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "A selected film is no longer in the catalog.");
            }
        }
    }

    record Selection(long movieId, ViewingRecords.Status status, BigDecimal rating) {}
}
