package com.example.taczmeshloader.client;

import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.network.message.ClientMessagePlayerZoom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Toggle-aim scope zoom cycling (disabled by default via {@code aimCycleZoom=false}).
 * When {@code hold_to_aim} is false: open ADS -> cycle zoom steps -> close ADS.
 */
public final class AimCycle {

    private AimCycle() {}

    private static int advanced = 0;
    private static ResourceLocation cachedScopeId = null;
    private static int cachedSteps = 1;

    public static boolean interceptAimPress() {
        try {
            if (!com.example.taczmeshloader.config.TmlClientConfig.aimCycleZoomEnabled()) return false;
            if (Boolean.TRUE.equals(com.tacz.guns.config.client.KeyConfig.HOLD_TO_AIM.get())) return false;

            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null) return false;
            IClientPlayerGunOperator operator = IClientPlayerGunOperator.fromLocalPlayer(player);
            if (operator == null) return false;
            if (!operator.isAim()) {
                advanced = 0;
                return false;
            }
            int steps = zoomSteps(player.getMainHandItem());
            if (steps <= 1) return false;
            if (advanced >= steps - 1) return false;

            PacketDistributor.sendToServer(ClientMessagePlayerZoom.INSTANCE);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void onZoomChanged() {
        advanced++;
    }

    private static int zoomSteps(ItemStack gunStack) {
        try {
            IGun gun = IGun.getIGunOrNull(gunStack);
            if (gun == null) return 1;
            ResourceLocation scopeId = gun.getAttachmentId(gunStack, AttachmentType.SCOPE);
            if (scopeId == null || DefaultAssets.isEmptyAttachmentId(scopeId)) {
                scopeId = gun.getBuiltInAttachmentId(gunStack, AttachmentType.SCOPE);
            }
            if (scopeId == null || DefaultAssets.isEmptyAttachmentId(scopeId)) return 1;
            if (scopeId.equals(cachedScopeId)) return cachedSteps;
            float[] zoom = TimelessAPI.getClientAttachmentIndex(scopeId)
                    .map(idx -> idx.getZoom())
                    .orElse(null);
            int steps = (zoom == null || zoom.length == 0) ? 1 : zoom.length;
            cachedScopeId = scopeId;
            cachedSteps = steps;
            return steps;
        } catch (Throwable ignored) {
            return 1;
        }
    }
}
