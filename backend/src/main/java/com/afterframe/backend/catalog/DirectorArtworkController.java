package com.afterframe.backend.catalog;

import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("local-db & !wikidata-import & !bootstrap-admin")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class DirectorArtworkController {
    private final JdbcClient jdbc;

    DirectorArtworkController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/directors/{id}/portrait")
    ResponseEntity<Attribution> attribution(@PathVariable long id) {
        return visible(id).map(asset -> ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Attribution("/api/directors/" + id + "/portrait/" + asset.id(), asset.sourceUrl(),
                        asset.author(), asset.license(), licenseUrl(asset.license()), asset.modifications())))
                .orElseGet(() -> ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build());
    }

    @GetMapping("/api/directors/{id}/portrait/{assetId}")
    ResponseEntity<Resource> portrait(@PathVariable long id, @PathVariable long assetId) {
        var asset = visible(id).filter(candidate -> candidate.id() == assetId);
        if (asset.isEmpty()) return ResponseEntity.notFound().cacheControl(CacheControl.noStore()).build();
        Resource image = new ClassPathResource("catalog-artwork/" + asset.get().imageKey() + ".jpg");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(image);
    }

    private Optional<VisibleAsset> visible(long directorId) {
        return jdbc.sql("""
                SELECT a.id, a.source_url, a.author, a.license, a.modifications, a.image_key
                FROM directors d JOIN catalog_assets a ON a.subject_qid = d.wikidata_qid
                WHERE d.id = :director AND a.kind = 'PORTRAIT' AND a.state = 'APPROVED'
                  AND a.allowed_use = 'CATALOG_DISPLAY' AND a.image_key IS NOT NULL
                ORDER BY a.id LIMIT 1
                """).param("director", directorId).query(VisibleAsset.class).optional();
    }

    static String licenseUrl(String license) {
        return switch (license) {
            case "CC BY 2.0" -> "https://creativecommons.org/licenses/by/2.0/";
            case "CC BY 3.0" -> "https://creativecommons.org/licenses/by/3.0/";
            case "CC BY 4.0" -> "https://creativecommons.org/licenses/by/4.0/";
            case "CC BY-SA 4.0" -> "https://creativecommons.org/licenses/by-sa/4.0/";
            default -> throw new IllegalStateException("Unrecognized artwork license.");
        };
    }

    record VisibleAsset(long id, String sourceUrl, String author, String license, String modifications, String imageKey) {}
    record Attribution(String image, String sourceUrl, String author, String license, String licenseUrl,
                       String modifications) {}
}
