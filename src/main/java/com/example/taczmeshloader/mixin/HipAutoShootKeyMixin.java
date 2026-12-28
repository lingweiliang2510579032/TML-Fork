package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.input.ShootKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Allows opt-in {@code script_param.hip_auto_shoot} weapons to fire continuously while holding
 * the primary trigger in hip-fire, while keeping ADS strictly single-shot.
 */
@Mixin(value = ShootKey.class, remap = false)
public abstract class HipAutoShootKeyMixin {
    @Shadow
    private static boolean lastTimeShootSuccess;

    @Inject(method = "autoShoot", at = @At("HEAD"))
    private static void tml$hipAutoShoot(ClientTickEvent.Post event, CallbackInfo ci) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator()) {
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof IGun gun) || !SecondaryFirePolicy.hipAutoShoot(stack)) {
            return;
        }
        IClientPlayerGunOperator clientOp = IClientPlayerGunOperator.fromLocalPlayer(player);
        if (clientOp.isAim() || clientOp.getClientAimingProgress(1.0f) >= 0.5f) {
            return;
        }
        boolean hasAmmo = gun.useInventoryAmmo(stack)
                ? gun.hasInventoryAmmo(player, stack, IGunOperator.fromLivingEntity(player).needCheckAmmo())
                : (gun.hasBulletInBarrel(stack) || gun.getCurrentAmmoCount(stack) > 0);
        if (hasAmmo) {
            lastTimeShootSuccess = false;
        }
    }
}
