package com.afterframe.backend.catalog;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WikidataFilmTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void keepsTitleVariantsAndLeavesMissingFactsUnknown() {
        var item = json.readTree("""
                {
                  "labels": {"en":{"value":"Film title"},"mul":{"value":"Default title"},"zh-hans":{"value":"片名"}},
                  "aliases": {"en":[{"value":"Alternate title"}]},
                  "claims": {
                    "P31":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q11424"}}}}],
                    "P1476":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"text":"Titre","language":"fr"}}}}],
                    "P57":[
                      {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q15"}}}},
                      {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q18"}}}},
                      {"rank":"deprecated","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q19"}}}}
                    ]
                  }
                }
                """);
        var film = WikidataFilm.from("Q42", item);
        assertEquals("Film title", film.title());
        assertEquals("Titre", film.originalTitle());
        assertTrue(film.variants().containsAll(List.of(new WikidataFilm.TitleVariant("zh-hans", "片名"),
                new WikidataFilm.TitleVariant("en", "Alternate title"),
                new WikidataFilm.TitleVariant("fr", "Titre"))));
        assertEquals(List.of("Q15", "Q18"), film.directors());
        assertFalse(film.variants().stream().anyMatch(variant -> variant.language().equals("es")));
        assertNull(film.year());
        assertNull(film.runtime());
    }

    @Test
    void usesTheWikidataDefaultLabelWhenTheEnglishLabelIsAbsent() {
        var item = json.readTree("""
                {
                  "labels":{"mul":{"value":"Default title"},"zh":{"value":"片名"},"es":{"value":"Parásitos"}},
                  "aliases":{"es":[{"value":"Parásito"}],"es-419":[{"value":"Parásitos de prueba"}]},
                  "claims":{
                    "P31":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q11424"}}}}],
                    "P1476":[
                      {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"text":"Original title","language":"en"}}}},
                      {"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"text":"片名","language":"zh"}}}}
                    ]
                  }
                }
                """);
        var film = WikidataFilm.from("Q42", item);
        assertEquals("Default title", film.title());
        assertTrue(film.variants().contains(new WikidataFilm.TitleVariant("zh", "片名")));
        assertTrue(film.variants().containsAll(List.of(new WikidataFilm.TitleVariant("es", "Parásitos"),
                new WikidataFilm.TitleVariant("es", "Parásito"),
                new WikidataFilm.TitleVariant("es-419", "Parásitos de prueba"))));
    }

    @Test
    void preservesUncertaintyWhenBestRankHasConflictingRuntimes() {
        var item = json.readTree("""
                {
                  "labels":{"en":{"value":"Film title"}},
                  "claims":{
                    "P31":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q11424"}}}}],
                    "P2047":[
                      {"rank":"preferred","mainsnak":{"snaktype":"value","datavalue":{"value":{"amount":"+90","unit":"http://www.wikidata.org/entity/Q7727"}}}},
                      {"rank":"preferred","mainsnak":{"snaktype":"value","datavalue":{"value":{"amount":"+95","unit":"http://www.wikidata.org/entity/Q7727"}}}}
                    ]
                  }
                }
                """);
        assertNull(WikidataFilm.from("Q42", item).runtime());
    }

    @Test
    void acceptsAnExplicitAnimatedShortFilm() {
        var item = json.readTree("""
                {"labels":{"en":{"value":"Open animated short"}},"claims":{
                  "P31":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q17517379"}}}}]
                }}
                """);
        assertEquals("Open animated short", WikidataFilm.from("Q282456", item).title());
    }

    @Test
    void acceptsAnExplicitAnimeFilm() {
        var item = json.readTree("""
                {"labels":{"en":{"value":"Anime feature"}},"claims":{
                  "P31":[{"rank":"normal","mainsnak":{"snaktype":"value","datavalue":{"value":{"id":"Q20650540"}}}}]
                }}
                """);
        assertEquals("Anime feature", WikidataFilm.from("Q155653", item).title());
    }

    @Test
    void rejectsAnItemOutsideTheSupportedFilmClass() {
        var item = json.readTree("""
                {"labels":{"en":{"value":"An item"}},"claims":{}}
                """);
        assertThrows(IllegalArgumentException.class, () -> WikidataFilm.from("Q42", item));
    }
}
