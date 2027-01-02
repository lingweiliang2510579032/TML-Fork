package com.example.taczmeshloader.render;

import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.shaders.BlendMode;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Prevents Oculus 1.8.0 pipeline state leaks when toggling or reloading shader packs:
 * <ul>
 *   <li>Unlocks leaked {@code DepthColorStorage} / {@code BlendModeStorage} locks when shader override is inactive,
 *       preventing {@code RenderTarget._blitToScreen}'s {@code _colorMask(true,true,true,false)} from being swallowed
 *       (which turned the entire window black at full FPS).</li>
 *   <li>Resynchronizes {@link GlStateManager}'s per-unit texture cache ({@code TEXTURES[0..15]}) after Oculus's
 *       {@code PipelineManager.resetTextureState()} / {@code IrisRenderingPipeline.destroy()} calls raw
 *       {@code glActiveTexture} + {@code _bindTexture(0)}, clearing dangling deleted texture IDs and sampler objects.</li>
 *   <li>Exposes {@link #shouldOverrideShaders()} and {@link #pipelineVersion()} via zero-link {@link MethodHandle}s
 *       so TML remains completely safe when Oculus is not installed.</li>
 * </ul>
 */
public final class OculusStateGuard {

    private static final Logger LOGGER = LogManager.getLogger("MeshyLoader");

    private static final boolean IRIS_PRESENT;
    private static final MethodHandle IS_DEPTH_COLOR_LOCKED;
    private static final MethodHandle UNLOCK_DEPTH_COLOR;
    private static final MethodHandle DISABLE_DEPTH_COLOR;
    private static final MethodHandle IS_BLEND_LOCKED;
    private static final MethodHandle RESTORE_BLEND;
    private static final MethodHandle GET_PIPELINE_MANAGER;
    private static final MethodHandle GET_PIPELINE_NULLABLE;
    private static final MethodHandle GET_VERSION_COUNTER;
    private static final Class<?> SHADER_RENDERING_PIPELINE_CLASS;
    private static final MethodHandle SHOULD_OVERRIDE_SHADERS;
    private static final MethodHandle ARE_SHADOWS_BEING_RENDERED;
    private static final Object HAND_RENDERER_INSTANCE;
    private static final MethodHandle HAND_RENDERER_IS_ACTIVE;
    private static final Object WORLD_RENDERING_SETTINGS_INSTANCE;
    private static final MethodHandle SHOULD_USE_EXTENDED_VERTEX_FORMAT;

    private static final BlendMode CACHE_RESET_OPAQUE = new BlendMode();
    private static final BlendMode CACHE_RESET_VANILLA_ALPHA =
            new BlendMode(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL14.GL_FUNC_ADD);

    private static int lastPipelineVersion = Integer.MIN_VALUE;
    private static Boolean lastOverrideState = null;

    static {
        boolean present = false;
        MethodHandle isDcLocked = null, unlockDc = null, disableDc = null;
        MethodHandle isBlendLocked = null, restoreBlend = null;
        MethodHandle getPm = null, getPipe = null, getVer = null, shouldOverride = null;
        MethodHandle areShadows = null;
        Object handRendererInst = null;
        MethodHandle handRendererActive = null;
        Object wrsInst = null;
        MethodHandle shouldUseExt = null;
        Class<?> srpClass = null;
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            Class<?> srsClass = findIrisClass("shadows.ShadowRenderingState");
            areShadows = lookup.findStatic(srsClass, "areShadowsCurrentlyBeingRendered", MethodType.methodType(boolean.class));
        } catch (Throwable ignored) {
        }
        try {
            Class<?> hrClass = findIrisClass("pathways.HandRenderer");
            handRendererInst = hrClass.getField("INSTANCE").get(null);
            handRendererActive = lookup.findVirtual(hrClass, "isActive", MethodType.methodType(boolean.class));
        } catch (Throwable ignored) {
            handRendererInst = null;
            handRendererActive = null;
        }
        try {
            Class<?> wrsClass = findIrisClass("shaderpack.materialmap.WorldRenderingSettings");
            wrsInst = wrsClass.getField("INSTANCE").get(null);
            shouldUseExt = lookup.findVirtual(wrsClass, "shouldUseExtendedVertexFormat", MethodType.methodType(boolean.class));
        } catch (Throwable ignored) {
            wrsInst = null;
            shouldUseExt = null;
        }
        try {
            Class<?> dcClass = findIrisClass("gl.blending.DepthColorStorage");
            Class<?> bmClass = findIrisClass("gl.blending.BlendModeStorage");
            Class<?> irisClass = findIrisClass("Iris");
            Class<?> pmClass = findIrisClass("pipeline.PipelineManager");
            Class<?> wrpClass = findIrisClass("pipeline.WorldRenderingPipeline");
            srpClass = findIrisClass("pipeline.ShaderRenderingPipeline");

            isDcLocked = lookup.findStatic(dcClass, "isDepthColorLocked", MethodType.methodType(boolean.class));
            unlockDc = lookup.findStatic(dcClass, "unlockDepthColor", MethodType.methodType(void.class));
            disableDc = lookup.findStatic(dcClass, "disableDepthColor", MethodType.methodType(void.class));
            isBlendLocked = lookup.findStatic(bmClass, "isBlendLocked", MethodType.methodType(boolean.class));
            restoreBlend = lookup.findStatic(bmClass, "restoreBlend", MethodType.methodType(void.class));
            getPm = lookup.findStatic(irisClass, "getPipelineManager", MethodType.methodType(pmClass));
            getPipe = lookup.findVirtual(pmClass, "getPipelineNullable", MethodType.methodType(wrpClass));
            getVer = lookup.findVirtual(pmClass, "getVersionCounterForSodiumShaderReload", MethodType.methodType(int.class));
            shouldOverride = lookup.findVirtual(srpClass, "shouldOverrideShaders", MethodType.methodType(boolean.class));
            present = true;
        } catch (Throwable ignored) {
        }
        IRIS_PRESENT = present;
        IS_DEPTH_COLOR_LOCKED = isDcLocked;
        UNLOCK_DEPTH_COLOR = unlockDc;
        DISABLE_DEPTH_COLOR = disableDc;
        IS_BLEND_LOCKED = isBlendLocked;
        RESTORE_BLEND = restoreBlend;
        GET_PIPELINE_MANAGER = getPm;
        GET_PIPELINE_NULLABLE = getPipe;
        GET_VERSION_COUNTER = getVer;
        SHADER_RENDERING_PIPELINE_CLASS = srpClass;
        SHOULD_OVERRIDE_SHADERS = shouldOverride;
        ARE_SHADOWS_BEING_RENDERED = areShadows;
        HAND_RENDERER_INSTANCE = handRendererInst;
        HAND_RENDERER_IS_ACTIVE = handRendererActive;
        WORLD_RENDERING_SETTINGS_INSTANCE = wrsInst;
        SHOULD_USE_EXTENDED_VERTEX_FORMAT = shouldUseExt;
    }

    private OculusStateGuard() {}

    private static Class<?> findIrisClass(String suffix) throws ClassNotFoundException {
        try {
            return Class.forName("net.irisshaders.iris." + suffix);
        } catch (ClassNotFoundException first) {
            return Class.forName("net.coderbot.iris." + suffix);
        }
    }

    public static boolean isIrisPresent() {
        return IRIS_PRESENT;
    }

    /** Safe across Oculus 1.6.x, Oculus 1.7+/1.8.0, and environments without Oculus installed. */
    public static boolean isShadowPass() {
        if (ARE_SHADOWS_BEING_RENDERED == null) return false;
        try {
            return (boolean) ARE_SHADOWS_BEING_RENDERED.invokeExact();
        } catch (Throwable t) {
            return false;
        }
    }

    /** True only when Oculus currently has an active {@code ShaderRenderingPipeline} with {@code shouldOverrideShaders() == true}. */
    public static boolean shouldOverrideShaders() {
        if (!IRIS_PRESENT) return false;
        try {
            Object pm = GET_PIPELINE_MANAGER.invoke();
            if (pm == null) return false;
            Object pipe = GET_PIPELINE_NULLABLE.invoke(pm);
            if (pipe == null || !SHADER_RENDERING_PIPELINE_CLASS.isInstance(pipe)) return false;
            return (boolean) SHOULD_OVERRIDE_SHADERS.invoke(pipe);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True whenever Iris has a shaderpack pipeline loaded, even in sub-passes where shader override temporarily pauses. */
    public static boolean isShaderPipelineLoaded() {
        if (!IRIS_PRESENT) return false;
        try {
            Object pm = GET_PIPELINE_MANAGER.invoke();
            if (pm == null) return false;
            Object pipe = GET_PIPELINE_NULLABLE.invoke(pm);
            return pipe != null && SHADER_RENDERING_PIPELINE_CLASS.isInstance(pipe);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when Iris/Oculus is extending BufferBuilder vertex formats (IrisVertexFormats.ENTITY). */
    public static boolean shouldUseExtendedVertexFormat() {
        if (!IRIS_PRESENT) return false;
        if (WORLD_RENDERING_SETTINGS_INSTANCE != null && SHOULD_USE_EXTENDED_VERTEX_FORMAT != null) {
            try {
                return (boolean) SHOULD_USE_EXTENDED_VERTEX_FORMAT.invoke(WORLD_RENDERING_SETTINGS_INSTANCE);
            } catch (Throwable ignored) {
            }
        }
        return shouldOverrideShaders();
    }

    /** True only while Oculus's HandRenderer is actively executing its compressed-depth hand pass. */
    public static boolean isOculusHandPass() {
        if (!shouldOverrideShaders()) return false;
        if (HAND_RENDERER_INSTANCE == null || HAND_RENDERER_IS_ACTIVE == null) return true;
        try {
            return (boolean) HAND_RENDERER_IS_ACTIVE.invoke(HAND_RENDERER_INSTANCE);
        } catch (Throwable t) {
            return true;
        }
    }

    /** Monotonic counter incremented by Oculus whenever the shader pipeline is recreated or toggled. */
    public static int pipelineVersion() {
        if (!IRIS_PRESENT) return 0;
        try {
            Object pm = GET_PIPELINE_MANAGER.invoke();
            return pm == null ? 0 : (int) GET_VERSION_COUNTER.invoke(pm);
        } catch (Throwable t) {
            return 0;
        }
    }

    public static boolean isDepthColorLocked() {
        if (!IRIS_PRESENT) return false;
        try {
            return (boolean) IS_DEPTH_COLOR_LOCKED.invokeExact();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void unlockDepthColor() {
        if (!IRIS_PRESENT) return;
        try {
            UNLOCK_DEPTH_COLOR.invokeExact();
        } catch (Throwable ignored) {
        }
    }

    /** Relocks Oculus depth/color ONLY if {@link #shouldOverrideShaders()} is currently active. */
    public static void relockDepthColorIfOverriding() {
        if (!IRIS_PRESENT || !shouldOverrideShaders()) return;
        try {
            DISABLE_DEPTH_COLOR.invokeExact();
        } catch (Throwable ignored) {
        }
    }

    public static boolean isBlendLocked() {
        if (!IRIS_PRESENT) return false;
        try {
            return (boolean) IS_BLEND_LOCKED.invokeExact();
        } catch (Throwable t) {
            return false;
        }
    }

    public static void unlockBlend() {
        if (!IRIS_PRESENT) return;
        try {
            RESTORE_BLEND.invokeExact();
        } catch (Throwable ignored) {
        }
    }

    /**
     * Checks whether Oculus toggled or reloaded its pipeline since the last check; if so, sanitizes
     * leaked locks, sampler bindings, and desynchronized {@link GlStateManager} texture caches.
     *
     * @return {@code true} if a pipeline version or shader-override transition occurred.
     */
    public static boolean checkPipelineTransition() {
        if (!IRIS_PRESENT || !RenderSystem.isOnRenderThread()) return false;
        int ver = pipelineVersion();
        boolean override = shouldOverrideShaders();
        boolean changed = (lastPipelineVersion != Integer.MIN_VALUE && ver != lastPipelineVersion)
                || (lastOverrideState != null && override != lastOverrideState.booleanValue());
        lastPipelineVersion = ver;
        lastOverrideState = override;
        if (changed) {
            BloomPostProcessor.onPipelineTransition();
            sanitizeAfterPipelineTransition(override);
        } else if (!override) {
            unlockLeakedLocksWhenShadersOff();
        }
        return changed;
    }

    /** Ensures depth/color/blend masks are unlocked before post-level composites (LatePass, KillFX, Bloom, Blit). */
    public static void ensureUnlockedForComposite() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (IRIS_PRESENT) {
            if (isDepthColorLocked()) {
                unlockDepthColor();
            }
            if (isBlendLocked()) {
                unlockBlend();
            }
        }
        RenderSystem.colorMask(true, true, true, true);
        GL30.glColorMaski(0, true, true, true, true);
    }

    /**
     * Resets Mojang's sticky {@code BlendMode.lastApplied} cache back to vanilla alpha
     * ({@code SRC_ALPHA, ONE_MINUS_SRC_ALPHA, separateBlend=false, opaque=false}).
     * Prevents {@code Gui.renderVignette} ({@code position_tex}) from hitting Mojang's
     * cache-skip bug whenever an earlier shader declared {@code separateBlend=true, opaque=false}.
     */
    public static void resetVanillaBlendModeCache() {
        if (!RenderSystem.isOnRenderThread()) return;
        boolean blendWas = GL11.glIsEnabled(GL11.GL_BLEND);
        CACHE_RESET_OPAQUE.apply();
        CACHE_RESET_VANILLA_ALPHA.apply();
        if (blendWas) {
            RenderSystem.enableBlend();
        } else {
            RenderSystem.disableBlend();
        }
        RenderSystem.defaultBlendFunc();
    }

    /**
     * Called immediately before Minecraft's final UI/screen presentation ({@code bindWrite(true)} and {@code blitToScreen}).
     * Guarantees FBO 0 color writes, vanilla BlendMode cache, and unit 0 texture bindings cannot be swallowed or desynced.
     */
    public static void beforePresent() {
        if (!RenderSystem.isOnRenderThread()) return;
        if (!IRIS_PRESENT) return;
        checkPipelineTransition();
        unlockLeakedLocksWhenShadersOff();
        // Ensure draw buffer 0 RGBA write mask is open at both GlStateManager and hardware indexed-buffer levels
        GlStateManager._colorMask(true, true, true, true);
        GL30.glColorMaski(0, true, true, true, true);
        GL33.glBindSampler(0, 0);

        // Guard against Oculus PipelineManager.resetTextureState() leaving hardware unit 0 unbound (0)
        // while GlStateManager.TEXTURES[0].binding still caches mainRenderTarget.colorTextureId:
        // resetting cached unit 0 to 0 forces RenderTarget._blitToScreen to issue a real glBindTexture(mainTex)
        // with zero glGetInteger synchronous driver queries.
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GlStateManager._bindTexture(0);
        resetVanillaBlendModeCache();
    }

    private static void unlockLeakedLocksWhenShadersOff() {
        if (!IRIS_PRESENT || shouldOverrideShaders()) return;
        if (isDepthColorLocked()) {
            unlockDepthColor();
            if (TmlDebug.ENABLED) {
                LOGGER.info("[OculusStateGuard] Unlocked leaked DepthColorStorage while shaders are OFF.");
            }
        }
        if (isBlendLocked()) {
            unlockBlend();
            if (TmlDebug.ENABLED) {
                LOGGER.info("[OculusStateGuard] Unlocked leaked BlendModeStorage while shaders are OFF.");
            }
        }
    }

    /**
     * Resynchronizes all 16 GlStateManager texture units, clears deleted texture IDs in both GL and RenderSystem,
     * unbinds sampler objects when shaders turn off, and resets active texture unit to {@code GL_TEXTURE0}.
     */
    public static void sanitizeAfterPipelineTransition(boolean shadersActive) {
        if (!RenderSystem.isOnRenderThread()) return;
        if (isDepthColorLocked()) {
            unlockDepthColor();
        }
        if (isBlendLocked()) {
            unlockBlend();
        }
        boolean highTextureCache = true;
        for (int i = 0; i < 16; i++) {
            if (i < 12 || highTextureCache) {
                GlStateManager._activeTexture(GL13.GL_TEXTURE0 + i);
            }
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
            if (!shadersActive) {
                GL33.glBindSampler(i, 0);
            }
            int hwTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            if (hwTex <= 0 || !GL11.glIsTexture(hwTex)) {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
                if (i < 12 || highTextureCache) {
                    try {
                        GlStateManager._bindTexture(0);
                    } catch (ArrayIndexOutOfBoundsException ignored) {
                        highTextureCache = false;
                        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                    }
                }
            } else if (i < 12 || highTextureCache) {
                try {
                    // Force GlStateManager.TEXTURES[i].binding to match actual hardware binding
                    GlStateManager._bindTexture(0);
                    GlStateManager._bindTexture(hwTex);
                } catch (ArrayIndexOutOfBoundsException ignored) {
                    highTextureCache = false;
                    GlStateManager._activeTexture(GL13.GL_TEXTURE0);
                }
            }
            if (i < 12) {
                int logical = RenderSystem.getShaderTexture(i);
                if (logical > 0 && !GL11.glIsTexture(logical)) {
                    RenderSystem.setShaderTexture(i, 0);
                }
            }
        }
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GlStateManager._colorMask(true, true, true, true);
        GL30.glColorMaski(0, true, true, true, true);
        GlStateManager._depthMask(true);
        if (TmlDebug.ENABLED) {
            LOGGER.info("[OculusStateGuard] Sanitized GL state after pipeline transition (shadersActive={}).", shadersActive);
        }
    }
}
