package com.duelhub.client;

import com.duelhub.data.BotDecks;
import com.duelhub.data.DeckStore;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Another player challenges you: pick your deck and accept, or decline. */
public class InviteScreen extends HubScreen {
    private final String fromName;
    private String banlist;
    public InviteScreen banlist(String b) { this.banlist = b; return this; }
    private final List<Object[]> decks = new ArrayList<>(); // {name, main, extra}
    private int pick;

    public InviteScreen(UUID from, String fromName) {
        super(Tab.DUEL);
        this.fromName = fromName;
    }

    private void load() {
        if (!decks.isEmpty() || ClientData.data().cards() == null) return;
        for (DeckStore.Deck d : ClientData.decks().all())
            if (DeckStore.problems(d, ClientData.data().cards()).isEmpty())
                decks.add(new Object[]{"★ " + d.name, d.main.stream().mapToInt(Integer::intValue).toArray(), d.extra.stream().mapToInt(Integer::intValue).toArray()});
        for (BotDecks.Deck b : BotDecks.build(ClientData.data().cards())) decks.add(new Object[]{b.name(), b.main(), b.extra()});
    }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        load();
        int cx = width / 2, y = height / 2 - 50;
        g.drawCenteredString(font, Component.translatable("duelhub.net.invite", fromName), cx, y, GOLD);
        if (banlist != null) {
            g.drawCenteredString(font, Component.translatable("duelhub.net.banlistTag", banlist), cx, y + 82, MUTED);
            if (!decks.isEmpty()) {
                List<Integer> all = new ArrayList<>(); for (int c : (int[]) decks.get(pick)[1]) all.add(c); for (int c : (int[]) decks.get(pick)[2]) all.add(c);
                List<String> over = com.duelhub.data.Banlists.over(ClientData.data().banlists().get(banlist), all, ClientData.data().cards());
                if (!over.isEmpty()) g.drawCenteredString(font, clip(Component.translatable("duelhub.net.overBanlist", String.join(", ", over)).getString(), width - 20), cx, y + 94, RED);
            }
        }
        if (decks.isEmpty()) { g.drawCenteredString(font, Component.translatable("duelhub.menu.noDecks"), cx, y + 20, RED); return; }
        button(g, cx - 120, y + 20, 18, 20, "<", () -> pick = Math.floorMod(pick - 1, decks.size()));
        button(g, cx - 100, y + 20, 200, 20, Component.translatable("duelhub.menu.yourDeck").getString() + ": " + decks.get(pick)[0], () -> pick = (pick + 1) % decks.size());
        button(g, cx + 102, y + 20, 18, 20, ">", () -> pick = (pick + 1) % decks.size());
        button(g, cx - 100, y + 50, 98, 20, Component.translatable("duelhub.net.accept").getString(), () -> { ClientNet.reply(true, (int[]) decks.get(pick)[1], (int[]) decks.get(pick)[2]); onClose(); });
        button(g, cx + 2, y + 50, 98, 20, Component.translatable("duelhub.net.decline").getString(), () -> { ClientNet.reply(false, null, null); onClose(); });
    }
}
