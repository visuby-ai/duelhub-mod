package com.duelhub;

import com.duelhub.data.BotDecks;
import com.duelhub.data.CardDb;
import com.duelhub.data.CardSearch;
import com.duelhub.data.DeckStore;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DeckTest {
    @Test
    void importExportRulesSearch() throws Exception {
        CardDb db = CardDb.load(CardDbTest.dataDir());
        BotDecks.Deck b = BotDecks.build(db).get(0);
        DeckStore.Deck d = new DeckStore.Deck();
        for (int c : b.main()) d.main.add(c);
        for (int c : b.extra()) d.extra.add(c);
        assertTrue(DeckStore.problems(d, db).isEmpty(), "a bot deck is legal: " + DeckStore.problems(d, db).stream().map(p -> String.join(" ", p)).toList());
        // ydke round trip
        DeckStore.Imported y = DeckStore.parse(DeckStore.toYdke(d), db);
        assertEquals("ydke", y.format());
        assertEquals(d.main, y.deck().main);
        assertEquals(d.extra, y.deck().extra);
        // .ydk text
        DeckStore.Imported k = DeckStore.parse(DeckStore.toYdk(d), db);
        assertEquals("ydk", k.format());
        assertEquals(d.main.size(), k.deck().main.size());
        // a list by name; an Extra Deck monster written in the main part moves to the Extra Deck
        DeckStore.Imported l = DeckStore.parse("3 Dark Magician\nPot of Greed x2\nDecode Talker\nNo Such Card", db);
        assertEquals("list", l.format());
        assertEquals(5, l.deck().main.size());
        assertEquals(1, l.deck().extra.size());
        assertEquals(List.of("No Such Card"), l.unknown());
        // rules
        DeckStore.Deck four = new DeckStore.Deck();
        for (int i = 0; i < 3; i++) four.main.add(46986414);
        assertEquals("duelhub.deck.three", DeckStore.canAdd(four, db.get(46986414), db));
        assertFalse(DeckStore.problems(four, db).isEmpty());
        // search
        CardSearch s = new CardSearch(db);
        List<CardDb.Card> dm = s.find("dark magician", CardSearch.Kind.MONSTER, 0, CardSearch.Sort.NAME);
        assertTrue(dm.stream().anyMatch(c -> c.code == 46986414));
        System.out.println("searchable cards " + s.size() + ", 'dark magician' monsters " + dm.size());
    }
}
