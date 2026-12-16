package com.duelhub.data;

import com.duelhub.engine.Duel;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Card scripts (Lua), all of them inside the mod file: Project Ignis' CardScripts (added by the build, see build.gradle)
 * and the mod's own original cards. Nothing that runs is ever downloaded or read from the game folder.
 * Scripts are read once and kept (the engine asks for utility files in every duel).
 */
public final class CardScripts implements Duel.Scripts {
    private static final byte[] MISSING = new byte[0];
    private static final String[] PLACES = {"/cardscripts/official/", "/cardscripts/pre-release/", "/cardscripts/pre-errata/", "/cardscripts/", "/data/duelhub/scripts/"};
    private static final ConcurrentHashMap<String, byte[]> CACHE = new ConcurrentHashMap<>();

    @Override
    public byte[] read(String name) {
        String base = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        if (!base.matches("[A-Za-z0-9_.\\-]+")) return null;
        byte[] b = CACHE.computeIfAbsent(base, CardScripts::load);
        return b == MISSING ? null : b;
    }

    private static byte[] load(String base) {
        for (String place : PLACES) {
            try (InputStream in = CardScripts.class.getResourceAsStream(place + base)) {
                if (in != null) return in.readAllBytes();
            } catch (IOException ignored) {}
        }
        return MISSING;
    }
}
