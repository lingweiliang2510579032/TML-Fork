package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.example.taczmeshloader.scorpion.ScorpionServer;
import com.tacz.guns.api.item.gun.AbstractGunItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = AbstractGunItem.class, remap = false)
public abstract class ScorpionAmmoMixin {
    @Inject(method = "canReload", at = @At("HEAD"), cancellable = true)
    private void tml$sideCapacity(LivingEntity shooter, ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (ScorpionItems.isScorpion(stack) && !shooter.level().isClientSide()) cir.setReturnValue(ScorpionServer.canReload(shooter, stack));
    }
}
