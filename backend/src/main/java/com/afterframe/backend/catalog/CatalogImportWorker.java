package com.afterframe.backend.catalog;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnProperty(name = "afterframe.catalog.import.enabled", havingValue = "true")
class CatalogImportWorker {
    private final CatalogImports imports;
    private final String userAgent;

    CatalogImportWorker(CatalogImports imports, @Value("${afterframe.wikidata.user-agent:}") String userAgent) {
        if (userAgent.isBlank()) {
            throw new IllegalArgumentException("Set AFTERFRAME_WIKIDATA_USER_AGENT with a client name and contact.");
        }
        this.imports = imports;
        this.userAgent = userAgent;
    }

    @Scheduled(fixedDelay = 1000)
    void processNextFilm() {
        imports.advance(qid -> {
            try (var client = new WikidataClient(userAgent)) {
                return fetch(client, qid);
            }
        });
    }

    private static WikidataPreview fetch(WikidataClient client, String qid) throws IOException, InterruptedException {
        var entity = client.fetch(List.of(qid)).get(qid);
        var film = WikidataFilm.from(qid, entity.data());
        if (film.directors().size() > 50) {
            throw new IllegalArgumentException("The source lists more than 50 directors. Review this film manually.");
        }
        var directors = new ArrayList<WikidataPreview.Director>();
        for (var entry : client.fetchDirectorLabels(film.directors()).entrySet()) {
            var name = WikidataFilm.directorName(entry.getKey(), entry.getValue().data());
            directors.add(new WikidataPreview.Director(entry.getKey(), name, entry.getValue().retrievedAt()));
        }
        return new WikidataPreview(film, entity.retrievedAt(), directors);
    }
}
