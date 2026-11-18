package com.duelhub.client;

import com.duelhub.data.Banlists;
import com.duelhub.data.BotDecks;
import com.duelhub.data.DeckStore;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ShareToLanScreen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Play with friends: everybody joins the same Minecraft world (a server, or a single-player world opened to LAN),
 * then one player creates a room (open, or private with a 4-digit code) and the other joins it.
 */
public class OnlineScreen extends HubScreen {
    private static int pickDeck, pickBanlist, pickPlayer;
    private final List<Object[]> decks = new ArrayList<>(); // {name, main, extra}
    private EditBox codeBox;

    public OnlineScreen() { super(Tab.DUEL); }

    private int colW() { return Math.min(210, (width - 24) / 2); }
    private int leftX() { return width / 2 - colW() - 6; }
    private int rightX() { return width / 2 + 6; }
    private static final int Y0 = TOP + 44;

    @Override
    protected void init() {
        super.init();
        codeBox = addRenderableWidget(new EditBox(font, leftX(), Y0 + 136, colW() - 64, 18, Component.translatable("duelhub.room.code")));
        codeBox.setMaxLength(4);
        codeBox.setFilter(s -> s.matches("\\d{0,4}"));
        codeBox.setHint(Component.translatable("duelhub.room.codeHint"));
    }

    private void load() {
        if (!decks.isEmpty() || db() == null) return;
        for (DeckStore.Deck d : ClientData.decks().all())
            if (DeckStore.problems(d, db()).isEmpty())
                decks.add(new Object[]{"★ " + d.name, d.main.stream().mapToInt(Integer::intValue).toArray(), d.extra.stream().mapToInt(Integer::intValue).toArray()});
        for (BotDecks.Deck b : BotDecks.build(db())) decks.add(new Object[]{b.name(), b.main(), b.extra()});
    }

    private int[] main() { return (int[]) decks.get(pickDeck)[1]; }
    private int[] extra() { return (int[]) decks.get(pickDeck)[2]; }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        int cx = width / 2;
        g.drawCenteredString(font, Component.translatable("duelhub.room.title"), cx, TOP + 8, GOLD);
        button(g, 6, TOP + 4, Math.max(50, font.width(Component.translatable("duelhub.tab.duel").getString()) + 24), 16, "← " + Component.translatable("duelhub.tab.duel").getString(), () -> minecraft.setScreen(new DuelMenuScreen()));
        codeBox.visible = false;
        if (minecraft.getConnection() == null || minecraft.player == null) { // opened from the title screen
            paragraph(g, Component.translatable("duelhub.room.needWorld"), TOP + 40);
            return;
        }
        if (db() == null) { g.drawCenteredString(font, Component.translatable("duelhub.menu.needData"), cx, TOP + 40, RED); return; }
        load();
        if (decks.isEmpty()) { g.drawCenteredString(font, Component.translatable("duelhub.menu.noDecks"), cx, TOP + 40, RED); return; }
        ClientNet.askList(1500);

        // how friends get into this world
        var sp = minecraft.getSingleplayerServer();
        if (sp != null && !sp.isPublished()) {
            g.drawCenteredString(font, clip(Component.translatable("duelhub.room.lanHint").getString(), width - 140), cx, TOP + 22, MUTED);
            button(g, width - 96, TOP + 4, 90, 16, Component.translatable("duelhub.room.openLan").getString(), () -> minecraft.setScreen(new ShareToLanScreen(this)));
        } else {
            int n = ClientNet.others().size();
            g.drawCenteredString(font, Component.translatable("duelhub.room.online", n).getString(), cx, TOP + 22, n > 0 ? GLOW : MUTED);
        }

        int w = colW(), lx = leftX(), rx = rightX(), y = Y0;
        pickDeck = Math.floorMod(pickDeck, decks.size());
        List<String> bans = new ArrayList<>(); bans.add(null);
        for (var b : ClientData.data().banlists().all()) bans.add(b.id());
        pickBanlist = Math.floorMod(pickBanlist, bans.size());
        String ban = bans.get(pickBanlist);

        // ---- left: your deck, your room, join with a code
        g.drawString(font, Component.translatable("duelhub.room.yourSetup"), lx, y - 12, GOLD, false);
        choice(g, lx, y, w, Component.translatable("duelhub.menu.yourDeck").getString() + ": " + decks.get(pickDeck)[0], () -> pickDeck++, () -> pickDeck--);
        choice(g, lx, y + 22, w, Component.translatable("duelhub.net.banlist").getString() + ": " + (ban == null ? Component.translatable("duelhub.net.noBanlist").getString() : ClientData.data().banlists().get(ban).title()), () -> pickBanlist++, () -> pickBanlist--);
        if (ban != null) {
            List<Integer> all = new ArrayList<>(); for (int c : main()) all.add(c); for (int c : extra()) all.add(c);
            List<String> over = Banlists.over(ClientData.data().banlists().get(ban), all, db());
            if (!over.isEmpty()) g.drawString(font, clip(Component.translatable("duelhub.net.overBanlist", String.join(", ", over)).getString(), w), lx, y + 44, RED, false);
        }
        JsonObject mine = ClientNet.myRoom;
        int ry = y + 58;
        if (mine == null) {
            button(g, lx, ry, w, 20, Component.translatable("duelhub.room.create").getString(), () -> ClientNet.createRoom(main(), extra(), ban, false));
            button(g, lx, ry + 24, w, 20, Component.translatable("duelhub.room.createPrivate").getString(), () -> ClientNet.createRoom(main(), extra(), ban, true));
        } else {
            g.fill(lx, ry, lx + w, ry + 44, 0xFF14283A); outline(g, lx, ry, w, 44, GOLD);
            long dots = System.currentTimeMillis() / 400 % 4;
            g.drawString(font, clip(Component.translatable("duelhub.room.waiting").getString() + ".".repeat((int) dots), w - 8), lx + 4, ry + 4, TEXT, false);
            if (mine.has("code")) {
                g.drawString(font, Component.translatable("duelhub.room.yourCode"), lx + 4, ry + 18, MUTED, false);
                g.pose().pushPose(); g.pose().translate(lx + 8 + font.width(Component.translatable("duelhub.room.yourCode")), ry + 15, 0); g.pose().scale(2, 2, 1);
                g.drawString(font, mine.get("code").getAsString(), 0, 0, GOLD, false);
                g.pose().popPose();
            } else g.drawString(font, clip(Component.translatable("duelhub.room.listed").getString(), w - 8), lx + 4, ry + 18, MUTED, false);
            if (mine.has("banlist")) g.drawString(font, clip(Component.translatable("duelhub.net.banlistTag", mine.get("banlist").getAsString()).getString(), w - 8), lx + 4, ry + 32, MUTED, false);
            button(g, lx, ry + 46, w, 16, Component.translatable("duelhub.room.close").getString(), ClientNet::closeRoom);
        }
        g.drawString(font, Component.translatable("duelhub.room.joinCode"), lx, Y0 + 124, GOLD, false);
        codeBox.visible = true;
        codeBox.setPosition(lx, Y0 + 136);
        button(g, lx + w - 60, Y0 + 136, 60, 18, Component.translatable("duelhub.room.join").getString(), () -> {
            if (codeBox.getValue().length() == 4) ClientNet.joinRoom(null, codeBox.getValue(), main(), extra());
        });
        int hy = Y0 + 160;
        for (var line : font.split(Component.translatable("duelhub.room.help"), w)) { if (hy > height - 10) break; g.drawString(font, line, lx, hy, 0xFF6F8296, false); hy += 10; }

        // ---- right: open rooms, challenge a player, duels to watch
        g.drawString(font, Component.translatable("duelhub.room.open"), rx, y - 12, GOLD, false);
        List<JsonObject> rooms = ClientNet.rooms;
        int iy = y;
        if (rooms.isEmpty()) {
            g.drawString(font, clip(Component.translatable(ClientNet.listed ? "duelhub.room.none" : "duelhub.room.asking").getString(), w), rx, iy + 4, MUTED, false);
            iy += 18;
        }
        for (int i = 0; i < Math.min(5, rooms.size()); i++) {
            JsonObject r = rooms.get(i);
            String line = r.get("host").getAsString() + (r.has("table") ? " · " + Component.translatable("duelhub.room.atTable").getString() : "") + (r.has("banlist") ? " · " + r.get("banlist").getAsString() : "");
            g.fill(rx, iy, rx + w, iy + 18, 0xFF14202E);
            g.drawString(font, clip(line, w - 60), rx + 4, iy + 5, TEXT, false);
            String id = r.get("id").getAsString();
            button(g, rx + w - 54, iy + 2, 52, 14, Component.translatable("duelhub.room.join").getString(), () -> ClientNet.joinRoom(id, null, main(), extra()));
            iy += 20;
        }
        var others = ClientNet.others();
        iy += 8;
        if (!others.isEmpty()) {
            pickPlayer = Math.floorMod(pickPlayer, others.size());
            var target = others.get(pickPlayer);
            g.drawString(font, Component.translatable("duelhub.net.title"), rx, iy, GOLD, false);
            choice(g, rx, iy + 12, w, Component.translatable("duelhub.net.player").getString() + ": " + target.getProfile().getName(), () -> pickPlayer++, () -> pickPlayer--);
            button(g, rx, iy + 34, w, 18, Component.translatable("duelhub.net.challenge").getString(), () -> ClientNet.challenge(target.getProfile().getId(), main(), extra(), ban));
            iy += 60;
        }
        List<JsonObject> duels = ClientNet.duels;
        if (!duels.isEmpty() && iy + 30 < height) {
            g.drawString(font, Component.translatable("duelhub.net.running"), rx, iy, GOLD, false);
            for (int i = 0; i < duels.size() && iy + 28 + i * 16 < height; i++) {
                var du = duels.get(i);
                String line = du.get("a").getAsString() + " vs " + du.get("b").getAsString() + " · " + Component.translatable(du.get("over").getAsBoolean() ? "duelhub.net.ended" : "duelhub.net.turn", du.get("turn").getAsInt()).getString()
                        + (du.get("watchers").getAsInt() > 0 ? " · 👁 " + du.get("watchers").getAsInt() : "");
                g.drawString(font, clip(line, w - 50), rx, iy + 15 + i * 16, TEXT, false);
                String id = du.get("id").getAsString();
                button(g, rx + w - 44, iy + 12 + i * 16, 44, 14, Component.translatable("duelhub.net.watch").getString(), () -> ClientNet.watch(id));
            }
        }
    }

    private void choice(GuiGraphics g, int x, int y, int w, String label, Runnable next, Runnable prev) {
        button(g, x, y, 16, 20, "<", prev);
        button(g, x + 18, y, w - 36, 20, label, next);
        button(g, x + w - 16, y, 16, 20, ">", next);
    }

    private void paragraph(GuiGraphics g, Component text, int y) {
        for (var l : font.split(text, Math.min(360, width - 40))) { g.drawCenteredString(font, l, width / 2, y, 0xFFCFDCEC); y += 11; }
    }
}
