package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.render.KnifeMarks;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.api.melee.MeleeAction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import java.util.List;

/** Observe the existing delayed attack after its held-item check and target collection. */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.capability.CombatProperties$DelayAttack", remap = false)
public class LrKnifeImpactMixin {
    @Shadow @Final private ItemStack stack;
    @Shadow @Final private MeleeAction action;
    @Shadow @Final private int combo;

    @Inject(method = "perform", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/network/PacketDistributor;sendToServer(Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;[Lnet/minecraft/network/protocol/common/custom/CustomPacketPayload;)V"),
            locals = LocalCapture.CAPTURE_FAILSOFT, require = 0)
    private void tml$observeSurface(Player player, CallbackInfo ci, IMeleeWeapon weapon, List<Entity> targets) {
        KnifeMarks.LrtBridge.onAttack(player, stack, weapon, action, combo, targets);
    }
}
