package com.example.taczmeshloader.mixin;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.util.List;
import java.util.Set;

/**
 * Gates version-specific and optional-mod mixins so the same TML jar can run cleanly across
 * TaCZ 1.1.7/1.1.8 through 1.2.0-hotfix and LRTactical 0.4.3 through 0.4.4.
 */
public class TmlMixinConfigPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {
        try {
            com.example.taczmeshloader.util.TmlUpstreamConflictDetector.checkEarlyInMixinPlugin();
        } catch (Throwable ignored) {
        }
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.contains(".lrtactical.")) {
            boolean apply = modPresent("lrtactical")
                    && (targetClassName.startsWith("net.minecraft.") || targetExists(targetClassName));
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                org.apache.logging.log4j.LogManager.getLogger("TML-Mixin").info("[TML-Mixin] {} -> {} : {}", mixinClassName, targetClassName, apply ? "apply" : "skip");
            }
            return apply;
        }
        if (mixinClassName.contains(".geckolib.")) {
            boolean apply = modPresent("geckolib") && targetExists(targetClassName);
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                org.apache.logging.log4j.LogManager.getLogger("TML-Mixin").info("[TML-Mixin] {} -> {} : {}", mixinClassName, targetClassName, apply ? "apply" : "skip");
            }
            return apply;
        }
        if (mixinClassName.endsWith(".DisplayGunMeshGroupMixin")
                || mixinClassName.endsWith(".ExternalGunItemVboRendererMixin")
                || mixinClassName.endsWith(".TsoPipLensRendererMixin")
                || mixinClassName.endsWith(".NativeYsmHeldItemMixin")
                || mixinClassName.endsWith(".NativeYsmTaczBridgeMixin")
                || mixinClassName.endsWith(".NativeYsmDualWieldPoseMixin")) {
            boolean apply = targetExists(targetClassName);
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                org.apache.logging.log4j.LogManager.getLogger("TML-Mixin").info("[TML-Mixin] {} -> {} : {}", mixinClassName, targetClassName, apply ? "apply" : "skip");
            }
            return apply;
        }
        return true;
    }

    static boolean modPresent(String modId) {
        try {
            var mods = net.minecraftforge.fml.loading.LoadingModList.get();
            return mods == null || mods.getModFileById(modId) != null;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * Looks the target .class up inside the discovered mod files without classloading.
     * The previous bytecode-provider probe threw during config preparation (before the game layer
     * could resolve other mods' classes), which silently disabled every LRTactical/YSM/TaCZ-optional mixin.
     */
    static boolean targetExists(String targetClassName) {
        String path = targetClassName.replace('.', '/') + ".class";
        try {
            var mods = net.minecraftforge.fml.loading.LoadingModList.get();
            if (mods != null) {
                for (var info : mods.getModFiles()) {
                    var file = info.getFile();
                    if (file != null && java.nio.file.Files.exists(file.findResource(path))) return true;
                }
                return false;
            }
        } catch (Throwable ignored) {
            // fall through to the bytecode provider
        }
        try {
            MixinService.getService().getBytecodeProvider().getClassNode(targetClassName, false);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
