package com.duelhub.client;

import com.duelhub.data.BotDecks;
import com.duelhub.data.DataManager;
import com.duelhub.data.DeckStore;
import com.duelhub.engine.Duel;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** The Duel tab: download the card data (first time), choose decks and AI level, coin toss, start. */
public class DuelMenuScreen extends HubScreen {
    private static int lastMine = 0, lastOpp = 1, lastLevel = 1, pickPlayer = 0, pickBanlist = 0;
    private int duelScroll;
    private static final String[] LEVELS = {"easy", "normal", "hard"};

    /** A deck to pick: your own (valid) decks first, then the AI's decks. */
    private record Choice(String name, int[] main, int[] extra, int face) {}
    private List<Choice> mine, ai;

    // coin toss: 0 = none, 1 = call, 2 = flipping, 3 = result (you choose / AI chose)
    private int toss;
    private boolean coinHeads, youWon;
    private long tossAt;

    public DuelMenuScreen() { super(Tab.DUEL); }

    private void loadChoices() {
        DataManager d = ClientData.data();
        if (d.cards() == null || mine != null) return;
        List<BotDecks.Deck> bots = BotDecks.build(d.cards());
        mine = new ArrayList<>(); ai = new ArrayList<>();
        for (DeckStore.Deck x : ClientData.decks().all())
            if (DeckStore.problems(x, d.cards()).isEmpty()) mine.add(new Choice("★ " + x.name, ints(x.main), ints(x.extra), 0));
        for (BotDecks.Deck b : bots) { mine.add(new Choice(b.name(), b.main(), b.extra(), b.face())); ai.add(new Choice(b.name(), b.main(), b.extra(), b.face())); }
        lastMine = Math.min(lastMine, Math.max(0, mine.size() - 1)); lastOpp = Math.min(lastOpp, Math.max(0, ai.size() - 1));
    }
    private static int[] ints(List<Integer> l) { return l.stream().mapToInt(Integer::intValue).toArray(); }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        DataManager d = ClientData.data();
        int cx = width / 2, y = TOP + 16;
        g.drawCenteredString(font, Component.translatable("duelhub.menu.title"), cx, y, GOLD);
        switch (d.state()) {
            case MISSING, FAILED -> {
                y = paragraph(g, d.state() == DataManager.State.FAILED ? Component.translatable("duelhub.menu.failed", d.error()) : Component.translatable("duelhub.menu.needData"), y + 20);
                button(g, cx - 100, y + 10, 200, 20, Component.translatable(d.state() == DataManager.State.FAILED ? "duelhub.menu.retry" : "duelhub.menu.download").getString(), d::downloadAsync);
            }
            case DOWNLOADING, LOADING -> {
                float p = d.progress();
                g.drawCenteredString(font, Component.translatable("duelhub.step." + (d.state() == DataManager.State.LOADING ? "loading" : d.step())), cx, y + 40, TEXT);
                g.fill(cx - 100, y + 56, cx + 100, y + 64, 0xFF1B2433);
                if (p >= 0) g.fill(cx - 100, y + 56, cx - 100 + (int) (200 * p), y + 64, GOLD);
                else { int x = (int) (System.currentTimeMillis() / 6 % 180); g.fill(cx - 100 + x, y + 56, cx - 80 + x, y + 64, GOLD); }
            }
            case READY -> ready(g, cx, y);
        }
        g.drawCenteredString(font, Component.translatable("duelhub.menu.credit1"), cx, height - 24, 0xFF6F8296);
        g.drawCenteredString(font, Component.translatable("duelhub.menu.credit2"), cx, height - 13, 0xFF6F8296);
    }

    private void ready(GuiGraphics g, int cx, int y) {
        loadChoices();
        DataManager d = ClientData.data();
        g.drawCenteredString(font, Component.translatable("duelhub.menu.cards", d.cards().size()).getString() + (d.thaiCards() > 0 ? " · " + Component.translatable("duelhub.menu.thai", d.thaiCards()).getString() : ""), cx, y + 14, MUTED);
        if (mine.isEmpty() || ai.isEmpty()) { g.drawCenteredString(font, Component.translatable("duelhub.menu.noDecks"), cx, y + 40, RED); return; }
        if (toss > 0) { coin(g, cx, y + 40); return; }
        int by = y + 28;
        choice(g, cx, by, "duelhub.menu.yourDeck", mine.get(lastMine).name(), () -> lastMine = (lastMine + 1) % mine.size(), () -> lastMine = Math.floorMod(lastMine - 1, mine.size()));
        choice(g, cx, by + 22, "duelhub.menu.botDeck", ai.get(lastOpp).name(), () -> lastOpp = (lastOpp + 1) % ai.size(), () -> lastOpp = Math.floorMod(lastOpp - 1, ai.size()));
        choice(g, cx, by + 44, "duelhub.menu.level", Component.translatable("duelhub.level." + LEVELS[lastLevel]).getString(), () -> lastLevel = (lastLevel + 1) % 3, () -> lastLevel = Math.floorMod(lastLevel - 1, 3));
        button(g, cx - 100, by + 70, 200, 20, Component.translatable("duelhub.menu.start").getString(), () -> { toss = 1; });
        g.drawCenteredString(font, Component.translatable("duelhub.menu.coin"), cx, by + 93, MUTED);
        // duel another player on this server
        var others = ClientNet.others();
        if (!others.isEmpty()) {
            ClientNet.askList();
            pickPlayer = Math.floorMod(pickPlayer, others.size());
            var target = others.get(pickPlayer);
            List<String> bans = new ArrayList<>(); bans.add(null);
            for (var b : ClientData.data().banlists().all()) bans.add(b.id());
            pickBanlist = Math.floorMod(pickBanlist, bans.size());
            String ban = bans.get(pickBanlist);
            int py = by + 126;
            g.drawCenteredString(font, Component.translatable("duelhub.net.title"), cx, py, GOLD);
            choice(g, cx, py + 12, "duelhub.net.player", target.getProfile().getName(), () -> pickPlayer++, () -> pickPlayer--);
            choice(g, cx, py + 34, "duelhub.net.banlist", ban == null ? Component.translatable("duelhub.net.noBanlist").getString() : ClientData.data().banlists().get(ban).title(), () -> pickBanlist++, () -> pickBanlist--);
            if (ban != null) {
                List<Integer> all = new ArrayList<>(); for (int c : mine.get(lastMine).main()) all.add(c); for (int c : mine.get(lastMine).extra()) all.add(c);
                List<String> over = com.duelhub.data.Banlists.over(ClientData.data().banlists().get(ban), all, ClientData.data().cards());
                if (!over.isEmpty()) g.drawCenteredString(font, clip(Component.translatable("duelhub.net.overBanlist", String.join(", ", over)).getString(), width - 20), cx, py + 57, RED);
            }
            button(g, cx - 100, py + 68, 200, 18, Component.translatable("duelhub.net.challenge").getString(), () -> ClientNet.challenge(target.getProfile().getId(), mine.get(lastMine).main(), mine.get(lastMine).extra(), ban));
            // duels running on this server: watch
            List<com.google.gson.JsonObject> duels = ClientNet.duels;
            int ly = py + 92;
            if (!duels.isEmpty()) g.drawCenteredString(font, Component.translatable("duelhub.net.running"), cx, ly, GOLD);
            for (int i = 0; i < Math.min(4, duels.size()); i++) {
                var du = duels.get(i);
                String line = du.get("a").getAsString() + " vs " + du.get("b").getAsString() + " · " + Component.translatable(du.get("over").getAsBoolean() ? "duelhub.net.ended" : "duelhub.net.turn", du.get("turn").getAsInt()).getString()
                        + (du.has("banlist") ? " · " + du.get("banlist").getAsString() : "") + (du.get("watchers").getAsInt() > 0 ? " · 👁 " + du.get("watchers").getAsInt() : "");
                g.drawString(font, clip(line, 196), cx - 100, ly + 12 + i * 16 + 3, TEXT, false);
                String id = du.get("id").getAsString();
                button(g, cx + 102, ly + 12 + i * 16, 50, 14, Component.translatable("duelhub.net.watch").getString(), () -> ClientNet.watch(id));
            }
        }
        button(g, cx - 100, by + 104, 98, 16, Component.translatable("duelhub.menu.update").getString(), () -> { mine = null; d.downloadAsync(); });
        button(g, cx + 2, by + 104, 98, 16, Component.translatable("duelhub.tab.decks").getString(), () -> minecraft.setScreen(new DeckScreen()));
    }

    private void choice(GuiGraphics g, int cx, int y, String key, String value, Runnable next, Runnable prev) {
        button(g, cx - 120, y, 18, 20, "<", prev);
        button(g, cx - 100, y, 200, 20, Component.translatable(key).getString() + ": " + value, next);
        button(g, cx + 102, y, 18, 20, ">", next);
    }

    /** The coin toss, like the website: you call it, the winner chooses to go first or second. */
    private void coin(GuiGraphics g, int cx, int y) {
        long t = System.currentTimeMillis() - tossAt;
        boolean flipping = toss == 2 && t < 1400;
        String face = flipping ? ((t / 90) % 2 == 0 ? "H" : "T") : coinHeads ? "H" : "T";
        int r = 26;
        g.fill(cx - r, y + 10, cx + r, y + 10 + 2 * r, flipping ? 0xFFC9A85A : coinHeads ? 0xFFE6BD69 : 0xFFB9C2CC);
        outline(g, cx - r, y + 10, 2 * r, 2 * r, 0xFF6B5222);
        g.pose().pushPose(); g.pose().translate(cx, y + 10 + r - 6, 0); g.pose().scale(2, 2, 1);
        g.drawCenteredString(font, face.equals("H") ? Component.translatable("duelhub.coin.heads").getString() : Component.translatable("duelhub.coin.tails").getString(), 0, 0, 0xFF3A2A12);
        g.pose().popPose();
        int by = y + 2 * r + 24;
        if (toss == 1) {
            g.drawCenteredString(font, Component.translatable("duelhub.coin.call"), cx, by, TEXT);
            button(g, cx - 102, by + 14, 100, 20, Component.translatable("duelhub.coin.heads").getString(), () -> flip(true));
            button(g, cx + 2, by + 14, 100, 20, Component.translatable("duelhub.coin.tails").getString(), () -> flip(false));
            button(g, cx - 50, by + 40, 100, 18, Component.translatable("gui.cancel").getString(), () -> toss = 0);
        } else if (flipping) g.drawCenteredString(font, Component.translatable("duelhub.coin.flipping"), cx, by, TEXT);
        else if (youWon) {
            g.drawCenteredString(font, Component.translatable("duelhub.coin.youWon"), cx, by, GLOW);
            button(g, cx - 102, by + 14, 100, 20, Component.translatable("duelhub.coin.first").getString(), () -> start(0));
            button(g, cx + 2, by + 14, 100, 20, Component.translatable("duelhub.coin.second").getString(), () -> start(1));
        } else {
            g.drawCenteredString(font, Component.translatable("duelhub.coin.aiWon"), cx, by, RED);
            if (t > 2600) start(1);
        }
    }

    private boolean called;
    private void flip(boolean heads) {
        called = heads;
        coinHeads = new SecureRandom().nextBoolean();
        youWon = coinHeads == called;
        toss = 2; tossAt = System.currentTimeMillis();
    }

    private void start(int firstPlayer) {
        toss = 0;
        Choice a = mine.get(lastMine), b = ai.get(lastOpp);
        Duel.Config cfg = new Duel.Config();
        cfg.main = new int[][]{a.main(), b.main()};
        cfg.extra = new int[][]{a.extra(), b.extra()};
        cfg.bot = new boolean[]{false, true};
        cfg.firstPlayer = firstPlayer;
        cfg.botLevel = LEVELS[lastLevel];
        cfg.names = new String[]{minecraft.getUser().getName(), "AI · " + b.name()};
        minecraft.setScreen(new DuelScreen(cfg, a.name(), LEVELS[lastLevel], b.face()));
    }

    private int paragraph(GuiGraphics g, Component text, int y) {
        List<FormattedCharSequence> lines = font.split(text, Math.min(360, width - 40));
        for (FormattedCharSequence l : lines) { g.drawCenteredString(font, l, width / 2, y, 0xFFCFDCEC); y += 11; }
        return y;
    }
}
