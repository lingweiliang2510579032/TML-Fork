package com.example.taczmeshloader.mixin.geckolib;

import com.example.taczmeshloader.client.GeckoLibResourceFilter;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Excludes TaCZ/TML gunpack resources from GeckoLib's global resource scan so Bedrock
 * {@code poly_mesh} models under legacy {@code geo/} or {@code animations/} folders never
 * trip GeckoLib's strict keyframe/polygon deserializers.
 */
@Pseudo
@Mixin(targets = "software.bernie.geckolib.cache.GeckoLibCache", remap = false)
public class GeckoLibCacheMixin {

    @Inject(
            method = "lambda$loadResources$4(Lnet/minecraft/server/packs/resources/ResourceManager;Ljava/lang/String;)Ljava/util/Map;",
            at = @At("RETURN"),
            cancellable = true,
            remap = false,
            require = 0
    )
    private static void tml$filterTaczResources(
            ResourceManager manager,
            String type,
            CallbackInfoReturnable<Map<ResourceLocation, Resource>> cir
    ) {
        Map<ResourceLocation, Resource> raw = cir.getReturnValue();
        Map<ResourceLocation, Resource> filtered = GeckoLibResourceFilter.filterTaczResources(type, raw);
        if (filtered != raw) {
            cir.setReturnValue(filtered);
        }
    }
}
