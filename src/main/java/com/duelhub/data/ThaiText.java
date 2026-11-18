package com.duelhub.data;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * Thai card texts (the website's translations), from an optional file &lt;game&gt;/duelhub/th-cards.json.gz,
 * and Thai texts for the engine's questions (shipped with the mod: our own translation of EDOPro's strings).
 */
public final class ThaiText {
    private ThaiText() {}

    public static final String FILE = "th-cards.json.gz";

    /** passcode -> Thai text; empty when the file is not there. */
    public static Map<Integer, String> loadCards(Path dir) {
        Path f = dir.resolve(FILE);
        Map<Integer, String> out = new HashMap<>();
        if (!Files.exists(f)) return out;
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f))) {
            JsonObject o = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            JsonObject cards = o.getAsJsonObject("cards");
            for (String k : cards.keySet()) out.put(Integer.parseInt(k), cards.get(k).getAsString());
        } catch (IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("Thai card texts unreadable: {}", e.toString()); }
        return out;
    }

    /** system string id -> Thai. */
    public static Map<Integer, String> loadSystem() {
        Map<Integer, String> out = new HashMap<>();
        try (InputStream in = ThaiText.class.getResourceAsStream("/assets/duelhub/system_th.json")) {
            if (in == null) return out;
            JsonObject o = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            for (String k : o.keySet()) out.put(Integer.parseInt(k), o.get(k).getAsString());
        } catch (IOException | RuntimeException ignored) {}
        return out;
    }
}
