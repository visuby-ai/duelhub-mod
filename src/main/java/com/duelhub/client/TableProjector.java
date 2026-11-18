package com.duelhub.client;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Where points of the world appear on the screen this frame (for clicking cards lying on a table). */
public final class TableProjector {
    private TableProjector() {}

    private static final Matrix4f matrix = new Matrix4f();
    private static Vec3 camera = Vec3.ZERO;
    private static boolean valid;

    static void capture(RenderLevelStageEvent e) {
        matrix.set(e.getProjectionMatrix()).mul(e.getModelViewMatrix());
        camera = e.getCamera().getPosition();
        valid = true;
    }

    /** GUI coordinates of a world point, or null when it is behind the camera. */
    public static float[] project(Vec3 w) {
        if (!valid) return null;
        Vector4f v = new Vector4f((float) (w.x - camera.x), (float) (w.y - camera.y), (float) (w.z - camera.z), 1f);
        matrix.transform(v);
        if (v.w <= 0.05f) return null;
        var win = Minecraft.getInstance().getWindow();
        return new float[]{(v.x / v.w + 1) / 2 * win.getGuiScaledWidth(), (1 - v.y / v.w) / 2 * win.getGuiScaledHeight()};
    }

    /** The screen box around some world points: {x, y, w, h}, or null. */
    public static int[] box(Vec3... pts) {
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
        for (Vec3 p : pts) {
            float[] s = project(p);
            if (s == null) return null;
            x0 = Math.min(x0, s[0]); y0 = Math.min(y0, s[1]); x1 = Math.max(x1, s[0]); y1 = Math.max(y1, s[1]);
        }
        return new int[]{Math.round(x0), Math.round(y0), Math.max(1, Math.round(x1 - x0)), Math.max(1, Math.round(y1 - y0))};
    }
}
