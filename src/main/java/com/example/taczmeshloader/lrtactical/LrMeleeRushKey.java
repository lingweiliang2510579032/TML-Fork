package com.example.taczmeshloader.lrtactical;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Rebindable key mapping for data-driven melee active skills (e.g. {@code tml_melee_rush}).
 * Defaults to Mouse Button 4 (side thumb button) and supports rebinding to any mouse button or keyboard key.
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeRushKey {

    public static final String CATEGORY = "key.categories.taczmeshloader";
    public static final String KEY_NAME = "key.taczmeshloader.melee_skill";

    public static final KeyMapping MELEE_SKILL_KEY = new KeyMapping(
            KEY_NAME,
            KeyConflictContext.IN_GAME,
            InputConstants.Type.MOUSE,
            GLFW.GLFW_MOUSE_BUTTON_4,
            CATEGORY
    );

    private LrMeleeRushKey() {}

    public static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(MELEE_SKILL_KEY);
    }

    public static boolean matchesMouseButton(int button) {
        if (MELEE_SKILL_KEY.isUnbound()) return false;
        return MELEE_SKILL_KEY.isActiveAndMatches(InputConstants.Type.MOUSE.getOrCreate(button));
    }

    public static boolean matchesKeyboardKey(int keyCode, int scanCode) {
        if (MELEE_SKILL_KEY.isUnbound()) return false;
        return MELEE_SKILL_KEY.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode));
    }

    public static String displayKeyLabel() {
        if (MELEE_SKILL_KEY.isUnbound()) return "-";
        String label = MELEE_SKILL_KEY.getTranslatedKeyMessage().getString();
        return (label == null || label.isBlank()) ? "MB4" : label;
    }
}
