package com.afterframe.backend.catalog;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import tools.jackson.databind.JsonNode;

record WikidataFilm(String qid, String title, String originalTitle, Integer year, Integer runtime,
                    List<String> directors, List<String> imdbIds, Set<TitleVariant> variants) {
    static final Pattern QID = Pattern.compile("Q[1-9][0-9]{0,18}");
    private static final Set<String> SUPPORTED_FILM_CLASSES = Set.of("Q11424", "Q17517379", "Q20650540");
    private static final Pattern GREGORIAN_YEAR = Pattern.compile("^\\+([0-9]{1,9})-.*");

    static WikidataFilm from(String qid, JsonNode item) {
        if (itemIds(item, "P31").stream().noneMatch(SUPPORTED_FILM_CLASSES::contains)) {
            throw new IllegalArgumentException(qid + " has no supported direct Wikidata film classification.");
        }
        Set<TitleVariant> variants = new LinkedHashSet<>();
        addLocalizedVariants(item, variants, language -> language.equals("en") || isChinese(language));
        List<String> originals = values(item, "P1476").map(value -> {
            String original = value.path("text").stringValue("").strip();
            addTitle(variants, value.path("language").stringValue("und"), original);
            return original;
        }).filter(value -> !value.isBlank()).distinct().toList();
        String original = originals.size() == 1 ? originals.getFirst() : null;
        String title = firstNonblank(label(item, "en"), label(item, "mul"), original, label(item, "zh"),
                variants.stream().map(TitleVariant::title).findFirst().orElse(""));
        if (title == null) {
            throw new IllegalArgumentException("No usable title found for Wikidata film " + qid + ".");
        }
        addLocalizedVariants(item, variants, language -> language.equals("es") || language.startsWith("es-"));
        Integer year = values(item, "P577").map(WikidataFilm::year).filter(value -> value != null)
                .min(Integer::compareTo).orElse(null);
        List<Integer> runtimes = values(item, "P2047").map(WikidataFilm::minutes).filter(value -> value != null)
                .distinct().toList();
        return new WikidataFilm(qid, title, original, year, runtimes.size() == 1 ? runtimes.getFirst() : null,
                itemIds(item, "P57"), values(item, "P345").map(value -> value.stringValue(""))
                        .filter(value -> value.matches("tt[0-9]+")).distinct().sorted().toList(), variants);
    }

    static String directorName(String qid, JsonNode item) {
        String name = entityLabel(item);
        if (name == null) {
            throw new IllegalArgumentException("No usable label found for Wikidata director " + qid + ".");
        }
        return name;
    }

    static String entityLabel(JsonNode item) {
        return firstNonblank(label(item, "en"), label(item, "mul"),
                item.path("labels").properties().stream().sorted(java.util.Map.Entry.comparingByKey())
                        .map(entry -> entry.getValue().path("value").stringValue("").strip())
                        .filter(value -> !value.isBlank()).findFirst().orElse(""));
    }

    private static String label(JsonNode item, String language) {
        return item.path("labels").path(language).path("value").stringValue("").strip();
    }

    private static String firstNonblank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    private static boolean isChinese(String language) {
        return language.equals("zh") || language.startsWith("zh-");
    }

    private static void addLocalizedVariants(JsonNode item, Set<TitleVariant> variants, Predicate<String> acceptsLanguage) {
        item.path("labels").properties().stream().filter(entry -> acceptsLanguage.test(entry.getKey()))
                .forEach(entry -> addTitle(variants, entry.getKey(), entry.getValue().path("value").stringValue("")));
        item.path("aliases").properties().stream().filter(entry -> acceptsLanguage.test(entry.getKey()))
                .forEach(entry -> {
                    for (JsonNode alias : entry.getValue()) {
                        addTitle(variants, entry.getKey(), alias.path("value").stringValue(""));
                    }
                });
    }

    private static void addTitle(Set<TitleVariant> variants, String language, String value) {
        if (!value.isBlank() && !language.isBlank()) {
            variants.add(new TitleVariant(language, value.strip()));
        }
    }

    static List<String> itemIds(JsonNode item, String property) {
        return values(item, property).map(value -> value.path("id").stringValue(""))
                .filter(value -> QID.matcher(value).matches()).distinct().sorted().toList();
    }

    static List<String> orderedItemIds(JsonNode item, String property, int maxItems) {
        return values(item, property).map(value -> value.path("id").stringValue(""))
                .filter(value -> QID.matcher(value).matches()).distinct().limit(maxItems).toList();
    }

    private static Stream<JsonNode> values(JsonNode item, String property) {
        List<JsonNode> statements = StreamSupport.stream(item.path("claims").path(property).spliterator(), false)
                .toList();
        String selectedRank = statements.stream().anyMatch(statement -> "preferred".equals(statement.path("rank").stringValue("")))
                ? "preferred" : "normal";
        return statements.stream().filter(statement -> selectedRank.equals(statement.path("rank").stringValue("")))
                .map(statement -> statement.path("mainsnak"))
                .filter(snak -> "value".equals(snak.path("snaktype").stringValue("")))
                .map(snak -> snak.path("datavalue").path("value"));
    }

    private static Integer year(JsonNode value) {
        if (value.path("precision").intValue(0) < 9
                || !value.path("calendarmodel").stringValue("").endsWith("/Q1985727")) {
            return null;
        }
        var match = GREGORIAN_YEAR.matcher(value.path("time").stringValue(""));
        if (!match.matches()) {
            return null;
        }
        int year = Integer.parseInt(match.group(1));
        return year > 0 ? year : null;
    }

    private static Integer minutes(JsonNode value) {
        String unit = value.path("unit").stringValue("");
        if (!unit.endsWith("/Q7727")) {
            return null;
        }
        try {
            int minutes = new BigDecimal(value.path("amount").stringValue("")).intValueExact();
            return minutes > 0 ? minutes : null;
        } catch (ArithmeticException | NumberFormatException exception) {
            return null;
        }
    }

    record TitleVariant(String language, String title) {}
}
