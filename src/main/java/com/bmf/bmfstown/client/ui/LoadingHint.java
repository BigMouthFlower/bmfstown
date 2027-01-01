package com.bmf.bmfstown.client.ui;

import net.minecraft.Util;

/** A local display delay only. Requests and completed results are never delayed. */
public final class LoadingHint {
    private static final long DELAY_MS = 180;
    private long showAt;

    public LoadingHint() { restart(); }

    public void restart() { showAt = Util.getMillis() + DELAY_MS; }

    public boolean visible() { return Util.getMillis() >= showAt; }
}
