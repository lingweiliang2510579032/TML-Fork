package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.DualWieldLuaApi;
import com.example.taczmeshloader.scorpion.ScorpionScope;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.example.taczmeshloader.scorpion.ScorpionServer;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.LinkedList;
import java.util.function.BooleanSupplier;
@Mixin(value = ModernKineticGunScriptAPI.class, priority = 900, remap = false)
public abstract class ScorpionScriptMixin implements DualWieldLuaApi {
    @Override
    public boolean tmlIsDualManaged() {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaIsManaged(api.getShooter(), api.getItemStack());
    }
    @Override
    public String tmlGetDualMode() {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaGetMode(api.getShooter(), api.getItemStack());
    }
    @Override
    public int tmlGetDualAmmo(String side) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaGetAmmo(api.getShooter(), api.getItemStack(), side);
    }
    @Override
    public int tmlGetDualCapacity(String side) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaGetCapacity(api.getShooter(), api.getItemStack(), side);
    }
    @Override
    public boolean tmlIsDualReloading(String side) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaIsReloading(api.getShooter(), api.getItemStack(), side);
    }
    @Override
    public int tmlRefundDualAmmo(String target, int amount) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaRefundAmmo(api.getShooter(), api.getItemStack(), target, amount);
    }
    @Override
    public double tmlGetDualRpmScale() {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaGetRpmScale(api.getShooter(), api.getItemStack());
    }
    @Override
    public double tmlGetDualReloadTimeScale() {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaGetReloadTimeScale(api.getShooter(), api.getItemStack());
    }
    @Override
    public boolean tmlSetDualReloadTimeScale(double scale) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaSetReloadTimeScale(api.getShooter(), api.getItemStack(), scale);
    }
    @Override
    public boolean tmlAdvanceDualReload(long bonusMs) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        return ScorpionServer.luaAdvanceReload(api.getShooter(), api.getItemStack(), bonusMs);
    }
    @Inject(method = "shootOnce", at = @At("HEAD"), cancellable = true)
    private void tml$damage(boolean consume, CallbackInfo ci) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        var spec = ScorpionScope.spec(api.getItemStack());
        if (spec == null && ScorpionItems.isScorpion(api.getItemStack())) { ci.cancel(); return; }
        if (spec != null) api.setShotDamageMultiplier(spec.damageMultiplier());
    }
    @ModifyVariable(method = "shootOnce", at = @At("HEAD"), argsOnly = true)
    private boolean tml$nativeConsumption(boolean original) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        if (ScorpionScope.spec(api.getItemStack()) == null) return original;
        boolean nativeConsume = IGunOperator.fromLivingEntity(api.getShooter()).consumesAmmoOrNot();
        return ScorpionScope.externalConsumeAllowed(api.getItemStack()) ? (original && nativeConsume) : nativeConsume;
    }
    @ModifyArg(
            method = "shootOnce",
            at = @At(value = "INVOKE", target = "Lcom/tacz/guns/util/CycleTaskHelper;addCycleTask(Ljava/util/function/BooleanSupplier;JI)V"),
            index = 0,
            require = 0
    )
    private BooleanSupplier tml$callbackScope(BooleanSupplier task) {
        return ScorpionScope.capture(task);
    }
    @WrapOperation(
            method = {"lambda$shootOnce$1", "lambda$shootOnce$2", "lambda$shootOnce$3"},
            at = @At(value = "INVOKE", target = "Lcom/tacz/guns/entity/EntityKineticBullet;applyShotgunDamageSpread(I)V"),
            require = 0
    )
    private void tml$perPelletDamage(EntityKineticBullet bullet, int pellets, Operation<Void> original) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        var spec = ScorpionScope.spec(api.getItemStack());
        // The approved multiplier is per pellet; retain native DAMAGE modifiers without a second 1/N split.
        com.example.taczmeshloader.scorpion.NativeProjectileOrigins.set(bullet, ScorpionScope.origin());
        if (spec != null && !spec.damageAdjust().isEmpty()) {
            EntityKineticBulletAccessor acc = (EntityKineticBulletAccessor) bullet;
            LinkedList<ExtraDamage.DistanceDamagePair> prev = acc.tml$getDamageAmount();
            float damageScale = 1.0f;
            net.minecraft.world.item.ItemStack stack = api.getItemStack();
            if (prev != null && !prev.isEmpty() && stack.getItem() instanceof com.tacz.guns.api.item.IGun gun) {
                var gunIndex = com.tacz.guns.api.TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).orElse(null);
                if (gunIndex != null && gunIndex.getGunData() != null && gunIndex.getGunData().getBulletData() != null) {
                    var bulletData = gunIndex.getGunData().getBulletData();
                    float baseFirstDmg = bulletData.getDamageAmount();
                    var extra = bulletData.getExtraDamage();
                    if (extra != null && extra.getDamageAdjust() != null && !extra.getDamageAdjust().isEmpty()) {
                        baseFirstDmg = extra.getDamageAdjust().getFirst().getDamage();
                    }
                    float prevFirstDmg = prev.getFirst().getDamage();
                    if (baseFirstDmg > 0f && Float.isFinite(prevFirstDmg) && prevFirstDmg >= 0f) {
                        damageScale = prevFirstDmg / baseFirstDmg;
                    }
                }
            }
            LinkedList<ExtraDamage.DistanceDamagePair> adjusted = new LinkedList<>();
            for (var entry : spec.damageAdjust()) {
                adjusted.add(new ExtraDamage.DistanceDamagePair(entry.distance(), entry.damage() * damageScale));
            }
            float firstDist = adjusted.getFirst().getDistance();
            if (prev != null && !prev.isEmpty() && Float.isFinite(firstDist)) {
                float prevFirst = prev.getFirst().getDistance();
                float prevScaled = acc.tml$getDistanceAmount();
                float ratio = (Float.isFinite(prevFirst) && prevFirst > 0f && Float.isFinite(prevScaled) && prevScaled > 0f)
                        ? (prevScaled / prevFirst) : 1.0f;
                acc.tml$setDistanceAmount(firstDist * ratio);
            } else {
                acc.tml$setDistanceAmount(firstDist);
            }
            acc.tml$setDamageAmount(adjusted);
        }
        original.call(bullet, spec != null ? 1 : pellets);
    }
    @ModifyExpressionValue(
            method = {"lambda$shootOnce$1", "lambda$shootOnce$2", "lambda$shootOnce$3"},
            at = @At(value = "INVOKE", target = "Lnet/neoforged/bus/api/IEventBus;post(Lnet/neoforged/bus/api/Event;)Lnet/neoforged/bus/api/Event;", ordinal = 0),
            require = 0
    )
    private net.neoforged.bus.api.Event tml$finalCancellation(net.neoforged.bus.api.Event event) {
        boolean cancelled = event instanceof net.neoforged.bus.api.ICancellableEvent c && c.isCanceled();
        ScorpionScope.nativeFireEvent(cancelled);
        return event;
    }
}
