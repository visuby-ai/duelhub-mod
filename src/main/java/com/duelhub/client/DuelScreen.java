package com.duelhub.client;

import com.duelhub.data.CardDb;
import com.duelhub.data.Strings;
import com.duelhub.engine.Duel;
import com.duelhub.engine.DuelSession;
import com.duelhub.engine.Msg;
import com.duelhub.engine.Ocg;
import com.duelhub.engine.Resp;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The duel: board, hands, card preview, the engine's questions and short animations of what happened.
 * Drawing only reads the latest snapshot; layout and wrapped text are worked out once, not every frame.
 */
public class DuelScreen extends Screen {
    private static final int GOLD = 0xFFE6BD69, TEXT = 0xFFE8EEF7, MUTED = 0xFF9FB3C8, PANEL = 0xEE0F1A2B, ZONE = 0x3346607F,
            GLOW = 0xFF7DFFA3, PICK = 0xFFFFD56B, RED = 0xFFFF6B6B;

    private final com.duelhub.engine.Session session;
    private final boolean online;
    public com.duelhub.engine.Session session() { return session; }
    private final CardImages images = ClientData.images();
    private final CardDb db = ClientData.data().cards();
    private final Strings strings = ClientData.data().strings();
    private DuelSession.Snapshot snap;
    private int seenVersion = Integer.MIN_VALUE;

    // layout (GUI units)
    private int cw, ch, colW, rowH, boardX, boardTop, previewW, handY;
    // clickable things, rebuilt each frame in draw order (the last drawn wins)
    private record Hit(int x, int y, int w, int h, Runnable click, DuelSession.CardView card) {
        boolean in(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }
    private final List<Hit> hits = new ArrayList<>();

    // card preview
    private int previewCode = -1, previewScroll;
    private List<FormattedCharSequence> previewLines = List.of();

    // animations of what happened
    private final DuelFx fx = new DuelFx(new FxBoard());
    private boolean endSoundDue;

    // answering
    private DuelSession.CardView menuCard; // card whose action menu is open
    private final Set<Integer> picked = new LinkedHashSet<>();
    private final List<int[]> placePicks = new ArrayList<>();
    private Msg pickFor;
    private boolean showLog, showSettings;
    private int[] pile; // the open pile: {seat, location}
    private int pileScroll;
    private final int[] counts = new int[64]; // counters to remove, per card
    private net.minecraft.client.gui.components.EditBox announce;
    private List<CardDb.Card> announceFound = List.of();
    private final boolean hotseat;

    // history / replays
    private final String myDeck, level;
    private boolean recorded, playing;
    private long nextStepAt, startedAt;
    private int lastPos = -1;
    private String startBanner;

    private final int[] faces = {0, 0};
    private final String[] frames = {"gold", "silver"};

    public DuelScreen(Duel.Config cfg, String myDeck, String level, int opponentFace) {
        super(Tr.t("duelhub.menu.title"));
        this.session = new DuelSession(ClientData.data(), cfg);
        this.online = false;
        this.hotseat = !cfg.bot[0] && !cfg.bot[1];
        this.myDeck = myDeck; this.level = level;
        com.duelhub.data.ProfileStore.Profile me = ClientData.profile().get();
        faces[0] = me.avatar; frames[0] = ProfileScreen.unlockedFrames().contains(me.frame) ? me.frame : "gold"; faces[1] = opponentFace;
        this.startBanner = hotseat ? Tr.s("duelhub.duel.firstIs", cfg.names[cfg.firstPlayer]) : Tr.s(cfg.firstPlayer == 0 ? "duelhub.duel.youFirst" : "duelhub.duel.youSecond");
        this.startedAt = System.currentTimeMillis();
    }

    /** Watch a saved duel. */
    public DuelScreen(com.duelhub.engine.ReplayData replay) {
        super(Tr.t("duelhub.replay.title"));
        this.session = new DuelSession(ClientData.data(), replay);
        this.online = false;
        this.hotseat = false;
        this.myDeck = null; this.level = null; this.recorded = true;
    }

    /** A duel against another player on this server. */
    public DuelScreen(RemoteSession remote) {
        super(Tr.t("duelhub.menu.title"));
        this.session = remote;
        this.online = true;
        this.hotseat = false;
        this.myDeck = null; this.level = "player";
        com.duelhub.data.ProfileStore.Profile me = ClientData.profile().get();
        faces[0] = me.avatar; frames[0] = ProfileScreen.unlockedFrames().contains(me.frame) ? me.frame : "gold";
    }

    // ---------------------------------------------------------------- layout

    @Override
    protected void init() {
        previewW = Math.max(110, width / 5);
        int lpW = 92; // LP panels on the right of the board
        // 7 rows of cards (opp S/T, opp M, middle, my M, my S/T) + hands; 8 columns
        ch = Math.max(24, Math.min((height - 16) * 10 / 66, ((width - previewW - 24 - lpW) / 8 - 4) * 86 / 59));
        cw = ch * 59 / 86;
        colW = cw + 4; rowH = ch + 3;
        int boardW = colW * 8;
        boardX = previewW + 12 + Math.max(0, (width - previewW - 12 - lpW - boardW) / 2);
        boardTop = 6 + ch * 4 / 10;
        handY = height - ch - 4;
        previewLines = List.of(); previewCode = -1;
        String typed = announce == null ? "" : announce.getValue();
        announce = new net.minecraft.client.gui.components.EditBox(font, 0, 0, 100, 16, Tr.t("duelhub.q.announceCard"));
        announce.setResponder(q -> announceFound = q.trim().length() < 2 || ClientData.search() == null ? List.of()
                : ClientData.search().find(q, com.duelhub.data.CardSearch.Kind.ALL, 0, com.duelhub.data.CardSearch.Sort.NAME).stream().filter(c -> !c.original).limit(8).toList());
        announce.setValue(typed);
        announce.visible = false;
        addWidget(announce);
    }

    private int zx(int col) { return boardX + col * colW; }

    // ---------------------------------------------------------------- the table in the world

    /** Show the duel on the table in the world (when it is played at one); false: the flat board. */
    private static boolean tableView = true;
    private boolean hidGui, hidGuiBefore, seatView;
    private net.minecraft.client.CameraType cameraBefore;
    /** The table this duel is played at, when you are one of its players and table view is on. */
    private com.duelhub.block.TableLayout table() {
        return tableView && session instanceof RemoteSession rs && !rs.watch && rs.table != null ? rs.table : null;
    }
    /** Sitting at a table (with the flat board on: the cards on it would show through). */
    private boolean table0() { return session instanceof RemoteSession rs && rs.table != null; }
    private int tableSide() { return ((RemoteSession) session).tableSide; }
    /** Where a board cell is on screen: {x, y, w, h} (null: not visible). */
    private int[] cell(int col, int row) {
        var t = table();
        if (t == null) return new int[]{zx(col), rowY(row), cw, ch};
        return TableProjector.box(t.cellCorners(tableSide(), col, row));
    }
    private int rowY(int row) { return boardTop + row * rowH; } // 0 opp S/T, 1 opp M, 2 middle, 3 my M, 4 my S/T

    // ---------------------------------------------------------------- frame

    @Override
    public void tick() {
        DuelSession.Snapshot s = session.snapshot();
        if (s != null && s.version() != seenVersion) {
            seenVersion = s.version();
            boolean jump = s.replayPos() >= 0 && s.replayPos() != lastPos + 1;
            if (s.replayPos() >= 0 && (jump || s.replayPos() < lastPos)) fx.reset();
            // the opening draws need no show; in a duel between players the second view starts mid-duel
            fx.accept(s, !jump && snap != null, s.replayPos() < 0 && !(session instanceof RemoteSession rd && rd.watch));
            lastPos = s.replayPos();
            if (!recorded && s.winner() >= 0 && session.finished() != null && !hotseat && !(session instanceof RemoteSession rw && rw.watch)) record(s);
            if (s.prompt() != pickFor) {
                picked.clear(); placePicks.clear(); pickFor = s.prompt(); menuCard = null; pile = null;
                java.util.Arrays.fill(counts, 0);
                announce.setValue("");
            }
            if (s.winner() >= 0 && snap != null && snap.winner() < 0 && s.replayPos() < 0) endSoundDue = true;
            snap = s;
        }
        if (snap != null && !session.busy() && ChainMode.passes(session, snap)) session.answer(Resp.chain(-1)); // not worth asking
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        boolean t = table() != null, world = minecraft.level != null;
        if (world != hidGui || world && t != seatView) { // the hotbar and crosshair would sit on the table
            if (hidGui) restoreView();
            if (world) {
                hidGuiBefore = minecraft.options.hideGui; minecraft.options.hideGui = true;
                cameraBefore = minecraft.options.getCameraType();
                if (t) minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON); // the seat's view
                hidGui = true; seatView = t;
            }
        }
        if (t) return; // the world (and the table) shows through
        if (!world) { g.fill(0, 0, width, height, 0xFF0A0F18); return; }
        g.fill(0, 0, width, height, 0x660A0F18); // the flat board over the world: you still see what goes on around you
        g.fill(zx(-1) - 4, boardTop - 4, zx(8) + 2, rowY(5) + 1, table0() ? 0xD80A0F18 : 0xA80A0F18);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        images.tick();
        renderBackground(g, mx, my, pt);
        hits.clear();
        DuelSession.Snapshot s = snap;
        if (s == null || s.players() == null) {
            String msg = s != null && s.error() != null ? s.error() : Tr.t("duelhub.duel.starting").getString();
            g.drawCenteredString(font, msg, width / 2, height / 2, s != null && s.error() != null ? RED : TEXT);
            return;
        }
        announce.visible = false;
        drawSide(g, s, 1);
        drawSide(g, s, 0);
        drawMiddle(g, s);
        drawHands(g, s);
        drawLp(g, s);
        portrait(g);
        g.pose().pushPose();
        g.pose().translate(0, 0, 200); // questions and windows over the board's texts and the other player's picture
        boolean waiting = fx.playing() || session.busy() || ChainMode.passes(session, s);
        if (s.winner() >= 0) {
            if (!fx.playing()) {
                if (endSoundDue) Sfx.play(s.winner() == 0 || s.winner() == 2 || hotseat || session instanceof RemoteSession rv && rv.watch ? "win" : "lose");
                endSoundDue = false;
                drawEnd(g, s);
            }
        }
        else if (s.myPrompt() && !waiting) drawPrompt(g, s, mx, my);
        guide(g, s, waiting);
        g.pose().translate(0, 0, 20);
        if (pile != null) drawPile(g, s);
        g.pose().translate(0, 0, 20);
        if (menuCard != null && s.myPrompt() && !waiting) drawMenu(g, s);
        g.pose().translate(0, 0, 20);
        fx.draw(g, font, images);
        if (announce.visible) announce.render(g, mx, my, pt);
        if (s.replayPos() >= 0) replayBar(g, s);
        else if (startBanner != null) {
            if (System.currentTimeMillis() - startedAt > 2500) startBanner = null;
            else { int w = font.width(startBanner) + 24, x = boardX + (colW * 8 - w) / 2, y = rowY(2) + ch / 2 - 30; g.fill(x, y, x + w, y + 18, 0xF0141E30); outline(g, x, y, w, 18, GOLD); g.drawCenteredString(font, startBanner, x + w / 2, y + 5, GOLD); }
        }
        if (s.canUndo() && !waiting) button(g, zx(0), rowY(2) + ch / 2 + 18, Math.min(110, colW * 2), 14, Tr.t("duelhub.q.undo").getString(), session::undo);
        if (showLog) drawLog(g, s);
        drawPreview(g, mx, my);
        drawTopButtons(g);
        if (showSettings) drawSettings(g);
        g.pose().popPose();
    }

    // ---------------------------------------------------------------- board

    private void drawSide(GuiGraphics g, DuelSession.Snapshot s, int seat) {
        DuelSession.Side p = s.players()[seat];
        boolean me = seat == 0;
        int mRow = me ? 3 : 1, sRow = me ? 4 : 0;
        for (int z = 0; z < 5; z++) {
            int col = me ? 1 + z : 5 - z;
            zoneCard(g, s, p.monsters()[z], col, mRow, seat, Ocg.MZONE, z);
            zoneCard(g, s, p.spells()[z], col, sRow, seat, Ocg.SZONE, z);
        }
        // field spell (S/T zone 5), GY, banished, extra, deck
        int fieldCol = me ? 0 : 6, gyCol = me ? 6 : 0, pileCol2 = me ? 7 : -1;
        zoneCard(g, s, p.spells()[5], fieldCol, mRow, seat, Ocg.SZONE, 5);
        pile(g, p.grave(), gyCol, mRow, "GY", seat, Ocg.GRAVE, false);
        pile(g, p.banished(), me ? 7 : -1, mRow, "BAN", seat, Ocg.REMOVED, false);
        int extraCol = me ? 0 : 6, deckCol = me ? 6 : 0;
        pileCount(g, extraCol, sRow, p.extraCount(), "EX", me ? p.extra() : null);
        pileCount(g, deckCol, sRow, p.deckCount(), "DECK", null);
        if (pileCol2 < 0) {} // opponent piles drawn on their side's columns above
    }

    private void drawMiddle(GuiGraphics g, DuelSession.Snapshot s) {
        int y = rowY(2);
        // Extra Monster Zones: zone 5 is its controller's left (so the opponent's 5 is on our right)
        DuelSession.CardView l = s.players()[0].monsters()[5] != null ? s.players()[0].monsters()[5] : s.players()[1].monsters()[6];
        DuelSession.CardView r = s.players()[0].monsters()[6] != null ? s.players()[0].monsters()[6] : s.players()[1].monsters()[5];
        zoneCard(g, s, l, 2, 2, l != null ? l.seat() : 0, Ocg.MZONE, l != null && l.seat() == 1 ? 6 : 5);
        zoneCard(g, s, r, 4, 2, r != null ? r.seat() : 0, Ocg.MZONE, r != null && r.seat() == 1 ? 5 : 6);
        // chain
        int cy = y + 2;
        for (int i = 0; i < s.chain().size() && i < 4; i++) {
            int[] c = s.chain().get(i);
            g.drawString(font, "Chain " + (i + 1) + ": " + clip(db.name(c[0]), colW * 2), zx(5) + 4, cy, c[1] == 0 ? GLOW : RED, false);
            cy += 10;
        }
        // whose turn and phase
        String ph = switch (s.phase()) { case 1 -> "DRAW"; case 2 -> "STANDBY"; case 4 -> "MAIN 1"; case 0x100 -> "MAIN 2"; case 0x200 -> "END"; default -> "BATTLE"; };
        g.drawString(font, "T" + s.turn() + " " + ph + (s.turnPlayer() == 0 ? " ▸" : " ◂"), zx(0), y + ch / 2 - 4, s.turnPlayer() == 0 ? GOLD : MUTED, false);
    }

    private void zoneCard(GuiGraphics g, DuelSession.Snapshot s, DuelSession.CardView c, int col, int row, int seat, int loc, int seq) {
        int[] r = cell(col, row);
        if (r == null) return;
        int x = r[0], y = r[1], cw = r[2], ch = r[3];
        boolean flat = table() == null; // on the table the cards themselves are drawn in the world
        boolean free = placeFree(s, seat, loc, seq);
        if (flat || free) g.fill(x, y, x + cw, y + ch, free ? 0x5536A060 : ZONE);
        if (free) {
            outline(g, x, y, cw, ch, isPlacePicked(seat, loc, seq) ? PICK : GLOW);
            hits.add(new Hit(x, y, cw, ch, () -> pickPlace(s, seat, loc, seq), null));
        }
        if (c == null) return;
        Integer choose = boardPick(s).get(key(c.seat(), c.location(), c.sequence()));
        boolean rotate = loc == Ocg.MZONE && c.defense();
        if (flat) drawCard(g, c, x, y, cw, ch, rotate);
        if (choose != null) outline(g, x, y, cw, ch, chosen(s, choose) ? GLOW : PICK);
        else if (actionsFor(s, c).size() > 0) outline(g, x, y, cw, ch, GLOW);
        if (loc == Ocg.MZONE && !c.faceDown() && c.code() != 0 && db.get(c.code()) != null && db.get(c.code()).isMonster()) {
            String stat = c.link() > 0 ? c.atk() + " L" + c.link() : c.atk() + "/" + c.def();
            int tw = font.width(stat);
            float k = Math.max(0.5f, Math.min(1, (cw + 2f) / (tw + 4))); // neighbours must not run into each other
            g.pose().pushPose();
            g.pose().translate(x + cw / 2f, y + ch + 1, 0);
            g.pose().scale(k, k, 1);
            g.fill(-tw / 2 - 2, -10, tw / 2 + 2, 0, 0xE0101826);
            g.drawString(font, stat, -tw / 2, -9, c.atk() > c.baseAtk() ? GLOW : c.atk() < c.baseAtk() ? RED : TEXT, false);
            g.pose().popPose();
        }
        if (!free) hits.add(new Hit(x, y, cw, ch, choose != null ? () -> choose(s, choose) : () -> openMenu(s, c), c));
    }

    private void pile(GuiGraphics g, List<DuelSession.CardView> cards, int col, int row, String label, int seat, int loc, boolean hidden) {
        int[] r = cell(col, row);
        if (r == null || r[0] < 0) return;
        int x = r[0], y = r[1], cw = r[2], ch = r[3];
        boolean flat = table() == null;
        if (flat) g.fill(x, y, x + cw, y + ch, ZONE);
        if (!cards.isEmpty()) {
            DuelSession.CardView top = cards.get(cards.size() - 1);
            if (flat) drawCard(g, top, x, y, cw, ch, false);
            if (cards.stream().anyMatch(c -> !actionsFor(s(), c).isEmpty())) outline(g, x, y, cw, ch, GLOW);
            hits.add(new Hit(x, y, cw, ch, () -> { pile = new int[]{seat, loc}; pileScroll = 0; menuCard = null; }, top));
        } else if (flat) g.drawCenteredString(font, label, x + cw / 2, y + ch / 2 - 4, MUTED);
        if (flat || !cards.isEmpty()) badge(g, x, y, cw, ch, cards.size());
    }

    private void pileCount(GuiGraphics g, int col, int row, int count, String label, List<DuelSession.CardView> list) {
        int[] r = cell(col, row);
        if (r == null || r[0] < 0) return;
        int x = r[0], y = r[1], cw = r[2], ch = r[3];
        boolean flat = table() == null;
        if (flat) {
            g.fill(x, y, x + cw, y + ch, ZONE);
            if (count > 0) g.blit(CardImages.BACK, x, y, cw, ch, 0, 0, 168, 246, 168, 246);
            else g.drawCenteredString(font, label, x + cw / 2, y + ch / 2 - 4, MUTED);
        }
        if (flat || count > 0) badge(g, x, y, cw, ch, count);
        if (list != null && !list.isEmpty()) {
            if (list.stream().anyMatch(c -> !actionsFor(s(), c).isEmpty())) outline(g, x, y, cw, ch, GLOW);
            hits.add(new Hit(x, y, cw, ch, () -> { pile = new int[]{0, Ocg.EXTRA}; pileScroll = 0; menuCard = null; }, null));
        } else if (label.equals("DECK") && row == 4) hits.add(new Hit(x, y, cw, ch, fx::drawNow, null));
    }

    private DuelSession.Snapshot s() { return snap; }

    /** GY, banished cards or your Extra Deck, opened over the board; cards you can use now glow. */
    private void drawPile(GuiGraphics g, DuelSession.Snapshot s) {
        DuelSession.Side p = s.players()[pile[0]];
        List<DuelSession.CardView> cards = pile[1] == Ocg.GRAVE ? p.grave() : pile[1] == Ocg.REMOVED ? p.banished() : p.extra();
        int w = Math.min(width - previewW - 24, 330), x = boardX + (colW * 8 - w) / 2, cell = 44, hh = cell * 86 / 59, per = (w - 12) / (cell + 4);
        x = Math.max(previewW + 12, Math.min(x, width - w - 4));
        int rows = (cards.size() + per - 1) / per, shown = Math.max(1, Math.min(Math.max(1, rows), (height - 70) / (hh + 4))), h = 24 + shown * (hh + 4) + 4, y = Math.max(22, (height - h) / 2);
        pileScroll = Math.max(0, Math.min(pileScroll, rows - shown));
        hits.add(new Hit(0, 0, width, height, () -> { pile = null; menuCard = null; }, null));
        g.fill(0, 0, width, height, 0x80000000);
        g.fill(x, y, x + w, y + h, 0xFA0F1A2B);
        outline(g, x, y, w, h, GOLD);
        hits.add(new Hit(x, y, w, h, () -> menuCard = null, null));
        String title = p.name() + " · " + Tr.s("duelhub.place." + (pile[1] == Ocg.GRAVE ? "grave" : pile[1] == Ocg.REMOVED ? "banished" : "extra")) + " (" + cards.size() + ")" + (rows > shown ? "  ↕" : "");
        g.drawString(font, clip(title, w - 60), x + 6, y + 7, GOLD, false);
        button(g, x + w - 46, y + 3, 42, 14, Tr.s("duelhub.ui.close"), () -> { pile = null; menuCard = null; });
        for (int i = pileScroll * per; i < Math.min(cards.size(), (pileScroll + shown) * per); i++) {
            DuelSession.CardView c = cards.get(i);
            int cx = x + 6 + (i % per) * (cell + 4), cy = y + 22 + (i / per - pileScroll) * (hh + 4);
            drawCard(g, c, cx, cy, cell, hh, false);
            if (!actionsFor(s, c).isEmpty()) outline(g, cx, cy, cell, hh, GLOW);
            hits.add(new Hit(cx, cy, cell, hh, () -> openMenu(s, c), c));
        }
    }

    private void badge(GuiGraphics g, int x, int y, int cw, int ch, int n) {
        String t = Integer.toString(n);
        int w = font.width(t) + 4;
        g.fill(x + cw - w, y + ch - 9, x + cw, y + ch, 0xE0101826);
        g.drawString(font, t, x + cw - w + 2, y + ch - 8, GOLD, false);
    }

    private void drawHands(GuiGraphics g, DuelSession.Snapshot s) {
        List<DuelSession.CardView> mine = s.players()[0].hand(), theirs = s.players()[1].hand();
        int avail = width - previewW - 30;
        int step = mine.isEmpty() ? cw : Math.min(cw + 3, (avail - cw) / Math.max(1, mine.size() - 1));
        int x0 = boardX + (colW * 8 - (step * (mine.size() - 1) + cw)) / 2;
        for (int i = 0; i < mine.size(); i++) {
            DuelSession.CardView c = mine.get(i);
            int x = x0 + i * step;
            if (i == mine.size() - 1 && fx.hidesNewCard()) break; // still in the deck until you draw it
            Integer choose = boardPick(s).get(key(0, Ocg.HAND, c.sequence()));
            boolean act = choose != null || !actionsFor(s, c).isEmpty();
            drawCard(g, c, x, handY - (act ? 4 : 0), cw, ch, false);
            if (act) outline(g, x, handY - 4, cw, ch, choose == null || chosen(s, choose) ? GLOW : PICK);
            hits.add(new Hit(x, handY - 4, i == mine.size() - 1 ? cw : step, ch + 4, choose != null ? () -> choose(s, choose) : () -> openMenu(s, c), c));
        }
        int sw = cw * 6 / 10, sh = ch * 6 / 10, ostep = Math.min(sw + 2, 220 / Math.max(1, theirs.size()));
        int ox = boardX + (colW * 8 - (ostep * Math.max(0, theirs.size() - 1) + sw)) / 2;
        if (table() == null) for (int i = 0; i < theirs.size(); i++) g.blit(CardImages.BACK, ox + i * ostep, 2, sw, sh, 0, 0, 168, 246, 168, 246);
    }

    private final int[][] lpBox = new int[2][];

    /** Flat board: the other player as they are right now (turning their head, swinging, emotes), under their LP. */
    private void portrait(GuiGraphics g) {
        if (table() != null || minecraft.level == null || lpBox[1] == null || !(session instanceof RemoteSession rs) || rs.watch) return;
        net.minecraft.world.entity.player.Player e = null;
        for (var p : minecraft.level.players()) if (p != minecraft.player && p.getGameProfile().getName().equals(rs.opponent)) e = p;
        if (e == null) return; // too far away to be loaded
        int x = lpBox[1][0], y = lpBox[1][1] + 29, w = lpBox[1][2], h = rowY(3) + ch / 2 - 4 - y;
        if (h < 34) return;
        g.fill(x, y, x + w, y + h, 0x90141E30);
        outline(g, x, y, w, h, 0xFF46607F);
        // turned towards you; only the head keeps its real direction
        float facing = rs.table != null ? rs.table.seatYaw(1 - rs.tableSide) : e.yBodyRot;
        float body = e.yBodyRot, yaw = e.getYRot(), head = e.yHeadRot, headO = e.yHeadRotO;
        e.yBodyRot = 180;
        e.yHeadRot = e.yHeadRotO = 180 + net.minecraft.util.Mth.clamp(net.minecraft.util.Mth.wrapDegrees(head - facing), -75, 75);
        e.setYRot(e.yHeadRot);
        g.enableScissor(x, y, x + w, y + h);
        float scale = h * 0.8f / 1.8f / e.getScale();
        net.minecraft.client.gui.screens.inventory.InventoryScreen.renderEntityInInventory(g, x + w / 2f, y + h / 2f, scale,
                new org.joml.Vector3f(0, e.getBbHeight() / 2, 0), new org.joml.Quaternionf().rotateZ((float) Math.PI), null, e);
        g.disableScissor();
        e.yBodyRot = body; e.setYRot(yaw); e.yHeadRot = head; e.yHeadRotO = headO;
    }

    private void drawLp(GuiGraphics g, DuelSession.Snapshot s) {
        for (int seat = 0; seat < 2; seat++) {
            DuelSession.Side p = s.players()[seat];
            int x = boardX + colW * 8 + 6, y = seat == 0 ? rowY(3) + ch / 2 : rowY(1);
            if (x + 84 > width || table() != null) x = width - 88; // at the table: clear of your deck
            g.fill(x, y, x + 84, y + 26, fx.hit(seat) ? 0xEE7A1F26 : PANEL);
            lpBox[seat] = new int[]{x, y, 84, 26};
            boolean replay = s.replayPos() >= 0;
            Avatars.draw(g, font, replay ? 0 : faces[seat], p.name(), replay ? "gold" : frames[seat], x + 2, y + 2, 22);
            g.drawString(font, clip(p.name(), 56), x + 27, y + 3, s.turnPlayer() == seat ? GOLD : MUTED, false);
            g.drawString(font, "LP " + p.lp(), x + 27, y + 14, TEXT, false);
        }
    }

    private void drawCard(GuiGraphics g, DuelSession.CardView c, int x, int y, int w, int h, boolean rotate) {
        ResourceLocation tex = c.hidden() ? CardImages.BACK : images.get(c.code(), CardImages.Size.SMALL);
        g.pose().pushPose();
        if (rotate) { g.pose().translate(x + w / 2f, y + h / 2f, 0); g.pose().mulPose(Axis.ZP.rotationDegrees(-90)); g.pose().scale((float) w / h, (float) w / h, 1); g.pose().translate(-w / 2f, -h / 2f, 0); x = 0; y = 0; }
        if (tex != null) g.blit(tex, x, y, w, h, 0, 0, 168, 246, 168, 246);
        else { // picture still loading: name on a plain card
            g.fill(x, y, x + w, y + h, 0xFF2A3550);
            g.drawWordWrap(font, Component.literal(db.name(c.code())), x + 2, y + 3, w - 4, TEXT);
        }
        // your own Set card; cards in hand also count as face-down to the engine but must stay bright
        if (c.faceDown() && !c.hidden() && (c.location() == Ocg.MZONE || c.location() == Ocg.SZONE)) g.fill(x, y, x + w, y + h, 0x88000000);
        g.pose().popPose();
    }

    private void outline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x - 1, y - 1, x + w + 1, y, color); g.fill(x - 1, y + h, x + w + 1, y + h + 1, color);
        g.fill(x - 1, y, x, y + h, color); g.fill(x + w, y, x + w + 1, y + h, color);
    }

    // ---------------------------------------------------------------- answers

    private int seatOf(DuelSession.Snapshot s, int team) { return team == s.myTeam() ? 0 : 1; }

    private boolean same(DuelSession.Snapshot s, Msg.CardRef r, DuelSession.CardView c) {
        return seatOf(s, r.controller) == c.seat() && r.location == c.location() && r.sequence == c.sequence();
    }

    /** What the current question lets you do with this card: label + answer. */
    private List<Object[]> actionsFor(DuelSession.Snapshot s, DuelSession.CardView c) {
        List<Object[]> out = new ArrayList<>();
        Msg m = s.prompt();
        if (!s.myPrompt() || m == null || c == null) return out;
        if (m.type == Ocg.MSG_SELECT_IDLECMD) {
            add(out, s, m.summons, c, "duelhub.act.summon", i -> Resp.idle(Ocg.IDLE_SUMMON, i));
            add(out, s, m.specialSummons, c, "duelhub.act.spsummon", i -> Resp.idle(Ocg.IDLE_SPSUMMON, i));
            add(out, s, m.monsterSets, c, "duelhub.act.mset", i -> Resp.idle(Ocg.IDLE_MSET, i));
            add(out, s, m.spellSets, c, "duelhub.act.sset", i -> Resp.idle(Ocg.IDLE_SSET, i));
            add(out, s, m.posChanges, c, "duelhub.act.pos", i -> Resp.idle(Ocg.IDLE_POSCHANGE, i));
            for (int i = 0; i < m.activates.size(); i++) if (same(s, m.activates.get(i), c)) { int k = i; out.add(new Object[]{activateLabel(m.activates.get(i)), Resp.idle(Ocg.IDLE_ACTIVATE, k)}); }
        } else if (m.type == Ocg.MSG_SELECT_BATTLECMD) {
            add(out, s, m.attacks, c, "duelhub.act.attack", i -> Resp.battle(Ocg.BATTLE_ATTACK, i));
            for (int i = 0; i < m.activates.size(); i++) if (same(s, m.activates.get(i), c)) { int k = i; out.add(new Object[]{activateLabel(m.activates.get(i)), Resp.battle(Ocg.BATTLE_CHAIN, k)}); }
        }
        return out;
    }

    private interface Make { Resp make(int i); }
    private void add(List<Object[]> out, DuelSession.Snapshot s, List<Msg.CardRef> list, DuelSession.CardView c, String key, Make f) {
        for (int i = 0; i < list.size(); i++) if (same(s, list.get(i), c)) out.add(new Object[]{Tr.t(key).getString(), f.make(i)});
    }

    private String activateLabel(Msg.CardRef r) {
        String d = r.description != 0 ? strings.describe(r.description, db) : "";
        return Tr.t("duelhub.act.activate").getString() + (d.isEmpty() || d.startsWith("#") ? "" : ": " + d);
    }

    private void openMenu(DuelSession.Snapshot s, DuelSession.CardView c) {
        menuCard = actionsFor(s, c).isEmpty() ? null : c;
        if (c != null && c.code() != 0) showPreview(c.code());
    }

    private void drawMenu(GuiGraphics g, DuelSession.Snapshot s) {
        List<Object[]> acts = actionsFor(s, menuCard);
        if (acts.isEmpty()) { menuCard = null; return; }
        int w = 190, h = 16 * acts.size() + 4, x = Math.min(width - w - 4, boardX + colW * 3), y = Math.max(4, handY - h - 8);
        g.fill(x, y, x + w, y + h, PANEL);
        outline(g, x, y, w, h, GOLD);
        for (int i = 0; i < acts.size(); i++) {
            Object[] a = acts.get(i);
            Resp r = (Resp) a[1];
            button(g, x + 2, y + 2 + i * 16, w - 4, 14, clip((String) a[0], w - 10), () -> { menuCard = null; session.answer(r); });
        }
    }

    private boolean placeFree(DuelSession.Snapshot s, int seat, int loc, int seq) {
        Msg m = s.prompt();
        if (!s.myPrompt() || m == null || (m.type != Ocg.MSG_SELECT_PLACE && m.type != Ocg.MSG_SELECT_DISFIELD)) return false;
        int base = (seat == 0 ? 0 : 16) + (loc == Ocg.SZONE ? 8 : 0);
        return (m.fieldMask & (1 << (base + seq))) == 0;
    }
    private boolean isPlacePicked(int seat, int loc, int seq) { for (int[] p : placePicks) if (p[0] == seat && p[1] == loc && p[2] == seq) return true; return false; }
    private void pickPlace(DuelSession.Snapshot s, int seat, int loc, int seq) {
        Msg m = s.prompt();
        if (isPlacePicked(seat, loc, seq)) { placePicks.removeIf(p -> p[0] == seat && p[1] == loc && p[2] == seq); return; }
        placePicks.add(new int[]{seat, loc, seq});
        if (placePicks.size() >= Math.max(1, m.count)) {
            session.answerPlaces(m.type == Ocg.MSG_SELECT_PLACE ? Ocg.R_SELECT_PLACE : Ocg.R_SELECT_DISFIELD, placePicks.toArray(new int[0][]));
            placePicks.clear();
        }
    }

    private static String key(int seat, int loc, int seq) { return seat + ":" + loc + ":" + seq; }
    private Msg picksFor; private java.util.Map<String, Integer> picks = java.util.Map.of();
    /** Cards to choose that all lie on the field or in your hand: chosen right there (card -> its number in the question). */
    private java.util.Map<String, Integer> boardPick(DuelSession.Snapshot s) {
        Msg m = s.myPrompt() ? s.prompt() : null;
        if (m == picksFor) return picks;
        picksFor = m; picks = java.util.Map.of();
        if (m == null || m.type != Ocg.MSG_SELECT_CARD && m.type != Ocg.MSG_SELECT_TRIBUTE && m.type != Ocg.MSG_SELECT_SUM && m.type != Ocg.MSG_SELECT_UNSELECT_CARD) return picks;
        List<Msg.CardRef> all = new ArrayList<>(m.selects);
        if (m.unselects != null) all.addAll(m.unselects);
        java.util.Map<String, Integer> at = new java.util.HashMap<>();
        for (int i = 0; i < all.size(); i++) {
            Msg.CardRef r = all.get(i);
            int seat = seatOf(s, r.controller);
            boolean here = r.location == Ocg.HAND && seat == 0 || r.location == Ocg.MZONE || r.location == Ocg.SZONE && r.sequence <= 5;
            if (!here || at.put(key(seat, r.location, r.sequence), i) != null) return picks;
        }
        return picks = at;
    }
    private boolean chosen(DuelSession.Snapshot s, int i) { Msg m = s.prompt(); return m != null && (m.type == Ocg.MSG_SELECT_UNSELECT_CARD ? i >= m.selects.size() : picked.contains(i)); }

    /** Click on a card the question offers. */
    private void choose(DuelSession.Snapshot s, int i) {
        Msg m = s.prompt();
        if (m == null || fx.playing()) return;
        if (m.type == Ocg.MSG_SELECT_UNSELECT_CARD) { session.answer(Resp.unselect(i)); return; }
        int max = m.type == Ocg.MSG_SELECT_SUM ? m.selects.size() : Math.max(1, m.max);
        if (!picked.remove(i) && picked.size() < max) picked.add(i);
        if (m.type != Ocg.MSG_SELECT_SUM && m.min == max && picked.size() == max) confirm(m);
    }
    private void confirm(Msg m) {
        int[] a = picked.stream().mapToInt(Integer::intValue).toArray();
        picked.clear();
        session.answer(Resp.cards(m.type == Ocg.MSG_SELECT_CARD ? Ocg.R_SELECT_CARD : m.type == Ocg.MSG_SELECT_TRIBUTE ? Ocg.R_SELECT_TRIBUTE : Ocg.R_SELECT_SUM, a));
    }
    private boolean ready(Msg m) { return m.type == Ocg.MSG_SELECT_SUM ? !picked.isEmpty() : picked.size() >= m.min && picked.size() <= Math.max(1, m.max); }
    private String howMany(Msg m) {
        if (m.type == Ocg.MSG_SELECT_SUM) {
            int sum = 0;
            for (Msg.CardRef r : m.selectsMust) sum += r.amount & 0xffff;
            for (int i : picked) sum += m.selects.get(i).amount & 0xffff;
            return Tr.s("duelhub.q.sum", sum, m.amount & 0xffff);
        }
        return "(" + picked.size() + "/" + (m.min == m.max ? m.min : m.min + "-" + m.max) + ")";
    }

    /** The question as a bar above the board: the glowing cards themselves are the answers. */
    private void pickBar(GuiGraphics g, DuelSession.Snapshot s, Msg m, String hint) {
        boolean un = m.type == Ocg.MSG_SELECT_UNSELECT_CARD;
        String text = (hint.isEmpty() ? Tr.s(m.type == Ocg.MSG_SELECT_TRIBUTE ? "duelhub.q.tribute" : "duelhub.q.card") : hint) + "  " + (un ? "" : howMany(m)) + "  · " + Tr.s("duelhub.q.onBoard");
        boolean confirm = un ? m.canFinish : m.type == Ocg.MSG_SELECT_SUM || m.min != m.max, cancel = m.canCancel && !(un && m.canFinish);
        int bw = 56, w = Math.min(width - previewW - 20, font.width(text) + 16 + (confirm ? bw + 4 : 0) + (cancel ? bw + 4 : 0)), x = Math.max(previewW + 10, boardX + (colW * 8 - w) / 2), y = handY - 23;
        g.fill(x, y, x + w, y + 18, 0xF40F1A2B);
        outline(g, x, y, w, 18, GOLD);
        int bx = x + w;
        if (cancel) { bx -= bw + 2; button(g, bx, y + 2, bw, 14, Tr.s("gui.cancel"), () -> session.answer(un ? Resp.unselect(-1) : Resp.cards(Ocg.R_SELECT_CARD, null))); }
        if (confirm) { bx -= bw + 2; if (un) button(g, bx, y + 2, bw, 14, Tr.s("duelhub.q.finish"), () -> session.answer(Resp.unselect(-1))); else if (ready(m)) button(g, bx, y + 2, bw, 14, Tr.s("duelhub.q.confirm"), () -> confirm(m)); }
        g.drawString(font, clip(text, bx - x - 10), x + 7, y + 5, GOLD, false);
    }

    /** One line about what you can do now, or who is thinking. */
    private void guide(GuiGraphics g, DuelSession.Snapshot s, boolean waiting) {
        if (s.winner() >= 0 || s.replayPos() >= 0 || fx.playing()) return;
        Msg m = s.prompt();
        String t = null;
        if (!s.myPrompt()) t = session instanceof RemoteSession rs && rs.watch ? null : Tr.s("duelhub.ui.thinking", s.players()[1].name());
        else if (waiting) t = null;
        else if (m.type == Ocg.MSG_SELECT_IDLECMD) t = Tr.s(m.toBp ? "duelhub.ui.guideMainBp" : "duelhub.ui.guideMain");
        else if (m.type == Ocg.MSG_SELECT_BATTLECMD) t = Tr.s(m.attacks.isEmpty() ? "duelhub.ui.guideNoAttack" : "duelhub.ui.guideBattle");
        if (t == null) return;
        int w = Math.min(width - previewW - 16, font.width(t) + 14), x = Math.max(previewW + 10, boardX + (colW * 8 - w) / 2), y = handY - 20;
        g.fill(x, y, x + w, y + 13, 0xB00F1A2B);
        g.drawCenteredString(font, clip(t, w - 8), x + w / 2, y + 3, s.myPrompt() ? GOLD : MUTED);
    }

    /** The engine's question, as a panel over the board. */
    private void drawPrompt(GuiGraphics g, DuelSession.Snapshot s, int mx, int my) {
        Msg m = s.prompt();
        String hint = s.selectHint() != 0 ? strings.describe(s.selectHint(), db) : "";
        if (!boardPick(s).isEmpty()) { pickBar(g, s, m, hint); return; }
        switch (m.type) {
            case Ocg.MSG_SELECT_IDLECMD, Ocg.MSG_SELECT_BATTLECMD -> phaseBar(g, m);
            case Ocg.MSG_SELECT_PLACE, Ocg.MSG_SELECT_DISFIELD -> banner(g, Tr.t("duelhub.q.place", Math.max(1, m.count)).getString(), true);
            case Ocg.MSG_SELECT_EFFECTYN, Ocg.MSG_SELECT_YESNO -> {
                String q = strings.describe(m.description, db);
                if (m.type == Ocg.MSG_SELECT_EFFECTYN && m.code != 0) { q = db.name(m.code) + ": " + q; askPreview(m, m.code); }
                int[] p = panel(g, q, 2);
                int t = m.type == Ocg.MSG_SELECT_EFFECTYN ? Ocg.R_SELECT_EFFECTYN : Ocg.R_SELECT_YESNO;
                button(g, p[0], p[1], p[2] / 2 - 2, 16, Tr.t("gui.yes").getString(), () -> session.answer(Resp.yesNo(t, true)));
                button(g, p[0] + p[2] / 2 + 2, p[1], p[2] / 2 - 2, 16, Tr.t("gui.no").getString(), () -> session.answer(Resp.yesNo(t, false)));
            }
            case Ocg.MSG_SELECT_OPTION -> {
                int[] p = panel(g, hint.isEmpty() ? Tr.t("duelhub.q.option").getString() : hint, m.options.length + 1);
                for (int i = 0; i < m.options.length; i++) { int k = i; button(g, p[0], p[1] + i * 18, p[2], 16, clip(strings.describe(m.options[i], db), p[2] - 8), () -> session.answer(Resp.option(k))); }
                autoButton(g, p[0], p[1] + m.options.length * 18, p[2]);
            }
            case Ocg.MSG_SELECT_CHAIN -> {
                int[] p = panel(g, chainTitle(s, m), m.selects.size() + (m.forced ? 0 : 1));
                for (int i = 0; i < m.selects.size(); i++) {
                    Msg.CardRef r = m.selects.get(i); int k = i;
                    button(g, p[0], p[1] + i * 18, p[2], 16, clip(db.name(r.code) + (r.description != 0 ? " — " + strings.describe(r.description, db) : ""), p[2] - 8), () -> session.answer(Resp.chain(k)));
                    hover(p[0], p[1] + i * 18, p[2], 16, r);
                }
                if (!m.forced) button(g, p[0], p[1] + m.selects.size() * 18, p[2], 16, Tr.t("duelhub.q.pass").getString(), () -> session.answer(Resp.chain(-1)));
            }
            case Ocg.MSG_SELECT_CARD, Ocg.MSG_SELECT_TRIBUTE, Ocg.MSG_SELECT_SUM -> cardPicker(g, s, m, hint);
            case Ocg.MSG_SELECT_UNSELECT_CARD -> {
                List<Msg.CardRef> all = new ArrayList<>(m.selects); all.addAll(m.unselects);
                int[] p = panel(g, hint.isEmpty() ? Tr.t("duelhub.q.card").getString() : hint, 0);
                int y = thumbs(g, all, p, i -> session.answer(Resp.unselect(i)), m.selects.size());
                if (m.canFinish || m.canCancel) button(g, p[0], y, p[2] / 2 - 2, 16, Tr.t(m.canFinish ? "duelhub.q.finish" : "gui.cancel").getString(), () -> session.answer(Resp.unselect(-1)));
                autoButton(g, p[0] + p[2] / 2 + 2, y, p[2] / 2 - 2);
            }
            case Ocg.MSG_SELECT_POSITION -> {
                int[][] opts = {{Ocg.FACEUP_ATTACK, 0}, {Ocg.FACEDOWN_ATTACK, 1}, {Ocg.FACEUP_DEFENSE, 2}, {Ocg.FACEDOWN_DEFENSE, 3}};
                List<int[]> ok = new ArrayList<>();
                for (int[] o : opts) if ((m.positions & o[0]) != 0) ok.add(o);
                int[] p = panel(g, db.name(m.code) + ": " + Tr.t("duelhub.q.position").getString(), ok.size());
                for (int i = 0; i < ok.size(); i++) { int pos = ok.get(i)[0]; button(g, p[0], p[1] + i * 18, p[2], 16, Tr.t("duelhub.pos." + ok.get(i)[1]).getString(), () -> session.answer(Resp.position(pos))); }
            }
            case Ocg.MSG_SORT_CARD, Ocg.MSG_SORT_CHAIN -> { // click the cards in the order you want
                List<Integer> order = new ArrayList<>(picked);
                int[] p = panel(g, Tr.s(m.type == Ocg.MSG_SORT_CHAIN ? "duelhub.q.sortChain" : "duelhub.q.sort"), 0);
                int y = thumbs(g, m.selects, p, i -> { if (!picked.remove(i)) picked.add(i); }, m.selects.size());
                int tw = Math.min(cw, 46), th = tw * 86 / 59, per = Math.max(1, (p[2] + 4) / (tw + 4));
                for (int i = 0; i < order.size(); i++) { int c = order.get(i); badge(g, p[0] + (c % per) * (tw + 4), p[1] + (c / per) * (th + 4), tw, th, i + 1); }
                boolean done = order.size() == m.selects.size() && !order.isEmpty();
                button(g, p[0], y, p[2] / 2 - 2, 16, Tr.s(done ? "duelhub.q.confirm" : "duelhub.q.keepOrder"), () -> {
                    if (!done) { session.answer(Resp.sort(null)); return; }
                    int[] at = new int[order.size()];
                    for (int i = 0; i < at.length; i++) at[order.get(i)] = i;
                    picked.clear();
                    session.answer(Resp.sort(at));
                });
                if (!order.isEmpty()) button(g, p[0] + p[2] / 2 + 2, y, p[2] / 2 - 2, 16, Tr.s("duelhub.q.resort"), picked::clear);
            }
            case Ocg.MSG_SELECT_COUNTER -> {
                int sum = 0; for (int i = 0; i < m.selects.size(); i++) sum += counts[i];
                int[] p = panel(g, Tr.s("duelhub.q.counter", m.count, sum), m.selects.size() + 1);
                for (int i = 0; i < Math.min(counts.length, m.selects.size()); i++) {
                    int k = i, y = p[1] + i * 18, total = sum;
                    Msg.CardRef r = m.selects.get(i);
                    g.drawString(font, clip(db.name(r.code) + " (" + r.count + ")", p[2] - 70), p[0] + 2, y + 4, TEXT, false);
                    button(g, p[0] + p[2] - 62, y, 16, 16, "−", () -> counts[k] = Math.max(0, counts[k] - 1));
                    g.drawCenteredString(font, Integer.toString(counts[i]), p[0] + p[2] - 31, y + 4, GOLD);
                    button(g, p[0] + p[2] - 16, y, 16, 16, "+", () -> { if (counts[k] < r.count && total < m.count) counts[k]++; });
                }
                if (sum == m.count) button(g, p[0], p[1] + m.selects.size() * 18, p[2], 16, Tr.s("duelhub.q.confirm"), () -> session.answer(Resp.counters(java.util.Arrays.copyOf(counts, m.selects.size()))));
            }
            case Ocg.MSG_ANNOUNCE_RACE, Ocg.MSG_ANNOUNCE_ATTRIB -> {
                boolean race = m.type == Ocg.MSG_ANNOUNCE_RACE;
                List<Integer> bits = new ArrayList<>();
                for (int i = 0; i < (race ? 26 : 7); i++) if ((m.hint & (1L << i)) != 0) bits.add(i);
                int rows = (bits.size() + 2) / 3;
                int[] p = panel(g, Tr.s(race ? "duelhub.q.race" : "duelhub.q.attribute", m.count), rows);
                for (int i = 0; i < bits.size(); i++) {
                    int b = bits.get(i), bw = (p[2] - 4) / 3, x = p[0] + (i % 3) * (bw + 2), y = p[1] + (i / 3) * 18;
                    button(g, x, y, bw, 16, clip(race ? com.duelhub.data.CardSearch.race(1L << b) : com.duelhub.data.CardSearch.attribute(1 << b), bw - 4), () -> {
                        if (!picked.remove(b)) picked.add(b);
                        if (picked.size() < Math.max(1, m.count)) return;
                        long v = 0; for (int k : picked) v |= 1L << k;
                        picked.clear();
                        session.answer(race ? Resp.race(v) : Resp.attribute((int) v));
                    });
                    if (picked.contains(b)) outline(g, x, y, bw, 16, PICK);
                }
            }
            case Ocg.MSG_ANNOUNCE_CARD -> {
                int[] p = panel(g, Tr.s("duelhub.q.announceCard"), 9);
                announce.visible = true;
                announce.setX(p[0]); announce.setY(p[1]); announce.setWidth(p[2] - 64);
                if (getFocused() != announce) { setFocused(announce); announce.setFocused(true); }
                autoButton(g, p[0] + p[2] - 60, p[1], 60);
                for (int i = 0; i < announceFound.size(); i++) { CardDb.Card c = announceFound.get(i); button(g, p[0], p[1] + 18 + i * 18, p[2], 16, clip(c.name, p[2] - 8), () -> session.answer(Resp.announceCard(c.code))); }
            }
            case Ocg.MSG_ROCK_PAPER_SCISSORS -> {
                int[] p = panel(g, Tr.t("duelhub.q.rps").getString(), 3);
                for (int i = 1; i <= 3; i++) { int v = i; button(g, p[0], p[1] + (i - 1) * 18, p[2], 16, Tr.t("duelhub.rps." + i).getString(), () -> session.answer(Resp.rps(v))); }
            }
            case Ocg.MSG_ANNOUNCE_NUMBER -> {
                int[] p = panel(g, hint.isEmpty() ? Tr.t("duelhub.q.number").getString() : hint, Math.min(8, m.options.length));
                for (int i = 0; i < Math.min(8, m.options.length); i++) { int k = i; button(g, p[0], p[1] + i * 18, p[2], 16, Long.toString(m.options[i]), () -> session.answer(Resp.number(k))); }
            }
            default -> { // anything else (counters, declaring a card / type / attribute): the AI answers on request
                int[] p = panel(g, (hint.isEmpty() ? Tr.t("duelhub.q.other").getString() : hint), 1);
                autoButton(g, p[0], p[1], p[2]);
            }
        }
        if (s.retry()) g.drawCenteredString(font, Tr.t("duelhub.q.retry"), boardX + colW * 4, rowY(2) - 10, RED);
    }

    private void cardPicker(GuiGraphics g, DuelSession.Snapshot s, Msg m, String hint) {
        String title = (hint.isEmpty() ? Tr.s("duelhub.q.card") : hint) + "  " + howMany(m);
        int[] p = panel(g, title, 0);
        int y = thumbs(g, m.selects, p, i -> choose(s, i), m.selects.size());
        int third = (p[2] - 4) / 3;
        if (ready(m)) button(g, p[0], y, third, 16, Tr.s("duelhub.q.confirm"), () -> confirm(m));
        if (m.canCancel) button(g, p[0] + third + 2, y, third, 16, Tr.t("gui.cancel").getString(), () -> session.answer(Resp.cards(Ocg.R_SELECT_CARD, null)));
        autoButton(g, p[0] + 2 * (third + 2), y, third);
    }

    private interface IntAction { void run(int i); }
    /** Card pictures in rows; returns the y below them. */
    private int thumbs(GuiGraphics g, List<Msg.CardRef> cards, int[] p, IntAction click, int selectable) {
        int tw = Math.min(cw, 46), th = tw * 86 / 59, per = Math.max(1, (p[2] + 4) / (tw + 4));
        int x0 = p[0], y = p[1];
        for (int i = 0; i < cards.size(); i++) {
            Msg.CardRef r = cards.get(i);
            int x = x0 + (i % per) * (tw + 4), yy = y + (i / per) * (th + 4);
            DuelSession.CardView v = view(r);
            drawCard(g, v, x, yy, tw, th, false);
            if (picked.contains(i) || i >= selectable) outline(g, x, yy, tw, th, i >= selectable ? MUTED : PICK);
            int k = i;
            hits.add(new Hit(x, yy, tw, th, () -> click.run(k), v));
        }
        return y + ((cards.size() + per - 1) / per) * (th + 4) + 2;
    }

    private void phaseBar(GuiGraphics g, Msg m) {
        int x = boardX + colW * 8 - 64, y = rowY(2) + ch / 2 - 22;
        if (m.type == Ocg.MSG_SELECT_IDLECMD) {
            if (m.toBp) button(g, x, y, 60, 14, "BP", () -> session.answer(Resp.idle(Ocg.IDLE_TO_BP, 0)));
            if (m.toEp) button(g, x, y + 16, 60, 14, "EP", () -> session.answer(Resp.idle(Ocg.IDLE_TO_EP, 0)));
        } else {
            if (m.toM2) button(g, x, y, 60, 14, "M2", () -> session.answer(Resp.battle(Ocg.BATTLE_TO_M2, 0)));
            if (m.toEp) button(g, x, y + 16, 60, 14, "EP", () -> session.answer(Resp.battle(Ocg.BATTLE_TO_EP, 0)));
        }
    }

    private void autoButton(GuiGraphics g, int x, int y, int w) { button(g, x, y, w, 16, Tr.t("duelhub.q.auto").getString(), session::auto); }

    /** What you would be answering to: the chain so far, or what the opponent just did. */
    private String chainTitle(DuelSession.Snapshot s, Msg m) {
        if (m.forced) return Tr.s("duelhub.q.chainForced");
        if (!s.chain().isEmpty()) return Tr.s("duelhub.q.chainOn", s.chain().size(), db.name(s.chain().get(s.chain().size() - 1)[0]));
        Duel.Event e = ChainMode.lastByOpponent(session, s);
        return e == null ? Tr.s("duelhub.q.chain") : Tr.s("duelhub.q.chainAfter." + e.kind(), s.players()[1].name(), e.code() == 0 ? "" : db.name(e.code()));
    }
    private Msg askedPreview;
    private void askPreview(Msg m, int code) { if (askedPreview != m) { askedPreview = m; showPreview(code); } }
    /** Pointing at an answer shows its card (the click stays with the button under it). */
    private void hover(int x, int y, int w, int h, Msg.CardRef r) {
        Hit b = hits.remove(hits.size() - 1);
        hits.add(new Hit(b.x(), b.y(), b.w(), b.h(), b.click(), view(r)));
    }
    private static DuelSession.CardView view(Msg.CardRef r) { return new DuelSession.CardView(r.code, Ocg.FACEUP_ATTACK, false, 0, 0, 0, 0, 0, 0, 0, 0, 0, r.sequence, 0); }

    /** A centred panel with a title; returns [x, y of the first row, inner width]. */
    private int[] panel(GuiGraphics g, String title, int rows) {
        int w = Math.min(320, colW * 6), x = boardX + (colW * 8 - w) / 2;
        List<FormattedCharSequence> lines = font.split(Component.literal(title), w - 12);
        int body = rows > 0 ? rows * 18 : (Math.min(cw, 46) * 86 / 59 + 4) * 2 + 20;
        int h = 10 + lines.size() * 10 + body + 6, y = table() != null ? 22 : Math.max(4, rowY(2) + ch / 2 - h / 2); // at the table: leave the field in view
        g.fill(x, y, x + w, y + h, PANEL);
        outline(g, x, y, w, h, GOLD);
        int ty = y + 6;
        for (FormattedCharSequence l : lines) { g.drawString(font, l, x + 6, ty, GOLD, false); ty += 10; }
        return new int[]{x + 6, ty + 4, w - 12};
    }

    private void banner(GuiGraphics g, String text, boolean withAuto) {
        int w = font.width(text) + 16, x = Math.max(previewW + 10, boardX + (colW * 8 - w - 64) / 2), y = handY - 21;
        g.fill(x, y, x + w, y + 14, PANEL);
        g.drawString(font, text, x + 8, y + 3, GOLD, false);
        if (withAuto) autoButton(g, x + w + 4, y - 1, 60);
    }

    private void button(GuiGraphics g, int x, int y, int w, int h, String label, Runnable click) {
        g.fill(x, y, x + w, y + h, 0xFF1F2B3D);
        outline(g, x, y, w, h, 0xFF46607F);
        g.drawCenteredString(font, label, x + w / 2, y + (h - 8) / 2, TEXT);
        hits.add(new Hit(x, y, w, h, click, null));
    }

    // ---------------------------------------------------------------- events

    /** Where DuelFx finds things: the board's cells (on the table: as they appear in the world). */
    private final class FxBoard implements DuelFx.Board {
        @Override public int[] place(Msg.Loc l) {
            if (l == null) return null;
            boolean me = l.controller() == 0;
            int mRow = me ? 3 : 1, sRow = me ? 4 : 0, q = l.sequence();
            return switch (l.location()) {
                case Ocg.MZONE -> q >= 5 ? cell((q == 5) == me ? 2 : 4, 2) : cell(me ? 1 + q : 5 - q, mRow);
                case Ocg.SZONE -> q == 5 ? cell(me ? 0 : 6, mRow) : cell(me ? 1 + Math.min(q, 4) : 5 - Math.min(q, 4), sRow);
                case Ocg.GRAVE -> cell(me ? 6 : 0, mRow);
                case Ocg.REMOVED -> cell(me ? 7 : -1, mRow);
                case Ocg.EXTRA -> cell(me ? 0 : 6, sRow);
                case Ocg.DECK -> cell(me ? 6 : 0, sRow);
                case Ocg.HAND -> {
                    if (me) yield new int[]{boardX + (colW * 8 - cw) / 2, handY, cw, ch};
                    var t = table();
                    if (t == null) yield new int[]{boardX + (colW * 8 - cw) / 2, 2, cw * 6 / 10, ch * 6 / 10};
                    float[] at = TableProjector.project(t.at(tableSide(), 0, 1.06, 0.25));
                    yield at == null ? null : new int[]{(int) at[0] - cw / 4, (int) at[1] - ch / 4, cw / 2, ch / 2};
                }
                default -> null;
            };
        }
        @Override public int[] lp(int seat) { return lpBox[seat & 1]; }
        @Override public int[] middle() { return new int[]{boardX + colW * 4, table() != null ? height / 2 : rowY(2) + ch / 2, height}; }
        @Override public int captionY() { return handY - 22; }
        @Override public String name(int seat) { return seat == 0 && !hotseat && snap.replayPos() < 0 && !(session instanceof RemoteSession rs && rs.watch) ? Tr.s("duelhub.fx.you") : snap.players()[seat & 1].name(); }
        @Override public String card(int code) { return db.name(code); }
    }

    private void replayBar(GuiGraphics g, DuelSession.Snapshot s) {
        if (playing && !session.busy() && !fx.playing() && System.currentTimeMillis() > nextStepAt) {
            if (s.replayPos() >= s.replayTotal()) playing = false;
            else { session.replayGoTo(s.replayPos() + 1); nextStepAt = System.currentTimeMillis() + 600; }
        }
        int w = 30, y = height - 18, x = boardX + (colW * 8 - (w + 2) * 6 - 90) / 2;
        g.fill(x - 4, y - 3, x + (w + 2) * 6 + 94, y + 17, PANEL);
        button(g, x, y, w, 14, "|<", () -> { playing = false; session.replayGoTo(0); });
        button(g, x + (w + 2), y, w, 14, "<", () -> { playing = false; session.replayGoTo(s.replayPos() - 1); });
        button(g, x + 2 * (w + 2), y, w, 14, playing ? "||" : "▶", () -> { if (!playing && s.replayPos() >= s.replayTotal()) session.replayGoTo(0); playing = !playing; });
        button(g, x + 3 * (w + 2), y, w, 14, ">", () -> { playing = false; session.replayGoTo(s.replayPos() + 1); });
        button(g, x + 4 * (w + 2), y, w, 14, ">|", () -> { playing = false; session.replayGoTo(s.replayTotal()); });
        button(g, x + 5 * (w + 2), y, w, 14, "⇅", session::replaySwapSide);
        g.drawString(font, Tr.t("duelhub.replay.pos", s.replayPos(), s.replayTotal(), s.turn()), x + 6 * (w + 2) + 4, y + 3, TEXT, false);
    }

    private void record(DuelSession.Snapshot s) {
        recorded = true;
        com.duelhub.data.HistoryStore.Entry e = new com.duelhub.data.HistoryStore.Entry();
        e.at = System.currentTimeMillis();
        e.result = s.winner() == 2 ? "draw" : s.winner() == 0 ? "win" : "lose";
        e.turns = s.turn();
        e.opponent = s.players()[1].name(); e.deck = myDeck; e.level = level;
        com.duelhub.engine.ReplayData r = session.finished();
        if (!online) r.mySeat = 0;
        r.opponent = e.opponent; r.myDeck = myDeck; r.level = level;
        ClientData.history().add(e, r);
    }

    private void drawEnd(GuiGraphics g, DuelSession.Snapshot s) {
        if (s.replayPos() >= 0) return; // a replay just shows the end
        if (session instanceof RemoteSession rs) {
            String t = rs.watch ? (s.winner() == 2 ? Tr.t("duelhub.end.draw").getString() : Tr.t("duelhub.net.wins", s.players()[s.winner() == 0 ? 0 : 1].name()).getString())
                    : s.winner() == 2 ? Tr.t("duelhub.end.draw").getString() : s.winner() == 0 ? Tr.t("duelhub.end.win").getString() : Tr.t("duelhub.end.lose").getString();
            int[] p = panel(g, t, rs.watch ? 1 : 3);
            if (!rs.watch) {
                button(g, p[0], p[1], p[2], 16, Tr.t(rs.rematchSent() ? "duelhub.net.rematchWaiting" : rs.rematchAsked ? "duelhub.net.rematchAccept" : "duelhub.net.rematch").getString(), rs::rematch);
                button(g, p[0], p[1] + 18, p[2], 16, Tr.t("duelhub.end.replay").getString(), () -> { com.duelhub.engine.ReplayData r = session.finished(); if (r != null) minecraft.setScreen(new DuelScreen(r)); });
                button(g, p[0], p[1] + 36, p[2], 16, Tr.t("duelhub.ui.leave").getString(), () -> minecraft.setScreen(new DuelMenuScreen()));
            } else button(g, p[0], p[1], p[2], 16, Tr.t("duelhub.ui.leave").getString(), () -> { rs.unwatch(); minecraft.setScreen(new DuelMenuScreen()); });
            return;
        }
        String t = s.winner() == 2 ? Tr.t("duelhub.end.draw").getString() : hotseat ? Tr.s("duelhub.net.wins", s.players()[s.winner()].name()) : s.winner() == 0 ? Tr.t("duelhub.end.win").getString() : Tr.t("duelhub.end.lose").getString();
        int[] p = panel(g, t, 2);
        button(g, p[0], p[1], p[2], 16, Tr.t("duelhub.end.again").getString(), () -> minecraft.setScreen(new DuelMenuScreen()));
        button(g, p[0], p[1] + 18, p[2], 16, Tr.t("duelhub.end.replay").getString(), () -> { com.duelhub.engine.ReplayData r = session.finished(); if (r != null) minecraft.setScreen(new DuelScreen(r)); });
    }

    private void drawLog(GuiGraphics g, DuelSession.Snapshot s) {
        int w = 200, x = width - w - 4, y = 22, h = Math.min(height - 30, 12 + 10 * Math.min(30, s.log().size()));
        g.fill(x, y, x + w, y + h, PANEL);
        for (int i = 0; i < Math.min(30, s.log().size()); i++) g.drawString(font, clip(s.log().get(i), w - 8), x + 4, y + 4 + i * 10, i == 0 ? TEXT : MUTED, false);
    }

    private void drawTopButtons(GuiGraphics g) {
        button(g, width - 168, 4, 52, 14, Tr.s("duelhub.ui.settings"), () -> showSettings = !showSettings);
        button(g, width - 112, 4, 52, 14, Tr.t("duelhub.ui.log").getString(), () -> showLog = !showLog);
        boolean watcher = session instanceof RemoteSession rs && rs.watch;
        button(g, width - 56, 4, 52, 14, Tr.t(watcher ? "duelhub.net.stopWatching" : "duelhub.ui.leave").getString(), () -> {
            if (watcher) ((RemoteSession) session).unwatch();
            else if (online && snap != null && snap.winner() < 0) session.concede();
            minecraft.setScreen(isReplayScreen() ? new HistoryScreen() : new DuelMenuScreen());
        });
        if (session instanceof RemoteSession rt && !rt.watch && rt.table != null)
            button(g, width - 224, 4, 52, 14, Tr.t(tableView ? "duelhub.table.view2d" : "duelhub.table.view3d").getString(), () -> tableView = !tableView);
        if (watcher) {
            button(g, width - 224, 4, 52, 14, "⇅", ((RemoteSession) session)::watchSide);
            g.drawString(font, Tr.t("duelhub.net.watching"), boardX, 2, GOLD, false);
        }
        if (session instanceof RemoteSession rs2 && rs2.banlist != null) g.drawString(font, Tr.t("duelhub.net.banlistTag", rs2.banlist), boardX + colW * 4, 2, MUTED, false);
    }

    /** Chain, sound, animation speed, language: remembered for every duel. */
    private void drawSettings(GuiGraphics g) {
        ClientSettings c = ClientSettings.get();
        int w = 170, x = width - w - 4, y = 22;
        g.fill(x, y, x + w, y + 76, 0xFA0F1A2B);
        outline(g, x, y, w, 76, GOLD);
        hits.add(new Hit(x, y, w, 76, () -> {}, null));
        button(g, x + 4, y + 4, w - 8, 15, Tr.s("duelhub.set.chain", Tr.s("duelhub.set.chain." + c.chain.name().toLowerCase(java.util.Locale.ROOT))), c::nextChain);
        button(g, x + 4, y + 22, w - 8, 15, Tr.s("duelhub.set.sound", c.volume <= 0 ? Tr.s("duelhub.set.off") : Math.round(c.volume * 100) + "%"), c::nextVolume);
        button(g, x + 4, y + 40, w - 8, 15, Tr.s("duelhub.set.speed", Tr.s("duelhub.set.speed." + c.speedKey())), c::nextSpeed);
        button(g, x + 4, y + 58, w - 8, 15, "ไทย / EN: " + (Strings.thai ? "ไทย" : "EN"), () -> { ClientSettings.toggleThai(); int p = previewCode; previewCode = -1; showPreview(p); });
    }

    // ---------------------------------------------------------------- preview

    private void showPreview(int code) {
        if (code == previewCode || code <= 0) return;
        previewCode = code; previewScroll = 0;
        CardDb.Card c = db.get(code);
        String head = c == null ? "" : c.isMonster() ? (c.type & Ocg.TYPE_LINK) != 0 ? "LINK-" + c.level() + "  ATK " + c.atk : "Lv " + c.level() + "  ATK " + c.atk + " / DEF " + c.def : "";
        String text = (c == null ? "" : c.name + "\n" + (head.isEmpty() ? "" : head + "\n") + "\n" + c.text(Strings.thai));
        previewLines = font.split(Component.literal(text), previewW - 10);
    }

    private void drawPreview(GuiGraphics g, int mx, int my) {
        for (int i = hits.size() - 1; i >= 0; i--) { Hit h = hits.get(i); if (h.card() != null && h.in(mx, my) && h.card().code() != 0) { showPreview(h.card().code()); break; } }
        if (previewCode <= 0 && table() != null) return; // nothing to show yet: leave the table in view
        g.fill(0, 0, previewW + 6, height, minecraft.level != null ? 0xC00C1424 : 0xF00C1424);
        if (previewCode <= 0) { g.drawWordWrap(font, Tr.t("duelhub.ui.hover"), 6, 8, previewW - 6, MUTED); return; }
        int iw = previewW - 8, ih = iw * 86 / 59;
        ResourceLocation big = images.get(previewCode, CardImages.Size.BIG);
        if (big == null) big = images.get(previewCode, CardImages.Size.SMALL);
        if (big != null) g.blit(big, 4, 4, iw, ih, 0, 0, big.getPath().contains("big") ? 421 : 168, big.getPath().contains("big") ? 614 : 246, big.getPath().contains("big") ? 421 : 168, big.getPath().contains("big") ? 614 : 246);
        else g.fill(4, 4, 4 + iw, 4 + ih, 0xFF2A3550);
        int y = 8 + ih, visible = (height - y - 4) / 10;
        g.enableScissor(0, y, previewW + 6, height);
        for (int i = previewScroll; i < previewLines.size() && i < previewScroll + visible + 1; i++) g.drawString(font, previewLines.get(i), 5, y + (i - previewScroll) * 10, i == 0 ? GOLD : TEXT, false);
        g.disableScissor();
    }

    // ---------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (announce.visible && announce.mouseClicked(mx, my, button)) return true;
        if (button != 0 || session.busy()) return super.mouseClicked(mx, my, button);
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (h.in(mx, my)) { h.click().run(); return true; }
        }
        menuCard = null;
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double sx, double sy) {
        if (pile != null && mx > previewW + 6) { pileScroll -= (int) Math.signum(sy); return true; }
        if (mx < previewW + 6) { previewScroll = Math.max(0, Math.min(Math.max(0, previewLines.size() - 4), previewScroll - (int) Math.signum(sy) * 2)); return true; }
        return super.mouseScrolled(mx, my, sx, sy);
    }

    private String clip(String s, int w) { return font.width(s) <= w ? s : font.plainSubstrByWidth(s, w - font.width("…")) + "…"; }

    private boolean isReplayScreen() { return snap != null && snap.replayPos() >= 0; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void removed() {
        if (hidGui) restoreView();
        if (!online) session.close();
    }

    /** For the test driver. */
    void drive(String what) {
        switch (what) {
            case "grave" -> pile = new int[]{0, Ocg.GRAVE};
            case "extra" -> pile = new int[]{0, Ocg.EXTRA};
            case "settings" -> showSettings = !showSettings;
            case "draw" -> fx.drawNow();
            case "flat" -> tableView = !tableView;
            default -> pile = null;
        }
    }

    private void restoreView() {
        minecraft.options.hideGui = hidGuiBefore;
        minecraft.options.setCameraType(cameraBefore);
        hidGui = false;
    }
}
