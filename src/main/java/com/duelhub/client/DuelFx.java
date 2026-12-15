package com.duelhub.client;

import com.duelhub.engine.Duel;
import com.duelhub.engine.DuelSession;
import com.duelhub.engine.Msg;
import com.duelhub.engine.Ocg;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Plays what just happened, one event after another, like the website: cards fly between places, an activated card
 * is shown large, attacks draw an arrow, LP changes float up. The board underneath already shows the result;
 * questions wait until everything has played. Your normal draw waits for a click on the deck.
 */
final class DuelFx {
    /** Where things are on screen: {x, y, w, h}, null when not visible. */
    interface Board {
        int[] place(Msg.Loc l);
        int[] lp(int seat);
        /** The middle of the board and how tall it is: {x, y, h}. */
        int[] middle();
        int captionY();
        String name(int seat);
        String card(int code);
    }

    private static final int GOLD = 0xFFE6BD69, TEXT = 0xFFE8EEF7, RED = 0xFFFF6B6B, GLOW = 0xFF7DFFA3, BLUE = 0xFF8DC8FF;
    private static final long DRAW_WAIT = 6000; // like Master Duel: no click needed after a while

    private record Item(Duel.Event e, boolean myDraw) {}

    private final Board board;
    private final ArrayDeque<Item> queue = new ArrayDeque<>();
    private final Map<Integer, Msg.Loc> chainAt = new HashMap<>();
    private Duel.Event now;
    private long start, length;
    private Item waitingDraw;
    private int seen, phase, turn;
    private final long[] hitAt = new long[2];

    DuelFx(Board board) { this.board = board; }

    /** New events of a snapshot; show = false only remembers them (opening hands, jumps in a replay). */
    void accept(DuelSession.Snapshot s, boolean show, boolean clickToDraw) {
        for (Duel.Event e : s.feed()) {
            if (e.n() <= seen) continue;
            seen = e.n();
            if (e.kind().equals("turn")) turn = e.amount();
            if (e.kind().equals("phase")) { phase = e.amount(); continue; }
            if (show) queue.add(new Item(e, clickToDraw && e.kind().equals("draw") && e.seat() == 0 && e.amount() == 1 && phase == 1 && turn > 1));
        }
    }
    void reset() { queue.clear(); now = null; waitingDraw = null; seen = 0; }

    boolean playing() { return now != null || waitingDraw != null || !queue.isEmpty(); }
    boolean waitingForDraw() { return waitingDraw != null; }
    /** The card you are about to draw is already in the hand of the snapshot: keep it hidden. */
    boolean hidesNewCard() { return waitingDraw != null || queue.stream().anyMatch(Item::myDraw) || now != null && now.kind().equals("draw") && now.seat() == 0 && now.amount() == 1 && progress() < 0.7; }

    void drawNow() {
        if (waitingDraw == null) return;
        Duel.Event e = waitingDraw.e();
        waitingDraw = null;
        begin(e);
    }

    private double progress() { return Math.min(1, (System.currentTimeMillis() - start) / (double) Math.max(1, length)); }

    private void step() {
        long t = System.currentTimeMillis();
        if (waitingDraw != null) { if (t - start > DRAW_WAIT) drawNow(); return; }
        if (now != null && t - start >= length) now = null;
        while (now == null && !queue.isEmpty()) {
            Item i = queue.poll();
            if (i.myDraw()) { waitingDraw = i; start = t; return; }
            begin(i.e());
        }
    }

    private void begin(Duel.Event e) {
        double k = ClientSettings.get().speed * (queue.size() > 10 ? 0.5 : 1); // long combos play faster
        int ms = switch (e.kind()) {
            case "activate" -> { chainAt.put(e.amount(), e.to()); yield 1250; }
            case "resolve" -> 500;
            case "negate" -> 1400;
            case "move" -> 620;
            case "summon" -> 650;
            case "lp" -> 800;
            case "attack" -> 900;
            case "target" -> 500;
            case "draw" -> e.amount() > 2 ? 350 : 480;
            case "turn" -> 700;
            default -> 0;
        };
        if (ms == 0) return;
        now = e; start = System.currentTimeMillis(); length = (long) (ms * k);
        switch (e.kind()) {
            case "move" -> Sfx.play(e.to() != null && e.to().location() == Ocg.GRAVE ? "grave" : e.to() != null && e.to().location() == Ocg.REMOVED ? "banish" : "move");
            case "lp" -> { Sfx.play(e.amount() > 0 ? "heal" : "damage"); if (e.amount() < 0) hitAt[e.seat() & 1] = start; }
            default -> Sfx.play(e.kind());
        }
    }

    /** The LP panel flashes red for a moment after damage. */
    boolean hit(int seat) { return System.currentTimeMillis() - hitAt[seat] < 450; }

    // ---------------------------------------------------------------- drawing

    void draw(GuiGraphics g, Font font, CardImages images) {
        step();
        if (waitingDraw != null) {
            int[] d = board.place(new Msg.Loc(0, Ocg.DECK, 0, 0));
            if (d != null) {
                ring(g, d, GOLD, (System.currentTimeMillis() % 900) / 900.0);
                int w = font.width("DRAW") + 8, x = d[0] + d[2] / 2 - w / 2;
                g.fill(x, d[1] - 13, x + w, d[1] - 2, GOLD);
                g.drawString(font, "DRAW", x + 4, d[1] - 11, 0xFF101826, false);
            }
            caption(g, font, Tr.s("duelhub.fx.clickDraw"), GOLD);
            return;
        }
        Duel.Event e = now;
        if (e == null) return;
        double p = progress();
        String who = board.name(e.seat()), card = e.code() != 0 ? "\"" + board.card(e.code()) + "\"" : Tr.s("duelhub.fx.oneCard");
        switch (e.kind()) {
            case "activate" -> {
                ring(g, board.place(e.to()), GOLD, p);
                spot(g, font, images, e.code(), p, "Chain " + e.amount(), null);
                caption(g, font, Tr.s("duelhub.fx.activate", who, card), GOLD);
            }
            case "resolve" -> { ring(g, board.place(chainAt.get(e.amount())), BLUE, p); caption(g, font, Tr.s("duelhub.fx.resolve", e.amount(), card), BLUE); }
            case "negate" -> {
                ring(g, board.place(chainAt.get(e.amount())), RED, p);
                spot(g, font, images, e.code(), p, "Chain " + e.amount(), Tr.s("duelhub.fx.negated"));
                caption(g, font, Tr.s("duelhub.fx.negate", card), RED);
            }
            case "move" -> {
                fly(g, images, e.code(), e.from(), e.to(), p);
                int to = e.to() == null ? 0 : e.to().location();
                String key = switch (to) { case Ocg.GRAVE -> "grave"; case Ocg.REMOVED -> "banished"; case Ocg.HAND -> "hand"; case Ocg.DECK -> "deck"; case Ocg.EXTRA -> "extra"; default -> null; };
                if (key != null) caption(g, font, card + " → " + Tr.s("duelhub.place." + key), to == Ocg.GRAVE || to == Ocg.REMOVED ? RED : GOLD);
            }
            case "summon" -> { ring(g, board.place(e.to()), GLOW, p); caption(g, font, Tr.s("duelhub.fx.summon", who, card), GLOW); }
            case "target" -> { ring(g, board.place(e.to()), RED, p); caption(g, font, Tr.s("duelhub.fx.target"), GOLD); }
            case "attack" -> {
                arrow(g, board.place(e.from()), e.to() != null ? board.place(e.to()) : board.lp(1 - e.seat()), p);
                caption(g, font, Tr.s(e.to() == null ? "duelhub.fx.attackDirect" : "duelhub.fx.attack", who), RED);
            }
            case "lp" -> {
                int[] r = board.lp(e.seat());
                String t = (e.amount() > 0 ? "+" : "") + e.amount();
                if (r != null) big(g, font, t, r[0] + r[2] / 2, r[1] - 4 - (int) (14 * p), 1.8f, fade(e.amount() > 0 ? GLOW : RED, Math.min(1, 2.4 * (1 - p))));
                caption(g, font, who + "  LP " + t, e.amount() < 0 ? RED : GLOW);
            }
            case "draw" -> {
                if (e.amount() <= 2) fly(g, images, 0, new Msg.Loc(e.seat(), Ocg.DECK, 0, 0), new Msg.Loc(e.seat(), Ocg.HAND, 0, 0), p);
                caption(g, font, Tr.s("duelhub.fx.draw", who, e.amount()), GOLD);
            }
            case "turn" -> banner(g, font, e.seat() == 0 ? Tr.s("duelhub.fx.yourTurn") : Tr.s("duelhub.fx.turnOf", who), p);
            default -> {}
        }
    }

    private static int fade(int color, double a) { return (color & 0xFFFFFF) | (Math.max(5, (int) (255 * Math.max(0, Math.min(1, a)))) << 24); }

    private void caption(GuiGraphics g, Font font, String text, int edge) {
        int[] m = board.middle();
        int w = font.width(text) + 20, x = Math.max(2, m[0] - w / 2), y = board.captionY();
        g.fill(x, y, x + w, y + 16, 0xE0141E30);
        g.fill(x, y + 15, x + w, y + 16, edge);
        g.drawCenteredString(font, text, x + w / 2, y + 4, TEXT);
    }

    private static void big(GuiGraphics g, Font font, String text, int x, int y, float scale, int color) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(scale, scale, 1);
        g.drawCenteredString(font, text, 0, -4, color);
        g.pose().popPose();
    }

    private void banner(GuiGraphics g, Font font, String text, double p) {
        int[] m = board.middle();
        double in = Math.min(1, p * 5), a = Math.min(1, (1 - p) * 4);
        int half = (int) (150 * in);
        g.fill(m[0] - half, m[1] - 14, m[0] + half, m[1] + 14, ((int) (210 * a) << 24) | 0x0C1424);
        g.fill(m[0] - half, m[1] - 15, m[0] + half, m[1] - 14, fade(GOLD, a));
        g.fill(m[0] - half, m[1] + 14, m[0] + half, m[1] + 15, fade(GOLD, a));
        big(g, font, text, m[0], m[1], 1.6f, fade(GOLD, Math.min(in, a)));
    }

    /** The card shown large for a moment. */
    private void spot(GuiGraphics g, Font font, CardImages images, int code, double p, String top, String stamp) {
        int[] m = board.middle();
        double grow = Math.min(1, p * 6), a = Math.min(1, (1 - p) * 5);
        int h = (int) (m[2] * 0.62 * (0.8 + 0.2 * grow)), w = h * 59 / 86, x = m[0] - w / 2, y = m[1] - h / 2;
        g.setColor(1, 1, 1, (float) a);
        if (stamp != null) g.setColor(0.55f, 0.55f, 0.55f, (float) a);
        ResourceLocation big = images.get(code, CardImages.Size.BIG), tex = big != null ? big : images.get(code, CardImages.Size.SMALL);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        if (tex == null) tex = CardImages.BACK;
        int tw = tex == big ? 421 : 168, th = tex == big ? 614 : 246;
        g.blit(tex, x, y, w, h, 0, 0, tw, th, tw, th);
        g.setColor(1, 1, 1, 1);
        int edge = fade(stamp != null ? RED : GOLD, a);
        box(g, x - 2, y - 2, w + 4, h + 4, 2, edge);
        int lw = font.width(top) + 10;
        g.fill(x + w / 2 - lw / 2, y - 8, x + w / 2 + lw / 2, y + 4, fade(0xFF141E30, a));
        g.drawCenteredString(font, top, x + w / 2, y - 6, edge);
        if (stamp != null) {
            g.pose().pushPose();
            g.pose().translate(x + w / 2f, y + h / 2f, 0);
            g.pose().mulPose(new Quaternionf().rotationZ(-0.2f));
            int sw = (int) (font.width(stamp) * 1.8f) + 14;
            g.fill(-sw / 2, -11, sw / 2, 11, fade(0xFF3A0F14, a * 0.9));
            box(g, -sw / 2, -11, sw, 22, 1, edge);
            big(g, font, stamp, 0, 0, 1.8f, edge);
            g.pose().popPose();
        }
    }

    private static void box(GuiGraphics g, int x, int y, int w, int h, int t, int color) {
        g.fill(x, y, x + w, y + t, color); g.fill(x, y + h - t, x + w, y + h, color);
        g.fill(x, y + t, x + t, y + h - t, color); g.fill(x + w - t, y + t, x + w, y + h - t, color);
    }

    private static void ring(GuiGraphics g, int[] r, int color, double p) {
        if (r == null) return;
        int out = (int) Math.round(2 + 8 * p);
        box(g, r[0] - out, r[1] - out, r[2] + 2 * out, r[3] + 2 * out, 2, fade(color, 1 - p * 0.9));
        box(g, r[0] - 1, r[1] - 1, r[2] + 2, r[3] + 2, 1, color);
    }

    private void fly(GuiGraphics g, CardImages images, int code, Msg.Loc from, Msg.Loc to, double p) {
        int[] a = board.place(from), b = board.place(to);
        if (a == null || b == null) return;
        double t = Math.min(1, p / 0.8), e = t * t * (3 - 2 * t); // ease in and out, then a short rest
        int w = (int) (a[2] + (b[2] - a[2]) * e), h = w * 86 / 59;
        int x = (int) (a[0] + a[2] / 2.0 + (b[0] + b[2] / 2.0 - a[0] - a[2] / 2.0) * e) - w / 2;
        int y = (int) (a[1] + a[3] / 2.0 + (b[1] + b[3] / 2.0 - a[1] - a[3] / 2.0) * e - Math.sin(Math.PI * e) * 10) - h / 2;
        ResourceLocation tex = code == 0 ? null : images.get(code, CardImages.Size.SMALL);
        g.blit(tex == null ? CardImages.BACK : tex, x, y, w, h, 0, 0, 168, 246, 168, 246);
        box(g, x - 1, y - 1, w + 2, h + 2, 1, GOLD);
    }

    private static void arrow(GuiGraphics g, int[] a, int[] b, double p) {
        if (a == null || b == null) return;
        double ax = a[0] + a[2] / 2.0, ay = a[1] + a[3] / 2.0, dx = b[0] + b[2] / 2.0 - ax, dy = b[1] + b[3] / 2.0 - ay;
        int len = (int) (Math.hypot(dx, dy) * Math.min(1, p * 2.5)), color = fade(0xFFFFD56B, Math.min(1, (1 - p) * 4));
        g.pose().pushPose();
        g.pose().translate(ax, ay, 0);
        g.pose().mulPose(new Quaternionf().rotationZ((float) Math.atan2(dy, dx)));
        g.fill(0, -2, Math.max(0, len - 10), 2, color);
        for (int i = 0; i < 10; i++) g.fill(len - 10 + i, -(9 - i), len - 9 + i, 9 - i + 1, color);
        g.pose().popPose();
    }
}
