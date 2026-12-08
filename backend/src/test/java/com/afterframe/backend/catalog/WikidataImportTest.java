package com.afterframe.backend.catalog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WikidataImportTest {
    @TempDir
    Path directory;

    @Test
    void acceptsAFileLargerThanOneBatchAndDeduplicatesQids() throws IOException {
        var qids = IntStream.range(100, 112).mapToObj(id -> "Q" + id).toList();
        Path file = directory.resolve("film qids.txt");
        Files.writeString(file, "# Preview collection\n\n" + String.join("\n", qids) + "\nQ100 # Duplicate\n");

        assertEquals(qids, WikidataImport.loadQids(new DefaultApplicationArguments("--film-qids-file=" + file)));
    }

    @Test
    void rejectsInvalidFilesAndAmbiguousArgumentsBeforeImporting() throws IOException {
        Path file = directory.resolve("film-qids.txt");
        Files.writeString(file, "Q100\nnot-a-qid\n");
        String fileArgument = "--film-qids-file=" + file;

        assertThrows(IllegalArgumentException.class,
                () -> WikidataImport.loadQids(new DefaultApplicationArguments(fileArgument)));
        assertThrows(IllegalArgumentException.class,
                () -> WikidataImport.loadQids(new DefaultApplicationArguments("--film-qids=Q100", fileArgument)));
    }

    @Test
    void preservesTheInlineBatchLimit() throws IOException {
        assertEquals(List.of("Q100", "Q101"),
                WikidataImport.loadQids(new DefaultApplicationArguments("--film-qids=Q101, Q100,Q101")));
        String qids = IntStream.range(100, 111).mapToObj(id -> "Q" + id).collect(Collectors.joining(","));
        assertThrows(IllegalArgumentException.class,
                () -> WikidataImport.loadQids(new DefaultApplicationArguments("--film-qids=" + qids)));
    }

    @Test
    void acceptsLargerBatchesOnlyForManifestImports() {
        String file = "--film-qids-file=films.txt";
        assertEquals(10, WikidataImport.manifestBatchSize(new DefaultApplicationArguments(file)));
        assertEquals(50, WikidataImport.manifestBatchSize(new DefaultApplicationArguments(file, "--film-batch-size=50")));
        for (String size : List.of("0", "51", "99999999999999", "bad")) {
            assertThrows(IllegalArgumentException.class, () -> WikidataImport.manifestBatchSize(
                    new DefaultApplicationArguments(file, "--film-batch-size=" + size)));
        }
        assertThrows(IllegalArgumentException.class, () -> WikidataImport.manifestBatchSize(
                new DefaultApplicationArguments("--film-qids=Q100", "--film-batch-size=50")));
    }
}
