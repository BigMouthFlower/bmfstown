package com.bmf.bmfstown.eerie;

import com.bmf.bmfstown.BmfTown;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Explicit operator preview. Does not consume a town's pending story or change its journal. */
@EventBusSubscriber(modid = BmfTown.MOD_ID)
public final class ExilePreview {
    public static final ResourceKey<Level> LEVEL = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "exile"));
    private static final String KEY = "bmfstown:exile_return";
    private static final int SPACING = 256;
    public static final int FLOOR = 65;

    private ExilePreview() {}

    public static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("exile").requires(source -> source.hasPermission(2))
                .then(Commands.literal("enter").executes(c -> enter(c.getSource().getPlayerOrException())))
                .then(Commands.literal("leave").executes(c -> leave(c.getSource().getPlayerOrException())));
    }

    // A fixed cell per visitor keeps the shell reusable, including after a restart.
    public static int centerX(int x) {
        return Math.floorDiv(x + SPACING / 2, SPACING) * SPACING;
    }

    private static int enter(ServerPlayer p) {
        if (!HorrorContent.enabled(p.serverLevel())) return 0;
        var level = p.serverLevel().getServer().getLevel(LEVEL);
        if (level == null || p.level().dimension() == LEVEL || !p.isAlive() || p.isPassenger()
                || p.isVehicle() || p.isSleeping() || p.getPersistentData().contains(KEY)) return 0;
        int x = (Math.floorMod(p.getUUID().hashCode(), 8192) - 4096) * SPACING;
        for (var other : level.players()) {
            if (centerX(other.getBlockX()) == x) return 0;
        }
        BlockPos center = new BlockPos(x, FLOOR + 1, 0);
        if (!level.getWorldBorder().isWithinBounds(center.offset(2, 0, 2))
                || !level.getWorldBorder().isWithinBounds(center.offset(-2, 0, -2))) return 0;
        // Only occupy air. Never clear another mod's blocks or a player's belongings.
        for (var b : BlockPos.betweenClosed(center.offset(-2,-2,-2), center.offset(2,2,2))) {
            var state = level.getBlockState(b);
            if (!state.isAir() && !(shell(center, b) && state.is(Blocks.BARRIER))) return 0;
        }
        for (var b : BlockPos.betweenClosed(center.offset(-2,-2,-2), center.offset(2,2,2))) {
            if (shell(center, b) && !level.getBlockState(b).is(Blocks.BARRIER)
                    && !level.setBlock(b.immutable(), Blocks.BARRIER.defaultBlockState(), 2)) return 0;
        }
        CompoundTag home = new CompoundTag();
        home.putString("level", p.level().dimension().location().toString());
        home.putDouble("x", p.getX());
        home.putDouble("y", p.getY());
        home.putDouble("z", p.getZ());
        home.putFloat("yaw", p.getYRot());
        home.putFloat("pitch", p.getXRot());
        home.putLong("end", level.getGameTime() + ExileEffect.STAY_TICKS);
        p.getPersistentData().put(KEY, home);
        p.teleportTo(level, x + .5, FLOOR, .5, 0, 0);
        if (p.level() != level) {
            p.getPersistentData().remove(KEY);
            return 0;
        }
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
        return 1;
    }

    private static boolean shell(BlockPos c, BlockPos p) {
        return Math.abs(p.getX()-c.getX()) == 2 || Math.abs(p.getY()-c.getY()) == 2
                || Math.abs(p.getZ()-c.getZ()) == 2;
    }

    private static int leave(ServerPlayer p) {
        var data = p.getPersistentData();
        if (p.level().dimension() != LEVEL || !data.contains(KEY)) return 0;
        var home = data.getCompound(KEY);
        var id = ResourceLocation.tryParse(home.getString("level"));
        if (id == null) return 0;
        var level = p.serverLevel().getServer().getLevel(ResourceKey.create(Registries.DIMENSION, id));
        if (level == null || level == p.level()) return 0;
        p.teleportTo(level, home.getDouble("x"), home.getDouble("y"), home.getDouble("z"),
                home.getFloat("yaw"), home.getFloat("pitch"));
        if (p.level() != level) return 0;
        p.setDeltaMovement(Vec3.ZERO);
        p.fallDistance = 0;
        data.remove(KEY);
        return 1;
    }

    @SubscribeEvent
    public static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var data = p.getPersistentData();
        if (!data.contains(KEY)) return;
        if (p.level().dimension() != LEVEL) {
            data.remove(KEY);
        } else if (!HorrorContent.enabled(p.serverLevel()) || p.level().getGameTime() >= data.getCompound(KEY).getLong("end")
                || p.getY() < FLOOR - .1 || p.getY() > FLOOR + 3) {
            leave(p);
        }
    }

    static void stopForHorrorDisabled(net.minecraft.server.MinecraftServer server) {
        for (ServerPlayer p : server.getPlayerList().getPlayers()) leave(p);
    }

    @SubscribeEvent
    public static void onLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && !HorrorContent.enabled(p.serverLevel())) leave(p);
    }

    @SubscribeEvent
    public static void blockBreak(BlockEvent.BreakEvent event) {
        if (event.getPlayer().level().dimension() == LEVEL) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void blockUse(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().dimension() == LEVEL) event.setCanceled(true);
    }
}
