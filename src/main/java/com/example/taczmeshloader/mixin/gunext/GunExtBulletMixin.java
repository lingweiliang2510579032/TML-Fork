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
    @Unique @Nullable private Vec3 tml$ricochetTickStart;
    @Unique @Nullable private Vec3 tml$ricochetTickVel;
    @Unique private boolean tml$bouncedThisTick;
    @Unique private boolean tml$ricochetTargetClearedThisTick;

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
        if (this.tml$gunExtBulletData != null
                && this.tml$gunExtBulletData.mode != GunExtBulletData.Mode.NONE) {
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
            } else if (d.mode == GunExtBulletData.Mode.RICOCHET) {
                d.ageTicks++;
                if (d.homingOnBounce && d.targetEntityId >= 0) {
                    Entity target = self.level().getEntity(d.targetEntityId);
                    if (tml$isValidRicochetTarget(self, d, target)) {
                        if (d.turnRateDeg > 0.0f) {
                            Vec3 curVel = self.getDeltaMovement();
                            Vec3 center = target.getBoundingBox().getCenter();
                            double[] st = GunExtHomingPhysics.steerConstantSpeed(
                                    self.getX(), self.getY(), self.getZ(),
                                    curVel.x, curVel.y, curVel.z,
                                    center.x, center.y, center.z,
                                    d.turnRateDeg);
                            Vec3 nextVel = new Vec3(st[0], st[1], st[2]);
                            self.setDeltaMovement(nextVel);
                            tml$updateBulletRotationSmooth(self, nextVel);
                        }
                    } else {
                        d.targetEntityId = -1;
                    }
                }
                if (d.bouncesLeft > 0) {
                    Vec3 vel = self.getDeltaMovement();
                    if (vel.lengthSqr() > 1e-6) {
                        Vec3 start = self.position();
                        BlockHitResult hit = self.level().clip(new ClipContext(
                                start, start.add(vel),
                                ClipContext.Block.COLLIDER,
                                ClipContext.Fluid.NONE,
                                self));
                        if (hit.getType() == HitResult.Type.BLOCK) {
                            Direction dir = hit.getDirection();
                            Vec3 n = new Vec3(dir.getStepX(), dir.getStepY(), dir.getStepZ());
                            double vn = vel.dot(n);
                            if (vn < -1e-5) {
                                d.bouncesLeft--;
                                d.bounced = true;
                                Vec3 bouncePt = hit.getLocation().add(n.scale(0.06));
                                Vec3 nv = tml$computeRicochetBounceVelocity(self, d, vel, dir, n, vn, bouncePt);
                                self.setPos(bouncePt.x - nv.x, bouncePt.y - nv.y, bouncePt.z - nv.z);
                                self.setDeltaMovement(nv);
                                tml$snapBulletRotation(self, nv);
                            }
                        }
                    }
                }
            }
            return;
        }
        d.ageTicks++;
        if (d.mode == GunExtBulletData.Mode.RICOCHET) {
            this.tml$bouncedThisTick = false;
            this.tml$ricochetTargetClearedThisTick = false;
            if (d.ageTicks >= d.fuseTicks) {
                self.discard();
                ci.cancel();
                return;
            }
            if (d.homingOnBounce && d.targetEntityId >= 0) {
                Entity target = sl.getEntity(d.targetEntityId);
                if (tml$isValidRicochetTarget(self, d, target)) {
                    if (d.turnRateDeg > 0.0f) {
                        Vec3 curVel = self.getDeltaMovement();
                        Vec3 center = target.getBoundingBox().getCenter();
                        double[] st = GunExtHomingPhysics.steerConstantSpeed(
                                self.getX(), self.getY(), self.getZ(),
                                curVel.x, curVel.y, curVel.z,
                                center.x, center.y, center.z,
                                d.turnRateDeg);
                        Vec3 nextVel = new Vec3(st[0], st[1], st[2]);
                        self.setDeltaMovement(nextVel);
                        tml$updateBulletRotationSmooth(self, nextVel);
                    }
                } else {
                    d.targetEntityId = -1;
                    this.tml$ricochetTargetClearedThisTick = true;
                }
            }
            this.tml$ricochetTickStart = self.position();
            this.tml$ricochetTickVel = self.getDeltaMovement();
            return;
        }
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

        if (d.mode == GunExtBulletData.Mode.RICOCHET && d.bouncesLeft > 0) {
            Direction dir = result.getDirection();
            Vec3 n = new Vec3(dir.getStepX(), dir.getStepY(), dir.getStepZ());
            Vec3 v = self.getDeltaMovement();
            double vn = v.dot(n);
            if (vn < -1e-5) {
                d.bouncesLeft--;
                Vec3 hit = result.getLocation();
                Vec3 bouncePt = hit.add(n.scale(0.06));
                Vec3 nv = tml$computeRicochetBounceVelocity(self, d, v, dir, n, vn, bouncePt);
                if (!d.bounced) {
                    d.bounced = true;
                    if (d.postBounceFuseTicks > 0) {
                        d.fuseTicks = Math.min(d.fuseTicks, d.ageTicks + d.postBounceFuseTicks);
                        if ((Object) self instanceof ChargeBulletAccessor acc) {
                            acc.tml$setLife(Math.max(20, d.fuseTicks + 10));
                        }
                    }
                }
                this.tml$bouncedThisTick = true;
                this.tml$ricochetTargetClearedThisTick = false;
                self.setPos(bouncePt.x - nv.x, bouncePt.y - nv.y, bouncePt.z - nv.z);
                self.setDeltaMovement(nv);
                tml$snapBulletRotation(self, nv);
                GunExtNetwork.sendNearby(sl, bouncePt.x, bouncePt.y, bouncePt.z, 64.0,
                        GunExtNetwork.SyncS2CPacket.bulletState(
                                self.getId(), d.targetEntityId,
                                bouncePt.x, bouncePt.y, bouncePt.z,
                                nv.x, nv.y, nv.z, false, false, d.bouncesLeft, true));
                if (d.soundBounce != null) {
                    GunExtNetwork.sendNearby(sl, hit.x, hit.y, hit.z, 32.0,
                            GunExtNetwork.SyncS2CPacket.clientSound(hit.x, hit.y, hit.z, d.soundBounce, 0.90f, 1.0f));
                }
                ci.cancel();
                return;
            }
        }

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

        if (hitLiving != null && d != null && d.mode == GunExtBulletData.Mode.RICOCHET) {
            int hitId = hitLiving.getId();
            if (d.sweptEntityIds == null) {
                d.sweptEntityIds = new java.util.HashSet<>();
            }
            d.sweptEntityIds.add(hitId);
            if (d.hitHistoryEntityIds == null) {
                d.hitHistoryEntityIds = new java.util.HashSet<>();
            }
            d.hitHistoryEntityIds.add(hitId);
            if (d.targetEntityId == hitId) {
                d.targetEntityId = -1;
                this.tml$ricochetTargetClearedThisTick = true;
            }
        }

        if (hitLiving != null && (d == null || d.mode != GunExtBulletData.Mode.HOMING_MISSILE)) {
            GunExtServer.triggerChainLightning(sl, self, hitLiving, self.getDamage(result.getLocation()));
        }

        if (d != null && d.mode != GunExtBulletData.Mode.NONE && !d.exploded
                && (d.explodeOnImpact || (d.mode != GunExtBulletData.Mode.BOUNCE_GRENADE
                        && d.mode != GunExtBulletData.Mode.RICOCHET))) {
            tml$detonate(sl, self, d, result.getLocation(), hitLiving);
        }
    }

    @Inject(method = "onBulletTick", at = @At("TAIL"), remap = false)
    private void tml$tickExtBulletTail(CallbackInfo ci) {
        GunExtBulletData d = this.tml$gunExtBulletData;
        if (d == null || d.mode != GunExtBulletData.Mode.RICOCHET) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;

        Vec3 start = this.tml$ricochetTickStart;
        Vec3 vel = this.tml$ricochetTickVel;
        this.tml$ricochetTickStart = null;
        this.tml$ricochetTickVel = null;

        if (!d.explodeOnImpact && d.explosionRadius > 0.05f && start != null && vel != null && vel.lengthSqr() > 1e-6) {
            Vec3 rawEnd = start.add(vel);
            BlockHitResult bh = sl.clip(new ClipContext(
                    start, rawEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            Vec3 end = bh.getType() != HitResult.Type.MISS ? bh.getLocation() : rawEnd;
            Vec3 seg = end.subtract(start);
            double segLenSq = seg.lengthSqr();
            if (segLenSq > 1e-6) {
                double hw = d.explosionRadius;
                net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(start, end).inflate(hw + 0.6, 0.75, hw + 0.6);
                Entity owner = self.getOwner();
                for (LivingEntity cand : sl.getEntitiesOfClass(LivingEntity.class, box)) {
                    if (!cand.isAlive() || cand == owner
                            || cand instanceof net.minecraft.world.entity.decoration.ArmorStand) {
                        continue;
                    }
                    if (cand instanceof net.minecraft.world.entity.player.Player && !d.selfDamage) {
                        continue;
                    }
                    if (owner != null && cand.isAlliedTo(owner)) {
                        continue;
                    }
                    if (d.sweptEntityIds != null && d.sweptEntityIds.contains(cand.getId())) {
                        continue;
                    }
                    Vec3 c = cand.getBoundingBox().getCenter();
                    double t = Math.max(0.0, Math.min(1.0, c.subtract(start).dot(seg) / segLenSq));
                    Vec3 closest = start.add(seg.scale(t));
                    double dx = c.x - closest.x;
                    double dz = c.z - closest.z;
                    double dy = Math.abs(c.y - closest.y);
                    double allowH = hw + cand.getBbWidth() * 0.5;
                    double allowV = 0.45 + cand.getBbHeight() * 0.55;
                    if ((dx * dx + dz * dz) <= allowH * allowH && dy <= allowV) {
                        int candId = cand.getId();
                        if (d.sweptEntityIds == null) {
                            d.sweptEntityIds = new java.util.HashSet<>();
                        }
                        d.sweptEntityIds.add(candId);
                        if (d.hitHistoryEntityIds == null) {
                            d.hitHistoryEntityIds = new java.util.HashSet<>();
                        }
                        d.hitHistoryEntityIds.add(candId);
                        if (d.targetEntityId == candId) {
                            d.targetEntityId = -1;
                            this.tml$ricochetTargetClearedThisTick = true;
                        }
                        float dmg = d.explosionDamage > 0f ? d.explosionDamage : self.getDamage(c);
                        net.minecraft.world.damagesource.DamageSource src = (owner instanceof LivingEntity lo)
                                ? sl.damageSources().mobProjectile(self, lo)
                                : sl.damageSources().thrown(self, owner);
                        cand.invulnerableTime = 0;
                        cand.hurt(src, dmg);
                    }
                }
            }
        }
        boolean bouncedNow = this.tml$bouncedThisTick;
        if (bouncedNow) {
            if (d.sweptEntityIds != null) {
                d.sweptEntityIds.clear();
            }
            this.tml$bouncedThisTick = false;
        } else if (d.homingOnBounce && (this.tml$ricochetTargetClearedThisTick
                || (d.targetEntityId >= 0 && (d.ageTicks % 2) == 0))) {
            Vec3 curVel = self.getDeltaMovement();
            GunExtNetwork.sendNearby(sl, self.getX(), self.getY(), self.getZ(), 64.0,
                    GunExtNetwork.SyncS2CPacket.bulletState(
                            self.getId(), d.targetEntityId,
                            self.getX(), self.getY(), self.getZ(),
                            curVel.x, curVel.y, curVel.z,
                            false, true, d.bouncesLeft, d.bounced));
        }
        this.tml$ricochetTargetClearedThisTick = false;
    }

    @Unique
    private static boolean tml$isValidRicochetTarget(EntityKineticBullet self, GunExtBulletData d, @Nullable Entity cand) {
        if (!(cand instanceof LivingEntity le)) return false;
        if (!le.isAlive() || le.isRemoved() || le.isSpectator() || !le.isPickable()) return false;
        Entity owner = self.getOwner();
        if (le == owner) return false;
        if (le instanceof net.minecraft.world.entity.player.Player
                || le instanceof net.minecraft.world.entity.decoration.ArmorStand) {
            return false;
        }
        if (owner != null && le.isAlliedTo(owner)) return false;
        if (le instanceof net.minecraft.world.entity.OwnableEntity ownable
                && owner != null && owner.getUUID().equals(ownable.getOwnerUUID())) {
            return false;
        }
        return d.hitHistoryEntityIds == null || !d.hitHistoryEntityIds.contains(le.getId());
    }

    @Unique
    @Nullable
    private static LivingEntity tml$findNearestRicochetTarget(EntityKineticBullet self, GunExtBulletData d,
                                                              Vec3 bouncePt, Vec3 normal) {
        double r = d.homingRange;
        if (r <= 0.0) return null;
        double maxD2 = r * r;
        net.minecraft.world.phys.AABB search = new net.minecraft.world.phys.AABB(bouncePt, bouncePt).inflate(r);
        LivingEntity bestLos = null;
        double bestLosD2 = maxD2;
        LivingEntity bestFallback = null;
        double bestFallbackD2 = maxD2;
        for (LivingEntity cand : self.level().getEntitiesOfClass(LivingEntity.class, search)) {
            if (!tml$isValidRicochetTarget(self, d, cand)) continue;
            Vec3 center = cand.getBoundingBox().getCenter();
            double d2 = center.distanceToSqr(bouncePt);
            if (d2 > maxD2) continue;
            BlockHitResult los = self.level().clip(new ClipContext(
                    bouncePt, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, self));
            if (los.getType() == HitResult.Type.MISS) {
                if (d2 <= bestLosD2) {
                    bestLosD2 = d2;
                    bestLos = cand;
                }
            } else if (center.subtract(bouncePt).dot(normal) > -0.10 && d2 <= bestFallbackD2) {
                bestFallbackD2 = d2;
                bestFallback = cand;
            }
        }
        return bestLos != null ? bestLos : bestFallback;
    }

    @Unique
    private static Vec3 tml$computeRicochetBounceVelocity(EntityKineticBullet self, GunExtBulletData d,
                                                          Vec3 v, Direction dir, Vec3 n, double vn, Vec3 bouncePt) {
        if (d.homingOnBounce && d.homingRange > 0.0f) {
            LivingEntity nearest = tml$findNearestRicochetTarget(self, d, bouncePt, n);
            if (nearest != null) {
                d.targetEntityId = nearest.getId();
                double rate = dir.getStepY() > 0 ? d.bounceGroundRate : d.bounceWallRate;
                Vec3 center = nearest.getBoundingBox().getCenter();
                double[] aimed = GunExtHomingPhysics.aimBounceTowardsTarget(
                        bouncePt.x, bouncePt.y, bouncePt.z,
                        n.x, n.y, n.z,
                        center.x, center.y, center.z,
                        v.length() * rate);
                return new Vec3(aimed[0], aimed[1], aimed[2]);
            }
            d.targetEntityId = -1;
        }
        return v.subtract(n.scale(2.0 * vn)).scale(d.bounceWallRate);
    }

    @Unique
    private static void tml$updateBulletRotationSmooth(EntityKineticBullet self, Vec3 v) {
        double horiz = Math.sqrt(v.x * v.x + v.z * v.z);
        float yaw = (float) Math.toDegrees(net.minecraft.util.Mth.atan2(v.x, v.z));
        float pitch = (float) Math.toDegrees(net.minecraft.util.Mth.atan2(v.y, horiz));
        self.setYRot(yaw);
        self.setXRot(pitch);
    }

    @Unique
    private static void tml$snapBulletRotation(EntityKineticBullet self, Vec3 v) {
        double horiz = Math.sqrt(v.x * v.x + v.z * v.z);
        float yaw = (float) Math.toDegrees(net.minecraft.util.Mth.atan2(v.x, v.z));
        float pitch = (float) Math.toDegrees(net.minecraft.util.Mth.atan2(v.y, horiz));
        self.setYRot(yaw);
        self.setXRot(pitch);
        self.yRotO = yaw;
        self.xRotO = pitch;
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
