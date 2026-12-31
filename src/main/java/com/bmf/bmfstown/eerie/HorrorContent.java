package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/** One explicit choice for the whole saved world. No consent is inferred from existing stories. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class HorrorContent extends SavedData {
    private static final String ID = "bmfstown_horror_content";

    private boolean selected;
    private boolean enabled;
    private boolean initialized;
    // Timers use a separate clock; ordinary town events and vanilla calendars stay unchanged.
    private long gameOffset, dayOffset;
    private long pausedGame, pausedDay;

    private static HorrorContent get(MinecraftServer server) {
        ServerLevel level = server.overworld();
        HorrorContent state = level.getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(HorrorContent::new, HorrorContent::load, null), ID);
        state.initialize(level.getGameTime(), level.getDayTime());
        return state;
    }

    @SubscribeEvent public static void onStarted(ServerStartedEvent event) {
        // Old saves freeze their horror clock on opening the world, not upon a later UI answer.
        get(event.getServer());
    }

    public static boolean selected(MinecraftServer server) {
        return get(server).selected;
    }

    public static boolean enabled(MinecraftServer server) {
        return get(server).enabled;
    }

    public static boolean enabled(Level level) {
        return level instanceof ServerLevel serverLevel && enabled(serverLevel.getServer());
    }

    /** Trusted server side only. Callers that accept input must validate management permission. */
    public static boolean set(MinecraftServer server, boolean enable) {
        ServerLevel world = server.overworld();
        boolean changed = get(server).choose(enable, world.getGameTime(), world.getDayTime());
        if (changed && !enable) {
            ExileEffect.stopForHorrorDisabled(server);
            Eclipse.stop(world);
            LichenPreview.stop(world);
        }
        return changed;
    }

    public static long dayTime(MinecraftServer server) {
        return get(server).calendarClock(server.overworld().getDayTime());
    }

    public static long gameTime(MinecraftServer server) {
        return get(server).tickClock(server.overworld().getGameTime());
    }

    public static long horrorDay(ServerLevel level) {
        return dayTime(level.getServer()) / 24000L;
    }

    void initialize(long game, long day) {
        if (initialized) return;
        initialized = true;
        pausedGame = game;
        pausedDay = day;
        setDirty();
    }

    boolean choose(boolean enable, long game, long day) {
        initialize(game, day);
        if (selected && enabled == enable) return false;
        if (enabled != enable) {
            if (enable) {
                gameOffset = game - pausedGame;
                dayOffset = day - pausedDay;
            } else {
                pausedGame = tickClock(game);
                pausedDay = calendarClock(day);
            }
        }
        selected = true;
        enabled = enable;
        setDirty();
        return true;
    }

    long calendarClock(long actual) {
        return enabled ? actual - dayOffset : pausedDay;
    }

    long tickClock(long actual) {
        return enabled ? actual - gameOffset : pausedGame;
    }

    static HorrorContent load(CompoundTag tag, HolderLookup.Provider provider) {
        HorrorContent state = new HorrorContent();
        state.selected = tag.getBoolean("Selected");
        state.initialized = tag.getBoolean("Initialized") && tag.contains("PausedGame") && tag.contains("PausedDay");
        // Missing/corrupt choice metadata fails closed, without treating missing consent as accepted.
        state.enabled = state.selected && state.initialized && tag.getBoolean("Enabled");
        state.gameOffset = tag.getLong("GameOffset");
        state.dayOffset = tag.getLong("DayOffset");
        state.pausedGame = tag.getLong("PausedGame");
        state.pausedDay = tag.getLong("PausedDay");
        return state;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putBoolean("Selected", selected);
        tag.putBoolean("Initialized", initialized);
        tag.putBoolean("Enabled", enabled);
        tag.putLong("GameOffset", gameOffset);
        tag.putLong("DayOffset", dayOffset);
        tag.putLong("PausedGame", pausedGame);
        tag.putLong("PausedDay", pausedDay);
        return tag;
    }
}