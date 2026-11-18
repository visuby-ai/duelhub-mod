package com.duelhub.client;

import com.duelhub.data.Banlists;
import com.duelhub.data.BotDecks;
import com.duelhub.data.DeckStore;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Right-clicked a duel table: sit down and open a room there, or sit opposite the player waiting. */
public class TableScreen extends HubScreen {
    private static int pickDeck, pickBanlist;
    private final BlockPos table;
    private final JsonObject room; // the room waiting at this table, or null
    private final List<Object[]> decks = new ArrayList<>();
    private EditBox codeBox;

    public TableScreen(JsonObject m) {
        super(Tab.DUEL);
        this.table = TableClient.pos(m);
        this.room = m.has("room") ? m.getAsJsonObject("room") : null;
    }

    private boolean needsCode() { return room != null && !room.get("mine").getAsBoolean() && room.get("private").getAsBoolean(); }

    @Override
    protected void init() {
        super.init();
        codeBox = addRenderableWidget(new EditBox(font, width / 2 - 50, height / 2 + 58, 100, 18, Component.translatable("duelhub.room.code")));
        codeBox.setMaxLength(4);
        codeBox.setFilter(s -> s.matches("\\d{0,4}"));
        codeBox.setHint(Component.translatable("duelhub.room.codeHint"));
        codeBox.visible = needsCode();
    }

    private void load() {
        if (!decks.isEmpty() || db() == null) return;
        for (DeckStore.Deck d : ClientData.decks().all())
            if (DeckStore.problems(d, db()).isEmpty())
                decks.add(new Object[]{"★ " + d.name, d.main.stream().mapToInt(Integer::intValue).toArray(), d.extra.stream().mapToInt(Integer::intValue).toArray()});
        for (BotDecks.Deck b : BotDecks.build(db())) decks.add(new Object[]{b.name(), b.main(), b.extra()});
    }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        int cx = width / 2, y = height / 2 - 70, w = 240, x = cx - w / 2;
        g.drawCenteredString(font, Component.translatable("duelhub.table.title"), cx, y, GOLD);
        if (db() == null) { g.drawCenteredString(font, Component.translatable("duelhub.menu.needData"), cx, y + 20, RED); return; }
        load();
        if (decks.isEmpty()) { g.drawCenteredString(font, Component.translatable("duelhub.menu.noDecks"), cx, y + 20, RED); return; }
        pickDeck = Math.floorMod(pickDeck, decks.size());
        int[] main = (int[]) decks.get(pickDeck)[1], extra = (int[]) decks.get(pickDeck)[2];
        boolean mine = room != null && room.get("mine").getAsBoolean();

        if (room != null && !mine) {
            g.drawCenteredString(font, Component.translatable("duelhub.table.waiting", room.get("host").getAsString()), cx, y + 16, TEXT);
            if (room.has("banlist")) g.drawCenteredString(font, Component.translatable("duelhub.net.banlistTag", room.get("banlist").getAsString()), cx, y + 28, MUTED);
        } else if (mine) {
            g.drawCenteredString(font, Component.translatable("duelhub.room.waiting"), cx, y + 16, TEXT);
            if (room.has("code")) g.drawCenteredString(font, Component.translatable("duelhub.room.yourCode").getString() + " " + room.get("code").getAsString(), cx, y + 28, GOLD);
        } else g.drawCenteredString(font, Component.translatable("duelhub.table.free"), cx, y + 16, MUTED);

        if (mine) {
            button(g, x, y + 50, w, 20, Component.translatable("duelhub.room.close").getString(), () -> { ClientNet.closeRoom(); onClose(); });
            return;
        }
        choice(g, x, y + 42, w, Component.translatable("duelhub.menu.yourDeck").getString() + ": " + decks.get(pickDeck)[0], () -> pickDeck++, () -> pickDeck--);
        if (room == null) {
            List<String> bans = new ArrayList<>(); bans.add(null);
            for (var b : ClientData.data().banlists().all()) bans.add(b.id());
            pickBanlist = Math.floorMod(pickBanlist, bans.size());
            String ban = bans.get(pickBanlist);
            choice(g, x, y + 64, w, Component.translatable("duelhub.net.banlist").getString() + ": " + (ban == null ? Component.translatable("duelhub.net.noBanlist").getString() : ClientData.data().banlists().get(ban).title()), () -> pickBanlist++, () -> pickBanlist--);
            if (ban != null) {
                List<Integer> all = new ArrayList<>(); for (int c : main) all.add(c); for (int c : extra) all.add(c);
                List<String> over = Banlists.over(ClientData.data().banlists().get(ban), all, db());
                if (!over.isEmpty()) g.drawCenteredString(font, clip(Component.translatable("duelhub.net.overBanlist", String.join(", ", over)).getString(), width - 20), cx, y + 88, RED);
            }
            button(g, x, y + 100, w / 2 - 2, 20, Component.translatable("duelhub.table.sit").getString(), () -> { ClientNet.createRoom(main, extra, ban, false, table); onClose(); });
            button(g, x + w / 2 + 2, y + 100, w / 2 - 2, 20, Component.translatable("duelhub.table.sitPrivate").getString(), () -> { ClientNet.createRoom(main, extra, ban, true, table); onClose(); });
        } else {
            if (needsCode()) g.drawCenteredString(font, Component.translatable("duelhub.table.needCode"), cx, height / 2 + 46, MUTED);
            button(g, x, y + 100, w, 20, Component.translatable("duelhub.table.join").getString(), () -> {
                if (needsCode()) { if (codeBox.getValue().length() != 4) return; ClientNet.joinRoom(null, codeBox.getValue(), main, extra); }
                else ClientNet.joinRoom(room.get("id").getAsString(), null, main, extra);
                onClose();
            });
        }
    }

    private void choice(GuiGraphics g, int x, int y, int w, String label, Runnable next, Runnable prev) {
        button(g, x, y, 16, 20, "<", prev);
        button(g, x + 18, y, w - 36, 20, label, next);
        button(g, x + w - 16, y, 16, 20, ">", next);
    }
}
