package com.duelhub.client;

import net.minecraft.client.Minecraft;

/** Client-only entry points (kept in their own class so dedicated servers never load screen code). */
public final class ClientHooks {
    private ClientHooks() {}

    public static void openDuelMenu() {
        Minecraft.getInstance().setScreen(new DuelMenuScreen());
    }
}
