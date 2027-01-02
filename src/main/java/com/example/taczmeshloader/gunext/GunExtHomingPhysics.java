package com.example.taczmeshloader.gunext;

/**
 * Pure-math homing missile launch arc & 3-phase proportional guidance helper.
 * Decoupled from Minecraft entity/world classes so curved salvo trajectories,
 * deterministic server/client steering, and proximity detonation can be unit-tested headlessly.
 */
public final class GunExtHomingPhysics {

    public static final class LaunchResult {
        public final double vx;
        public final double vy;
        public final double vz;

        public LaunchResult(double vx, double vy, double vz) {
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
        }
    }

    public static final class SteerResult {
        public final double vx;
        public final double vy;
        public final double vz;
        public final boolean proximityHit;

        public SteerResult(double vx, double vy, double vz, boolean proximityHit) {
            this.vx = vx;
            this.vy = vy;
            this.vz = vz;
            this.proximityHit = proximityHit;
        }
    }

    private static final float[][] SALVO_OFFSETS_DEG = new float[][]{
            {-22.0f, 22.0f},
            { 22.0f, 20.0f},
            {-14.0f, 28.0f},
            { 14.0f, 28.0f},
            {  0.0f, 32.0f}
    };

    private GunExtHomingPhysics() {}

    public static LaunchResult computeLaunchVelocity(double lookX, double lookY, double lookZ,
                                                     double targetDist, float baseSpeed,
                                                     int salvoIndex, float clearanceScale) {
        double len = Math.sqrt(lookX * lookX + lookY * lookY + lookZ * lookZ);
        double fx = len > 1e-6 ? lookX / len : 0.0;
        double fy = len > 1e-6 ? lookY / len : 0.0;
        double fz = len > 1e-6 ? lookZ / len : 1.0;

        // Build right = normalize(fwd x worldUp), pole-safe fallback
        double rx = -fz;
        double ry = 0.0;
        double rz = fx;
        double rLen = Math.sqrt(rx * rx + rz * rz);
        if (rLen < 1e-4) {
            rx = 1.0;
            ry = 0.0;
            rz = 0.0;
        } else {
            rx /= rLen;
            rz /= rLen;
        }
        // up = right x fwd
        double ux = ry * fz - rz * fy;
        double uy = rz * fx - rx * fz;
        double uz = rx * fy - ry * fx;
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        if (uLen > 1e-6) {
            ux /= uLen;
            uy /= uLen;
            uz /= uLen;
        } else {
            ux = 0.0;
            uy = 1.0;
            uz = 0.0;
        }

        int idx = Math.floorMod(salvoIndex, SALVO_OFFSETS_DEG.length);
        double distScale = clamp((targetDist - 2.5) / 6.5, 0.28, 1.0);
        double clearScale = clamp(clearanceScale, 0.25, 1.0);
        double scale = distScale * clearScale;

        double yawRad = Math.toRadians(SALVO_OFFSETS_DEG[idx][0] * scale);
        double pitchRad = Math.toRadians(SALVO_OFFSETS_DEG[idx][1] * scale);

        // Rotate fwd around up by yawRad, then pitch upward around right by pitchRad (actually rotate around rotated right or world right)
        double[] dir = rotateAxisAngle(fx, fy, fz, ux, uy, uz, yawRad);
        double[] rightRot = rotateAxisAngle(rx, ry, rz, ux, uy, uz, yawRad);
        dir = rotateAxisAngle(dir[0], dir[1], dir[2], rightRot[0], rightRot[1], rightRot[2], pitchRad);

        double dLen = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        double speed = Math.max(0.15, baseSpeed * 0.56);
        if (dLen > 1e-6) {
            return new LaunchResult(dir[0] / dLen * speed, dir[1] / dLen * speed, dir[2] / dLen * speed);
        }
        return new LaunchResult(fx * speed, fy * speed, fz * speed);
    }

    public static SteerResult stepHoming(GunExtBulletData d,
                                         double px, double py, double pz,
                                         double vx, double vy, double vz,
                                         double tx, double ty, double tz,
                                         double targetHalfWidth) {
        double toX = tx - px;
        double toY = ty - py;
        double toZ = tz - pz;
        double distSq = toX * toX + toY * toY + toZ * toZ;
        double dist = Math.sqrt(distSq);

        // Segment-to-point closest distance [pos, pos + vel] -> target center
        double velSq = vx * vx + vy * vy + vz * vz;
        double segDist;
        if (velSq > 1e-8) {
            double tProj = (toX * vx + toY * vy + toZ * vz) / velSq;
            tProj = clamp(tProj, 0.0, 1.0);
            double cx = px + vx * tProj - tx;
            double cy = py + vy * tProj - ty;
            double cz = pz + vz * tProj - tz;
            segDist = Math.sqrt(cx * cx + cy * cy + cz * cz);
        } else {
            segDist = dist;
        }

        double directRad = Math.max(0.75, targetHalfWidth + 0.38);
        double sweepRad = Math.max(0.60, targetHalfWidth + 0.30);
        boolean proximityHit = (d.ageTicks >= 2) && (dist <= directRad || segDist <= sweepRad);

        double baseSpeed = Math.max(0.25, d.homingSpeed);
        double speed;
        double turnMult;
        if (d.ageTicks <= 4) {
            double f = d.ageTicks / 4.0;
            speed = baseSpeed * (0.56 + 0.20 * f);
            turnMult = 0.14 + 0.31 * f;
        } else if (d.ageTicks <= 12) {
            double f = (d.ageTicks - 4) / 8.0;
            speed = baseSpeed * (0.76 + 0.36 * f);
            turnMult = 0.45 + 0.80 * f;
        } else {
            speed = baseSpeed * 1.18;
            turnMult = 1.35;
        }

        double turnRateDeg = Math.max(1.0, d.turnRateDeg);
        if (d.ageTicks >= 4 && dist < 9.0) {
            turnMult *= (1.0 + 1.8 * (1.0 - dist / 9.0));
        }
        double maxTurnDeg = turnRateDeg * turnMult;
        if (d.ageTicks >= 5 && dist < 4.5) {
            maxTurnDeg = Math.max(maxTurnDeg, 75.0);
        }

        double cdx, cdy, cdz;
        if (velSq > 1e-8) {
            double invV = 1.0 / Math.sqrt(velSq);
            cdx = vx * invV;
            cdy = vy * invV;
            cdz = vz * invV;
        } else if (dist > 1e-6) {
            double invD = 1.0 / dist;
            return new SteerResult(toX * invD * speed, toY * invD * speed, toZ * invD * speed, proximityHit);
        } else {
            return new SteerResult(vx, vy, vz, proximityHit);
        }

        if (dist <= 1e-4) {
            return new SteerResult(cdx * speed, cdy * speed, cdz * speed, proximityHit);
        }

        double tdx = toX / dist;
        double tdy = toY / dist;
        double tdz = toZ / dist;

        double dot = clamp(cdx * tdx + cdy * tdy + cdz * tdz, -1.0, 1.0);
        double angle = Math.acos(dot);
        double maxTurnRad = Math.toRadians(maxTurnDeg);
        if (angle <= maxTurnRad || angle <= 1e-5) {
            return new SteerResult(tdx * speed, tdy * speed, tdz * speed, proximityHit);
        }

        double ax, ay, az;
        if (dot < -0.999) {
            // Anti-parallel safe orthogonal fallback axis
            if (Math.abs(cdy) < 0.9) {
                ax = -cdz;
                ay = 0.0;
                az = cdx;
            } else {
                ax = 0.0;
                ay = -cdz;
                az = cdy;
            }
        } else {
            ax = cdy * tdz - cdz * tdy;
            ay = cdz * tdx - cdx * tdz;
            az = cdx * tdy - cdy * tdx;
        }
        double aLen = Math.sqrt(ax * ax + ay * ay + az * az);
        if (aLen < 1e-6) {
            return new SteerResult(tdx * speed, tdy * speed, tdz * speed, proximityHit);
        }
        double[] next = rotateAxisAngle(cdx, cdy, cdz, ax / aLen, ay / aLen, az / aLen, maxTurnRad);
        double nLen = Math.sqrt(next[0] * next[0] + next[1] * next[1] + next[2] * next[2]);
        if (nLen > 1e-6) {
            return new SteerResult(next[0] / nLen * speed, next[1] / nLen * speed, next[2] / nLen * speed, proximityHit);
        }
        return new SteerResult(tdx * speed, tdy * speed, tdz * speed, proximityHit);
    }

    /**
     * Aims a ricochet bounce directly toward a locked target's center while keeping a minimum
     * positive surface-normal component so grazing targets never push the projectile back into the block.
     */
    public static double[] aimBounceTowardsTarget(double bx, double by, double bz,
                                                  double nx, double ny, double nz,
                                                  double tx, double ty, double tz,
                                                  double speed) {
        double dx = tx - bx;
        double dy = ty - by;
        double dz = tz - bz;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (dist <= 1e-5 || speed <= 1e-6) {
            return new double[]{nx * speed, ny * speed, nz * speed};
        }
        dx /= dist;
        dy /= dist;
        dz /= dist;
        double dn = dx * nx + dy * ny + dz * nz;
        if (dn < 0.06) {
            double lift = 0.06 - dn;
            dx += nx * lift;
            dy += ny * lift;
            dz += nz * lift;
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len > 1e-6) {
                dx /= len;
                dy /= len;
                dz /= len;
            } else {
                dx = nx;
                dy = ny;
                dz = nz;
            }
        }
        return new double[]{dx * speed, dy * speed, dz * speed};
    }

    /**
     * Constant-speed angular-clamped steering toward target center ({@code maxTurnDeg} per tick).
     */
    public static double[] steerConstantSpeed(double px, double py, double pz,
                                              double vx, double vy, double vz,
                                              double tx, double ty, double tz,
                                              float maxTurnDeg) {
        double speedSq = vx * vx + vy * vy + vz * vz;
        if (speedSq <= 1e-10 || maxTurnDeg <= 0.0f) {
            return new double[]{vx, vy, vz};
        }
        double toX = tx - px;
        double toY = ty - py;
        double toZ = tz - pz;
        double dist = Math.sqrt(toX * toX + toY * toY + toZ * toZ);
        if (dist <= 1e-4) {
            return new double[]{vx, vy, vz};
        }
        double speed = Math.sqrt(speedSq);
        double cdx = vx / speed;
        double cdy = vy / speed;
        double cdz = vz / speed;
        double tdx = toX / dist;
        double tdy = toY / dist;
        double tdz = toZ / dist;

        double dot = clamp(cdx * tdx + cdy * tdy + cdz * tdz, -1.0, 1.0);
        double angle = Math.acos(dot);
        double maxTurnRad = Math.toRadians(maxTurnDeg);
        if (angle <= maxTurnRad || angle <= 1e-5) {
            return new double[]{tdx * speed, tdy * speed, tdz * speed};
        }
        double ax, ay, az;
        if (dot < -0.999) {
            if (Math.abs(cdy) < 0.9) {
                ax = -cdz;
                ay = 0.0;
                az = cdx;
            } else {
                ax = 0.0;
                ay = -cdz;
                az = cdy;
            }
        } else {
            ax = cdy * tdz - cdz * tdy;
            ay = cdz * tdx - cdx * tdz;
            az = cdx * tdy - cdy * tdx;
        }
        double aLen = Math.sqrt(ax * ax + ay * ay + az * az);
        if (aLen < 1e-6) {
            return new double[]{tdx * speed, tdy * speed, tdz * speed};
        }
        double[] next = rotateAxisAngle(cdx, cdy, cdz, ax / aLen, ay / aLen, az / aLen, maxTurnRad);
        double nLen = Math.sqrt(next[0] * next[0] + next[1] * next[1] + next[2] * next[2]);
        if (nLen > 1e-6) {
            return new double[]{next[0] / nLen * speed, next[1] / nLen * speed, next[2] / nLen * speed};
        }
        return new double[]{tdx * speed, tdy * speed, tdz * speed};
    }

    private static double[] rotateAxisAngle(double vx, double vy, double vz,
                                            double ax, double ay, double az,
                                            double rad) {
        double c = Math.cos(rad);
        double s = Math.sin(rad);
        double d = ax * vx + ay * vy + az * vz;
        double cx = ay * vz - az * vy;
        double cy = az * vx - ax * vz;
        double cz = ax * vy - ay * vx;
        return new double[]{
                vx * c + cx * s + ax * d * (1.0 - c),
                vy * c + cy * s + ay * d * (1.0 - c),
                vz * c + cz * s + az * d * (1.0 - c)
        };
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
