package com.duelhub.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** Profile pictures: the artwork cut out of a card, inside a frame (colours as on the website). */
public final class Avatars {
    private Avatars() {}

    public static final String[] FRAMES = {"gold", "silver", "foil", "ultra", "emerald", "ice", "rainbow", "legend"};

    static int frameColor(String frame, long now) {
        return switch (frame) {
            case "silver" -> 0xFFD8E2EF;
            case "foil" -> 0xFFC9E6FF;
            case "ultra" -> 0xFFE0245E;
            case "emerald" -> 0xFF1FBF75;
            case "ice" -> 0xFF9EE7FF;
            case "rainbow" -> 0xFF000000 | java.awt.Color.HSBtoRGB((now % 3600) / 3600f, 0.6f, 1f) & 0xFFFFFF;
            case "legend" -> (now / 300) % 2 == 0 ? 0xFFFFD56B : 0xFFFFF3C4;
            default -> 0xFFC9A85A;
        };
    }

    /** Draws a square avatar of size s at (x, y); code 0 = the first letter of the name. */
    public static void draw(GuiGraphics g, net.minecraft.client.gui.Font font, int code, String name, String frame, int x, int y, int s) {
        long now = System.currentTimeMillis();
        int ring = Math.max(1, s / 14), c = frameColor(frame == null ? "gold" : frame, now);
        g.fill(x, y, x + s, y + s, c);
        if (frame != null && (frame.equals("rainbow") || frame.equals("legend"))) { // a turning highlight on the ring
            int k = (int) ((now / 30) % (4 * s)), px = k < s ? k : k < 2 * s ? s : k < 3 * s ? 3 * s - k : 0, py = k < s ? 0 : k < 2 * s ? k - s : k < 3 * s ? s : 4 * s - k;
            g.fill(x + Math.max(0, px - ring * 2), y + Math.max(0, py - ring * 2), x + Math.min(s, px + ring * 2), y + Math.min(s, py + ring * 2), 0xFFFFFFFF);
        }
        int ix = x + ring, iy = y + ring, is = s - 2 * ring;
        ResourceLocation tex = code > 0 ? ClientData.images().get(code, CardImages.Size.SMALL) : null;
        if (tex != null) g.blit(tex, ix, iy, is, is, 20, 45, 128, 128, 168, 246); // the artwork box of the card picture
        else {
            g.fill(ix, iy, ix + is, iy + is, 0xFFC9A85A);
            String l = name == null || name.isEmpty() ? "?" : name.substring(0, 1);
            g.drawCenteredString(font, l, x + s / 2, y + s / 2 - 4, 0xFF1B1209);
        }
    }
}
