package com.bmf.bmfstown.client;

/**
 * Integrate input on both key edges and camera frames, never on the server clock. No residual
 * velocity; the integral of the short take-off ramp is identical at different frame rates.
 */
final class PhotoFlight {
    static final int FORWARD = 1, BACK = 2, LEFT = 4, RIGHT = 8, UP = 16, DOWN = 32;
    static final int FAST = 64, FINE = 128, LOOK_LEFT = 256, LOOK_RIGHT = 512, LOOK_UP = 1024, LOOK_DOWN = 2048;
    private static final int MOTION = FORWARD | BACK | LEFT | RIGHT | UP | DOWN;
    private static final double RAMP = .12;
    private long last;
    private int held;
    private double age;
    private final Bounds bounds;
    private double x, y, z;
    private float yaw, pitch;

    @FunctionalInterface interface Bounds {
        boolean loaded(double x, double y, double z);
    }

    PhotoFlight(double x, double y, double z, float yaw, float pitch, long now, Bounds bounds) {
        this.x = x; this.y = y; this.z = z;
        this.yaw = yaw; this.pitch = pitch;
        this.last = now;
        this.bounds = bounds;
    }

    double x() { return x; }
    double y() { return y; }
    double z() { return z; }
    float yaw() { return yaw; }
    float pitch() { return pitch; }
    boolean fine() { return (held & FINE) != 0; }

    void stop(long now) {
        held = 0;
        last = now;
        age = 0;
    }

    void change(int key, boolean down, long now) {
        if (key == 0 || down == ((held & key) != 0)) return;
        advance(now);
        // A short tap delivered entirely between two frames must still move one small step.
        if (!down && (key & MOTION) != 0 && age < .015) integrate(.015 - age);
        held = down ? held | key : held & ~key;
        if ((key & MOTION) != 0) age = 0;
    }

    void turn(double horizontal, double vertical) {
        yaw = (float) ((yaw + horizontal) % 360);
        pitch = (float) Math.clamp(pitch + vertical, -90.0, 90.0);
    }

    void advance(long now) {
        if (now <= last) return;
        // Cap catch-up after resource reloads or a stalled renderer.
        double dt = Math.min(.125, (now - last) * 1.0e-9);
        last = now;
        if (held != 0) integrate(dt);
    }

    private int axis(int positive, int negative) {
        return ((held & positive) == 0 ? 0 : 1) - ((held & negative) == 0 ? 0 : 1);
    }

    /** 28% initial response, ramp to cruising speed over 120 ms. */
    private static double integral(double t) {
        return t < RAMP ? .28 * t + .36 * t * t / RAMP : t - .36 * RAMP;
    }

    private void integrate(double dt) {
        double rate = fine() ? 15 : 75;
        double angle = rate * axis(LOOK_RIGHT, LOOK_LEFT) * dt;
        double heading = Math.toRadians(yaw + angle / 2);
        turn(angle, rate * axis(LOOK_DOWN, LOOK_UP) * dt);
        int ahead = axis(FORWARD, BACK), right = axis(RIGHT, LEFT), up = axis(UP, DOWN);
        double norm = Math.sqrt(ahead * ahead + right * right + up * up);
        if (norm == 0) { age = 0; return; }
        double speed = fine() ? 1.2 : (held & FAST) != 0 ? 18 : 6;
        double step = (integral(age + dt) - integral(age)) * speed / norm;
        age += dt;
        double nx = x - (Math.sin(heading) * ahead + Math.cos(heading) * right) * step;
        double nz = z + (Math.cos(heading) * ahead - Math.sin(heading) * right) * step;
        double ny = y + up * step;
        if (bounds.loaded(nx, ny, nz)) {
            x = nx; y = ny; z = nz;
        } else if (up != 0 && bounds.loaded(x, ny, z)) {
            y = ny;
        }
    }
}
