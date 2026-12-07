package com.example.taczmeshloader.mixin;

import com.elfmcys.yesstevemodel.OOOO0O0O000O000000oOOO0o;
import com.elfmcys.yesstevemodel.Oo0o00oOOo0OO000000O0oO0;
import com.elfmcys.yesstevemodel.o0O0oOooOo0OoOo0oOo00O00;
import com.example.taczmeshloader.nzmrender.NativeDualHandAnimation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Applies a symmetrical parallel forward dual-wield arm pose to YSM player rigs right before
 * YSM renders both held items and the character body, gated on {@link NativeDualHandAnimation#ID}.
 */
@Pseudo
@Mixin(targets = "com.elfmcys.yesstevemodel.OOoo0o0oO000ooO0Oo00OoOo", remap = false)
public abstract class NativeYsmDualWieldPoseMixin {

    @WrapOperation(
            method = "Oo0Oo0o00O00Oo0OOoOOoooo(Lcom/elfmcys/yesstevemodel/o0O0oOooOo0OoOo0oOo00O00;Lnet/minecraft/resources/ResourceLocation;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At(value = "INVOKE",
                    target = "Lcom/elfmcys/yesstevemodel/o0O0oOooOo0OoOo0oOo00O00;OOOoOO000000o0o0oOooo0o0()Lcom/elfmcys/yesstevemodel/OOOO0O0O000O000000oOOO0o;",
                    remap = false),
            remap = false, require = 1, allow = 1)
    private OOOO0O0O000O000000oOOO0o tml$applyDualWieldPose(o0O0oOooOo0OoOo0oOo00O00<?> animatable,
                                                            Operation<OOOO0O0O000O000000oOOO0o> original) {
        OOOO0O0O000O000000oOOO0o model = original.call(animatable);
        if (model == null || animatable == null) return model;
        LivingEntity living = animatable.OO00OOOOo0Ooo0oo0o0Oo0OO();
        if (living == null || !tml$isDualWieldGun(living.getMainHandItem())) return model;

        Oo0o00oOOo0OO000000O0oO0 arm = null;
        Oo0o00oOOo0OO000000O0oO0 leftArm = null;
        Oo0o00oOOo0OO000000O0oO0 rightArm = null;
        Oo0o00oOOo0OO000000O0oO0 leftForeArm = null;
        Oo0o00oOOo0OO000000O0oO0 rightForeArm = null;
        Oo0o00oOOo0OO000000O0oO0 leftHand = null;
        Oo0o00oOOo0OO000000O0oO0 rightHand = null;
        Oo0o00oOOo0OO000000O0oO0 leftLocator = null;
        Oo0o00oOOo0OO000000O0oO0 rightLocator = null;

        for (Oo0o00oOOo0OO000000O0oO0 bone : model.O00OOOooOoooOoo0o0o0oO0O().values()) {
            if (bone == null) continue;
            String name = bone.oOOo0Ooo0oOoo0O0OOOOo0oo();
            if (name == null) continue;
            switch (name) {
                case "Arm" -> arm = bone;
                case "LeftArm" -> leftArm = bone;
                case "RightArm" -> rightArm = bone;
                case "LeftForeArm" -> leftForeArm = bone;
                case "RightForeArm" -> rightForeArm = bone;
                case "LeftHand" -> leftHand = bone;
                case "RightHand" -> rightHand = bone;
                case "LeftHandLocator" -> leftLocator = bone;
                case "RightHandLocator" -> rightLocator = bone;
                default -> {}
            }
        }

        float pitchRad = (float) Math.toRadians(Mth.clamp(living.getXRot(), -60.0f, 60.0f));
        tml$zeroPose(arm, 0f, 0f, 0f);
        if (leftForeArm != null && rightForeArm != null) {
            tml$zeroPose(leftArm, 0.62f - pitchRad * 0.55f, 0f, -0.06f);
            tml$zeroPose(rightArm, 0.62f - pitchRad * 0.55f, 0f, 0.06f);
            tml$zeroPose(leftForeArm, 0.85f - pitchRad * 0.45f, 0f, 0f);
            tml$zeroPose(rightForeArm, 0.85f - pitchRad * 0.45f, 0f, 0f);
            tml$zeroPose(leftHand, 0f, 0f, 0f);
            tml$zeroPose(rightHand, 0f, 0f, 0f);
            tml$zeroPose(leftLocator, 0f, 0f, 0f);
            tml$zeroPose(rightLocator, 0f, 0f, 0f);
        } else {
            tml$zeroPose(leftArm, 1.47f - pitchRad, 0f, -0.04f);
            tml$zeroPose(rightArm, 1.47f - pitchRad, 0f, 0.04f);
            tml$zeroPose(leftLocator, 0f, 0f, 0f);
            tml$zeroPose(rightLocator, 0f, 0f, 0f);
        }
        return model;
    }

    @Unique
    private static void tml$zeroPose(Oo0o00oOOo0OO000000O0oO0 bone, float rotX, float rotY, float rotZ) {
        if (bone == null) return;
        bone.oOOOo0OOO0ooooo0O00OO0o0(0f);
        bone.OOOOo0O0oO0OOo0O0O0Oo0O0(0f);
        bone.Ooooo0oooO0oooOOOoO0000O(0f);
        bone.Oo0Oo0o00O00Oo0OOoOOoooo(rotX);
        bone.o0OOooo0o0OO00OoOOOo0o0O(rotY);
        bone.O00OOOooOoooOoo0o0o0oO0O(rotZ);
    }

    @Unique
    private static boolean tml$isDualWieldGun(ItemStack stack) {
        if (stack == null || stack.isEmpty() || IGun.getIGunOrNull(stack) == null) return false;
        return TimelessAPI.getGunDisplay(stack)
                .map(display -> NativeDualHandAnimation.ID.equals(display.getThirdPersonAnimation()))
                .orElse(false);
    }
}
