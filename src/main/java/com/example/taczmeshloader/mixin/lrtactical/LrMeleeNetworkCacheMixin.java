package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.MeleeLifestealRegistry;
import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.example.taczmeshloader.lrtactical.MeleeSkillRegistry;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Clears cached melee mode specs before client network sync repopulates them via MeleeIndexManager.parse.
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.resource.CommonNetworkCache", remap = false)
public abstract class LrMeleeNetworkCacheMixin {

    @Inject(method = "parseMeleeIndex(Ljava/util/Map;)V", at = @At("HEAD"), require = 0)
    private void tml$clearMeleeModesOnSync(Map<ResourceLocation, String> raw, CallbackInfo ci) {
        MeleeModeRegistry.clear();
        MeleeSkillRegistry.clear();
        MeleeLifestealRegistry.clear();
    }
}
