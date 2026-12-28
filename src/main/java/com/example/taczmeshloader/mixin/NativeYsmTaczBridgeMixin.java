package com.example.taczmeshloader.mixin;

import com.elfmcys.yesstevemodel.O0oOo0OoO0O0o0000o0O00o0;
import com.elfmcys.yesstevemodel.OO00O0o0OooOOOo00OO00o00;
import com.elfmcys.yesstevemodel.o0O0oOooOo0OoOo0oOo00O00;
import com.example.taczmeshloader.nzmrender.NativeDualHandAnimation;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Suppresses YSM's single-gun two-handed TaCZ animation predicates (e.g. tac:hold:rifle) when
 * holding any gun whose display specifies {@link NativeDualHandAnimation#ID}.
 */
@Pseudo
@Mixin(targets = "com.elfmcys.yesstevemodel.ooOoOo0o0OO0ooOO00Oo0ooO", remap = false)
public abstract class NativeYsmTaczBridgeMixin {

    @Inject(method = "Oo0Oo0o00O00Oo0OOoOOoooo(Lcom/elfmcys/yesstevemodel/OO00O0o0OooOOOo00OO00o00;Lnet/minecraft/world/item/ItemStack;)Lcom/elfmcys/yesstevemodel/O0oOo0OoO0O0o0000o0O00o0;",
            at = @At("HEAD"), cancellable = true, remap = false)
    private static void tml$suppressDualWieldPredicateA(OO00O0o0OooOOOo00OO00o00<? extends o0O0oOooOo0OoOo0oOo00O00<?>> state,
                                                        ItemStack stack,
                                                        CallbackInfoReturnable<O0oOo0OoO0O0o0000o0O00o0> cir) {
        if (tml$isDualWieldGun(stack)) {
            cir.setReturnValue(O0oOo0OoO0O0o0000o0O00o0.o0OOooo0o0OO00OoOOOo0o0O);
        }
    }

    @Inject(method = "o0OOooo0o0OO00OoOOOo0o0O(Lcom/elfmcys/yesstevemodel/OO00O0o0OooOOOo00OO00o00;Lnet/minecraft/world/item/ItemStack;)Lcom/elfmcys/yesstevemodel/O0oOo0OoO0O0o0000o0O00o0;",
            at = @At("HEAD"), cancellable = true, remap = false)
    private static void tml$suppressDualWieldPredicateB(OO00O0o0OooOOOo00OO00o00<? extends o0O0oOooOo0OoOo0oOo00O00<?>> state,
                                                        ItemStack stack,
                                                        CallbackInfoReturnable<O0oOo0OoO0O0o0000o0O00o0> cir) {
        if (tml$isDualWieldGun(stack)) {
            cir.setReturnValue(O0oOo0OoO0O0o0000o0O00o0.o0OOooo0o0OO00OoOOOo0o0O);
        }
    }

    @Unique
    private static boolean tml$isDualWieldGun(ItemStack stack) {
        if (stack == null || stack.isEmpty() || IGun.getIGunOrNull(stack) == null) return false;
        return TimelessAPI.getGunDisplay(stack)
                .map(display -> NativeDualHandAnimation.ID.equals(display.getThirdPersonAnimation()))
                .orElse(false);
    }
}
