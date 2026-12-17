package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.*;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.item.ModernKineticGunItem;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = ModernKineticGunItem.class, remap = false)
public abstract class ScorpionModernGunMixin {
    @Inject(method = "startReload", at = @At("HEAD"), cancellable = true)
    private void tml$reload(ShooterDataHolder data, ItemStack stack, LivingEntity shooter, CallbackInfoReturnable<Boolean> cir) {
        if (ScorpionItems.isScorpion(stack) && !shooter.level().isClientSide()) cir.setReturnValue(ScorpionServer.startReload(shooter, stack));
    }
    @Inject(method = "tickReload", at = @At("HEAD"), cancellable = true)
    private void tml$tick(ShooterDataHolder data, ItemStack stack, LivingEntity shooter, CallbackInfoReturnable<ReloadState> cir) {
        if (ScorpionItems.isScorpion(stack) && !shooter.level().isClientSide()) cir.setReturnValue(ScorpionServer.tickReload(shooter, stack));
    }
    @Inject(method = "interruptReload", at = @At("HEAD"), cancellable = true)
    private void tml$cancel(ShooterDataHolder data, ItemStack stack, LivingEntity shooter, CallbackInfo ci) {
        if (ScorpionItems.isScorpion(stack) && !shooter.level().isClientSide()) { ScorpionServer.cancelReload(shooter, stack); ci.cancel(); }
    }
    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$mode(ShooterDataHolder data, ItemStack stack, CallbackInfo ci) {
        if (ScorpionItems.isScorpion(stack)) { ScorpionServer.switchMode(stack); ci.cancel(); }
    }
    @Inject(method = "modifyProperty(Lcom/tacz/guns/entity/shooter/ShooterDataHolder;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/LivingEntity;Ljava/lang/String;Ljava/lang/String;Ljava/lang/Class;Ljava/lang/Object;)Ljava/lang/Object;", at = @At("RETURN"), cancellable = true)
    private void tml$parameters(ShooterDataHolder data, ItemStack stack, LivingEntity shooter, String luaMethod,
                                String id, Class<?> type, Object original, CallbackInfoReturnable<Object> cir) {
        if (ScorpionItems.isScorpion(stack)) cir.setReturnValue(ScorpionScope.property(stack, id, type, cir.getReturnValue()));
    }
}
