package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.platform.InputConstants;
import com.tacz.guns.api.client.other.KeepingItemRenderer;
import com.tacz.guns.client.input.FireSelectKey;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import me.xjqsh.lrtactical.capability.CombatProperties;
import me.xjqsh.lrtactical.capability.CombatPropertiesProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Client-side trigger (bound to TaCZ's FireSelectKey, default G) and zero-dip hand sync
 * for data-driven multi-mode LRTactical melee weapons.
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeModeSwitchClient {

    private static long lastPressMs = 0L;

    private LrMeleeModeSwitchClient() {}

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null) return;
        InputConstants.Key key = InputConstants.getKey(event.getKey(), event.getScanCode());
        if (FireSelectKey.FIRE_SELECT_KEY.isActiveAndMatches(key)) {
            trySwitchHeldMelee();
        }
    }

    @SubscribeEvent
    public static void onMouseInput(InputEvent.MouseButton.Post event) {
        if (event.getAction() != GLFW.GLFW_PRESS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null) return;
        InputConstants.Key key = InputConstants.Type.MOUSE.getOrCreate(event.getButton());
        if (FireSelectKey.FIRE_SELECT_KEY.isActiveAndMatches(key)) {
            trySwitchHeldMelee();
        }
    }

    public static boolean trySwitchHeldMelee() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || !player.isAlive() || player.isSpectator()) return false;

        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return false;

        ResourceLocation currentId = melee.getId(stack);
        if (!MeleeModeRegistry.hasSwitch(currentId)) return false;

        CombatProperties combat = player.getCapability(CombatPropertiesProvider.CAPABILITY).resolve().orElse(null);
        if (combat != null && (combat.isDrawing() || combat.getCoolDownTick() > 2)) {
            return true;
        }

        long now = System.currentTimeMillis();
        if (now - lastPressMs < 200L) return true;
        lastPressMs = now;

        MeleeModeSwitchNetwork.sendSwitchRequest();
        return true;
    }

    public static void onModeSwitched(ResourceLocation nextId) {
        if (nextId == null) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;

        ItemStack stack = player.getMainHandItem();
        if (!stack.isEmpty() && stack.getItem() instanceof IMeleeWeapon melee) {
            if (!nextId.equals(melee.getId(stack))) {
                melee.setId(stack, nextId);
            }
            // Immediately bind the swapped stack into KeepingItemRenderer so vanilla re-equip
            // height dip is skipped and FirstPersonRenderEvent triggers the new mode's draw clip.
            KeepingItemRenderer.getRenderer().keep(stack, 1L);
        }
    }
}
