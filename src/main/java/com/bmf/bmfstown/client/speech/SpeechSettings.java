package com.bmf.bmfstown.client.speech;

import com.bmf.bmfstown.BmfTown;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Properties;

/** One client-wide snapshot. Reading the HUD never consults disk or a server. */
public record SpeechSettings(Mode mode, int subtitleSeconds, int bubbleSeconds, int subtitleLimit,
                             double backgroundOpacity, boolean showName, boolean showArrow,
                             boolean showHeight, boolean recentEnabled) {
    public enum Mode { SUBTITLES, BUBBLES, BOTH, OFF }

    static final SpeechSettings DEFAULTS =
            new SpeechSettings(Mode.SUBTITLES, 0, 0, 3, 0.5, true, true, true, false);
    static final List<Integer> TIMES = List.of(0, 4, 6, 8, 10, 12, 15);
    static final List<Integer> LIMITS = List.of(1, 2, 3, 4, 5);
    static final List<Double> OPACITIES = List.of(0.0, 0.1, 0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, 1.0);
    private static volatile SpeechSettings current = DEFAULTS;

    public static SpeechSettings get() {
        return current;
    }

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("bmfstown-speech.properties");
    }

    static void load() {
        try {
            current = read(file());
        } catch (IOException | IllegalArgumentException ex) {
            BmfTown.LOGGER.warn("Cannot read local speech settings; using defaults", ex);
            current = DEFAULTS;
        }
    }

    static boolean apply(SpeechSettings value) {
        current = value;
        try {
            value.write(file());
            return true;
        } catch (IOException ex) {
            BmfTown.LOGGER.warn("Speech settings changed for this session but could not be saved", ex);
            return false;
        }
    }

    static SpeechSettings read(Path file) throws IOException {
        if (Files.notExists(file)) return DEFAULTS;
        var p = new Properties();
        try (var reader = Files.newBufferedReader(file)) {
            p.load(reader);
        }
        return new SpeechSettings(
                option(p, "mode", List.of(Mode.values()), DEFAULTS.mode),
                option(p, "subtitleSeconds", TIMES, DEFAULTS.subtitleSeconds),
                option(p, "bubbleSeconds", TIMES, DEFAULTS.bubbleSeconds),
                option(p, "subtitleLimit", LIMITS, DEFAULTS.subtitleLimit),
                option(p, "backgroundOpacity", OPACITIES, DEFAULTS.backgroundOpacity),
                flag(p, "showName", DEFAULTS.showName), flag(p, "showArrow", DEFAULTS.showArrow),
                flag(p, "showHeight", DEFAULTS.showHeight), flag(p, "recentEnabled", DEFAULTS.recentEnabled));
    }

    private static boolean flag(Properties p, String key, boolean fallback) {
        return option(p, key, List.of(true, false), fallback);
    }

    // Only values offered by the controls can enter through a hand-edited file.
    private static <T> T option(Properties p, String key, List<T> allowed, T fallback) {
        String raw = p.getProperty(key, "").strip();
        for (T value : allowed) if (value.toString().equalsIgnoreCase(raw)) return value;
        return fallback;
    }

    void write(Path file) throws IOException {
        var p = new Properties();
        p.setProperty("mode", mode.name());
        p.setProperty("subtitleSeconds", Integer.toString(subtitleSeconds));
        p.setProperty("bubbleSeconds", Integer.toString(bubbleSeconds));
        p.setProperty("subtitleLimit", Integer.toString(subtitleLimit));
        p.setProperty("backgroundOpacity", Double.toString(backgroundOpacity));
        p.setProperty("showName", Boolean.toString(showName));
        p.setProperty("showArrow", Boolean.toString(showArrow));
        p.setProperty("showHeight", Boolean.toString(showHeight));
        p.setProperty("recentEnabled", Boolean.toString(recentEnabled));
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "bmfstown-speech-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                p.store(writer, "BMF's Town client display only. Zero seconds = automatic.");
            }
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
