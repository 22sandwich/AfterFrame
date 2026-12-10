package com.afterframe.backend.identity;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.afterframe.backend.catalog.CatalogQueries;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/me")
@Profile("local-db & !wikidata-import")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class ViewingRecordController {
    private static final int MAX_NOTE_LENGTH = 10_000;
    private final ViewingRecords records;
    private final CatalogQueries catalog;
    private final FilmJournal journal;

    ViewingRecordController(ViewingRecords records, CatalogQueries catalog, FilmJournal journal) {
        this.records = records;
        this.catalog = catalog;
        this.journal = journal;
    }

    @GetMapping("/movies")
    ViewingRecords.RecordPage list(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                   @RequestParam(required = false) ViewingRecords.Status status,
                                   @RequestParam(defaultValue = "ALL") String mediaType,
                                   @RequestParam(defaultValue = "0") int page,
                                   @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be zero or greater. Size must be between 1 and 100.");
        }
        return records.list(member.id(), status, mediaType, page, size);
    }

    @GetMapping("/directors/{id}/movies")
    CatalogQueries.MemberDirectorDetails director(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                   @PathVariable long id,
                                                   @RequestParam(required = false) ViewingRecords.Status status,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "25") int size) {
        if (id < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Director ID must be positive.");
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be zero or greater. Size must be between 1 and 100.");
        }
        return catalog.memberDirector(member.id(), id, status == null ? null : status.name(), page, size)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "That director was not found in the AfterFrame catalog."));
    }

    @GetMapping("/movies/statuses")
    ResponseEntity<java.util.Map<Long, ViewingRecords.StatusBadge>> statuses(
            @AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
            @RequestParam java.util.List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 100 || ids.stream().anyMatch(id -> id == null || id < 1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify 1 to 100 positive film IDs.");
        }
        return ResponseEntity.ok()
                .cacheControl(org.springframework.http.CacheControl.noStore())
                .body(records.statusesForMovies(member.id(), ids));
    }

    @GetMapping("/movies/{movieId}")
    ResponseEntity<ViewingRecords.ViewingRecord> get(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                                    @PathVariable long movieId) {
        validateMovieId(movieId);
        return records.get(member.id(), movieId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/movies/{movieId}")
    ViewingRecords.ViewingRecord save(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                      @PathVariable long movieId, @RequestBody SaveRecord request) {
        validateMovieId(movieId);
        if (request.status() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a viewing status.");
        }
        if (request.status() != ViewingRecords.Status.WATCHED && request.watchedOn() != null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A viewing date requires Watched status.");
        }
        return records.save(member.id(), movieId, request.status(), request.watchedOn())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This film is not in the catalog."));
    }

    @DeleteMapping("/movies/{movieId}")
    ResponseEntity<Void> remove(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                @PathVariable long movieId) {
        validateMovieId(movieId);
        records.remove(member.id(), movieId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/movies/{movieId}/journal")
    ResponseEntity<FilmJournal.Entry> journal(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                             @PathVariable long movieId) {
        validateMovieId(movieId);
        return journal.get(member.id(), movieId).map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PutMapping("/movies/{movieId}/rating")
    ResponseEntity<Void> saveRating(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                    @PathVariable long movieId, @RequestBody SaveRating request) {
        validateMovieId(movieId);
        requireCatalogFilm(journal.saveRating(member.id(), movieId, IdentityInput.ratingHalfStars(request.rating())));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/movies/{movieId}/rating")
    ResponseEntity<Void> clearRating(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                     @PathVariable long movieId) {
        validateMovieId(movieId);
        journal.clearRating(member.id(), movieId);
        return ResponseEntity.noContent().build();
    }

    @PutMapping("/movies/{movieId}/note")
    ResponseEntity<Void> saveNote(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                  @PathVariable long movieId, @RequestBody SaveNote request) {
        validateMovieId(movieId);
        String note = request.note();
        if (note == null || note.isBlank() || note.indexOf(0) >= 0 || note.codePointCount(0, note.length()) > MAX_NOTE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a note of 1 to 10,000 characters.");
        }
        requireCatalogFilm(journal.saveNote(member.id(), movieId, note));
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/movies/{movieId}/note")
    ResponseEntity<Void> clearNote(@AuthenticationPrincipal IdentitySecurity.MemberPrincipal member,
                                   @PathVariable long movieId) {
        validateMovieId(movieId);
        journal.clearNote(member.id(), movieId);
        return ResponseEntity.noContent().build();
    }

    private static void requireCatalogFilm(boolean saved) {
        if (!saved) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This film is not in the catalog.");
    }

    private static void validateMovieId(long movieId) {
        if (movieId < 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Film ID must be positive.");
    }

    record SaveRecord(ViewingRecords.Status status, LocalDate watchedOn) {}
    record SaveRating(BigDecimal rating) {}
    record SaveNote(String note) {
        @Override
        public String toString() {
            return "SaveNote[redacted]";
        }
    }
}
