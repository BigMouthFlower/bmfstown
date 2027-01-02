package com.bmf.bmfstown.network;

import com.bmf.bmfstown.BmfTown;
import com.bmf.bmfstown.entity.CombatHit;
import java.util.UUID;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * One authoritative lethal-dismemberment result for a resident death.
 * Sent once to every tracking client; includes the accepted kind, attack geometry,
 * display strength, target pose/equipment snapshot and cosmetic seed so temporary
 * body parts can live independently of the dying entity and packet ordering.
 */
public record CombatDismemberCue(
        int entityId, UUID entityUuid, long serial,
        CombatHit.Special special, CombatHit.Part part, CombatHit.Action action,
        CombatHit.Weapon weapon, CombatHit.Type hitType,
        float healthLost, float effectiveStrength, float impulse, long seed,
        float dirX, float dirY, float dirZ,
        float lookX, float lookY, float lookZ,
        float posX, float posY, float posZ, float bodyYaw,
        String skinId, boolean leftHanded,
        ItemStack head, ItemStack chest, ItemStack legs, ItemStack feet,
        ItemStack mainHand, ItemStack offHand,
        int attackerId) implements CustomPacketPayload {

    public CombatDismemberCue {
        if (special == null) special = CombatHit.Special.NONE;
        if (part == null) part = CombatHit.Part.TORSO;
        if (action == null) action = CombatHit.Action.NORMAL;
        if (weapon == null) weapon = CombatHit.Weapon.OTHER;
        if (hitType == null) hitType = CombatHit.Type.BLUNT;
        if (!Float.isFinite(healthLost) || healthLost < 0F) healthLost = 0F;
        if (!Float.isFinite(effectiveStrength) || effectiveStrength < 0F) effectiveStrength = 0F;
        if (!Float.isFinite(impulse) || impulse < 0F) impulse = 0F;
        if (!Float.isFinite(dirX) || !Float.isFinite(dirY) || !Float.isFinite(dirZ)) {
            dirX = 0F; dirY = 0F; dirZ = 1F;
        }
        if (!Float.isFinite(lookX) || !Float.isFinite(lookY) || !Float.isFinite(lookZ)) {
            lookX = 0F; lookY = 0F; lookZ = 1F;
        }
        if (!Float.isFinite(posX) || !Float.isFinite(posY) || !Float.isFinite(posZ)) {
            posX = 0F; posY = 0F; posZ = 0F;
        }
        if (!Float.isFinite(bodyYaw)) bodyYaw = 0F;
        if (skinId == null || skinId.length() > 256) skinId = "";
        head = normalize(head);
        chest = normalize(chest);
        legs = normalize(legs);
        feet = normalize(feet);
        mainHand = normalize(mainHand);
        offHand = normalize(offHand);
        if (attackerId < 0) attackerId = 0;
    }

    private static ItemStack normalize(ItemStack stack) {
        return stack == null || stack.isEmpty() ? ItemStack.EMPTY : stack.copyWithCount(1);
    }

    public static final Type<CombatDismemberCue> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(BmfTown.MOD_ID, "combat_dismember"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CombatDismemberCue> CODEC = StreamCodec.of(
        (buf, c) -> {
            buf.writeVarInt(c.entityId); buf.writeUUID(c.entityUuid); buf.writeVarLong(c.serial);
            buf.writeEnum(c.special); buf.writeEnum(c.part); buf.writeEnum(c.action);
            buf.writeEnum(c.weapon); buf.writeEnum(c.hitType);
            buf.writeFloat(c.healthLost); buf.writeFloat(c.effectiveStrength);
            buf.writeFloat(c.impulse); buf.writeLong(c.seed);
            buf.writeFloat(c.dirX); buf.writeFloat(c.dirY); buf.writeFloat(c.dirZ);
            buf.writeFloat(c.lookX); buf.writeFloat(c.lookY); buf.writeFloat(c.lookZ);
            buf.writeFloat(c.posX); buf.writeFloat(c.posY); buf.writeFloat(c.posZ);
            buf.writeFloat(c.bodyYaw);
            buf.writeUtf(c.skinId); buf.writeBoolean(c.leftHanded);
            for (ItemStack stack : new ItemStack[]{c.head, c.chest, c.legs, c.feet, c.mainHand, c.offHand}) {
                ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
            }
            buf.writeVarInt(c.attackerId);
        },
        buf -> {
            int entityId = buf.readVarInt();
            UUID entityUuid = buf.readUUID();
            long serial = buf.readVarLong();
            CombatHit.Special special = buf.readEnum(CombatHit.Special.class);
            CombatHit.Part part = buf.readEnum(CombatHit.Part.class);
            CombatHit.Action action = buf.readEnum(CombatHit.Action.class);
            CombatHit.Weapon weapon = buf.readEnum(CombatHit.Weapon.class);
            CombatHit.Type type = buf.readEnum(CombatHit.Type.class);
            float healthLost = buf.readFloat();
            float effective = buf.readFloat();
            float impulse = buf.readFloat();
            long seed = buf.readLong();
            float dx = buf.readFloat(), dy = buf.readFloat(), dz = buf.readFloat();
            float lx = buf.readFloat(), ly = buf.readFloat(), lz = buf.readFloat();
            float px = buf.readFloat(), py = buf.readFloat(), pz = buf.readFloat();
            float yaw = buf.readFloat();
            String skin = buf.readUtf();
            boolean leftHanded = buf.readBoolean();
            ItemStack head = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            ItemStack chest = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            ItemStack legs = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            ItemStack feet = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            ItemStack main = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            ItemStack off = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
            int attackerId = buf.readVarInt();
            return new CombatDismemberCue(entityId, entityUuid, serial, special, part, action, weapon, type,
                    healthLost, effective, impulse, seed, dx, dy, dz, lx, ly, lz, px, py, pz, yaw,
                    skin, leftHanded, head, chest, legs, feet, main, off, attackerId);
        });

    @Override public Type<CombatDismemberCue> type() { return TYPE; }

    static void register(PayloadRegistrar registrar) {
        registrar.playToClient(TYPE, CODEC, (cue, ctx) -> ctx.enqueueWork(
            () -> com.bmf.bmfstown.client.combat.CombatSeparation.acceptDismemberCue(cue)));
    }
}
