package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.LrMeleeSkillClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.client.input.AttackKeys", remap = false)
public abstract class LrMeleeSkillInputMixin {

    @ModifyArg(
            method = {"onSpAttack", "onSpAttackKey"},
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/tacz/guns/client/renderer/item/AnimateGeoItemRenderer;triggerAnimation(Lnet/minecraft/world/item/ItemStack;Ljava/lang/String;)V"
            ),
            index = 1,
            require = 0
    )
    private static String tml$selectSpecialAttackAnim(String originalAnim) {
        return LrMeleeSkillClient.resolveAndConsumeBoomingAnim(originalAnim);
    }
}
