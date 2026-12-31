package com.example.taczmeshloader.mixin.bow;

import com.example.taczmeshloader.bow.ChargeArrowAccess;
import com.example.taczmeshloader.bow.ChargeArrowData;
import com.example.taczmeshloader.bow.ChargeArrowZoneManager;
import com.example.taczmeshloader.bow.ChargeWeaponAmmoHelper;
import com.example.taczmeshloader.bow.ChargeWeaponConfig;
import com.example.taczmeshloader.bow.ChargeWeaponNetwork;
import com.tacz.guns.api.entity.ITargetEntity;
import com.tacz.guns.api.event.server.AmmoHitBlockEvent;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.util.EntityUtil;
import com.tacz.guns.util.TacHitResult;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.DistExecutor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Optional;

/**
 * Syncs {@link ChargeArrowData} on charge-weapon projectiles, overrides per-arrow glowing tracer
 * color/size, spawns dense interpolated client MC trail particles, overrides charge-scaled arrow
 * damage, triggers server elemental impact effects, and embeds recoverable arrows into blocks
 * (with walk-over pickup &amp; entity-death recovery).
 */
@Mixin(value = EntityKineticBullet.class)
public abstract class ChargeBulletMixin implements ChargeArrowAccess {

    @Unique
    @Nullable
    private ChargeArrowData tml$chargeArrowData;

    @Unique
    @Nullable
    private float[] tml$cachedArrowTracerRgb;

    @Override
    @Nullable
    public ChargeArrowData tml$getChargeArrowData() {
        return tml$chargeArrowData;
    }

    @Override
    public void tml$setChargeArrowData(@Nullable ChargeArrowData data) {
        this.tml$chargeArrowData = data;
        this.tml$cachedArrowTracerRgb = null;
    }

    @Inject(method = "writeSpawnData", at = @At("TAIL"), remap = false)
    private void tml$writeChargeArrow(FriendlyByteBuf buffer, CallbackInfo ci) {
        ChargeArrowData.write(this.tml$chargeArrowData, buffer);
    }

    @Inject(method = "readSpawnData", at = @At("TAIL"), remap = false)
    private void tml$readChargeArrow(FriendlyByteBuf buffer, CallbackInfo ci) {
        this.tml$chargeArrowData = ChargeArrowData.read(buffer);
        this.tml$cachedArrowTracerRgb = null;
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (data.stuck) {
            tml$pinStuckTransform(self, data);
        } else if (self.level().isClientSide()) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                @Override
                public void run() {
                    com.example.taczmeshloader.bow.client.ChargeWeaponClient.checkPendingStuck(self, data);
                }
            });
        }
    }

    @Unique
    private static void tml$pinStuckTransform(EntityKineticBullet self, ChargeArrowData data) {
        self.setPos(data.stuckX, data.stuckY, data.stuckZ);
        self.xo = data.stuckX;
        self.yo = data.stuckY;
        self.zo = data.stuckZ;
        self.setYRot(data.stuckYRot);
        self.yRotO = data.stuckYRot;
        self.setXRot(data.stuckXRot);
        self.xRotO = data.stuckXRot;
        self.setOldPosAndRot();
        self.setDeltaMovement(Vec3.ZERO);
        if ((Object) self instanceof ChargeBulletAccessor acc) {
            acc.tml$setIsTracerAmmo(false);
        }
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void tml$tickStuckArrow(CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || !data.stuck) return;

        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        tml$pinStuckTransform(self, data);
        ci.cancel();

        if (!(self.level() instanceof ServerLevel sl)) return;

        data.stuckTicks++;
        if (data.pickupDelayTicks > 0) {
            data.pickupDelayTicks--;
        }
        if (data.stuckTicks >= data.recoverLifetimeTicks) {
            self.discard();
            return;
        }

        if ((data.stuckTicks & 3) == 0 && data.supportBlockPos != null) {
            BlockState bs = sl.getBlockState(data.supportBlockPos);
            if (bs.isAir() || bs.getCollisionShape(sl, data.supportBlockPos).isEmpty()) {
                if (data.pickupMode == ChargeArrowData.PickupMode.ALLOWED && data.ammoId != null) {
                    ChargeArrowZoneManager.spawnRecoverableDrop(
                            sl, new Vec3(data.stuckX, data.stuckY, data.stuckZ), data.ammoId, 1, 8,
                            data.nextRecoverUsed, data.maxRecoverCount);
                }
                self.discard();
                return;
            }
        }

        if (data.pickupDelayTicks <= 0) {
            AABB pickupBox = new AABB(
                    data.stuckX - 1.15, data.stuckY - 0.65, data.stuckZ - 1.15,
                    data.stuckX + 1.15, data.stuckY + 1.15, data.stuckZ + 1.15);
            List<ServerPlayer> players = sl.getEntitiesOfClass(
                    ServerPlayer.class, pickupBox, p -> p.isAlive() && !p.isSpectator());
            for (ServerPlayer sp : players) {
                if (data.pickupMode == ChargeArrowData.PickupMode.CREATIVE_ONLY) {
                    if (sp.getAbilities().instabuild) {
                        sp.take(self, 1);
                        self.discard();
                        return;
                    }
                } else if (data.pickupMode == ChargeArrowData.PickupMode.ALLOWED) {
                    if (sp.getAbilities().instabuild) {
                        sp.take(self, 1);
                        self.discard();
                        return;
                    }
                    if (data.ammoId != null && ChargeWeaponAmmoHelper.giveRecoveredAmmo(
                            sp, data.ammoId, 1, data.nextRecoverUsed, data.maxRecoverCount)) {
                        sp.take(self, 1);
                        self.discard();
                        return;
                    }
                }
            }
        }
    }

    @Inject(method = "getDamage", at = @At("RETURN"), cancellable = true, remap = false)
    private void tml$overrideChargeDamage(Vec3 hitVec, CallbackInfoReturnable<Float> cir) {
        if (this.tml$chargeArrowData != null && this.tml$chargeArrowData.damageOverride > 0f) {
            cir.setReturnValue(this.tml$chargeArrowData.damageOverride);
        }
    }

    @Inject(method = "getTracerColorOverride", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$overrideArrowTracerColor(CallbackInfoReturnable<Optional<float[]>> cir) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null) return;
        float[] rgb = this.tml$cachedArrowTracerRgb;
        if (rgb == null) {
            rgb = new float[]{
                    ((data.rgbColor >> 16) & 0xFF) / 255.0f,
                    ((data.rgbColor >> 8) & 0xFF) / 255.0f,
                    (data.rgbColor & 0xFF) / 255.0f
            };
            this.tml$cachedArrowTracerRgb = rgb;
        }
        cir.setReturnValue(Optional.of(rgb));
    }

    @Inject(method = "getTracerSizeOverride", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$overrideArrowTracerSize(CallbackInfoReturnable<Float> cir) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null) return;
        cir.setReturnValue(0.55f + 0.30f * data.chargeRatio);
    }

    @Inject(method = "onBulletTick", at = @At("TAIL"), remap = false)
    private void tml$tickArrowTrail(CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || data.stuck) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (self.level().isClientSide()) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> new Runnable() {
                @Override
                public void run() {
                    com.example.taczmeshloader.bow.client.ChargeWeaponClient.spawnArrowTrail(self, data);
                }
            });
        }
    }

    @Inject(method = "onHitEntity", at = @At("HEAD"), remap = false)
    private void tml$preArrowHitEntity(TacHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || result == null) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        net.minecraft.world.entity.Entity target = result.getEntity();
        if (target == null || EntityUtil.isBulletDamageIgnored(target)) return;
        if (target instanceof ITargetEntity) {
            // TaCZ returns early on target dummies before TAIL; still play elemental impact burst.
            if (data.effectType == ChargeWeaponConfig.EffectType.PENETRATE) {
                ChargeArrowZoneManager.triggerImpact(sl, result.getLocation(), target, self.getOwner(), data);
                data.pierceHits++;
            } else if (!data.impactTriggered) {
                data.impactTriggered = true;
                ChargeArrowZoneManager.triggerImpact(sl, result.getLocation(), target, self.getOwner(), data);
            }
            if (data.recoverFromEntities
                    && data.pickupMode == ChargeArrowData.PickupMode.ALLOWED
                    && data.ammoId != null
                    && (Object) self instanceof ChargeBulletAccessor acc
                    && acc.tml$getPierce() <= 1) {
                ChargeArrowZoneManager.spawnRecoverableDrop(
                        sl, result.getLocation(), data.ammoId, 1, 8,
                        data.nextRecoverUsed, data.maxRecoverCount);
            }
            return;
        }
        ChargeArrowZoneManager.preparePreHit(sl, target, data);
    }

    @Inject(method = "onHitEntity", at = @At("TAIL"), remap = false)
    private void tml$onArrowHitEntity(TacHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || result == null) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        if (data.effectType == ChargeWeaponConfig.EffectType.PENETRATE) {
            ChargeArrowZoneManager.triggerImpact(sl, result.getLocation(), result.getEntity(), self.getOwner(), data);
            data.pierceHits++;
        } else if (!data.impactTriggered) {
            data.impactTriggered = true;
            ChargeArrowZoneManager.triggerImpact(sl, result.getLocation(), result.getEntity(), self.getOwner(), data);
        }
        if (data.recoverFromEntities
                && data.pickupMode == ChargeArrowData.PickupMode.ALLOWED
                && data.ammoId != null
                && (Object) self instanceof ChargeBulletAccessor acc
                && acc.tml$getPierce() <= 1
                && result.getEntity() instanceof LivingEntity living) {
            ChargeArrowZoneManager.recordOrDropFromEntity(
                    sl, living, data.ammoId, data.nextRecoverUsed, data.maxRecoverCount);
        }
    }

    @Inject(method = "onHitBlock", at = @At("HEAD"), cancellable = true, remap = false)
    private void tml$onArrowHitBlockRecoverable(BlockHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || data.stuck || data.pickupMode == ChargeArrowData.PickupMode.NONE) return;
        if (result == null || result.getType() == HitResult.Type.MISS) return;

        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;

        BlockState state = sl.getBlockState(result.getBlockPos());
        if (MinecraftForge.EVENT_BUS.post(new AmmoHitBlockEvent(sl, result, state, self))) {
            ci.cancel();
            return;
        }
        state.onProjectileHit(sl, state, result, self);

        Vec3 hitPos = result.getLocation();
        if (!data.impactTriggered) {
            data.impactTriggered = true;
            ChargeArrowZoneManager.triggerImpact(sl, hitPos, null, self.getOwner(), data);
        }
        sl.playSound(null, hitPos.x, hitPos.y, hitPos.z,
                SoundEvents.ARROW_HIT, SoundSource.PLAYERS,
                1.0f, 1.2f / (sl.random.nextFloat() * 0.2f + 0.9f));

        Vec3 dir = (endVec != null && startVec != null) ? endVec.subtract(startVec) : Vec3.ZERO;
        if (dir.lengthSqr() < 1e-6) {
            dir = self.getDeltaMovement();
        }
        if (dir.lengthSqr() < 1e-6) {
            dir = Vec3.directionFromRotation(self.getXRot(), self.getYRot());
        }
        dir = dir.normalize();

        float yRot = (float) Math.toDegrees(Mth.atan2(dir.x, dir.z));
        float xRot = (float) Math.toDegrees(Mth.atan2(dir.y, dir.horizontalDistance()));
        Vec3 embedPos = hitPos.subtract(dir.scale(0.32));

        data.stuck = true;
        data.stuckX = embedPos.x;
        data.stuckY = embedPos.y;
        data.stuckZ = embedPos.z;
        data.stuckYRot = yRot;
        data.stuckXRot = xRot;
        data.supportBlockPos = result.getBlockPos().immutable();
        data.pickupDelayTicks = 6;
        data.stuckTicks = 0;

        tml$pinStuckTransform(self, data);
        ChargeWeaponNetwork.broadcastArrowStuck(
                sl, self.getId(), embedPos.x, embedPos.y, embedPos.z, yRot, xRot);
        ci.cancel();
    }

    @Inject(method = "onHitBlock", at = @At("TAIL"), remap = false)
    private void tml$onArrowHitBlock(BlockHitResult result, Vec3 startVec, Vec3 endVec, CallbackInfo ci) {
        ChargeArrowData data = this.tml$chargeArrowData;
        if (data == null || data.impactTriggered) return;
        EntityKineticBullet self = (EntityKineticBullet) (Object) this;
        if (!(self.level() instanceof ServerLevel sl)) return;
        data.impactTriggered = true;
        ChargeArrowZoneManager.triggerImpact(sl, result.getLocation(), null, self.getOwner(), data);
    }
}
