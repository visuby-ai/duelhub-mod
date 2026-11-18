package com.duelhub.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/** Placeholder until this tab is built. */
public class GachaScreen extends HubScreen {
    public GachaScreen() { super(Tab.GACHA); }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        g.drawCenteredString(font, Component.translatable("duelhub.soon"), width / 2, height / 2, MUTED);
    }
}
