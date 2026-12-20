package com.bmf.bmfstown.book;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/** Read-only bookshelf inspection. Never changes storage, comparator state or interaction. */
public final class BookshelfPreview {
    private static final double MAX_REACH = 8.0;

    private BookshelfPreview() {}

    public static int slot(BlockState state, BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || !state.is(Blocks.CHISELED_BOOKSHELF)) return -1;
        return ((ChiseledBookShelfBlock) state.getBlock()).getHitSlot(hit, state).orElse(-1);
    }

    public static boolean occupied(BlockState state, int slot) {
        return state.is(Blocks.CHISELED_BOOKSHELF) && slot >= 0
                && slot < ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.size()
                && state.getValue(ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.get(slot));
    }

    /** A rejected target sends no information; an accepted but empty slot returns an empty name. */
    public static Optional<Component> lookup(Player player, Level level, BlockPos pos, int slot) {
        return inspect(player, level, pos, slot).map(Preview::text);
    }

    public record Preview(Component text, int appearance) {}
    public static Optional<Preview> inspect(Player player, Level level, BlockPos pos, int slot) {
        if (slot < 0 || slot >= ChiseledBookShelfBlockEntity.MAX_BOOKS_IN_STORAGE
                || player.level() != level || !player.isAlive()) return Optional.empty();

        Vec3 eye = player.getEyePosition();
        double reach = Math.min(player.blockInteractionRange(), MAX_REACH);
        if (eye.distanceToSqr(Vec3.atCenterOf(pos)) > (reach + 1) * (reach + 1)
                || !level.hasChunkAt(pos)) return Optional.empty();

        // The server receives the current body yaw in movement packets; head yaw can lag a tick.
        Vec3 look = player.calculateViewVector(player.getXRot(), player.getYRot());
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(reach)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (!pos.equals(hit.getBlockPos()) || !eye.closerThan(hit.getLocation(), reach)) return Optional.empty();
        double entityReach = Math.min(player.entityInteractionRange(), eye.distanceTo(hit.getLocation()));
        if (entityReach > 0) {
            Vec3 trace = look.scale(entityReach);
            if (ProjectileUtil.getEntityHitResult(player, eye, eye.add(trace),
                    player.getBoundingBox().expandTowards(trace).inflate(1),
                    entity -> !entity.isSpectator() && entity.isPickable(),
                    entityReach * entityReach) != null) return Optional.empty();
        }

        BlockState state = level.getBlockState(pos);
        if (slot(state, hit) != slot
                || !(level.getBlockEntity(pos) instanceof ChiseledBookShelfBlockEntity shelf)) {
            return Optional.empty();
        }
        var stack = shelf.getItem(slot);
        return Optional.of(new Preview(stack.isEmpty() ? Component.empty() : displayName(stack.getHoverName()), BookBinding.appearance(stack)));
    }

    /** Keep visible text and translation arguments, not hover NBT, commands, styles or lore. */
    static Component displayName(Component name) {
        return new NameText().copy(name, 0);
    }

    private static final class NameText {
        private int remaining = 512;
        private int nodes = 48;

        private String limit(String text) {
            if (text == null) return null;
            int length = Math.min(remaining, text.length());
            if (length < text.length() && length > 0 && Character.isHighSurrogate(text.charAt(length - 1))) length--;
            remaining -= length;
            return text.substring(0, length);
        }

        private MutableComponent copy(Component name, int depth) {
            if (depth > 8 || nodes-- <= 0 || remaining == 0) return Component.empty();
            var content = name.getContents();
            MutableComponent visible;
            if (content instanceof TranslatableContents translation) {
                String key = limit(translation.getKey());
                String fallback = limit(translation.getFallback());
                Object[] original = translation.getArgs();
                Object[] args = new Object[Math.min(original.length, 16)];
                for (int i = 0; i < args.length; i++) {
                    Object arg = original[i];
                    args[i] = arg instanceof Component child ? copy(child, depth + 1)
                            : arg instanceof Number || arg instanceof Boolean ? arg
                            : limit(String.valueOf(arg));
                }
                visible = Component.translatableWithFallback(key, fallback, args);
            } else if (content instanceof PlainTextContents literal) {
                visible = Component.literal(limit(literal.text()));
            } else {
                // Other component kinds are represented by their visible text only.
                visible = Component.literal(limit(MutableComponent.create(content).getString(remaining)));
            }
            for (Component sibling : name.getSiblings()) {
                if (remaining == 0 || nodes <= 0) break;
                visible.append(copy(sibling, depth + 1));
            }
            return visible;
        }
    }
}
