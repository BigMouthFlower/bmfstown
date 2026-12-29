package com.bmf.bmfstown.client;

import com.bmf.bmfstown.eerie.Eclipse;

final class EclipseTiming {
    private EclipseTiming() {}

    private static float smooth(float a, float b, float s) {
        float t = Math.max(0f, Math.min(1f, (s - a) / (b - a)));
        return t * t * (3f - 2f * t);
    }

    static float cover(float s) {
        if (s <= 24f) return smooth(0f, 24f, s);
        return 1f - smooth(38f, Eclipse.DURATION, s);
    }

    static float darkness(float s) {
        if (s <= 4f) return 0.22f * smooth(0f, 4f, s);
        if (s <= 24f) return Math.min(1f, 0.22f + 0.78f * smooth(4f, 24f, s));
        return 1f - smooth(38f, Eclipse.DURATION, s);
    }

    static float corona(float s) {
        if (s <= 24f) return smooth(20f, 24f, s);
        return 1f - smooth(38f, 42f, s);
    }

    static float gaze(float seconds, boolean person) {
        float start = person ? Eclipse.PEOPLE : Eclipse.ANIMALS;
        float end = person ? 20f : 15f;
        if (seconds <= end) return smooth(start, end, seconds);
        return 1f - smooth(40f, Eclipse.RELEASE, seconds);
    }
}
