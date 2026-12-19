package com.bmf.bmfstown.client.speech;

/** Local reading time and HUD geometry. These values must never affect server speech or social AI. */
public final class SpeechPresentation {
    private SpeechPresentation() {
    }

    static int bottomInset(int bars, boolean action, boolean item, boolean survivalHud, boolean spectator) {
        // NeoForge's measured heights include the current hearts, armor, food, mount and air rows.
        int inset = Math.max(39, bars + 2);
        if (item) {
            // Gui.renderSelectedItemName; non-survival HUD places the item name 14 px lower.
            inset = Math.max(inset, Math.max(59, bars) - (survivalHud ? 0 : 14) + 4);
        }
        if (action) {
            // Gui.renderOverlayMessage draws at -4 plus its backdrop; leave a small gap.
            inset = Math.max(inset, Math.max(68, bars + 9) + 8);
        }
        return spectator ? Math.max(inset, 68) : inset;
    }

    static int topOfLane(int height, int bottom, int row) {
        // Drop older captions on small screens, rather than migrating above the crosshair.
        return Math.max(bottom - 4 * row, Math.max(height * 3 / 5, Math.min(height * 2 / 3, bottom - row)));
    }

    static int readingSeconds(int bodyWidth) {
        return bodyWidth <= 100 ? 6 : bodyWidth <= 200 ? 8 : bodyWidth <= 300 ? 10 : 12;
    }

    static float entrance(double ageSeconds) {
        float t = (float) Math.clamp(ageSeconds / 0.22, 0.0, 1.0);
        return 1 - (1 - t) * (1 - t) * (1 - t);
    }

    static float opacity(double ageSeconds, int seconds) {
        double remaining = seconds - ageSeconds;
        return entrance(ageSeconds) * (float) Math.clamp(remaining / 0.9, 0.0, 1.0);
    }

    /** Clockwise on screen. Yaw 0 faces +Z, screen right is -X. No arbitrary bearing straight above. */
    static float bearing(double dx, double dz, float cameraYaw) {
        if (dx * dx + dz * dz < 0.01) {
            return Float.NaN;
        }
        return (float) (Math.atan2(-dx, dz) - Math.toRadians(cameraYaw % 360));
    }

    /** Eight screen sectors clockwise from straight ahead; -1 means no horizontal bearing. */
    public static int compassSector(double dx, double dz, float yaw) {
        float angle = bearing(dx, dz, yaw);
        return Float.isNaN(angle) ? -1 : Math.floorMod((int) Math.round(angle / (Math.PI / 4)), 8);
    }

    public static int elevation(double dy) {
        return dy >= 3 ? 1 : dy <= -3 ? -1 : 0;
    }
}
