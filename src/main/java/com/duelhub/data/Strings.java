package com.duelhub.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** EDOPro system strings (strings.conf, "!system id text") for questions and effect descriptions. */
public final class Strings {
    private final Map<Integer, String> system = new HashMap<>();
    private final Map<Integer, String> systemTh = ThaiText.loadSystem();
    /** Thai for questions and hints (set by the screens). */
    public static volatile boolean thai = true;

    public static Strings load(Path file) throws IOException {
        Strings s = new Strings();
        if (Files.exists(file)) for (String line : Files.readAllLines(file)) {
            if (!line.startsWith("!system ")) continue;
            int sp = line.indexOf(' ', 8);
            if (sp < 0) continue;
            try { s.system.put(Integer.parseInt(line.substring(8, sp)), line.substring(sp + 1)); } catch (NumberFormatException ignored) {}
        }
        return s;
    }

    public String system(int id) { String t = thai ? systemTh.get(id) : null; return t != null ? t : system.get(id); }

    /** An effect / option description: (card code << 20) | string index, or a system string id. */
    public String describe(long desc, CardDb db) {
        int code = (int) (desc >>> 20), idx = (int) (desc & 0xfffff);
        if (code != 0) {
            CardDb.Card c = db.get(code);
            if (c != null && idx < 16 && c.strings[idx] != null && !c.strings[idx].isEmpty()) return c.strings[idx];
            return db.name(code) + " (" + (idx + 1) + ")";
        }
        String s = system(idx);
        return s == null ? "#" + idx : s.replace("%ls", "").replace("%d", "");
    }
}
