package com.bmf.bmfstown.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/** The original name-based preview is a fallback, never the destination of a retake. */
final class TownCoverFile {
    private TownCoverFile() {}

    @FunctionalInterface interface Writer { void write(Path path) throws IOException; }

    static Path path(Path directory, UUID town) {
        return directory.resolve("covers").resolve(town + ".png");
    }

    static void replace(Path directory, UUID town, Writer writer) throws IOException {
        Path target = path(directory, town);
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), ".cover-", ".png");
        try {
            writer.write(tmp);
            if (Files.size(tmp) == 0) throw new IOException("Empty cover");
            // A filesystem lacking atomic replacement must keep the last good cover.
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
