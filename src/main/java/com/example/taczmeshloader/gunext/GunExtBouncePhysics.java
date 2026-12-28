package com.example.taczmeshloader.gunext;

/**
 * Pure-math bounce physics helper for {@link GunExtBulletData.Mode#BOUNCE_GRENADE}.
 * Decoupled from Minecraft entity/world classes so bounce, floor-resting, entity deflection,
 * and post-bounce fuse tightening can be unit-tested headlessly.
 */
public final class GunExtBouncePhysics {

    public static final class StepResult {
        public final double vx, vy, vz;
        public final double px, py, pz;
        public final boolean playBounceSound;
        public final boolean shouldDetonate;
        public final boolean resting;

        public StepResult(double vx, double vy, double vz,
                          double px, double py, double pz,
                          boolean playBounceSound, boolean shouldDetonate, boolean resting) {
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.px = px;
            this.py = py;
            this.pz = pz;
            this.playBounceSound = playBounceSound;
            this.shouldDetonate = shouldDetonate;
            this.resting = resting;
        }
    }

    private static final double FLOOR_REST_VY = 0.065;
    private static final double MIN_BOUNCE_SPEED_SQR = 0.015;
    private static final int BOUNCE_COOLDOWN_TICKS = 2;
    public static final int ENTITY_REHIT_GRACE_TICKS = 3;

    public static boolean shouldIgnoreEntityRehit(GunExtBulletData d, int entityId) {
        return entityId >= 0
                && entityId == d.lastBounceEntityId
                && (d.ageTicks - d.lastEntityBounceTick) < ENTITY_REHIT_GRACE_TICKS;
    }

    private GunExtBouncePhysics() {}

    /**
     * Surface-normal offset keeping the rendered plasma orb strictly above grass/floor faces.
     */
    public static double surfaceClearance(GunExtBulletData d) {
        return Math.max(0.22, d.orbScale * 0.78);
    }

    /**
     * Pure non-mutating preview of a block bounce for client-side prediction.
     */
    public static StepResult previewBlockHit(GunExtBulletData d,
                                             double vx, double vy, double vz,
                                             double hitX, double hitY, double hitZ,
                                             int stepX, int stepY, int stepZ) {
        GunExtBulletData copy = new GunExtBulletData();
        copy.mode = d.mode;
        copy.explodeOnImpact = d.explodeOnImpact;
        copy.bounceWallRate = d.bounceWallRate;
        copy.bounceGroundRate = d.bounceGroundRate;
        copy.bouncesLeft = d.bouncesLeft;
        copy.fuseTicks = d.fuseTicks;
        copy.postBounceFuseTicks = d.postBounceFuseTicks;
        copy.orbScale = d.orbScale;
        copy.ageTicks = d.ageTicks;
        copy.bounced = d.bounced;
        copy.resting = d.resting;
        copy.lastBounceTick = d.lastBounceTick;
        return onBlockHit(copy, vx, vy, vz, hitX, hitY, hitZ, stepX, stepY, stepZ);
    }

    public static StepResult onBlockHit(GunExtBulletData d,
                                        double vx, double vy, double vz,
                                        double hitX, double hitY, double hitZ,
                                        int stepX, int stepY, int stepZ) {
        if (d.mode != GunExtBulletData.Mode.BOUNCE_GRENADE || d.explodeOnImpact) {
            return new StepResult(vx, vy, vz, hitX, hitY, hitZ, false, true, false);
        }

        double clearance = surfaceClearance(d);
        double px = hitX + stepX * clearance;
        double py = hitY + stepY * clearance;
        double pz = hitZ + stepZ * clearance;

        if (d.resting) {
            return new StepResult(0.0, 0.0, 0.0, px, py, pz, false, false, true);
        }

        tightenFuseOnFirstBounce(d);

        double speedSqr = vx * vx + vy * vy + vz * vz;
        double nvx = vx, nvy = vy, nvz = vz;
        if (stepX != 0) {
            nvx = -vx * d.bounceWallRate;
            nvy = vy * 0.85;
            nvz = vz * 0.85;
        } else if (stepZ != 0) {
            nvz = -vz * d.bounceWallRate;
            nvx = vx * 0.85;
            nvy = vy * 0.85;
        } else if (stepY < 0) {
            // Ceiling hit uses wall restitution instead of floor damping.
            nvy = -vy * d.bounceWallRate;
            nvx = vx * 0.85;
            nvz = vz * 0.85;
        } else if (stepY > 0) {
            nvy = -vy * d.bounceGroundRate;
            nvx = vx * 0.48;
            nvz = vz * 0.48;
        }

        boolean cooldownReady = (d.ageTicks - d.lastBounceTick) >= BOUNCE_COOLDOWN_TICKS;
        boolean playBounceSound = false;
        if (cooldownReady && d.bouncesLeft > 0) {
            if (speedSqr > MIN_BOUNCE_SPEED_SQR) {
                playBounceSound = true;
            }
            d.bouncesLeft--;
            d.lastBounceTick = d.ageTicks;
        }

        boolean isFloor = stepY > 0;
        if (isFloor && (Math.abs(nvy) < FLOOR_REST_VY || d.bouncesLeft <= 0)) {
            d.resting = true;
            return new StepResult(0.0, 0.0, 0.0, px, py, pz, playBounceSound, false, true);
        }
        if (d.bouncesLeft <= 0) {
            // Wall hit after bounces are exhausted: dampen and let it drop/wait for fuse, never explode early.
            return new StepResult(nvx * 0.25, Math.min(nvy, 0.0), nvz * 0.25, px, py, pz, false, false, false);
        }
        return new StepResult(nvx, nvy, nvz, px, py, pz, playBounceSound, false, false);
    }

    public static StepResult onEntityHit(GunExtBulletData d,
                                         double vx, double vy, double vz,
                                         double startX, double startY, double startZ,
                                         double hitX, double hitY, double hitZ,
                                         int entityId) {
        StepResult base = onEntityHit(d, vx, vy, vz);
        if (base.shouldDetonate) {
            return new StepResult(base.vx, base.vy, base.vz, hitX, hitY, hitZ,
                    base.playBounceSound, true, base.resting);
        }
        d.lastBounceEntityId = entityId;
        d.lastEntityBounceTick = d.ageTicks;

        double dx = hitX - startX;
        double dy = hitY - startY;
        double dz = hitZ - startZ;
        double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);
        double px, py, pz;
        if (segLen > 1e-4) {
            double pull = Math.min(segLen, 0.15);
            double inv = pull / segLen;
            px = hitX - dx * inv;
            py = hitY - dy * inv;
            pz = hitZ - dz * inv;
        } else {
            px = startX;
            py = startY;
            pz = startZ;
        }
        return new StepResult(base.vx, base.vy, base.vz, px, py, pz,
                base.playBounceSound, false, false);
    }

    public static StepResult onEntityHit(GunExtBulletData d, double vx, double vy, double vz) {
        if (d.mode != GunExtBulletData.Mode.BOUNCE_GRENADE || d.explodeOnImpact) {
            return new StepResult(vx, vy, vz, 0.0, 0.0, 0.0, false, true, false);
        }
        tightenFuseOnFirstBounce(d);
        boolean cooldownReady = (d.ageTicks - d.lastBounceTick) >= BOUNCE_COOLDOWN_TICKS;
        boolean playBounceSound = cooldownReady;
        if (cooldownReady) {
            d.lastBounceTick = d.ageTicks;
            if (d.bouncesLeft > 0) {
                d.bouncesLeft--;
            }
        }
        double nvx = -vx * 0.12;
        double nvy = Math.max(0.05, Math.abs(vy) * 0.12);
        double nvz = -vz * 0.12;
        return new StepResult(nvx, nvy, nvz, 0.0, 0.0, 0.0, playBounceSound, false, false);
    }

    private static void tightenFuseOnFirstBounce(GunExtBulletData d) {
        if (!d.bounced) {
            d.bounced = true;
            if (d.postBounceFuseTicks > 0) {
                d.fuseTicks = Math.min(d.fuseTicks, d.ageTicks + d.postBounceFuseTicks);
            }
        }
    }
}
