package com.example.taczmeshloader.lrtactical;

import me.xjqsh.lrtactical.api.LrTacticalAPI;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

/**
 * Isolated optional-dependency lookup for {@code lrtactical} melee and throwable displays.
 */
@OnlyIn(Dist.CLIENT)
public final class LrFirstPersonFovHelper {

    private LrFirstPersonFovHelper() {}

    public static float resolve(ItemStack stack) {
        var melee = LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
        if (melee != null && melee.getModel() instanceof LrPolyMeshModel poly) {
            return poly.getFirstPersonFov();
        }
        var throwable = LrTacticalAPI.getThrowableDisplay(stack).orElse(null);
        if (throwable != null && throwable.getModel() instanceof LrPolyMeshModel poly) {
            return poly.getFirstPersonFov();
        }
        return 0f;
    }
}
