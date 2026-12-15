package com.duelhub.client;

import com.duelhub.data.Strings;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Text of the mod's screens. With the Thai button on they are Thai whatever language the game is in
 * (like the website's language menu); otherwise the game's language decides.
 */
public final class Tr {
    private Tr() {}

    private static final Map<String, String> thai = new HashMap<>(Map.of("gui.yes", "ใช่", "gui.no", "ไม่", "gui.cancel", "ยกเลิก"));
    static {
        try (var in = Tr.class.getResourceAsStream("/assets/duelhub/lang/th_th.json")) {
            if (in != null) for (var e : new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class).entrySet()) thai.put(e.getKey(), e.getValue().getAsString());
        } catch (java.io.IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("Thai texts unreadable: {}", e.toString()); }
    }

    public static MutableComponent t(String key, Object... args) {
        ClientSettings.get(); // the saved language
        String s = Strings.thai ? thai.get(key) : null;
        if (s == null) return Component.translatable(key, args);
        if (args.length == 0) return Component.literal(s.replace("%%", "%"));
        Object[] a = new Object[args.length];
        for (int i = 0; i < a.length; i++) a[i] = args[i] instanceof Component c ? c.getString() : args[i];
        try { return Component.literal(String.format(s, a)); } catch (java.util.IllegalFormatException e) { return Component.literal(s); }
    }
    public static String s(String key, Object... args) { return t(key, args).getString(); }
}
