package com.example.taczmeshloader.mixin.geckolib;

import com.example.taczmeshloader.client.GeckoLibResourceFilter;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Wraps the {@link ResourceManager} passed into GeckoLib's {@code GeckoLibCache#loadResources}
 * so Bedrock {@code poly_mesh} models and animations inside TaCZ/TML gunpacks are skipped
 * across all GeckoLib 4.x releases (including 4.9.6) without relying on synthetic lambda names.
 */
@Pseudo
@Mixin(targets = "software.bernie.geckolib.cache.GeckoLibCache", remap = false)
public class GeckoLibCacheMixin {

    @ModifyVariable(
            method = "loadResources",
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0,
            remap = false,
            require = 0
    )
    private static ResourceManager tml$wrapResourceManager(ResourceManager resourceManager) {
        return GeckoLibResourceFilter.wrapResourceManager(resourceManager);
    }
}
