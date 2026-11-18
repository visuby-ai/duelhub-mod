package com.duelhub.data;

import com.duelhub.engine.Duel;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Card scripts (Lua) from the downloaded CardScripts folder, then the mod's own original cards.
 * Scripts are read once and kept (the engine asks for utility files in every duel).
 */
public final class ScriptDir implements Duel.Scripts {
    private static final byte[] MISSING = new byte[0];
    private final Path[] dirs;
    private final ConcurrentHashMap<String, byte[]> cache = new ConcurrentHashMap<>();

    public ScriptDir(Path scripts) {
        this.dirs = new Path[]{scripts.resolve("official"), scripts.resolve("pre-release"), scripts};
    }

    @Override
    public byte[] read(String name) {
        String base = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        if (!base.matches("[A-Za-z0-9_.\\-]+")) return null;
        byte[] b = cache.computeIfAbsent(base, this::load);
        return b == MISSING ? null : b;
    }

    private byte[] load(String base) {
        for (Path d : dirs) {
            Path p = d.resolve(base);
            try { if (Files.isRegularFile(p)) return Files.readAllBytes(p); } catch (IOException ignored) {}
        }
        try (InputStream in = ScriptDir.class.getResourceAsStream("/data/duelhub/scripts/" + base)) { // the mod's original cards
            if (in != null) return in.readAllBytes();
        } catch (IOException ignored) {}
        return MISSING;
    }
}
