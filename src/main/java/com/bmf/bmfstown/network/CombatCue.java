package com.bmf.bmfstown.network;

import java.util.UUID;
import com.bmf.bmfstown.entity.CombatHit;
import com.bmf.bmfstown.BmfTown;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Ephemeral presentation of a server-observed action, never a request to change game state.
 * One authoritative result is sent to every tracking client through this existing channel.
 */
public record CombatCue(int entityId, UUID uuid, long serial, Kind kind,
        float x, float y, float z, float strength, int variant, float healthLost, CombatHit hit,
        int attackerId) implements CustomPacketPayload {
    public CombatCue(int id, UUID uuid, long serial, Kind kind, float x, float y, float z,
                     float strength, int variant, float healthLost, CombatHit hit) {
        this(id, uuid, serial, kind, x, y, z, strength, variant, healthLost, hit, 0);
    }
    public CombatCue(int id, UUID uuid, long serial, Kind kind, float x, float y, float z,
                     float strength, int variant, float healthLost) {
        this(id, uuid, serial, kind, x, y, z, strength, variant, healthLost, null, 0);
    }
    public CombatCue(int id, UUID uuid, long serial, Kind kind, float x, float y, float z,
                     float strength, int variant) {
        this(id, uuid, serial, kind, x, y, z, strength, variant, 0F, null, 0);
    }
    public CombatCue(int id, UUID uuid, long serial, Kind kind, float x, float y, float z, float strength) {
        this(id, uuid, serial, kind, x, y, z, strength, 0, 0F, null, 0);
    }
    public CombatCue {
        if (!Float.isFinite(healthLost) || healthLost <= 0F) healthLost = 0F;
        if (kind != Kind.HIT && kind != Kind.HEAVY_HIT && kind != Kind.ARMOR && kind != Kind.BISECTION) {
            healthLost = 0F;
        }
        if (healthLost == 0F && kind != Kind.BISECTION) hit = null;
        if (hit != null) {
            float trauma = hit.trauma();
            if (!Float.isFinite(trauma) || trauma < 0F) {
                hit = new CombatHit(hit.part(), hit.type(), hit.weapon(), hit.action(),
                        hit.armorWorn(), hit.armorApplied(), hit.protectedPart(), 0F);
            }
        }
        if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) { x = 0F; y = 0F; z = 0F; }
        if (!Float.isFinite(strength)) strength = 0F;
        if (attackerId < 0) attackerId = 0;
    }
    public enum Kind { SWORD_DIAGONAL, SWORD_HORIZONTAL, SWORD_HEAVY, SWORD_QUICK, THRUST,
        AXE, MACE, BOW, CROSSBOW, HIT, HEAVY_HIT, ARMOR, BLOCK_LEFT, BLOCK_RIGHT, BLOCK_LOW, DISABLE, BREAK, PREPARE, CANCEL, REBOUND, BISECTION }

    public static final Type<CombatCue> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "combat_cue"));
    public static final StreamCodec<FriendlyByteBuf, CombatCue> CODEC = StreamCodec.of(
        (b,c) -> { b.writeVarInt(c.entityId); b.writeUUID(c.uuid); b.writeVarLong(c.serial);
            b.writeEnum(c.kind); b.writeFloat(c.x); b.writeFloat(c.y); b.writeFloat(c.z); b.writeFloat(c.strength);
            b.writeVarInt(c.variant); b.writeFloat(c.healthLost);
            b.writeNullable(c.hit,(buf,h)->{
                buf.writeEnum(h.part()); buf.writeEnum(h.type()); buf.writeEnum(h.weapon()); buf.writeEnum(h.action());
                buf.writeBoolean(h.armorWorn()); buf.writeBoolean(h.armorApplied()); buf.writeBoolean(h.protectedPart());
                buf.writeFloat(h.trauma());
            });
            b.writeVarInt(c.attackerId);
        },
        b -> new CombatCue(b.readVarInt(), b.readUUID(), b.readVarLong(), b.readEnum(Kind.class),
            b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readVarInt(), b.readFloat(),
            b.readNullable(buf->new CombatHit(buf.readEnum(CombatHit.Part.class), buf.readEnum(CombatHit.Type.class),
                buf.readEnum(CombatHit.Weapon.class), buf.readEnum(CombatHit.Action.class),
                buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readFloat())),
            b.readVarInt()));

    @Override public Type<CombatCue> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(TYPE, CODEC, (cue, ctx) -> ctx.enqueueWork(
            () -> com.bmf.bmfstown.client.combat.CombatVisuals.accept(cue)));
    }
}
