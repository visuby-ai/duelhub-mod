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
