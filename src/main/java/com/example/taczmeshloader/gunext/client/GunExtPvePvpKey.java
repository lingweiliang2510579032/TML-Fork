package com.example.taczmeshloader.gunext.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Rebindable key mapping for data-driven weapon PVE/PVP mode switching ({@code tml_pve_pvp_switch}).
 * Defaults to Mouse Button 4 (side thumb button) and supports rebinding to any mouse button or keyboard key.
 */
@OnlyIn(Dist.CLIENT)
public final class GunExtPvePvpKey {

    public static final String CATEGORY = "key.categories.taczmeshloader";
    public static final String KEY_NAME = "key.taczmeshloader.pve_pvp_switch";

    public static final KeyMapping PVE_PVP_SWITCH_KEY = new KeyMapping(
            KEY_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.MOUSE,
            GLFW.GLFW_MOUSE_BUTTON_4,
            CATEGORY
    );

    private GunExtPvePvpKey() {}

    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(PVE_PVP_SWITCH_KEY);
    }

    public static boolean matchesMouseButton(int button) {
        if (PVE_PVP_SWITCH_KEY.isUnbound()) return false;
        return PVE_PVP_SWITCH_KEY.isActiveAndMatches(InputConstants.Type.MOUSE.getOrCreate(button));
    }

    public static boolean matchesKeyboardKey(int keyCode, int scanCode) {
        if (PVE_PVP_SWITCH_KEY.isUnbound()) return false;
        return PVE_PVP_SWITCH_KEY.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode));
    }
}
