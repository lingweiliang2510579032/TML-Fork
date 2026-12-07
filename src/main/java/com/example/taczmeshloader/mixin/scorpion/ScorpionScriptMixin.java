package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionScope;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.event.common.GunFireEvent;
import com.tacz.guns.entity.EntityKineticBullet;
import com.tacz.guns.item.ModernKineticGunScriptAPI;
import com.tacz.guns.resource.pojo.data.gun.ExtraDamage;
import com.tacz.guns.util.CycleTaskHelper;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.IEventBus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.LinkedList;
import java.util.function.BooleanSupplier;
@Mixin(value = ModernKineticGunScriptAPI.class, remap = false)
public abstract class ScorpionScriptMixin {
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
        return ScorpionScope.spec(api.getItemStack()) == null ? original : IGunOperator.fromLivingEntity(api.getShooter()).consumesAmmoOrNot();
    }
    @Redirect(method = "shootOnce", at = @At(value = "INVOKE", target = "Lcom/tacz/guns/util/CycleTaskHelper;addCycleTask(Ljava/util/function/BooleanSupplier;JI)V"))
    private void tml$callbackScope(BooleanSupplier task, long period, int cycles) {
        CycleTaskHelper.addCycleTask(ScorpionScope.capture(task), period, cycles);
    }
    @Redirect(method = "lambda$shootOnce$2", at = @At(value = "INVOKE", target = "Lcom/tacz/guns/entity/EntityKineticBullet;applyShotgunDamageSpread(I)V"))
    private void tml$perPelletDamage(EntityKineticBullet bullet, int pellets) {
        var api = (ModernKineticGunScriptAPI) (Object) this;
        var spec = ScorpionScope.spec(api.getItemStack());
        // The approved multiplier is per pellet; retain native DAMAGE modifiers without a second 1/N split.
        com.example.taczmeshloader.scorpion.NativeProjectileOrigins.set(bullet, ScorpionScope.origin());
        if (spec != null && !spec.damageAdjust().isEmpty()) {
            LinkedList<ExtraDamage.DistanceDamagePair> adjusted = new LinkedList<>();
            for (var entry : spec.damageAdjust()) {
                adjusted.add(new ExtraDamage.DistanceDamagePair(entry.distance(), entry.damage()));
            }
            EntityKineticBulletAccessor acc = (EntityKineticBulletAccessor) bullet;
            LinkedList<ExtraDamage.DistanceDamagePair> prev = acc.tml$getDamageAmount();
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
        bullet.applyShotgunDamageSpread(spec != null ? 1 : pellets);
    }
    @Redirect(method = "lambda$shootOnce$2", at = @At(value = "INVOKE", target = "Lnet/minecraftforge/eventbus/api/IEventBus;post(Lnet/minecraftforge/eventbus/api/Event;)Z"))
    private boolean tml$finalCancellation(IEventBus bus, Event event) {
        boolean cancelled = bus.post(event);
        if (event instanceof GunFireEvent) ScorpionScope.nativeFireEvent(cancelled);
        return cancelled;
    }
}
