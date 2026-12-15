package com.duelhub.client;

import com.duelhub.data.Strings;
import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Your duel settings (&lt;game&gt;/duelhub/settings.json), the same ones the website has. */
public final class ClientSettings {
    /** When to ask about chaining: AUTO = only when the opponent did something or a chain is building. */
    public enum Chain { AUTO, ALWAYS, OFF }

    public Chain chain = Chain.AUTO;
    public float volume = 0.6f;
    /** Animation speed, a time multiplier: 2.2 slow, 1.6 normal, 1 fast. */
    public float speed = 1.6f;
    public boolean thai = true;

    private static final Gson GSON = new Gson();
    private static ClientSettings instance;

    private static Path file() { return ClientData.data().dir().resolve("settings.json"); }

    public static synchronized ClientSettings get() {
        if (instance == null) {
            try { if (Files.exists(file())) instance = GSON.fromJson(Files.readString(file()), ClientSettings.class); }
            catch (IOException | RuntimeException ignored) {}
            if (instance == null) instance = new ClientSettings();
            if (instance.chain == null) instance.chain = Chain.AUTO;
            Strings.thai = instance.thai;
        }
        return instance;
    }

    public void save() {
        try { Files.createDirectories(file().getParent()); Files.writeString(file(), GSON.toJson(this)); } catch (IOException ignored) {}
    }

    public static void toggleThai() { ClientSettings s = get(); Strings.thai = !Strings.thai; s.thai = Strings.thai; s.save(); }
    public void nextChain() { chain = Chain.values()[(chain.ordinal() + 1) % 3]; save(); }
    public void nextVolume() { volume = volume >= 0.95f ? 0 : Math.round((volume + 0.2f) * 5) / 5f; save(); Sfx.play("click"); }
    public void nextSpeed() { speed = speed > 2 ? 1.6f : speed > 1.2f ? 1 : 2.2f; save(); }
    public String speedKey() { return speed > 2 ? "slow" : speed > 1.2f ? "normal" : "fast"; }
}
