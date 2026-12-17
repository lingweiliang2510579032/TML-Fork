package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtBulletAccess;
import com.example.taczmeshloader.gunext.GunExtBulletData;
import com.example.taczmeshloader.gunext.GunExtNetwork;
import com.example.taczmeshloader.gunext.GunExtServer;
import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.TacHitResult;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Handles synced {@link GunExtBulletData} on TaCZ projectiles:
 * homing missile steering, bouncing grenade physics & timed detonation,
 * zero-gravity energy orb impact detonation, and passive chain lightning on hit.
 */
@Mixin(value = EntityKineticBullet.class)
public abstract class GunExtBulletMixin implements GunExtBulletAccess {

    @Unique @Nullable private GunExtBulletData tml$gunExtBulletData;
    @Unique @Nullable private float[] tml$cachedTracerRgb;

    @Override
    @Nullable
    public GunExtBulletData tml$getGunExtBulletData() {
        return tml$gunExtBulletData;
    }

    @Override
    public void tml$setGunExtBulletData(@Nullable GunExtBulletData data) {
        this.tml$gunExtBulletData = data;
        this.tml$cachedTracerRgb = null;
    }

    @Inject(method = "writeSpawnData", at = @At("TAIL"), remap = false)
    private void tml$writeGunExtBullet(FriendlyByteBuf buffer, CallbackInfo ci) {
        GunExtBulletData.write(this.tml$gunExtBulletData, buffer);
    }

    @Inject(method = "readSpawnData", at = @At("TAIL"), remap = false)
    private void tml$readGunExtBullet(FriendlyByteBuf buffer, CallbackInfo ci) {
        this.tml$gunExtBulletData = GunExtBulletData.read(buffer);
        this.tml$cachedTracerRgb = null;
        if (this.tml$gunExtBulletData != null) {
            EntityKineticBullet self = (EntityKineticBullet) (Object) this;
            if (self.level().isClientSide()) {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                    @Override
                    public void run() {
                        com.example.taczmeshloader.gunext.client.GunExtClient.trackSpecialBullet(self.getId());
                    }
                });
            }
        }
    }

    @Inject(method = "getDamage", at = @At("RETURN"), cancellable = true, remap = false)
    private void tml$overrideExtBulletDamage(Vec3 hitVec, CallbackInfoReturnable<Float> cir) {
        if (this.tml$gunExtBulletData != null && this.tml$gunExtBulletData.damageOverride > 0f) {
            cir.setReturnValue(this.tml$gunExtBulletData.damageOverride);
        }
    }

    @Inject(method = "getTracerColorOverride", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$overrideExtTracerColor(CallbackInfoReturnable<Optional<float[]>> cir) {
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null) return;
        float[] rgb = this.tml$cachedTracerRgb;
        if (rgb == null) {
            rgb = new float[]{
                    ((d.rgbColor >> 16) & 0xFF) / 255f,
                    ((d.rgbColor >> 8) & 0xFF) / 255f,
                    (d.rgbColor & 0xFF) / 255f
            };
            this.tml$cachedTracerRgb = rgb;
        }
        cir.setReturnValue(Optional.of(rgb));
    }

    @Inject(method = "getTracerSizeOverride", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$overrideExtTracerSize(CallbackInfoReturnable<Float> cir) {
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d != null) {
            cir.setReturnValue(Math.max(0.45f, d.orbScale * 2.2f));
        }
    }

    @Inject(method = "onBulletTick", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$tickExtBullet(CallbackInfo ci) {
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null || d.mode == GunExtBulletData.Mode.NONE) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (d.gravityScale == 0.0f && (Object) self instanceof ChargeBulletAccessor acc) {
            acc.tml$setGravity(0.0f);
        }
        if (!(self.level() instanceof ServerLevel sl)) return;
        d.ageTicks++;

        if (d.mode == GunExtBulletData.Mode.HOMING_MISSILE && d.targetEntityId >= 0) {
            Entity target = sl.getEntity(d.targetEntityId);
            if (target != null && target.isAlive()) {
                Vec3 curVel = self.getDeltaMovement();
                double accelFrac = Math.min(1.0, d.ageTicks / 12.0);
                double speed = d.homingSpeed * (0.72 + 0.63 * accelFrac);
                Vec3 desired = target.getBoundingBox().getCenter().subtract(self.position());
                double dist = desired.length();
                if (dist > 1e-3 && curVel.lengthSqr() > 1e-6) {
                    Vec3 curDir = curVel.normalize();
                    Vec3 targetDir = desired.scale(1.0 / dist);
                    double dot = Math.max(-1.0, Math.min(1.0, curDir.dot(targetDir)));
                    double angle = Math.acos(dot);
                    double closeBoost = dist < 8.0 ? (1.0 + 1.2 * (1.0 - dist / 8.0)) : 1.0;
                    double maxTurn = Math.toRadians(Math.max(1.0f, d.turnRateDeg) * closeBoost);
                    double frac = angle > 1e-4 ? Math.min(1.0, maxTurn / angle) : 1.0;
                    Vec3 nextDir = curDir.lerp(targetDir, frac);
                    if (nextDir.lengthSqr() > 1e-6) {
                        self.setDeltaMovement(nextDir.normalize().scale(speed));
                    }
                }
            }
        }

        if ((d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE || d.mode == GunExtBulletData.Mode.HOMING_MISSILE)
                && d.ageTicks >= d.fuseTicks) {
            tml$detonate(sl, self, d, self.position(), null);
            self.discard();
            ci.cancel();
        }
    }

    @Inject(method = "onHitBlock", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$onExtHitBlock(BlockHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        if (result == null || result.getType() == HitResult.Type.MISS) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null || d.mode == GunExtBulletData.Mode.NONE) return;

        if (d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE && d.bouncesLeft > 0) {
            Direction dir = result.getDirection();
            Vec3 v = self.getDeltaMovement();
            double vx = v.x, vy = v.y, vz = v.z;
            if (dir.getAxis() == Direction.Axis.X) {
                vx = -vx * d.bounceWallRate;
                vy *= 0.85;
                vz *= 0.85;
            } else if (dir.getAxis() == Direction.Axis.Y) {
                vy = -vy * d.bounceGroundRate;
                if (Math.abs(vy) < 0.04 && dir == Direction.UP) vy = 0.0;
                vx *= 0.80;
                vz *= 0.80;
            } else {
                vz = -vz * d.bounceWallRate;
                vx *= 0.85;
                vy *= 0.85;
            }
            Vec3 hit = result.getLocation();
            self.setPos(
                    hit.x + dir.getStepX() * 0.08,
                    hit.y + dir.getStepY() * 0.08,
                    hit.z + dir.getStepZ() * 0.08);
            self.setDeltaMovement(vx, vy, vz);
            d.bouncesLeft--;
            if (d.soundBounce != null && v.lengthSqr() > 0.015) {
                GunExtNetwork.sendNearby(sl, hit.x, hit.y, hit.z, 32.0,
                        GunExtNetwork.SyncS2CPacket.clientSound(hit.x, hit.y, hit.z, d.soundBounce, 0.85f, 1.0f));
            }
            ci.cancel();
            return;
        }

        if (d.explodeOnImpact || d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE) {
            tml$detonate(sl, self, d, result.getLocation(), null);
            self.discard();
            ci.cancel();
        }
    }

    @Inject(method = "onHitEntity", at = @At("TAIL"), remap = false)
    private void tml$onExtHitEntity(TacHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        if (result == null) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        LivingEntity hitLiving = result.getEntity() instanceof LivingEntity le ? le : null;
        GunExtBulletData d = this.tml$gunExtBulletData;

        if (hitLiving != null && (d == null || d.mode != GunExtBulletData.Mode.HOMING_MISSILE)) {
            GunExtServer.triggerChainLightning(sl, self, hitLiving, self.getDamage(result.getLocation()));
        }

        if (d != null && d.mode != GunExtBulletData.Mode.NONE && !d.exploded) {
            tml$detonate(sl, self, d, result.getLocation(), hitLiving);
        }
    }

    @Unique
    private static void tml$detonate(ServerLevel sl, EntityKineticBullet self, GunExtBulletData d,
                                     Vec3 pos, @Nullable Entity excludeDirect) {
        if (d.exploded) return;
        d.exploded = true;
        GunExtServer.detonateNonDestructive(
                sl, self, pos,
                d.explosionDamage, d.explosionRadius, d.knockback,
                d.breakBlocks, d.selfDamage, d.rgbColor, d.soundExplode, excludeDirect);
    }
}
