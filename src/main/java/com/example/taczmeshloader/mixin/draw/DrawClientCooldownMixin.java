package com.example.taczmeshloader.mixin.draw;
import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;import net.minecraft.world.entity.LivingEntity;import com.example.taczmeshloader.draw.client.DrawProfileClient;
/** Applied after TaCZ priority1000 merges the public operator method. Client config only. */
@Mixin(value=LivingEntity.class,priority=900)
public abstract class DrawClientCooldownMixin {@Inject(method="getSynDrawCoolDown",at=@At("RETURN"),cancellable=true,remap=false,require=1)private void tml$lock(CallbackInfoReturnable<Long> ci){ci.setReturnValue(DrawProfileClient.cooldown((LivingEntity)(Object)this,ci.getReturnValue()));}}
