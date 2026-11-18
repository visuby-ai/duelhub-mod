package com.duelhub.data;

import java.util.ArrayList;
import java.util.List;

/** The computer's decks (same lists as the website): card names, filled up to 40 with common staples. */
public final class BotDecks {
    private BotDecks() {}

    public record Def(String id, String name, String face, String[] main, String[] extra) {}
    public record Deck(String id, String name, int face, int[] main, int[] extra) {}

    /** "N Card Name" lines. */
    static final String[] STAPLES = {"1 Pot of Greed", "1 Monster Reborn", "1 Dark Hole", "1 Raigeki", "3 Ash Blossom & Joyous Spring", "2 Mystical Space Typhoon", "2 Mirror Force", "3 Effect Veiler", "3 Infinite Impermanence", "2 Called by the Grave", "1 Heavy Storm", "2 Sakuretsu Armor", "2 Pot of Desires", "1 Harpie's Feather Duster", "3 Battle Ox", "3 Luster Dragon"};

    public static final List<Def> DEFS = List.of(
        new Def("dark-magician", "Dark Magician", "Dark Magician", new String[]{"3 Dark Magician", "3 Magician's Rod", "2 Dark Magical Circle", "2 Eternal Soul", "3 Ash Blossom & Joyous Spring", "1 Monster Reborn", "1 Raigeki", "2 Mirror Force", "3 Infinite Impermanence", "2 Called by the Grave", "3 Effect Veiler", "2 Pot of Desires", "3 Celtic Guardian", "3 Gaia The Fierce Knight", "3 Summoned Skull", "2 Mystical Space Typhoon", "1 Pot of Greed", "1 Dark Hole"},
                new String[]{"1 Dark Paladin", "1 Decode Talker", "1 Number 39: Utopia", "1 Gaia the Dragon Champion", "1 Accesscode Talker", "1 Knightmare Phoenix"}),
        new Def("blue-eyes", "Blue-Eyes", "Blue-Eyes White Dragon", new String[]{"3 Blue-Eyes White Dragon", "3 Sage with Eyes of Blue", "3 The White Stone of Ancients", "2 Trade-In", "3 Maxx \"C\"", "3 Ash Blossom & Joyous Spring", "1 Monster Reborn", "1 Dark Hole", "2 Polymerization", "2 Sakuretsu Armor", "3 Battle Ox", "3 Luster Dragon", "3 Alexandrite Dragon", "3 Mystical Elf", "2 Heavy Storm", "1 Pot of Greed", "1 Harpie's Feather Duster", "1 Dian Keto the Cure Master"},
                new String[]{"1 Blue-Eyes Ultimate Dragon", "1 Blue-Eyes Spirit Dragon", "1 Azure-Eyes Silver Dragon", "1 Number 39: Utopia", "1 Decode Talker", "1 Borreload Dragon"}),
        new Def("red-eyes", "Red-Eyes", "Red-Eyes Black Dragon", new String[]{"3 Red-Eyes Black Dragon", "3 Black Dragon's Chick", "2 Red-Eyes Insight", "2 Red-Eyes Fusion", "2 Inferno Fire Blast", "3 Gearfried the Iron Knight", "3 Axe Raider", "3 Alexandrite Dragon", "2 Return of the Red-Eyes", "1 Black Dragon Collapserpent"},
                new String[]{"1 Red-Eyes Flare Metal Dragon", "1 Meteor Black Dragon", "1 Black Skull Dragon", "1 Red-Eyes Slash Dragon", "1 Number 39: Utopia", "1 Decode Talker", "1 Knightmare Phoenix"}),
        new Def("hero", "Elemental HERO", "Elemental HERO Flame Wingman", new String[]{"2 Elemental HERO Avian", "2 Elemental HERO Burstinatrix", "3 Elemental HERO Sparkman", "2 Elemental HERO Clayman", "2 Elemental HERO Bladedge", "2 Elemental HERO Wildheart", "1 Elemental HERO Stratos", "2 Elemental HERO Shadow Mist", "3 Polymerization", "2 Miracle Fusion", "2 E - Emergency Call", "1 Reinforcement of the Army", "1 Fusion Recovery"},
                new String[]{"1 Elemental HERO Flame Wingman", "1 Elemental HERO Thunder Giant", "1 Elemental HERO Shining Flare Wingman", "1 Elemental HERO Rampart Blaster", "1 Elemental HERO Steam Healer", "1 Elemental HERO Great Tornado", "1 Elemental HERO Tempest", "1 Elemental HERO Plasma Vice", "1 Elemental HERO Darkbright"}),
        new Def("cyber-dragon", "Cyber Dragon", "Cyber Dragon", new String[]{"3 Cyber Dragon", "2 Cyber Dragon Core", "1 Cyber Dragon Drei", "2 Proto-Cyber Dragon", "1 Cyber Dragon Herz", "2 Cyber Emergency", "2 Power Bond", "1 Polymerization", "1 Overload Fusion", "1 Cybernetic Horizon", "2 Cyber Valley", "1 Jinzo"},
                new String[]{"1 Cyber Twin Dragon", "1 Cyber End Dragon", "1 Chimeratech Fortress Dragon", "1 Chimeratech Overdragon", "1 Cyber Dragon Nova", "1 Cyber Dragon Infinity", "1 Cyber Dragon Sieger", "1 Decode Talker"}),
        new Def("warriors", "Warrior Beatdown", "Gearfried the Iron Knight", new String[]{"3 Marauding Captain", "3 Command Knight", "3 Goblin Attack Force", "3 Gearfried the Iron Knight", "3 Axe Raider", "2 Exiled Force", "2 Reinforcement of the Army", "2 The A. Forces", "2 Fairy Meteor Crush"},
                new String[]{"1 Number 39: Utopia", "1 Decode Talker", "1 Knightmare Phoenix", "1 Gaia the Dragon Champion", "1 Accesscode Talker"})
    );

    private static void add(List<Integer> out, String line, CardDb db, int cap) {
        int sp = line.indexOf(' ');
        int n = Integer.parseInt(line.substring(0, sp));
        Integer code = db.byName(line.substring(sp + 1));
        if (code == null) return; // a card this database does not know: skipped
        for (int i = 0; i < n && out.size() < cap; i++) out.add(code);
    }
    private static long count(List<Integer> l, int code) { return l.stream().filter(c -> c == code).count(); }

    /** The decks made of cards this database knows (a deck that cannot reach 40 is left out). */
    public static List<Deck> build(CardDb db) {
        List<Deck> out = new ArrayList<>();
        for (Def d : DEFS) {
            List<Integer> main = new ArrayList<>(), extra = new ArrayList<>();
            for (String l : d.main()) add(main, l, db, 60);
            for (String l : STAPLES) {
                if (main.size() >= 40) break;
                int sp = l.indexOf(' ');
                Integer code = db.byName(l.substring(sp + 1));
                if (code == null) continue;
                int n = Integer.parseInt(l.substring(0, sp));
                for (int i = 0; i < n && main.size() < 40 && count(main, code) < 3; i++) main.add(code);
            }
            for (String l : d.extra()) add(extra, l, db, 15);
            if (main.size() < 40) continue;
            Integer face = db.byName(d.face());
            out.add(new Deck(d.id(), d.name(), face == null ? 0 : face, main.subList(0, 40).stream().mapToInt(Integer::intValue).toArray(), extra.stream().mapToInt(Integer::intValue).toArray()));
        }
        return out;
    }
}
