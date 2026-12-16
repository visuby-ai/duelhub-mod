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
    private static int lastMine = 0, lastOpp = 1, lastLevel = 1, lastOther = 1;
    /** Two people on this computer, taking turns (else: against the AI). */
    private static boolean hotseat;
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
        lastMine = Math.min(lastMine, Math.max(0, mine.size() - 1)); lastOpp = Math.min(lastOpp, Math.max(0, ai.size() - 1)); lastOther = Math.min(lastOther, Math.max(0, mine.size() - 1));
    }
    private static int[] ints(List<Integer> l) { return l.stream().mapToInt(Integer::intValue).toArray(); }

    @Override
    protected void renderTab(GuiGraphics g, int mx, int my, float pt) {
        DataManager d = ClientData.data();
        int cx = width / 2, y = TOP + Math.max(4, Math.min(16, (height - 232) / 2));
        g.drawCenteredString(font, Tr.t("duelhub.menu.title"), cx, y, GOLD);
        switch (d.state()) {
            case MISSING, FAILED -> {
                y = paragraph(g, d.state() == DataManager.State.FAILED ? Tr.t("duelhub.menu.failed", d.error()) : Tr.t("duelhub.menu.needData"), y + 20);
                button(g, cx - 100, y + 10, 200, 20, Tr.t(d.state() == DataManager.State.FAILED ? "duelhub.menu.retry" : "duelhub.menu.download").getString(), d::downloadAsync);
            }
            case DOWNLOADING, LOADING -> {
                float p = d.progress();
                g.drawCenteredString(font, Tr.t("duelhub.step." + (d.state() == DataManager.State.LOADING ? "loading" : d.step())), cx, y + 40, TEXT);
                g.fill(cx - 100, y + 56, cx + 100, y + 64, 0xFF1B2433);
                if (p >= 0) g.fill(cx - 100, y + 56, cx - 100 + (int) (200 * p), y + 64, GOLD);
                else { int x = (int) (System.currentTimeMillis() / 6 % 180); g.fill(cx - 100 + x, y + 56, cx - 80 + x, y + 64, GOLD); }
            }
            case READY -> ready(g, cx, y);
        }
        g.drawCenteredString(font, Tr.t("duelhub.menu.credit1"), cx, height - 24, 0xFF6F8296);
        g.drawCenteredString(font, Tr.t("duelhub.menu.credit2"), cx, height - 13, 0xFF6F8296);
    }

    private void ready(GuiGraphics g, int cx, int y) {
        loadChoices();
        DataManager d = ClientData.data();
        g.drawCenteredString(font, Tr.t("duelhub.menu.cards", d.cards().size()).getString() + (d.thaiCards() > 0 ? " · " + Tr.t("duelhub.menu.thai", d.thaiCards()).getString() : ""), cx, y + 14, MUTED);
        if (mine.isEmpty() || ai.isEmpty()) { g.drawCenteredString(font, Tr.t("duelhub.menu.noDecks"), cx, y + 40, RED); return; }
        if (toss > 0) { coin(g, cx, y + 40); return; }
        int by = y + 28;
        duelRows(g, cx, by);
        button(g, cx - 100, by + 83, 200, 20, Tr.s("duelhub.menu.start"), () -> { toss = 1; });
        g.drawCenteredString(font, Tr.t("duelhub.menu.coin"), cx, by + 106, MUTED);
        // play with friends: rooms, challenges and duels to watch have their own screen
        if (minecraft.getConnection() != null) ClientNet.askList();
        int waiting = ClientNet.rooms.size();
        button(g, cx - 100, by + 136, 200, 20, Tr.t("duelhub.room.button").getString() + (waiting > 0 ? " · " + Tr.t("duelhub.room.count", waiting).getString() : ""), () -> minecraft.setScreen(new OnlineScreen()));
        button(g, cx - 100, by + 118, 98, 15, Tr.t(d.outdated() ? "duelhub.menu.updateNew" : "duelhub.menu.update").getString(), () -> { mine = null; d.downloadAsync(); });
        button(g, cx + 2, by + 118, 98, 15, Tr.t("duelhub.tab.decks").getString(), () -> minecraft.setScreen(new DeckScreen()));
    }

    private void duelRows(GuiGraphics g, int cx, int y) {
        choice(g, cx, y, "duelhub.menu.opponent", Tr.s(hotseat ? "duelhub.menu.hotseat" : "duelhub.menu.ai"), () -> hotseat = !hotseat, () -> hotseat = !hotseat);
        choice(g, cx, y + 20, "duelhub.menu.yourDeck", mine.get(lastMine).name(), () -> lastMine = (lastMine + 1) % mine.size(), () -> lastMine = Math.floorMod(lastMine - 1, mine.size()));
        if (hotseat) choice(g, cx, y + 40, "duelhub.menu.deck2", mine.get(lastOther).name(), () -> lastOther = (lastOther + 1) % mine.size(), () -> lastOther = Math.floorMod(lastOther - 1, mine.size()));
        else {
            choice(g, cx, y + 40, "duelhub.menu.botDeck", ai.get(lastOpp).name(), () -> lastOpp = (lastOpp + 1) % ai.size(), () -> lastOpp = Math.floorMod(lastOpp - 1, ai.size()));
            choice(g, cx, y + 60, "duelhub.menu.level", Tr.s("duelhub.level." + LEVELS[lastLevel]), () -> lastLevel = (lastLevel + 1) % 3, () -> lastLevel = Math.floorMod(lastLevel - 1, 3));
        }
    }

    private void choice(GuiGraphics g, int cx, int y, String key, String value, Runnable next, Runnable prev) {
        button(g, cx - 120, y, 18, 18, "<", prev);
        button(g, cx - 100, y, 200, 18, Tr.t(key).getString() + ": " + value, next);
        button(g, cx + 102, y, 18, 18, ">", next);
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
        g.drawCenteredString(font, face.equals("H") ? Tr.t("duelhub.coin.heads").getString() : Tr.t("duelhub.coin.tails").getString(), 0, 0, 0xFF3A2A12);
        g.pose().popPose();
        int by = y + 2 * r + 24;
        if (toss == 1) {
            g.drawCenteredString(font, Tr.t("duelhub.coin.call"), cx, by, TEXT);
            button(g, cx - 102, by + 14, 100, 20, Tr.t("duelhub.coin.heads").getString(), () -> flip(true));
            button(g, cx + 2, by + 14, 100, 20, Tr.t("duelhub.coin.tails").getString(), () -> flip(false));
            button(g, cx - 50, by + 40, 100, 18, Tr.t("gui.cancel").getString(), () -> toss = 0);
        } else if (flipping) g.drawCenteredString(font, Tr.t("duelhub.coin.flipping"), cx, by, TEXT);
        else if (youWon) {
            g.drawCenteredString(font, Tr.t("duelhub.coin.youWon"), cx, by, GLOW);
            button(g, cx - 102, by + 14, 100, 20, Tr.t("duelhub.coin.first").getString(), () -> start(0));
            button(g, cx + 2, by + 14, 100, 20, Tr.t("duelhub.coin.second").getString(), () -> start(1));
        } else if (hotseat) { // the other player won the toss and chooses
            g.drawCenteredString(font, Tr.t("duelhub.coin.p2Won"), cx, by, GLOW);
            button(g, cx - 102, by + 14, 100, 20, Tr.s("duelhub.coin.first"), () -> start(1));
            button(g, cx + 2, by + 14, 100, 20, Tr.s("duelhub.coin.second"), () -> start(0));
        } else {
            g.drawCenteredString(font, Tr.t("duelhub.coin.aiWon"), cx, by, RED);
            if (t > 2600) start(1);
        }
    }

    private boolean called;
    private void flip(boolean heads) {
        called = heads;
        coinHeads = new SecureRandom().nextBoolean();
        youWon = coinHeads == called;
        toss = 2; tossAt = System.currentTimeMillis();
        Sfx.play("coin");
    }

    private void start(int firstPlayer) {
        toss = 0;
        Choice a = mine.get(lastMine), b = hotseat ? mine.get(lastOther) : ai.get(lastOpp);
        Duel.Config cfg = new Duel.Config();
        cfg.main = new int[][]{a.main(), b.main()};
        cfg.extra = new int[][]{a.extra(), b.extra()};
        cfg.bot = new boolean[]{false, !hotseat};
        cfg.firstPlayer = firstPlayer;
        cfg.botLevel = LEVELS[lastLevel];
        cfg.names = new String[]{hotseat ? Tr.s("duelhub.menu.player", 1) : minecraft.getUser().getName(), hotseat ? Tr.s("duelhub.menu.player", 2) : "AI · " + b.name()};
        minecraft.setScreen(new DuelScreen(cfg, a.name(), LEVELS[lastLevel], b.face()));
    }

    private int paragraph(GuiGraphics g, Component text, int y) {
        List<FormattedCharSequence> lines = font.split(text, Math.min(360, width - 40));
        for (FormattedCharSequence l : lines) { g.drawCenteredString(font, l, width / 2, y, 0xFFCFDCEC); y += 11; }
        return y;
    }
}
