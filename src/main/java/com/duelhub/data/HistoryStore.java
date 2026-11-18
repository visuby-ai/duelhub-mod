package com.duelhub.data;

import com.duelhub.engine.ReplayData;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Finished duels (&lt;game&gt;/duelhub/history.json) and their replays (duelhub/replays/, the last 30). */
public final class HistoryStore {
    public static final class Entry {
        public long at;
        public String result; // win / lose / draw
        public int turns;
        public String opponent, deck, level;
        public String replay; // file name in replays/, or null
    }

    private static final Gson GSON = new Gson();
    private static final int KEEP_REPLAYS = 30;
    private final Path dir, file;
    private final List<Entry> entries = new ArrayList<>();

    public HistoryStore(Path dir) {
        this.dir = dir;
        this.file = dir.resolve("history.json");
        try {
            if (Files.exists(file)) { List<Entry> l = GSON.fromJson(Files.readString(file), new TypeToken<List<Entry>>() {}.getType()); if (l != null) entries.addAll(l); }
        } catch (IOException | RuntimeException e) { com.duelhub.DuelHub.LOG.warn("history.json unreadable: {}", e.toString()); }
    }

    public List<Entry> all() { return entries; }

    public void add(Entry e, ReplayData replay) {
        try {
            if (replay != null) {
                Path rd = Files.createDirectories(dir.resolve("replays"));
                e.replay = e.at + ".json";
                Files.writeString(rd.resolve(e.replay), GSON.toJson(replay));
                // keep the newest replays only
                List<Entry> with = entries.stream().filter(x -> x.replay != null).toList();
                for (int i = 0; i < with.size() - (KEEP_REPLAYS - 1); i++) { Files.deleteIfExists(rd.resolve(with.get(i).replay)); with.get(i).replay = null; }
            }
            entries.add(e);
            while (entries.size() > 300) entries.remove(0);
            Files.createDirectories(dir);
            Files.writeString(file, GSON.toJson(entries));
        } catch (IOException ex) { com.duelhub.DuelHub.LOG.error("history not saved", ex); }
    }

    public ReplayData replay(Entry e) {
        if (e.replay == null) return null;
        try { return GSON.fromJson(Files.readString(dir.resolve("replays").resolve(e.replay)), ReplayData.class); }
        catch (IOException | RuntimeException ex) { return null; }
    }

    public void clear() {
        for (Entry e : entries) if (e.replay != null) try { Files.deleteIfExists(dir.resolve("replays").resolve(e.replay)); } catch (IOException ignored) {}
        entries.clear();
        try { Files.writeString(file, "[]"); } catch (IOException ignored) {}
    }
}
