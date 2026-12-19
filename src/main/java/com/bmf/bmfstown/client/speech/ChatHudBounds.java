package com.bmf.bmfstown.client.speech;

import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;

import java.util.Arrays;

/** Screen-space footprints actually drawn by vanilla chat on this GUI frame. */
public final class ChatHudBounds {
    private static float[] boxes = new float[64];
    private static int used;

    private ChatHudBounds() {}

    static void clear() {
        used = 0;
    }

    static boolean any() {
        return used != 0;
    }

    public static void capture(GuiGraphics graphics, int x1, int y1, int x2, int y2, int argb) {
        if ((argb >>> 24) == 0 || x1 == x2 || y1 == y2) return;
        Matrix4f pose = graphics.pose().last().pose();
        float x = pose.m30() + pose.m00() * x1 + pose.m10() * y1;
        float y = pose.m31() + pose.m01() * x1 + pose.m11() * y1;
        float dx = x2 - x1, dy = y2 - y1;
        float xx = pose.m00() * dx, xy = pose.m10() * dy;
        float yx = pose.m01() * dx, yy = pose.m11() * dy;
        if (used == boxes.length) boxes = Arrays.copyOf(boxes, used * 2);
        boxes[used++] = x + Math.min(0, xx) + Math.min(0, xy);
        boxes[used++] = y + Math.min(0, yx) + Math.min(0, yy);
        boxes[used++] = x + Math.max(0, xx) + Math.max(0, xy);
        boxes[used++] = y + Math.max(0, yx) + Math.max(0, yy);
    }

    static int clearAbove(int left, int top, int right, int bottom, int anchor) {
        if (bottom <= top) return anchor;
        for (int i = 0; i < used; i += 4) {
            if (left < boxes[i + 2] && right > boxes[i] && top < boxes[i + 3] && bottom > boxes[i + 1]) {
                anchor = Math.min(anchor, (int) Math.floor(boxes[i + 1]) - 2);
            }
        }
        return com.bmf.bmfstown.client.TownHudLayout.above(left,top,right,bottom,anchor);
    }
}
