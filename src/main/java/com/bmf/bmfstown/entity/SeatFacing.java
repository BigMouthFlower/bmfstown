package com.bmf.bmfstown.entity;

/** 一把椅子当前乘客的瞬态姿势。世界角度可跨越 ±180°，插值走短弧。 */
final class SeatFacing {
    private static final float TORSO = 32, NECK = 58;
    float body, head, pitch;

    SeatFacing(float body, float head, float pitch) {
        this.body = body;
        this.head = body + clamp(wrap(head - body), NECK);
        this.pitch = pitch;
    }

    static float bearing(double dx, double dz, float fallback) {
        return dx * dx + dz * dz < 1e-6 ? fallback : (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    static boolean reachable(float base, float bearing) {
        return Math.abs(wrap(bearing - base)) <= TORSO + NECK;
    }

    void step(float base, float turn, float elevation) {
        turn = clamp(turn, TORSO + NECK);
        float targetBody = base + clamp(turn * 0.4F, TORSO);
        // 初次入座或原地转动椅子时先平滑归位；不让脖子一次扭向背后。
        body += clamp(wrap(targetBody - body), 8);
        float look = clamp(wrap(base + turn - body), NECK);
        head = body + clamp(wrap(head - body) + clamp(look - wrap(head - body), 12), NECK);
        pitch += clamp(clamp(elevation, 24) - pitch, 5);
    }

    static float wrap(float angle) {
        angle %= 360;
        return angle >= 180 ? angle - 360 : angle < -180 ? angle + 360 : angle;
    }

    private static float clamp(float angle, float limit) {
        return Math.max(-limit, Math.min(limit, angle));
    }
}
