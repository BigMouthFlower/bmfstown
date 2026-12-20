package com.bmf.bmfstown.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Server-thread rendezvous registry for equipment repairs.
 *
 * <p>A session only names the two participants, the anvil and the expected
 * original stack descriptor. It never owns or escorts an item: until the
 * single atomic transaction, every stack stays in its original slot. Stale
 * sessions (unloaded/removed participants, cancelled goals, reloads) are
 * dropped without touching inventory or chest contents.
 */
public final class EquipmentRepairCoordinator {

    private static final long STALE_GRACE_TICKS = 60L;

    private static final Map<ServerLevel, LevelSessions> LEVELS = new WeakHashMap<>();

    private EquipmentRepairCoordinator() {
    }

    private static final class LevelSessions {
        final Map<UUID, Session> byCustomer = new HashMap<>();
        final Map<UUID, Session> byBlacksmith = new HashMap<>();
        final Map<Long, Session> byAnvil = new HashMap<>();
    }

    public static final class Session {
        private final UUID townId;
        private final BlockPos anvilPos;
        private final UUID customerId;
        private final UUID blacksmithId;
        private final EquipmentRepairRules.SlotRef slot;
        private ItemStack expected;
        void expectRepaired(ItemStack item) { expected=item.copy(); }
        private final long createdAt;
        private long lastCustomerSeen;
        private long lastBlacksmithSeen;
        private boolean customerArrived;
        private boolean blacksmithArrived;
        private boolean closed;

        private Session(UUID townId, BlockPos anvilPos, UUID customerId, UUID blacksmithId,
                       EquipmentRepairRules.SlotRef slot, ItemStack expected, long now) {
            this.townId = townId;
            this.anvilPos = anvilPos.immutable();
            this.customerId = customerId;
            this.blacksmithId = blacksmithId;
            this.slot = slot;
            this.expected = expected.copy();
            this.createdAt = now;
            this.lastCustomerSeen = now;
            this.lastBlacksmithSeen = now;
        }

        public UUID townId() {
            return this.townId;
        }

        public BlockPos anvilPos() {
            return this.anvilPos;
        }

        public UUID customerId() {
            return this.customerId;
        }

        public UUID blacksmithId() {
            return this.blacksmithId;
        }

        public EquipmentRepairRules.SlotRef slot() {
            return this.slot;
        }

        /** Do not mutate the returned stack; it is the final-revalidation snapshot. */
        public ItemStack expected() {
            return this.expected;
        }

        public long createdAt() {
            return this.createdAt;
        }

        public boolean customerArrived() {
            return this.customerArrived;
        }

        public boolean blacksmithArrived() {
            return this.blacksmithArrived;
        }

        public boolean closed() {
            return this.closed;
        }

        public boolean hasCustomer(UUID id) {
            return this.customerId.equals(id);
        }

        public boolean hasBlacksmith(UUID id) {
            return this.blacksmithId.equals(id);
        }

        void touch(boolean customer, long now) {
            if (customer) {
                this.lastCustomerSeen = now;
            } else {
                this.lastBlacksmithSeen = now;
            }
        }

        void markArrived(boolean customer, boolean arrived) {
            if (customer) {
                this.customerArrived = arrived;
            } else {
                this.blacksmithArrived = arrived;
            }
        }

        boolean stale(long now) {
            return this.closed
                    || now - this.lastCustomerSeen > STALE_GRACE_TICKS
                    || now - this.lastBlacksmithSeen > STALE_GRACE_TICKS;
        }
    }

    @Nullable
    private static LevelSessions sessions(ServerLevel level) {
        return LEVELS.get(level);
    }

    private static LevelSessions sessionsOrCreate(ServerLevel level) {
        return LEVELS.computeIfAbsent(level, ignored -> new LevelSessions());
    }

    private static void cleanup(ServerLevel level, long now) {
        LevelSessions state = sessions(level);
        if (state == null) {
            return;
        }
        // Collect first: drop mutates the maps.
        var unique = new ArrayList<Session>();
        for (Session session : state.byCustomer.values()) {
            if (!unique.contains(session)) {
                unique.add(session);
            }
        }
        for (Session session : state.byBlacksmith.values()) {
            if (!unique.contains(session)) {
                unique.add(session);
            }
        }
        for (Session session : unique) {
            if (session.stale(now)) {
                drop(level, state, session);
            }
        }
        if (state.byCustomer.isEmpty() && state.byBlacksmith.isEmpty() && state.byAnvil.isEmpty()) {
            LEVELS.remove(level);
        }
    }

    private static void drop(ServerLevel level, LevelSessions state, Session session) {
        session.closed = true;
        if (state.byCustomer.get(session.customerId) == session) {
            state.byCustomer.remove(session.customerId);
        }
        if (state.byBlacksmith.get(session.blacksmithId) == session) {
            state.byBlacksmith.remove(session.blacksmithId);
        }
        if (state.byAnvil.get(session.anvilPos.asLong()) == session) {
            state.byAnvil.remove(session.anvilPos.asLong());
        }
    }

    public static synchronized boolean anvilBusy(ServerLevel level, BlockPos anvilPos) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state != null && state.byAnvil.containsKey(anvilPos.asLong());
    }

    public static synchronized boolean customerBusy(ServerLevel level, UUID customerId) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state != null && state.byCustomer.containsKey(customerId);
    }

    public static synchronized boolean blacksmithBusy(ServerLevel level, UUID blacksmithId) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state != null && state.byBlacksmith.containsKey(blacksmithId);
    }

    @Nullable
    public static synchronized Session byCustomer(ServerLevel level, UUID customerId) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state == null ? null : state.byCustomer.get(customerId);
    }

    @Nullable
    public static synchronized Session byBlacksmith(ServerLevel level, UUID blacksmithId) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state == null ? null : state.byBlacksmith.get(blacksmithId);
    }

    @Nullable
    public static synchronized Session byAnvil(ServerLevel level, BlockPos anvilPos) {
        cleanup(level, level.getGameTime());
        LevelSessions state = sessions(level);
        return state == null ? null : state.byAnvil.get(anvilPos.asLong());
    }

    @Nullable
    public static synchronized Session create(ServerLevel level, UUID townId, BlockPos anvilPos,
                                              UUID customerId, UUID blacksmithId,
                                              EquipmentRepairRules.SlotRef slot, ItemStack expected) {
        if (level == null || townId == null || anvilPos == null || customerId == null
                || blacksmithId == null || slot == null || expected == null
                || customerId.equals(blacksmithId)) {
            return null;
        }
        long now = level.getGameTime();
        cleanup(level, now);
        LevelSessions state = sessionsOrCreate(level);
        if (state.byCustomer.containsKey(customerId)
                || state.byBlacksmith.containsKey(blacksmithId)
                || state.byCustomer.containsKey(blacksmithId)
                || state.byAnvil.containsKey(anvilPos.asLong())
                || WorkshopClaims.isTaken(level,anvilPos.asLong(),blacksmithId)) {
            return null;
        }
        Session session = new Session(townId, anvilPos, customerId, blacksmithId, slot, expected, now);
        state.byCustomer.put(customerId, session);
        state.byBlacksmith.put(blacksmithId, session);
        state.byAnvil.put(anvilPos.asLong(), session);
        return session;
    }

    public static synchronized void release(ServerLevel level, @Nullable Session session) {
        if (level == null || session == null) {
            return;
        }
        LevelSessions state = sessions(level);
        if (state != null) {
            drop(level, state, session);
            if (state.byCustomer.isEmpty() && state.byBlacksmith.isEmpty()
                    && state.byAnvil.isEmpty()) {
                LEVELS.remove(level);
            }
        } else {
            session.closed = true;
        }
    }
}
