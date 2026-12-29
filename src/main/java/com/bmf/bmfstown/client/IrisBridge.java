package com.bmf.bmfstown.client;

import com.bmf.bmfstown.BmfTown;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;

/** Optional client API. Query the current pack on demand so a live toggle takes effect immediately. */
final class IrisBridge {
    private static Object api;
    private static Method enabled;
    private static Method rotation;

    static {
        if (ModList.get().isLoaded("iris")) {
            try {
                Class<?> type = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                enabled = type.getMethod("isShaderPackInUse");
                api = type.getMethod("getInstance").invoke(null);
                rotation = type.getMethod("getSunPathRotation");
            } catch (ReflectiveOperationException | LinkageError e) {
                BmfTown.LOGGER.warn("Iris API unavailable or incomplete", e);
            }
        }
    }

    private IrisBridge() {}

    static boolean active() {
        if (api == null) return false;
        try {
            return (boolean) enabled.invoke(api);
        } catch (ReflectiveOperationException e) {
            api = null;
            BmfTown.LOGGER.warn("Cannot query active shader pack", e);
            return false;
        }
    }

    static float sunTilt() {
        if (rotation == null || !active()) return 0;
        try {
            return (float) Math.toRadians((float) rotation.invoke(api));
        } catch (ReflectiveOperationException e) {
            rotation = null;
            BmfTown.LOGGER.warn("Cannot query shader sun path", e);
            return 0;
        }
    }
}
