package com.bmf.bmfstown.client.ui;

/** One geometry for pointer capture, drawing and dragging. Extents may be rows or pixels. */
public record UiScroll(int top, int height, int maximum, int thumb, int y) {
    public static UiScroll of(int top, int height, int visible, int total, int offset) {
        int max = Math.max(0, total - visible);
        int thumb = Math.min(height, Math.max(8, height * visible / Math.max(1, total)));
        int pos = Math.clamp(offset, 0, max);
        return new UiScroll(top, height, max, thumb,
                top + (height - thumb) * pos / Math.max(1, max));
    }

    public boolean contains(double pointerY) {
        return maximum > 0 && pointerY >= top && pointerY < top + height;
    }

    public int grab(double pointerY) {
        return Math.clamp((int) pointerY - y, 0, thumb);
    }

    public int drag(double pointerY, int grab) {
        int travel = Math.max(1, height - thumb);
        return Math.clamp(Math.round((pointerY - grab - top) * maximum / travel), 0, maximum);
    }
}
