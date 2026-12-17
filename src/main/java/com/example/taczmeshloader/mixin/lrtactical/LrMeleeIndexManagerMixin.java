package com.example.taczmeshloader.mixin.lrtactical;

import com.example.taczmeshloader.lrtactical.MeleeLifestealRegistry;
import com.example.taczmeshloader.lrtactical.MeleeModeRegistry;
import com.example.taczmeshloader.lrtactical.MeleeSkillRegistry;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.xjqsh.lrtactical.item.index.MeleeWeaponIndex;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

/**
 * Parses optional data-driven {@code tml_mode_switch} blocks from LRTactical melee index JSONs.
 */
@Pseudo
@Mixin(targets = "me.xjqsh.lrtactical.resource.manager.MeleeIndexManager", remap = false)
public abstract class LrMeleeIndexManagerMixin {

    @Inject(method = "apply(Ljava/util/Map;Lnet/minecraft/server/packs/resources/ResourceManager;Lnet/minecraft/util/profiling/ProfilerFiller;)V",
            at = @At("HEAD"), require = 0)
    private void tml$clearMeleeModesOnApply(Map<ResourceLocation, JsonElement> data,
                                            ResourceManager manager, ProfilerFiller profiler, CallbackInfo ci) {
        MeleeModeRegistry.clear();
        MeleeSkillRegistry.clear();
        MeleeLifestealRegistry.clear();
    }

    @Inject(method = "parse(Lcom/google/gson/JsonObject;Lnet/minecraft/resources/ResourceLocation;)Lme/xjqsh/lrtactical/item/index/MeleeWeaponIndex;",
            at = @At("HEAD"), require = 0)
    private static void tml$parseMeleeModeSwitch(JsonObject json, ResourceLocation id,
                                                 CallbackInfoReturnable<MeleeWeaponIndex<?>> cir) {
        MeleeModeRegistry.parseAndRegister(id, json);
        MeleeSkillRegistry.parseAndRegister(id, json);
        MeleeLifestealRegistry.parseAndRegister(id, json);
    }
}
