package com.bmf.bmfstown.client;

/** Select another town member as the mimic target. */
public final class GattacaSelectScreen extends ResidentPicker {
    GattacaSelectScreen(int observer, ResidentReturn previous) {
        super("gui.bmfstown.gattaca", observer, 2, previous, member -> true);
    }

    public static GattacaSelectScreen open(int observer) {
        return new GattacaSelectScreen(observer, null);
    }
}
