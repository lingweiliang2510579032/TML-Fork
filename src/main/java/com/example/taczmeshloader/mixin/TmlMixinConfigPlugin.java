package com.example.taczmeshloader.mixin;

import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.nio.file.Files;
import java.util.List;
import java.util.Set;

/**
 * Gates optional and version-specific mixins without blocking core TaCZ mixins under
 * NeoForge ModLauncher JPMS classloader layers.
 */
public class TmlMixinConfigPlugin implements IMixinConfigPlugin {

    private static boolean modPresent(String modId) {
        try {
            LoadingModList mods = LoadingModList.get();
            return mods != null && mods.getModFileById(modId) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean targetExists(String targetClassName) {
        String path = targetClassName.replace('.', '/') + ".class";
        try {
            LoadingModList mods = LoadingModList.get();
            if (mods != null) {
                for (var info : mods.getModFiles()) {
                    var file = info.getFile();
                    if (file != null && Files.exists(file.findResource(path))) {
                        return true;
                    }
                }
                return false;
            }
        } catch (Throwable ignored) {
            // Fall through to Mixin bytecode provider.
        }
        try {
            MixinService.getService().getBytecodeProvider().getClassNode(targetClassName, false);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".geckolib.")) {
            return modPresent("geckolib") && targetExists(targetClassName);
        }
        if (mixinClassName.contains(".lrtactical.")) {
            return modPresent("lrtactical") && targetExists(targetClassName);
        }
        if (mixinClassName.endsWith(".DisplayGunMeshGroupMixin")
                || mixinClassName.endsWith(".ExternalGunItemVboRendererMixin")
                || mixinClassName.endsWith(".TsoPipLensRendererMixin")
                || mixinClassName.endsWith(".UniversalPackConverterMixin")
                || mixinClassName.endsWith(".LegacyItemStackUpgraderMixin")) {
            return targetExists(targetClassName);
        }
        return true;
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
    @Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
