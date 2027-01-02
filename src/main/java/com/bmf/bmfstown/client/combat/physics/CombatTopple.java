package com.bmf.bmfstown.client.combat.physics;

import com.bmf.bmfstown.client.combat.CombatBlood;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Procedural delayed topple for one composite lower body. It is not a ragdoll:
 * brief stance, imbalance, accelerating fall around the foot contact line, then settle.
 */
final class CombatTopple {
    private static final double FALL_LIMIT = 1.50D;
    private enum Phase { HOLD, IMBALANCE, FALL, SETTLE, AIR }

    private final CombatBodies.Body body;
    private final Vec3 axis, fallDir, waistLocal;
    private final long seed;
    private final float strength;
    private final int holdTicks, imbalanceTicks, settleTicks;
    private final double accel, leanTarget, slideLength, footLift;
    private Phase phase;
    private int tick;
    private double theta, angVel, contactTheta;
    private Vec3 pivot, settleStart, horizontal = Vec3.ZERO;
    private double vy, groundY;
    private final Quaternionf q = new Quaternionf();
    private final Vector3f v = new Vector3f();

    CombatTopple(ClientLevel level, CombatBodies.Body body, Vec3 fallDirection, Vec3 targetMotion, float strength, long seed, Vec3 waistLocal) {
        this.body = body;
        this.fallDir = horizontal(fallDirection, new Vec3(0, 0, 1));
        this.waistLocal = waistLocal != null && waistLocal.lengthSqr() > 1e-4 ? waistLocal : new Vec3(0, .75, 0);
        this.axis = new Vec3(0, 1, 0).cross(fallDir).normalize();
        this.seed = seed;
        this.strength = Math.clamp(strength, 0f, 1f);
        Random r = new Random(seed ^ 0x51ed270bL);
        this.holdTicks = 4 + r.nextInt(2);
        this.imbalanceTicks = 4 + r.nextInt(3);
        this.settleTicks = 4 + r.nextInt(3);
        this.accel = 0.085 + r.nextDouble() * 0.035;
        this.leanTarget = 0.09 + r.nextDouble() * 0.07;
        this.slideLength = (0.04 + 0.10 * this.strength) * (0.55 + r.nextDouble() * 0.45);
        this.footLift = 0.105;
        Double ground = groundBelow(level, body.p, 1.5);
        if (ground != null && Math.abs(ground - body.p.y) <= 0.38) {
            groundY = ground;
            body.p = new Vec3(body.p.x, groundY, body.p.z);
            pivot = body.p;
            phase = Phase.HOLD;
        } else {
            groundY = ground == null ? Double.NaN : ground;
            phase = Phase.AIR;
            vy = targetMotion == null ? 0 : Math.clamp(targetMotion.y, -0.45, 0.15);
            horizontal = targetMotion == null ? Vec3.ZERO : new Vec3(targetMotion.x, 0, targetMotion.z).scale(.85);
        }
        apply();
    }

    boolean advance(ClientLevel level, CombatBodies.Body body) {
        tick++;
        switch (phase) {
            case HOLD -> {
                double sway = Math.sin(tick * 1.35) * (0.008 + 0.009 * strength);
                body.p = pivot.add(fallDir.scale(sway * .55)).add(axis.scale(sway * .3));
                theta = Math.max(0, sway * .35);
                if (tick >= holdTicks) { phase = Phase.IMBALANCE; tick = 0; }
            }
            case IMBALANCE -> {
                double u = Math.clamp(tick / (double) imbalanceTicks, 0, 1);
                double eased = u * u * (3 - 2 * u);
                double next = leanTarget * eased;
                angVel = Math.max(0.012, next - theta);
                theta = next;
                double sway = Math.sin(tick * 1.9) * 0.006 * (1 - u);
                body.p = pivot.add(fallDir.scale(sway)).add(0, footLift * Math.sin(theta), 0);
                if (tick >= imbalanceTicks) { phase = Phase.FALL; tick = 0; }
            }
            case FALL -> {
                theta += angVel;
                angVel += accel * Math.sin(Math.max(theta, 0.07));
                if (theta >= FALL_LIMIT) {
                    theta = FALL_LIMIT;
                    phase = Phase.SETTLE;
                    tick = 0;
                    contactTheta = theta;
                    settleStart = pivot.add(fallDir.scale(slideAt(FALL_LIMIT)));
                    angVel = 0;
                    CombatBlood.bisectLand(level, waistWorld(), strength, seed ^ 0x9e3779b9L);
                }
                body.p = pivot.add(fallDir.scale(slideAt(theta))).add(0, footLift * Math.sin(theta), 0);
            }
            case SETTLE -> {
                double u = Math.clamp(tick / (double) settleTicks, 0, 1);
                double ease = 1 - (1 - u) * (1 - u);
                double rebound = -0.035 * Math.sin(Math.PI * u) * Math.exp(-0.45 * u);
                theta = contactTheta + rebound;
                body.p = settleStart.add(fallDir.scale(slideLength * ease)).add(0, footLift * Math.sin(theta), 0);
                if (tick >= settleTicks) {
                    theta = FALL_LIMIT;
                    body.p = settleStart.add(fallDir.scale(slideLength)).add(0, footLift * Math.sin(theta), 0);
                    finish(level, body);
                    return true;
                }
            }
            case AIR -> {
                body.p = body.p.add(horizontal.x, vy, horizontal.z);
                vy -= 0.03;
                horizontal = horizontal.scale(.992);
                vy *= .995;
                theta += 0.006;
                if (body.p.y < level.getMinBuildHeight() - 4) return false;
                Double ground = groundBelow(level, body.p, 4.0);
                if (ground != null) groundY = ground;
                if (!Double.isNaN(groundY) && body.p.y <= groundY) {
                    body.p = new Vec3(body.p.x, groundY, body.p.z);
                    pivot = body.p;
                    phase = Phase.FALL;
                    tick = 0;
                    angVel = 0.06 + strength * 0.04;
                    horizontal = Vec3.ZERO;
                    vy = 0;
                    CombatBlood.bisectLand(level, waistWorld(), strength, seed ^ 0x9e3779b9L);
                }
            }
        }
        apply();
        if (phase != Phase.AIR && phase != Phase.SETTLE) {
            int code = phase == Phase.FALL ? 1 : 0;
            CombatBlood.bisectJet(level, waistWorld(), up(), strength, code, body.age, seed);
        }
        return true;
    }

    private double slideAt(double atTheta) {
        double ratio = Math.clamp(atTheta / FALL_LIMIT, 0, 1);
        return slideLength * ratio * ratio * .35;
    }

    private void finish(ClientLevel level, CombatBodies.Body body) {
        body.v = Vec3.ZERO;
        body.spin = Vec3.ZERO;
        body.sleeping = true;
        apply();
        CombatBlood.bisectRestDrip(level, waistWorld(), up(), strength, seed ^ 0x85ebca6bL, 36 + (int) (strength * 18));
        if (body.onRest != null) {
            var callback = body.onRest;
            body.onRest = null;
            var center = body.p.add(rotate(waistLocal.scale(.5)));
            callback.settled(new CombatFlight.Rest(body.piece, body.segment, center,
                    body.orientation.x, body.orientation.y, body.orientation.z, body.orientation.w));
        }
    }

    private void apply() {
        q.fromAxisAngleRad((float) axis.x, (float) axis.y, (float) axis.z, (float) theta);
        body.orientation.set(q);
    }

    private Vec3 waistWorld() {
        q.transform(v.set((float) waistLocal.x, (float) waistLocal.y, (float) waistLocal.z));
        return body.p.add(v.x, v.y, v.z);
    }
    private Vec3 up() {
        q.transform(v.set(0, 1, 0));
        return new Vec3(v.x, v.y, v.z);
    }
    private Vec3 rotate(Vec3 local) {
        q.transform(v.set((float) local.x, (float) local.y, (float) local.z));
        return new Vec3(v.x, v.y, v.z);
    }

    private static Vec3 horizontal(Vec3 v, Vec3 fallback) {
        if (v != null && Double.isFinite(v.x) && Double.isFinite(v.z)) {
            var h = new Vec3(v.x, 0, v.z);
            if (h.lengthSqr() > 1e-6) return h.normalize();
        }
        return fallback;
    }

    private static Double groundBelow(ClientLevel level, Vec3 at, double range) {
        var player = Minecraft.getInstance().player;
        var hit = level.clip(new ClipContext(at.add(0, .35, 0), at.add(0, -range, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getLocation().y : null;
    }
}
