package com.example.taczmeshloader.client;

import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.other.KeepingItemRenderer;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;

/**
 * Applies optional per-model {@code extras.first_person_fov} during the hand-rendering
 * {@link ViewportEvent.ComputeFov} pass without altering the world camera FOV.
 * Runs at {@link EventPriority#HIGH} ahead of TaCZ's own dynamics smoothing so both
 * gun models and third-party melee/throwable models feed synchronized values into
 * {@code CameraSetupEvent.ITEM_MODEL_FOV_DYNAMICS}.
 */
@OnlyIn(Dist.CLIENT)
public final class FirstPersonFovClient {

    private FirstPersonFovClient() {}

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onComputeHandFov(ViewportEvent.ComputeFov event) {
        if (event.usedConfiguredFov()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || event.getCamera().getEntity() != mc.player) {
            return;
        }
        if (!mc.options.getCameraType().isFirstPerson()) {
            return;
        }
        ItemStack stack = KeepingItemRenderer.getRenderer().getCurrentItem();
        if (stack == null || stack.isEmpty()) {
            stack = mc.player.getMainHandItem();
        }
        if (stack.isEmpty()) {
            return;
        }

        float targetFov = resolveTargetFov(stack);
        if (Float.isFinite(targetFov) && targetFov >= 20f && targetFov <= 90f) {
            if (stack.getItem() instanceof IGun) {
                float refitProgress = com.tacz.guns.client.animation.screen.RefitTransform.getOpeningProgress();
                if (refitProgress > 0f) {
                    targetFov = net.minecraft.util.Mth.lerp(Math.min(1f, refitProgress), targetFov, 70f);
                }
            }
            event.setFOV(targetFov);
        }
    }

    private static float resolveTargetFov(ItemStack stack) {
        if (stack.getItem() instanceof IGun) {
            return TimelessAPI.getGunDisplay(stack)
                    .map(display -> display.getGunModel() instanceof TaczPolyMeshGunModel poly
                            ? poly.getFirstPersonFov()
                            : 0f)
                    .orElse(0f);
        }
        if (ModList.get().isLoaded("lrtactical")) {
            return com.example.taczmeshloader.lrtactical.LrFirstPersonFovHelper.resolve(stack);
        }
        return 0f;
    }
}
