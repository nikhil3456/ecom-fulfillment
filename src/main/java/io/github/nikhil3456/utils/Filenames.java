package io.github.nikhil3456.utils;

import java.nio.file.Path;

public final class Filenames {
    private Filenames() {}

    public static String sanitize(String raw) {
        if (raw == null) return "unknown";
        return raw.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static Path safeResolve(Path base, String filename) {
        Path p = base.resolve(filename).normalize();
        if (!p.startsWith(base)) {
            throw new IllegalArgumentException("Refuse to write outside output directory.");
        }
        return p;
    }
}
