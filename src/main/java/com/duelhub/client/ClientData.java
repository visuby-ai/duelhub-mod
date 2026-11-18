package com.duelhub.client;

import com.duelhub.data.DataManager;
import net.neoforged.fml.loading.FMLPaths;

/** The client's card data and picture cache (one per game run). */
public final class ClientData {
    private ClientData() {}

    private static DataManager data;
    private static CardImages images;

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
}
