package com.duelhub.client;

import com.duelhub.data.BotDecks;
import com.duelhub.data.DataManager;
import com.duelhub.engine.Duel;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.Random;

/** The duel table: download the card data (first time), then pick decks and start a duel vs the bot. */
public class DuelMenuScreen extends Screen {
    private static int lastMine = 0, lastOpp = 1, lastLevel = 1;
    private static final String[] LEVELS = {"easy", "normal", "hard"};

    private DataManager.State shown;
    private List<BotDecks.Deck> decks;
    private CycleButton<Integer> mine, opp, level;

    public DuelMenuScreen() { super(Component.translatable("duelhub.menu.title")); }

    @Override
    protected void init() {
        DataManager d = ClientData.data();
        shown = d.state();
        clearWidgets();
        int cx = width / 2, y = height / 2;
        switch (shown) {
            case MISSING, FAILED -> {
                addRenderableWidget(Button.builder(Component.translatable(shown == DataManager.State.FAILED ? "duelhub.menu.retry" : "duelhub.menu.download"),
                        b -> { d.downloadAsync(); init(); }).bounds(cx - 100, y + 40, 200, 20).build());
                addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose()).bounds(cx - 100, y + 64, 200, 20).build());
            }
            case READY -> {
                if (decks == null) decks = BotDecks.build(d.cards());
                if (decks.isEmpty()) return;
                Integer[] idx = new Integer[decks.size()];
                for (int i = 0; i < idx.length; i++) idx[i] = i;
                lastMine = Math.min(lastMine, idx.length - 1); lastOpp = Math.min(lastOpp, idx.length - 1);
                mine = addRenderableWidget(CycleButton.<Integer>builder(i -> Component.literal(decks.get(i).name())).withValues(idx).withInitialValue(lastMine)
                        .create(cx - 100, y - 40, 200, 20, Component.translatable("duelhub.menu.yourDeck")));
                opp = addRenderableWidget(CycleButton.<Integer>builder(i -> Component.literal(decks.get(i).name())).withValues(idx).withInitialValue(lastOpp)
                        .create(cx - 100, y - 16, 200, 20, Component.translatable("duelhub.menu.botDeck")));
                level = addRenderableWidget(CycleButton.<Integer>builder(i -> Component.translatable("duelhub.level." + LEVELS[i])).withValues(0, 1, 2).withInitialValue(lastLevel)
                        .create(cx - 100, y + 8, 200, 20, Component.translatable("duelhub.menu.level")));
                addRenderableWidget(Button.builder(Component.translatable("duelhub.menu.start"), b -> start()).bounds(cx - 100, y + 42, 200, 20).build());
                addRenderableWidget(Button.builder(Component.translatable("duelhub.menu.update"), b -> { d.downloadAsync(); init(); }).bounds(cx - 100, y + 70, 98, 20).build());
                addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> onClose()).bounds(cx + 2, y + 70, 98, 20).build());
            }
            default -> {}
        }
    }

    private void start() {
        lastMine = mine.getValue(); lastOpp = opp.getValue(); lastLevel = level.getValue();
        BotDecks.Deck a = decks.get(lastMine), b = decks.get(lastOpp);
        Duel.Config cfg = new Duel.Config();
        cfg.main = new int[][]{a.main(), b.main()};
        cfg.extra = new int[][]{a.extra(), b.extra()};
        cfg.bot = new boolean[]{false, true};
        cfg.firstPlayer = new Random().nextInt(2); // coin toss
        cfg.botLevel = LEVELS[lastLevel];
        cfg.names = new String[]{minecraft.getUser().getName(), "AI · " + b.name()};
        minecraft.setScreen(new DuelScreen(cfg));
    }

    @Override
    public void tick() {
        if (ClientData.data().state() != shown) init(); // download / loading finished
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        DataManager d = ClientData.data();
        int cx = width / 2, y = height / 2;
        g.drawCenteredString(font, title, cx, y - 90, 0xFFE6BD69);
        switch (d.state()) {
            case MISSING -> paragraph(g, Component.translatable("duelhub.menu.needData"), y - 70);
            case FAILED -> paragraph(g, Component.translatable("duelhub.menu.failed", d.error()), y - 70);
            case DOWNLOADING, LOADING -> {
                float p = d.progress();
                g.drawCenteredString(font, Component.translatable("duelhub.step." + (d.state() == DataManager.State.LOADING ? "loading" : d.step())), cx, y - 20, 0xFFFFFFFF);
                g.fill(cx - 100, y, cx + 100, y + 8, 0xFF1B2433);
                if (p >= 0) g.fill(cx - 100, y, cx - 100 + (int) (200 * p), y + 8, 0xFFE6BD69);
                else { int x = (int) (System.currentTimeMillis() / 6 % 180); g.fill(cx - 100 + x, y, cx - 80 + x, y + 8, 0xFFE6BD69); }
            }
            case READY -> {
                if (decks != null && decks.isEmpty()) g.drawCenteredString(font, Component.translatable("duelhub.menu.noDecks"), cx, y, 0xFFFF8080);
                g.drawCenteredString(font, Component.translatable("duelhub.menu.cards", d.cards().size()), cx, y - 64, 0xFF9FB3C8);
            }
        }
        g.drawCenteredString(font, Component.translatable("duelhub.menu.credit1"), cx, height - 24, 0xFF6F8296);
        g.drawCenteredString(font, Component.translatable("duelhub.menu.credit2"), cx, height - 13, 0xFF6F8296);
        if (d.state() == DataManager.State.READY) g.drawCenteredString(font, Component.translatable("duelhub.menu.coin"), cx, y + 30, 0xFF9FB3C8);
    }

    private void paragraph(GuiGraphics g, Component text, int y) {
        List<FormattedCharSequence> lines = font.split(text, Math.min(360, width - 40));
        for (FormattedCharSequence l : lines) { g.drawCenteredString(font, l, width / 2, y, 0xFFCFDCEC); y += 11; }
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
