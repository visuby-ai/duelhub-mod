package com.duelhub.data;

import com.duelhub.engine.Ocg;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Card search for the database and the deck builder (one entry per card, alternate artworks folded in). */
public final class CardSearch {
    public enum Kind { ALL, MONSTER, SPELL, TRAP, EXTRA }
    public enum Sort { TYPE, NAME, ATK, DEF, LEVEL }

    public static final String[] ATTRIBUTES = {"EARTH", "WATER", "FIRE", "WIND", "LIGHT", "DARK", "DIVINE"};
    private static final String[] RACES = {"Warrior", "Spellcaster", "Fairy", "Fiend", "Zombie", "Machine", "Aqua", "Pyro", "Rock", "Winged Beast",
            "Plant", "Insect", "Thunder", "Dragon", "Beast", "Beast-Warrior", "Dinosaur", "Fish", "Sea Serpent", "Reptile", "Psychic",
            "Divine-Beast", "Creator God", "Wyrm", "Cyberse", "Illusion"};

    private final List<CardDb.Card> base = new ArrayList<>();

    public CardSearch(CardDb db) {
        for (CardDb.Card c : db.all()) if (c.playable() && c.root() == c.code) base.add(c);
        base.sort(order(Sort.TYPE));
    }

    public int size() { return base.size(); }

    /** Everything a search can ask for (0 / -1 = any). */
    public static final class Query {
        public String text = "";
        public Kind kind = Kind.ALL;
        public int attribute, monsterType, levelMin = -1, levelMax = -1, atkMin = -1, atkMax = -1;
        public Sort sort = Sort.TYPE;
        public boolean reverse;
        public boolean filtered() { return kind != Kind.ALL || attribute != 0 || monsterType != 0 || levelMin >= 0 || levelMax >= 0 || atkMin >= 0 || atkMax >= 0; }
        public void clearFilters() { kind = Kind.ALL; attribute = monsterType = 0; levelMin = levelMax = atkMin = atkMax = -1; }
    }
    /** Kinds of monster for the filter: type bit, name. */
    public static final int[] MONSTER_BITS = {0, 0x10, 0x20, 0x80, 0x40, 0x2000, 0x800000, 0x1000000, 0x4000000, 0x1000};
    public static final String[] MONSTER_NAMES = {"", "Normal", "Effect", "Ritual", "Fusion", "Synchro", "Xyz", "Pendulum", "Link", "Tuner"};

    public List<CardDb.Card> find(Query q) {
        List<CardDb.Card> out = new ArrayList<>();
        for (CardDb.Card c : find(q.text, q.kind, q.attribute, q.sort)) {
            if (q.monsterType != 0 && (!c.isMonster() || (c.type & MONSTER_BITS[q.monsterType]) == 0)) continue;
            if ((q.levelMin >= 0 || q.levelMax >= 0) && (!c.isMonster() || c.level() < q.levelMin || q.levelMax >= 0 && c.level() > q.levelMax)) continue;
            if ((q.atkMin >= 0 || q.atkMax >= 0) && (!c.isMonster() || c.atk < Math.max(0, q.atkMin) || q.atkMax >= 0 && c.atk > q.atkMax)) continue;
            out.add(c);
        }
        if (q.reverse) java.util.Collections.reverse(out);
        return out;
    }

    public List<CardDb.Card> find(String text, Kind kind, int attribute, Sort sort) {
        String q = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        List<CardDb.Card> out = new ArrayList<>();
        for (CardDb.Card c : base) {
            if (!q.isEmpty() && !c.search.contains(q) && !Integer.toString(c.code).equals(q)) continue;
            switch (kind) {
                case MONSTER -> { if (!c.isMonster()) continue; }
                case SPELL -> { if ((c.type & Ocg.TYPE_SPELL) == 0) continue; }
                case TRAP -> { if ((c.type & Ocg.TYPE_TRAP) == 0) continue; }
                case EXTRA -> { if (!c.isExtra()) continue; }
                default -> {}
            }
            if (attribute != 0 && c.attribute != attribute) continue;
            out.add(c);
        }
        if (sort != Sort.TYPE) out.sort(order(sort));
        return out;
    }

    private static Comparator<CardDb.Card> order(Sort s) {
        return switch (s) {
            case NAME -> Comparator.comparing(c -> c.name);
            case ATK -> Comparator.comparingInt((CardDb.Card c) -> c.isMonster() ? c.atk : -1).reversed().thenComparing(c -> c.name);
            case DEF -> Comparator.comparingInt((CardDb.Card c) -> c.isMonster() && (c.type & Ocg.TYPE_LINK) == 0 ? c.def : -1).reversed().thenComparing(c -> c.name);
            case LEVEL -> Comparator.comparingInt((CardDb.Card c) -> c.isMonster() ? c.level() : -1).reversed().thenComparing(c -> c.name);
            case TYPE -> Comparator.comparingInt((CardDb.Card c) -> c.isMonster() ? (c.isExtra() ? 1 : 0) : (c.type & Ocg.TYPE_SPELL) != 0 ? 2 : 3)
                    .thenComparing(Comparator.comparingInt((CardDb.Card c) -> c.isMonster() ? c.level() : 0).reversed()).thenComparing(c -> c.name);
        };
    }

    /** "Dragon / Effect · LIGHT · Lv 8" style line. */
    public static String kindLine(CardDb.Card c) {
        if (!c.isMonster()) {
            String sub = (c.type & 0x10000) != 0 ? "Quick-Play" : (c.type & 0x20000) != 0 ? "Continuous" : (c.type & 0x40000) != 0 ? "Equip"
                    : (c.type & 0x80000) != 0 ? "Field" : (c.type & 0x100000) != 0 ? "Counter" : (c.type & 0x80) != 0 ? "Ritual" : "Normal";
            return sub + " " + ((c.type & Ocg.TYPE_SPELL) != 0 ? "Spell" : "Trap");
        }
        StringBuilder s = new StringBuilder(race(c.race));
        String[][] kinds = {{"0x40", "Fusion"}, {"0x80", "Ritual"}, {"0x2000", "Synchro"}, {"0x800000", "Xyz"}, {"0x1000000", "Pendulum"}, {"0x4000000", "Link"},
                {"0x1000", "Tuner"}, {"0x200000", "Flip"}, {"0x400000", "Toon"}, {"0x200", "Spirit"}, {"0x400", "Union"}, {"0x800", "Gemini"}, {"0x20", "Effect"}, {"0x10", "Normal"}};
        for (String[] k : kinds) if ((c.type & Integer.decode(k[0])) != 0) s.append(" / ").append(k[1]);
        s.append(" · ").append(attribute(c.attribute));
        if ((c.type & Ocg.TYPE_LINK) != 0) s.append(" · LINK-").append(c.level()).append(" · ATK ").append(c.atk);
        else s.append(" · ").append((c.type & Ocg.TYPE_XYZ) != 0 ? "Rank " : "Lv ").append(c.level()).append(" · ATK ").append(c.atk < 0 ? "?" : c.atk).append(" / DEF ").append(c.def < 0 ? "?" : c.def);
        return s.toString();
    }

    public static String attribute(int a) { for (int i = 0; i < ATTRIBUTES.length; i++) if (a == 1 << i) return ATTRIBUTES[i]; return "?"; }
    public static String race(long r) { for (int i = 0; i < RACES.length; i++) if (r == 1L << i) return RACES[i]; return "?"; }
}
