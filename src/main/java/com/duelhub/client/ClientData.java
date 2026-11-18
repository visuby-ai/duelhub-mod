package com.duelhub.client;

import com.duelhub.data.CardSearch;
import com.duelhub.data.DataManager;
import com.duelhub.data.DeckStore;
import com.duelhub.data.HistoryStore;
import com.duelhub.data.ProfileStore;
import net.neoforged.fml.loading.FMLPaths;

/** The client's card data, picture cache and saved things (one per game run). */
public final class ClientData {
    private ClientData() {}

    private static DataManager data;
    private static CardImages images;
    private static DeckStore decks;
    private static CardSearch search;
    private static HistoryStore history;
    private static ProfileStore profile;

    public static synchronized DataManager data() {
        if (data == null) {
            data = new DataManager(FMLPaths.GAMEDIR.get());
            if (data.installed()) data.loadAsync();
        }
        return data;
    }

    public static synchronized CardImages images() {
        if (images == null) images = new CardImages(data());
        return images;
    }

    public static synchronized DeckStore decks() {
        if (decks == null) decks = new DeckStore(data().dir());
        return decks;
    }

    /** Built once the cards are loaded (null before). */
    public static synchronized CardSearch search() {
        if (search == null && data().cards() != null) search = new CardSearch(data().cards());
        return search;
    }

    private static com.duelhub.data.Gacha gacha;
    /** The gacha (null until the cards are loaded). */
    public static synchronized com.duelhub.data.Gacha gacha() {
        if (gacha == null && data().cards() != null) gacha = new com.duelhub.data.Gacha(data().dir(), data().cards());
        return gacha;
    }

    public static synchronized HistoryStore history() {
        if (history == null) history = new HistoryStore(data().dir());
        return history;
    }

    public static synchronized ProfileStore profile() {
        if (profile == null) profile = new ProfileStore(data().dir());
        return profile;
    }
}
