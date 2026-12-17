package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.ScorpionItems;
import com.example.taczmeshloader.scorpion.ScorpionServer;
import com.tacz.guns.entity.shooter.LivingEntityFireSelect;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value = LivingEntityFireSelect.class, remap = false)
public abstract class ScorpionServerFireSelectMixin {
    @Shadow @Final private LivingEntity shooter;
    @Shadow @Final private ShooterDataHolder data;
    @Inject(method = "fireSelect", at = @At("HEAD"), cancellable = true)
    private void tml$tokenRequired(CallbackInfo ci) {
        boolean scorpion = ScorpionItems.isScorpion(shooter.getMainHandItem())
                || (data.currentGunItem != null && ScorpionItems.isScorpion(data.currentGunItem.get()));
        if (scorpion && !ScorpionServer.actionAllowed(shooter)) ci.cancel();
    }
}
