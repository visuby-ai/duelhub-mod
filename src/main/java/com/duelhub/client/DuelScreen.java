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

import java.util.ArrayDeque;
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
    private final ArrayDeque<Duel.Event> fxQueue = new ArrayDeque<>();
    private Duel.Event fxNow;
    private long fxStart;
    private int fxSeen;

    // answering
    private DuelSession.CardView menuCard; // card whose action menu is open
    private final Set<Integer> picked = new LinkedHashSet<>();
    private final List<int[]> placePicks = new ArrayList<>();
    private Msg pickFor;
    private boolean showLog;

    // history / replays
    private final String myDeck, level;
    private boolean recorded, playing;
    private long nextStepAt, startedAt;
    private int lastPos = -1;
    private String startBanner;

    private final int[] faces = {0, 0};
    private final String[] frames = {"gold", "silver"};

    public DuelScreen(Duel.Config cfg, String myDeck, String level, int opponentFace) {
        super(Component.translatable("duelhub.menu.title"));
        this.session = new DuelSession(ClientData.data(), cfg);
        this.online = false;
        this.myDeck = myDeck; this.level = level;
        com.duelhub.data.ProfileStore.Profile me = ClientData.profile().get();
        faces[0] = me.avatar; frames[0] = ProfileScreen.unlockedFrames().contains(me.frame) ? me.frame : "gold"; faces[1] = opponentFace;
        this.startBanner = Component.translatable(cfg.firstPlayer == 0 ? "duelhub.duel.youFirst" : "duelhub.duel.youSecond").getString();
        this.startedAt = System.currentTimeMillis();
    }

    /** Watch a saved duel. */
    public DuelScreen(com.duelhub.engine.ReplayData replay) {
        super(Component.translatable("duelhub.replay.title"));
        this.session = new DuelSession(ClientData.data(), replay);
        this.online = false;
        this.myDeck = null; this.level = null; this.recorded = true;
    }

    /** A duel against another player on this server. */
    public DuelScreen(RemoteSession remote) {
        super(Component.translatable("duelhub.menu.title"));
        this.session = remote;
        this.online = true;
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
    }

    private int zx(int col) { return boardX + col * colW; }

    // ---------------------------------------------------------------- the table in the world

    /** Show the duel on the table in the world (when it is played at one); false: the flat board. */
    private static boolean tableView = true;
    private boolean hidGui, hidGuiBefore;
    private net.minecraft.client.CameraType cameraBefore;
    /** The table this duel is played at, when you are one of its players and table view is on. */
    private com.duelhub.block.TableLayout table() {
        return tableView && session instanceof RemoteSession rs && !rs.watch && rs.table != null ? rs.table : null;
    }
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
            if (s.replayPos() >= 0 && (jump || s.replayPos() < lastPos)) { fxQueue.clear(); fxNow = null; fxSeen = 0; }
            for (Duel.Event e : s.feed()) if (e.n() > fxSeen) { if (!jump) fxQueue.add(e); fxSeen = e.n(); }
            lastPos = s.replayPos();
            if (snap == null) { fxQueue.clear(); } // the opening draws need no show
            if (!recorded && s.winner() >= 0 && session.finished() != null && !(session instanceof RemoteSession rw && rw.watch)) record(s);
            if (s.prompt() != pickFor) { picked.clear(); placePicks.clear(); pickFor = s.prompt(); menuCard = null; }
            snap = s;
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        boolean t = table() != null;
        if (t != hidGui) { // the hotbar and crosshair would sit on the table
            if (t) {
                hidGuiBefore = minecraft.options.hideGui; minecraft.options.hideGui = true;
                cameraBefore = minecraft.options.getCameraType(); minecraft.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON); // the seat's view
                hidGui = true;
            } else restoreView();
        }
        if (t) return; // the world (and the table) shows through
        g.fill(0, 0, width, height, 0xFF0A0F18); // a plain backdrop: no world blur behind the table (cheaper)
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        images.tick();
        renderBackground(g, mx, my, pt);
        hits.clear();
        DuelSession.Snapshot s = snap;
        if (s == null || s.players() == null) {
            String msg = s != null && s.error() != null ? s.error() : Component.translatable("duelhub.duel.starting").getString();
            g.drawCenteredString(font, msg, width / 2, height / 2, s != null && s.error() != null ? RED : TEXT);
            return;
        }
        playFx();
        drawSide(g, s, 1);
        drawSide(g, s, 0);
        drawMiddle(g, s);
        drawHands(g, s);
        drawLp(g, s);
        boolean waiting = fxNow != null || !fxQueue.isEmpty() || session.busy();
        if (s.winner() >= 0) drawEnd(g, s);
        else if (s.myPrompt() && !waiting) drawPrompt(g, s, mx, my);
        if (menuCard != null && s.myPrompt() && !waiting) drawMenu(g, s);
        drawCaption(g);
        if (s.replayPos() >= 0) replayBar(g, s);
        else if (startBanner != null) {
            if (System.currentTimeMillis() - startedAt > 2500) startBanner = null;
            else { int w = font.width(startBanner) + 24, x = boardX + (colW * 8 - w) / 2, y = rowY(2) + ch / 2 - 30; g.fill(x, y, x + w, y + 18, 0xF0141E30); outline(g, x, y, w, 18, GOLD); g.drawCenteredString(font, startBanner, x + w / 2, y + 5, GOLD); }
        }
        if (s.canUndo() && fxNow == null && fxQueue.isEmpty() && !session.busy()) button(g, zx(0), rowY(2) + ch / 2 + 18, Math.min(110, colW * 2), 14, Component.translatable("duelhub.q.undo").getString(), session::undo);
        if (showLog) drawLog(g, s);
        drawPreview(g, mx, my);
        drawTopButtons(g);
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
        boolean rotate = loc == Ocg.MZONE && c.defense();
        if (flat) drawCard(g, c, x, y, cw, ch, rotate);
        if (actionsFor(s, c).size() > 0) outline(g, x, y, cw, ch, GLOW);
        if (loc == Ocg.MZONE && !c.faceDown() && c.code() != 0 && db.get(c.code()) != null && db.get(c.code()).isMonster()) {
            String stat = c.link() > 0 ? c.atk() + " L" + c.link() : c.atk() + "/" + c.def();
            int tw = font.width(stat);
            g.fill(x + cw / 2 - tw / 2 - 2, y + ch - 9, x + cw / 2 + tw / 2 + 2, y + ch + 1, 0xE0101826);
            g.drawString(font, stat, x + cw / 2 - tw / 2, y + ch - 8, c.atk() > c.baseAtk() ? GLOW : c.atk() < c.baseAtk() ? RED : TEXT, false);
        }
        if (!free) hits.add(new Hit(x, y, cw, ch, () -> openMenu(s, c), c));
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
            hits.add(new Hit(x, y, cw, ch, () -> {}, top));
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
        if (list != null && !list.isEmpty()) hits.add(new Hit(x, y, cw, ch, () -> {}, list.get(0)));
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
            boolean act = !actionsFor(s, c).isEmpty();
            drawCard(g, c, x, handY - (act ? 4 : 0), cw, ch, false);
            if (act) outline(g, x, handY - 4, cw, ch, GLOW);
            hits.add(new Hit(x, handY - 4, i == mine.size() - 1 ? cw : step, ch + 4, () -> openMenu(s, c), c));
        }
        int sw = cw * 6 / 10, sh = ch * 6 / 10, ostep = Math.min(sw + 2, 220 / Math.max(1, theirs.size()));
        int ox = boardX + (colW * 8 - (ostep * Math.max(0, theirs.size() - 1) + sw)) / 2;
        if (table() == null) for (int i = 0; i < theirs.size(); i++) g.blit(CardImages.BACK, ox + i * ostep, 2, sw, sh, 0, 0, 168, 246, 168, 246);
    }

    private void drawLp(GuiGraphics g, DuelSession.Snapshot s) {
        for (int seat = 0; seat < 2; seat++) {
            DuelSession.Side p = s.players()[seat];
            int x = boardX + colW * 8 + 6, y = seat == 0 ? rowY(3) + ch / 2 : rowY(1);
            if (x + 84 > width) x = width - 86;
            g.fill(x, y, x + 84, y + 26, PANEL);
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
        for (int i = 0; i < list.size(); i++) if (same(s, list.get(i), c)) out.add(new Object[]{Component.translatable(key).getString(), f.make(i)});
    }

    private String activateLabel(Msg.CardRef r) {
        String d = r.description != 0 ? strings.describe(r.description, db) : "";
        return Component.translatable("duelhub.act.activate").getString() + (d.isEmpty() || d.startsWith("#") ? "" : ": " + d);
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

    /** The engine's question, as a panel over the board. */
    private void drawPrompt(GuiGraphics g, DuelSession.Snapshot s, int mx, int my) {
        Msg m = s.prompt();
        String hint = s.selectHint() != 0 ? strings.describe(s.selectHint(), db) : "";
        switch (m.type) {
            case Ocg.MSG_SELECT_IDLECMD, Ocg.MSG_SELECT_BATTLECMD -> phaseBar(g, m);
            case Ocg.MSG_SELECT_PLACE, Ocg.MSG_SELECT_DISFIELD -> banner(g, Component.translatable("duelhub.q.place", Math.max(1, m.count)).getString(), true);
            case Ocg.MSG_SELECT_EFFECTYN, Ocg.MSG_SELECT_YESNO -> {
                String q = strings.describe(m.description, db);
                if (m.type == Ocg.MSG_SELECT_EFFECTYN && m.code != 0) q = db.name(m.code) + ": " + q;
                int[] p = panel(g, q, 2);
                int t = m.type == Ocg.MSG_SELECT_EFFECTYN ? Ocg.R_SELECT_EFFECTYN : Ocg.R_SELECT_YESNO;
                button(g, p[0], p[1], p[2] / 2 - 2, 16, Component.translatable("gui.yes").getString(), () -> session.answer(Resp.yesNo(t, true)));
                button(g, p[0] + p[2] / 2 + 2, p[1], p[2] / 2 - 2, 16, Component.translatable("gui.no").getString(), () -> session.answer(Resp.yesNo(t, false)));
            }
            case Ocg.MSG_SELECT_OPTION -> {
                int[] p = panel(g, hint.isEmpty() ? Component.translatable("duelhub.q.option").getString() : hint, m.options.length + 1);
                for (int i = 0; i < m.options.length; i++) { int k = i; button(g, p[0], p[1] + i * 18, p[2], 16, clip(strings.describe(m.options[i], db), p[2] - 8), () -> session.answer(Resp.option(k))); }
                autoButton(g, p[0], p[1] + m.options.length * 18, p[2]);
            }
            case Ocg.MSG_SELECT_CHAIN -> {
                int[] p = panel(g, Component.translatable("duelhub.q.chain").getString(), m.selects.size() + 1);
                for (int i = 0; i < m.selects.size(); i++) {
                    Msg.CardRef r = m.selects.get(i); int k = i;
                    button(g, p[0], p[1] + i * 18, p[2], 16, clip(db.name(r.code) + (r.description != 0 ? " — " + strings.describe(r.description, db) : ""), p[2] - 8), () -> session.answer(Resp.chain(k)));
                }
                if (!m.forced) button(g, p[0], p[1] + m.selects.size() * 18, p[2], 16, Component.translatable("duelhub.q.pass").getString(), () -> session.answer(Resp.chain(-1)));
            }
            case Ocg.MSG_SELECT_CARD, Ocg.MSG_SELECT_TRIBUTE, Ocg.MSG_SELECT_SUM -> cardPicker(g, s, m, hint);
            case Ocg.MSG_SELECT_UNSELECT_CARD -> {
                List<Msg.CardRef> all = new ArrayList<>(m.selects); all.addAll(m.unselects);
                int[] p = panel(g, hint.isEmpty() ? Component.translatable("duelhub.q.card").getString() : hint, 0);
                int y = thumbs(g, all, p, i -> session.answer(Resp.unselect(i < m.selects.size() ? i : -1)), m.selects.size());
                if (m.canFinish || m.canCancel) button(g, p[0], y, p[2] / 2 - 2, 16, Component.translatable(m.canFinish ? "duelhub.q.finish" : "gui.cancel").getString(), () -> session.answer(Resp.unselect(-1)));
                autoButton(g, p[0] + p[2] / 2 + 2, y, p[2] / 2 - 2);
            }
            case Ocg.MSG_SELECT_POSITION -> {
                int[][] opts = {{Ocg.FACEUP_ATTACK, 0}, {Ocg.FACEDOWN_ATTACK, 1}, {Ocg.FACEUP_DEFENSE, 2}, {Ocg.FACEDOWN_DEFENSE, 3}};
                List<int[]> ok = new ArrayList<>();
                for (int[] o : opts) if ((m.positions & o[0]) != 0) ok.add(o);
                int[] p = panel(g, db.name(m.code) + ": " + Component.translatable("duelhub.q.position").getString(), ok.size());
                for (int i = 0; i < ok.size(); i++) { int pos = ok.get(i)[0]; button(g, p[0], p[1] + i * 18, p[2], 16, Component.translatable("duelhub.pos." + ok.get(i)[1]).getString(), () -> session.answer(Resp.position(pos))); }
            }
            case Ocg.MSG_SORT_CARD, Ocg.MSG_SORT_CHAIN -> {
                int[] p = panel(g, Component.translatable("duelhub.q.sort").getString(), 1);
                button(g, p[0], p[1], p[2], 16, Component.translatable("duelhub.q.keepOrder").getString(), () -> session.answer(Resp.sort(null)));
            }
            case Ocg.MSG_ROCK_PAPER_SCISSORS -> {
                int[] p = panel(g, Component.translatable("duelhub.q.rps").getString(), 3);
                for (int i = 1; i <= 3; i++) { int v = i; button(g, p[0], p[1] + (i - 1) * 18, p[2], 16, Component.translatable("duelhub.rps." + i).getString(), () -> session.answer(Resp.rps(v))); }
            }
            case Ocg.MSG_ANNOUNCE_NUMBER -> {
                int[] p = panel(g, hint.isEmpty() ? Component.translatable("duelhub.q.number").getString() : hint, Math.min(8, m.options.length));
                for (int i = 0; i < Math.min(8, m.options.length); i++) { int k = i; button(g, p[0], p[1] + i * 18, p[2], 16, Long.toString(m.options[i]), () -> session.answer(Resp.number(k))); }
            }
            default -> { // anything else (counters, declaring a card / type / attribute): the AI answers on request
                int[] p = panel(g, (hint.isEmpty() ? Component.translatable("duelhub.q.other").getString() : hint), 1);
                autoButton(g, p[0], p[1], p[2]);
            }
        }
        if (s.retry()) g.drawCenteredString(font, Component.translatable("duelhub.q.retry"), boardX + colW * 4, rowY(2) - 10, RED);
    }

    private void cardPicker(GuiGraphics g, DuelSession.Snapshot s, Msg m, String hint) {
        int max = m.type == Ocg.MSG_SELECT_SUM ? m.selects.size() : Math.max(1, m.max), min = m.min;
        String title = (hint.isEmpty() ? Component.translatable("duelhub.q.card").getString() : hint) + "  (" + picked.size() + "/" + (min == max ? min : min + "-" + max) + ")";
        int[] p = panel(g, title, 0);
        int type = m.type == Ocg.MSG_SELECT_CARD ? Ocg.R_SELECT_CARD : m.type == Ocg.MSG_SELECT_TRIBUTE ? Ocg.R_SELECT_TRIBUTE : Ocg.R_SELECT_SUM;
        int y = thumbs(g, m.selects, p, i -> {
            if (!picked.remove(i) && picked.size() < max) picked.add(i);
            if (m.type != Ocg.MSG_SELECT_SUM && min == max && picked.size() == min) { int[] a = picked.stream().mapToInt(Integer::intValue).toArray(); picked.clear(); session.answer(Resp.cards(type, a)); }
        }, m.selects.size());
        int third = (p[2] - 4) / 3;
        boolean ready = m.type == Ocg.MSG_SELECT_SUM ? !picked.isEmpty() : picked.size() >= min && picked.size() <= max;
        if (ready) button(g, p[0], y, third, 16, Component.translatable("duelhub.q.confirm").getString(), () -> { int[] a = picked.stream().mapToInt(Integer::intValue).toArray(); picked.clear(); session.answer(Resp.cards(type, a)); });
        if (m.canCancel) button(g, p[0] + third + 2, y, third, 16, Component.translatable("gui.cancel").getString(), () -> session.answer(Resp.cards(type, null)));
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
            DuelSession.CardView v = new DuelSession.CardView(r.code, Ocg.FACEUP_ATTACK, false, 0, 0, 0, 0, 0, 0, 0, 0, r.location, r.sequence, 0);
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
        g.drawString(font, Component.translatable("duelhub.q.yourMove"), zx(0), rowY(2) + ch / 2 + 6, GOLD, false);
    }

    private void autoButton(GuiGraphics g, int x, int y, int w) { button(g, x, y, w, 16, Component.translatable("duelhub.q.auto").getString(), session::auto); }

    /** A centred panel with a title; returns [x, y of the first row, inner width]. */
    private int[] panel(GuiGraphics g, String title, int rows) {
        int w = Math.min(320, colW * 6), x = boardX + (colW * 8 - w) / 2;
        List<FormattedCharSequence> lines = font.split(Component.literal(title), w - 12);
        int body = rows > 0 ? rows * 18 : (Math.min(cw, 46) * 86 / 59 + 4) * 2 + 20;
        int h = 10 + lines.size() * 10 + body + 6, y = Math.max(4, rowY(2) + ch / 2 - h / 2);
        g.fill(x, y, x + w, y + h, PANEL);
        outline(g, x, y, w, h, GOLD);
        int ty = y + 6;
        for (FormattedCharSequence l : lines) { g.drawString(font, l, x + 6, ty, GOLD, false); ty += 10; }
        return new int[]{x + 6, ty + 4, w - 12};
    }

    private void banner(GuiGraphics g, String text, boolean withAuto) {
        int w = font.width(text) + 16, x = boardX + (colW * 8 - w) / 2, y = table() != null ? 22 : 2;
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

    private void playFx() {
        long now = System.currentTimeMillis();
        int per = fxQueue.size() > 6 ? 250 : 650; // catch up when a lot happened at once (the bot's turn)
        if (fxNow != null && now - fxStart > per) fxNow = null;
        if (fxNow == null && !fxQueue.isEmpty()) { fxNow = fxQueue.poll(); fxStart = now; while (fxNow != null && quiet(fxNow)) fxNow = fxQueue.poll(); }
    }
    private static boolean quiet(Duel.Event e) { return e.kind().equals("phase") || e.kind().equals("move") && e.code() == 0; }

    private void drawCaption(GuiGraphics g) {
        Duel.Event e = fxNow;
        if (e == null) return;
        String who = e.seat() == 0 ? Component.translatable("duelhub.fx.you").getString() : snap.players()[1].name();
        String t = switch (e.kind()) {
            case "activate" -> Component.translatable("duelhub.fx.activate", who, db.name(e.code())).getString();
            case "summon" -> Component.translatable("duelhub.fx.summon", who, db.name(e.code())).getString();
            case "attack" -> Component.translatable("duelhub.fx.attack", who).getString();
            case "lp" -> who + "  LP " + (e.amount() > 0 ? "+" : "") + e.amount();
            case "negate" -> Component.translatable("duelhub.fx.negate", db.name(e.code())).getString();
            case "resolve" -> Component.translatable("duelhub.fx.resolve", e.amount(), db.name(e.code())).getString();
            case "draw" -> Component.translatable("duelhub.fx.draw", who, e.amount()).getString();
            case "turn" -> Component.translatable("duelhub.fx.turn", e.amount(), who).getString();
            case "move" -> db.name(e.code());
            default -> "";
        };
        if (t.isEmpty()) return;
        int w = font.width(t) + 20, x = boardX + (colW * 8 - w) / 2, y = rowY(2) + ch / 2 - 8;
        g.fill(x, y, x + w, y + 16, 0xE0141E30);
        outline(g, x, y, w, 16, e.kind().equals("negate") || (e.kind().equals("lp") && e.amount() < 0) ? RED : GOLD);
        g.drawCenteredString(font, t, x + w / 2, y + 4, TEXT);
        if (e.code() != 0 && (e.kind().equals("activate") || e.kind().equals("summon"))) showPreview(e.code());
    }

    private void replayBar(GuiGraphics g, DuelSession.Snapshot s) {
        if (playing && !session.busy() && fxNow == null && fxQueue.isEmpty() && System.currentTimeMillis() > nextStepAt) {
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
        g.drawString(font, Component.translatable("duelhub.replay.pos", s.replayPos(), s.replayTotal(), s.turn()), x + 6 * (w + 2) + 4, y + 3, TEXT, false);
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
            String t = rs.watch ? (s.winner() == 2 ? Component.translatable("duelhub.end.draw").getString() : Component.translatable("duelhub.net.wins", s.players()[s.winner() == 0 ? 0 : 1].name()).getString())
                    : s.winner() == 2 ? Component.translatable("duelhub.end.draw").getString() : s.winner() == 0 ? Component.translatable("duelhub.end.win").getString() : Component.translatable("duelhub.end.lose").getString();
            int[] p = panel(g, t, rs.watch ? 1 : 3);
            if (!rs.watch) {
                button(g, p[0], p[1], p[2], 16, Component.translatable(rs.rematchSent() ? "duelhub.net.rematchWaiting" : rs.rematchAsked ? "duelhub.net.rematchAccept" : "duelhub.net.rematch").getString(), rs::rematch);
                button(g, p[0], p[1] + 18, p[2], 16, Component.translatable("duelhub.end.replay").getString(), () -> { com.duelhub.engine.ReplayData r = session.finished(); if (r != null) minecraft.setScreen(new DuelScreen(r)); });
                button(g, p[0], p[1] + 36, p[2], 16, Component.translatable("duelhub.ui.leave").getString(), () -> minecraft.setScreen(new DuelMenuScreen()));
            } else button(g, p[0], p[1], p[2], 16, Component.translatable("duelhub.ui.leave").getString(), () -> { rs.unwatch(); minecraft.setScreen(new DuelMenuScreen()); });
            return;
        }
        String t = s.winner() == 2 ? Component.translatable("duelhub.end.draw").getString() : s.winner() == 0 ? Component.translatable("duelhub.end.win").getString() : Component.translatable("duelhub.end.lose").getString();
        int[] p = panel(g, t, 2);
        button(g, p[0], p[1], p[2], 16, Component.translatable("duelhub.end.again").getString(), () -> minecraft.setScreen(new DuelMenuScreen()));
        button(g, p[0], p[1] + 18, p[2], 16, Component.translatable("duelhub.end.replay").getString(), () -> { com.duelhub.engine.ReplayData r = session.finished(); if (r != null) minecraft.setScreen(new DuelScreen(r)); });
    }

    private void drawLog(GuiGraphics g, DuelSession.Snapshot s) {
        int w = 200, x = width - w - 4, y = 22, h = Math.min(height - 30, 12 + 10 * Math.min(30, s.log().size()));
        g.fill(x, y, x + w, y + h, PANEL);
        for (int i = 0; i < Math.min(30, s.log().size()); i++) g.drawString(font, clip(s.log().get(i), w - 8), x + 4, y + 4 + i * 10, i == 0 ? TEXT : MUTED, false);
    }

    private void drawTopButtons(GuiGraphics g) {
        button(g, width - 168, 4, 52, 14, Strings.thai ? "ไทย" : "EN", () -> { Strings.thai = !Strings.thai; int c = previewCode; previewCode = -1; showPreview(c); });
        button(g, width - 112, 4, 52, 14, Component.translatable("duelhub.ui.log").getString(), () -> showLog = !showLog);
        boolean watcher = session instanceof RemoteSession rs && rs.watch;
        button(g, width - 56, 4, 52, 14, Component.translatable(watcher ? "duelhub.net.stopWatching" : "duelhub.ui.leave").getString(), () -> {
            if (watcher) ((RemoteSession) session).unwatch();
            else if (online && snap != null && snap.winner() < 0) session.concede();
            minecraft.setScreen(isReplayScreen() ? new HistoryScreen() : new DuelMenuScreen());
        });
        if (session instanceof RemoteSession rt && !rt.watch && rt.table != null)
            button(g, width - 224, 4, 52, 14, Component.translatable(tableView ? "duelhub.table.view2d" : "duelhub.table.view3d").getString(), () -> tableView = !tableView);
        if (watcher) {
            button(g, width - 224, 4, 52, 14, "⇅", ((RemoteSession) session)::watchSide);
            g.drawString(font, Component.translatable("duelhub.net.watching"), boardX, 2, GOLD, false);
        }
        if (session instanceof RemoteSession rs2 && rs2.banlist != null) g.drawString(font, Component.translatable("duelhub.net.banlistTag", rs2.banlist), boardX + colW * 4, 2, MUTED, false);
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
        g.fill(0, 0, previewW + 6, height, table() != null ? 0xC00C1424 : 0xF00C1424);
        if (previewCode <= 0) { g.drawWordWrap(font, Component.translatable("duelhub.ui.hover"), 6, 8, previewW - 6, MUTED); return; }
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

    private void restoreView() {
        minecraft.options.hideGui = hidGuiBefore;
        minecraft.options.setCameraType(cameraBefore);
        hidGui = false;
    }
}
