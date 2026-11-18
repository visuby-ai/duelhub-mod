package com.duelhub.data;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Your profile (&lt;game&gt;/duelhub/profile.json): title, a card as your picture, and its frame. */
public final class ProfileStore {
    public static final class Profile {
        public String title = "";
        public int avatar;
        public String frame = "gold";
    }

    private static final Gson GSON = new Gson();
    private final Path file;
    private Profile profile = new Profile();

    public ProfileStore(Path dir) {
        this.file = dir.resolve("profile.json");
        try { if (Files.exists(file)) { Profile p = GSON.fromJson(Files.readString(file), Profile.class); if (p != null) profile = p; } }
        catch (IOException | RuntimeException ignored) {}
    }

    public Profile get() { return profile; }

    public void save(Profile p) {
        profile = p;
        try { Files.createDirectories(file.getParent()); Files.writeString(file, GSON.toJson(p)); } catch (IOException ignored) {}
    }
}
