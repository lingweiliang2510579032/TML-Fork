package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.util.TmlItemData;
import com.example.taczmeshloader.scorpion.*;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(value = GunData.class, remap = false)
public abstract class ScorpionGunDataMixin {
    @Inject(method = "getShootInterval", at = @At("HEAD"), cancellable = true)
    private void tml$sideInterval(LivingEntity shooter, FireMode mode, ItemStack stack, CallbackInfoReturnable<Long> cir) {
        if (!ScorpionItems.isScorpion(stack)) return;
        var spec = ScorpionScope.spec(stack);
        if (spec == null) {
            var resolution = ScorpionConfig.inspect(stack);
            var binding = resolution.binding();
            var tag = TmlItemData.getTag(stack);
            if (binding == null || binding.source() != (Object)this || tag == null) return;
            String savedMode = tag.getCompound("TmlScorpion").getString("Mode");
            ScorpionState.Mode selected;
            try { selected = ScorpionState.Mode.valueOf(savedMode); }
            catch (IllegalArgumentException invalid) { return; }
            spec = ScorpionConfig.effectiveFiringRules(shooter, stack, binding).forMode(selected);
        }
        cir.setReturnValue(spec.intervalMs());
    }
}
