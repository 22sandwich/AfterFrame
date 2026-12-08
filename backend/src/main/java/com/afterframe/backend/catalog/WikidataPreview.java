package com.afterframe.backend.catalog;

import java.time.Instant;
import java.util.List;

record WikidataPreview(WikidataFilm film, Instant retrievedAt, List<Director> directors) {
    record Director(String qid, String name, Instant retrievedAt) {}
}
