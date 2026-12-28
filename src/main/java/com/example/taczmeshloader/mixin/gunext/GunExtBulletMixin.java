package com.example.taczmeshloader.mixin.gunext;

import com.example.taczmeshloader.gunext.GunExtBouncePhysics;
import com.example.taczmeshloader.gunext.GunExtBulletAccess;
import com.example.taczmeshloader.gunext.GunExtBulletData;
import com.example.taczmeshloader.gunext.GunExtHomingPhysics;
import com.example.taczmeshloader.gunext.GunExtNetwork;
import com.example.taczmeshloader.gunext.GunExtServer;
import com.example.taczmeshloader.mixin.bow.ChargeBulletAccessor;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.EntityUtil;
import com.tacz.guns.util.TacHitResult;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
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
        if ((d.gravityScale == 0.0f || d.resting) && (Object) self instanceof ChargeBulletAccessor acc) {
            acc.tml$setGravity(0.0f);
        }
        if (!(self.level() instanceof ServerLevel sl)) {
            if (d.mode == GunExtBulletData.Mode.HOMING_MISSILE) {
                d.ageTicks++;
                if (d.targetEntityId >= 0) {
                    Entity target = self.level().getEntity(d.targetEntityId);
                    if (target != null && target.isAlive()) {
                        Vec3 curVel = self.getDeltaMovement();
                        Vec3 center = target.getBoundingBox().getCenter();
                        GunExtHomingPhysics.SteerResult sr = GunExtHomingPhysics.stepHoming(
                                d, self.getX(), self.getY(), self.getZ(),
                                curVel.x, curVel.y, curVel.z,
                                center.x, center.y, center.z,
                                target.getBbWidth() * 0.5);
                        self.setDeltaMovement(sr.vx, sr.vy, sr.vz);
                    }
                }
                return;
            }
            if (d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE && !d.explodeOnImpact) {
                if (d.resting) {
                    self.setDeltaMovement(Vec3.ZERO);
                } else {
                    Vec3 vel = self.getDeltaMovement();
                    if (vel.lengthSqr() > 1e-6) {
                        Vec3 start = self.position();
                        Vec3 end = start.add(vel);
                        BlockHitResult hit = self.level().clip(new net.minecraft.world.level.ClipContext(
                                start, end,
                                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                                net.minecraft.world.level.ClipContext.Fluid.NONE,
                                self));
                        if (hit.getType() == HitResult.Type.BLOCK) {
                            Direction dir = hit.getDirection();
                            Vec3 loc = hit.getLocation();
                            GunExtBouncePhysics.StepResult pred = GunExtBouncePhysics.previewBlockHit(
                                    d, vel.x, vel.y, vel.z, loc.x, loc.y, loc.z,
                                    dir.getStepX(), dir.getStepY(), dir.getStepZ());
                            self.setPos(pred.px, pred.py, pred.pz);
                            self.setOldPosAndRot();
                            self.setDeltaMovement(pred.vx, pred.vy, pred.vz);
                            if (pred.resting) {
                                d.resting = true;
                                if ((Object) self instanceof ChargeBulletAccessor acc) {
                                    acc.tml$setGravity(0.0f);
                                }
                            }
                        }
                    }
                }
            }
            return;
        }
        d.ageTicks++;
        if (d.resting) {
            self.setDeltaMovement(Vec3.ZERO);
        }

        if (d.mode == GunExtBulletData.Mode.HOMING_MISSILE) {
            boolean reacquired = false;
            Entity target = d.targetEntityId >= 0 ? sl.getEntity(d.targetEntityId) : null;
            if (target == null || !target.isAlive()) {
                Entity owner = self.getOwner();
                net.minecraft.world.phys.AABB search = self.getBoundingBox().inflate(14.0);
                LivingEntity nearest = null;
                double bestD2 = 14.0 * 14.0;
                for (LivingEntity cand : sl.getEntitiesOfClass(LivingEntity.class, search)) {
                    if (!cand.isAlive() || cand == owner
                            || cand instanceof net.minecraft.world.entity.player.Player
                            || cand instanceof net.minecraft.world.entity.decoration.ArmorStand) {
                        continue;
                    }
                    double d2 = cand.getBoundingBox().getCenter().distanceToSqr(self.position());
                    if (d2 <= bestD2) {
                        bestD2 = d2;
                        nearest = cand;
                    }
                }
                if (nearest != null) {
                    target = nearest;
                    d.targetEntityId = nearest.getId();
                    reacquired = true;
                }
            }
            if (target != null && target.isAlive()) {
                Vec3 curVel = self.getDeltaMovement();
                Vec3 center = target.getBoundingBox().getCenter();
                GunExtHomingPhysics.SteerResult sr = GunExtHomingPhysics.stepHoming(
                        d, self.getX(), self.getY(), self.getZ(),
                        curVel.x, curVel.y, curVel.z,
                        center.x, center.y, center.z,
                        target.getBbWidth() * 0.5);
                if (sr.proximityHit) {
                    float directDmg = d.damageOverride > 0f ? d.damageOverride : d.explosionDamage;
                    target.hurt(sl.damageSources().explosion(self, self.getOwner()), directDmg);
                    tml$detonate(sl, self, d, center, target);
                    self.discard();
                    ci.cancel();
                    return;
                }
                self.setDeltaMovement(sr.vx, sr.vy, sr.vz);
                if (d.ageTicks == 1 || reacquired || (d.ageTicks % 2) == 0) {
                    GunExtNetwork.sendNearby(sl, self.getX(), self.getY(), self.getZ(), 96.0,
                            GunExtNetwork.SyncS2CPacket.bulletState(
                                    self.getId(), d.targetEntityId,
                                    self.getX(), self.getY(), self.getZ(),
                                    sr.vx, sr.vy, sr.vz, false));
                }
            }
        }

        if ((d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE || d.mode == GunExtBulletData.Mode.HOMING_MISSILE)
                && d.ageTicks >= d.fuseTicks) {
            tml$detonate(sl, self, d, self.position(), null);
            self.discard();
            ci.cancel();
            return;
        }

        if (d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE && !d.explodeOnImpact) {
            if (d.resting) {
                self.setDeltaMovement(Vec3.ZERO);
                if ((Object) self instanceof ChargeBulletAccessor acc) {
                    acc.tml$setGravity(0.0f);
                }
                ci.cancel();
                return;
            }
            Vec3 startVec = self.position();
            Vec3 vel = self.getDeltaMovement();
            Vec3 endVec = startVec.add(vel);
            BlockHitResult blockHit = sl.clip(new ClipContext(
                    startVec, endVec,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    self));
            Vec3 entityEndVec = blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : endVec;
            EntityKineticBullet.EntityResult entityHit = EntityUtil.findEntityOnPath(self, startVec, entityEndVec);
            if (entityHit != null && entityHit.getEntity() != null
                    && !GunExtBouncePhysics.shouldIgnoreEntityRehit(d, entityHit.getEntity().getId())) {
                Vec3 hitLoc = entityHit.getHitPos();
                GunExtBouncePhysics.StepResult res = GunExtBouncePhysics.onEntityHit(
                        d, vel.x, vel.y, vel.z,
                        startVec.x, startVec.y, startVec.z,
                        hitLoc.x, hitLoc.y, hitLoc.z,
                        entityHit.getEntity().getId());
                if (!res.shouldDetonate) {
                    self.setPos(res.px, res.py, res.pz);
                    self.setDeltaMovement(res.vx, res.vy, res.vz);
                    GunExtNetwork.sendNearby(sl, res.px, res.py, res.pz, 64.0,
                            GunExtNetwork.SyncS2CPacket.bulletState(
                                    self.getId(), res.px, res.py, res.pz, res.vx, res.vy, res.vz, false));
                    if (res.playBounceSound && d.soundBounce != null) {
                        GunExtNetwork.sendNearby(sl, hitLoc.x, hitLoc.y, hitLoc.z, 32.0,
                                GunExtNetwork.SyncS2CPacket.clientSound(hitLoc.x, hitLoc.y, hitLoc.z, d.soundBounce, 0.85f, 1.0f));
                    }
                }
                ci.cancel();
                return;
            }
            if (blockHit.getType() == HitResult.Type.BLOCK) {
                Direction dir = blockHit.getDirection();
                Vec3 hit = blockHit.getLocation();
                GunExtBouncePhysics.StepResult res = GunExtBouncePhysics.onBlockHit(
                        d, vel.x, vel.y, vel.z,
                        hit.x, hit.y, hit.z,
                        dir.getStepX(), dir.getStepY(), dir.getStepZ());
                if (!res.shouldDetonate) {
                    self.setPos(res.px, res.py, res.pz);
                    self.setDeltaMovement(res.vx, res.vy, res.vz);
                    if (res.resting && (Object) self instanceof ChargeBulletAccessor acc) {
                        acc.tml$setGravity(0.0f);
                    }
                    GunExtNetwork.sendNearby(sl, res.px, res.py, res.pz, 64.0,
                            GunExtNetwork.SyncS2CPacket.bulletState(
                                    self.getId(), res.px, res.py, res.pz, res.vx, res.vy, res.vz, res.resting));
                    if (res.playBounceSound && d.soundBounce != null) {
                        GunExtNetwork.sendNearby(sl, hit.x, hit.y, hit.z, 32.0,
                                GunExtNetwork.SyncS2CPacket.clientSound(hit.x, hit.y, hit.z, d.soundBounce, 0.85f, 1.0f));
                    }
                }
                ci.cancel();
                return;
            }
            ci.cancel();
            return;
        }
    }

    @Inject(method = "onHitBlock", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$onExtHitBlock(BlockHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        if (result == null || result.getType() == HitResult.Type.MISS) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null || d.mode == GunExtBulletData.Mode.NONE) return;

        if (d.mode == GunExtBulletData.Mode.BOUNCE_GRENADE && !d.explodeOnImpact) {
            Direction dir = result.getDirection();
            Vec3 v = self.getDeltaMovement();
            Vec3 hit = result.getLocation();
            GunExtBouncePhysics.StepResult res = GunExtBouncePhysics.onBlockHit(
                    d, v.x, v.y, v.z,
                    hit.x, hit.y, hit.z,
                    dir.getStepX(), dir.getStepY(), dir.getStepZ());
            if (!res.shouldDetonate) {
                self.setPos(res.px, res.py, res.pz);
                self.setDeltaMovement(res.vx, res.vy, res.vz);
                if (res.resting && (Object) self instanceof ChargeBulletAccessor acc) {
                    acc.tml$setGravity(0.0f);
                }
                GunExtNetwork.sendNearby(sl, res.px, res.py, res.pz, 64.0,
                        GunExtNetwork.SyncS2CPacket.bulletState(
                                self.getId(), res.px, res.py, res.pz, res.vx, res.vy, res.vz, res.resting));
                if (res.playBounceSound && d.soundBounce != null) {
                    GunExtNetwork.sendNearby(sl, hit.x, hit.y, hit.z, 32.0,
                            GunExtNetwork.SyncS2CPacket.clientSound(hit.x, hit.y, hit.z, d.soundBounce, 0.85f, 1.0f));
                }
                ci.cancel();
                return;
            }
        }

        if (d.explodeOnImpact) {
            tml$detonate(sl, self, d, result.getLocation(), null);
            self.discard();
            ci.cancel();
        }
    }

    @Inject(method = "onHitEntity", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$onExtHitEntityBounce(TacHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        if (result == null) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null || d.mode != GunExtBulletData.Mode.BOUNCE_GRENADE || d.explodeOnImpact || d.exploded) return;

        Vec3 v = self.getDeltaMovement();
        Vec3 start = startVec != null ? startVec : self.position();
        Vec3 hit = result.getLocation();
        int entityId = result.getEntity() != null ? result.getEntity().getId() : -1;
        GunExtBouncePhysics.StepResult res = GunExtBouncePhysics.onEntityHit(
                d, v.x, v.y, v.z,
                start.x, start.y, start.z,
                hit.x, hit.y, hit.z,
                entityId);
        if (!res.shouldDetonate) {
            self.setPos(res.px, res.py, res.pz);
            self.setDeltaMovement(res.vx, res.vy, res.vz);
            GunExtNetwork.sendNearby(sl, res.px, res.py, res.pz, 64.0,
                    GunExtNetwork.SyncS2CPacket.bulletState(
                            self.getId(), res.px, res.py, res.pz, res.vx, res.vy, res.vz, false));
            if (res.playBounceSound && d.soundBounce != null) {
                GunExtNetwork.sendNearby(sl, hit.x, hit.y, hit.z, 32.0,
                        GunExtNetwork.SyncS2CPacket.clientSound(hit.x, hit.y, hit.z, d.soundBounce, 0.85f, 1.0f));
            }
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

        if (d != null && d.mode != GunExtBulletData.Mode.NONE && !d.exploded
                && (d.explodeOnImpact || d.mode != GunExtBulletData.Mode.BOUNCE_GRENADE)) {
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
