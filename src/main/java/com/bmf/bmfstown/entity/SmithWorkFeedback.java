package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.AbstractFurnaceBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;

/** One server-side pulse for a piece actually being worked. No inventory, entities or progress are created here. */
final class SmithWorkFeedback {
    private SmithWorkFeedback() {}
    private record Opening(BlockPos pos, SmithWork.Op op, SmithWork.Station station) {
        boolean matches(BlockPos at, SmithWork.Op work, SmithWork.Station step) {
            return pos.equals(at) && op == work && station == step;
        }
    }
    // Entries exist only for a first pulse that met the preceding stage's six-tick cooldown.
    // No job progress or durable state is read from this map. All calls are on the server thread.
    private static final java.util.Map<Resident, Opening> DEFERRED = new java.util.WeakHashMap<>();
    private static boolean beat(Resident smith, BlockPos pos, SmithWork.Op op, SmithWork.Station station,
                                int worked, int remaining, long now) {
        if (worked == 0) DEFERRED.remove(smith);
        Opening first = DEFERRED.get(smith);
        if (first != null && (worked > 6 || !first.matches(pos, op, station))) {
            DEFERRED.remove(smith);
            first = null;
        }
        // A very short finishing stage leaves the last six ticks to the successful finish cue.
        // The workpiece, facing and overhead activity still update on every effective work tick.
        if (remaining <= 6 || (first == null && worked % 40 != 0)) return false;
        if (!smith.smithCueReady(now)) {
            if (worked == 0) DEFERRED.put(smith, new Opening(pos.immutable(), op, station));
            return false;
        }
        DEFERRED.remove(smith);
        return true;
    }
    static void finish(ServerLevel level, BlockPos pos) {
        level.playSound(null, pos, SoundEvents.SMITHING_TABLE_USE, SoundSource.BLOCKS, .3F, 1.45F);
    }
    static void show(ServerLevel level, Resident smith, BlockPos p, SmithWork.Op op,
                     SmithWork.Station station, int worked, ItemStack item, int remainingIncludingThis) {
        WorkIcon.SMITH.set(smith, true);
        // Only the station and the bare item type reach tracking clients. Work on a furnace is inside it.
        if (station == SmithWork.Station.FURNACE) smith.clearSmithPiece();
        else smith.setSmithPiece(p, item);
        if (!beat(smith, p, op, station, worked, remainingIncludingThis, level.getGameTime())) return;
        double x = p.getX() + .5, y = p.getY() + 1.035, z = p.getZ() + .5;
        SoundEvent sound; ParticleOptions particle; int count; float pitch = 1.0F;
        switch (station) {
            case FURNACE -> {
                var state = level.getBlockState(p);
                Direction face = state.hasProperty(AbstractFurnaceBlock.FACING) ? state.getValue(AbstractFurnaceBlock.FACING) : Direction.NORTH;
                x += .52 * face.getStepX(); z += .52 * face.getStepZ(); y = p.getY() + .48;
                sound = SoundEvents.FURNACE_FIRE_CRACKLE; particle = ParticleTypes.SMALL_FLAME; count = 2;
                level.sendParticles(ParticleTypes.SMOKE, x, y + .06, z, 1, .035, .02, .035, .009);
            }
            case ANVIL -> {
                sound = SoundEvents.ANVIL_USE; particle = ParticleTypes.CRIT;
                count = op == SmithWork.Op.RENAME ? 1 : 3; pitch = op == SmithWork.Op.RENAME ? 1.25F : .96F;
            }
            case CAULDRON -> {
                var state = level.getBlockState(p);
                if (state.hasProperty(LayeredCauldronBlock.LEVEL)) y = p.getY() + (6 + 3 * state.getValue(LayeredCauldronBlock.LEVEL)) / 16.0;
                sound = SoundEvents.FIRE_EXTINGUISH; particle = ParticleTypes.CLOUD; count = 2; pitch = 1.4F;
                level.sendParticles(ParticleTypes.SPLASH, x, y, z, 2, .06, .02, .06, .012);
            }
            case COOL -> {
                sound = SoundEvents.CHAIN_HIT; particle = ParticleTypes.SMOKE; count = 1; pitch = 1.4F;
            }
            case TABLE -> {
                sound = switch (op) {
                    case LEATHER, WINGS -> SoundEvents.ARMOR_EQUIP_LEATHER.value();
                    case CHAIN -> SoundEvents.ARMOR_EQUIP_CHAIN.value();
                    case DISMANTLE -> SoundEvents.GRINDSTONE_USE;
                    default -> SoundEvents.SMITHING_TABLE_USE;
                };
                var fragment = switch (op) {
                    case GILD -> Items.GOLD_NUGGET;
                    case LEATHER -> Items.LEATHER;
                    case CHAIN -> Items.CHAIN;
                    case WINGS -> Items.PHANTOM_MEMBRANE;
                    case MASK -> Items.CARVED_PUMPKIN;
                    case TURTLE -> Items.TURTLE_SCUTE;
                    case LAMP -> Items.LANTERN;
                    default -> item.getItem();
                };
                particle = new ItemParticleOption(ParticleTypes.ITEM, fragment.getDefaultInstance());
                count = 2;
            }
            default -> throw new IllegalStateException("Missing smith work cue");
        }
        if (station != SmithWork.Station.COOL) smith.swing(InteractionHand.MAIN_HAND, true);
        level.playSound(null, p, sound, SoundSource.BLOCKS, station == SmithWork.Station.COOL ? .13F : .36F, pitch);
        level.sendParticles(particle, x, y, z, count, .06, .025, .06, .012);
    }
}
