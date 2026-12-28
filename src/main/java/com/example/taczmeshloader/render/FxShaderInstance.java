package com.example.taczmeshloader.render;

import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import java.io.IOException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

/** Only registered for our color-only particle passes; never used by scene/entity shaders. */
final class FxShaderInstance extends ShaderInstance {
    enum Blend { ALPHA, ADDITIVE, DISTORTION, MASKED }
    private Blend fxBlend;
    private final String fxIdentifier;
    private boolean reportedFirstDraw;
    private boolean inheritedDepthColorLock;
    private boolean restoreMaskedDepth;
    private boolean maskedDepthBefore;
    private static final DepthColorBridge DEPTH_COLOR = DepthColorBridge.discover();

    FxShaderInstance(ResourceProvider resources, ResourceLocation name, VertexFormat format, Blend blend) throws IOException {
        super(resources, name, format);
        fxBlend = blend;
        fxIdentifier = name.toString();
    }

    void setBlend(Blend blend) {
        this.fxBlend = blend;
    }

    @Override public void apply() {
        // Sanitize any deleted logical shader textures before super.apply() binds them (prevents GL 1282).
        for (int i = 0; i < 8; i++) {
            int id = RenderSystem.getShaderTexture(i);
            if (id > 0 && !GL11.glIsTexture(id)) {
                RenderSystem.setShaderTexture(i, 0);
            }
        }
        // Oculus 1.8 injects a color/depth lock at super.apply TAIL for unknown shaders.
        // Release only a lock created by this invocation; an outer owner's lock stays intact.
        boolean wasLocked = DEPTH_COLOR != null && DEPTH_COLOR.locked();
        inheritedDepthColorLock = wasLocked;
        restoreMaskedDepth = fxBlend == Blend.MASKED && !wasLocked;
        if (restoreMaskedDepth) maskedDepthBefore = SurfaceGlState.mirrorDepthMask();
        super.apply();
        boolean firstDraw = !reportedFirstDraw;
        boolean lockedAfterSuper = firstDraw && TmlDebug.ENABLED && DEPTH_COLOR != null && DEPTH_COLOR.locked();
        if (DEPTH_COLOR != null && !wasLocked && DEPTH_COLOR.unlockNewLock()) {
            // Restore only this invocation's lock; masked cards also write depth.
            RenderSystem.depthMask(fxBlend == Blend.MASKED);
        }
        if (fxBlend == Blend.MASKED && !wasLocked && (DEPTH_COLOR == null || !DEPTH_COLOR.locked())) {
            RenderSystem.depthMask(true);
        }
        // BlendMode caches its last JSON object, while RenderType setup changes GL blend state.
        // Reassert this FX instance's contract even when BlendMode.apply skipped its cached object.
        applyBlend(fxBlend);
        if (firstDraw) {
            reportedFirstDraw = true;
            if (TmlDebug.ENABLED) {
                boolean afterOwnedUnlock = DEPTH_COLOR != null && DEPTH_COLOR.locked();
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    var mask = stack.malloc(4);
                    GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
                    LogUtils.getLogger().info("[TML FX shader state] shader={} bridge={} wasLocked={} lockedAfterSuper={} afterOwnedUnlock={} colorMask=[{},{},{},{}] depthMask={} drawFbo={}",
                            fxIdentifier, DEPTH_COLOR != null, wasLocked, lockedAfterSuper, afterOwnedUnlock,
                            mask.get(0) != 0, mask.get(1) != 0, mask.get(2) != 0, mask.get(3) != 0,
                            GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK), GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                }
            }
        }
    }

    @Override public void clear() {
        boolean restoreOuter = inheritedDepthColorLock && DEPTH_COLOR != null && DEPTH_COLOR.locked()
                && OculusStateGuard.shouldOverrideShaders();
        try {
            super.clear();
        } finally {
            // Only relock Oculus depth/color if Oculus shader override is actively running;
            // relocking while shaders are disabled permanently masks _blitToScreen to black!
            if (restoreOuter && OculusStateGuard.shouldOverrideShaders()) {
                DEPTH_COLOR.relockExternal();
            } else if (restoreMaskedDepth && (DEPTH_COLOR == null || !DEPTH_COLOR.locked())) {
                RenderSystem.depthMask(maskedDepthBefore);
            }
            inheritedDepthColorLock = false;
            restoreMaskedDepth = false;
        }
    }

    static void applyBlend(Blend blend) {
        if (blend == Blend.MASKED) { RenderSystem.disableBlend(); RenderSystem.defaultBlendFunc(); return; }
        RenderSystem.enableBlend();
        GlStateManager.SourceFactor source = blend == Blend.DISTORTION
                ? GlStateManager.SourceFactor.ONE : GlStateManager.SourceFactor.SRC_ALPHA;
        GlStateManager.DestFactor destination = blend == Blend.ALPHA
                ? GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA : GlStateManager.DestFactor.ONE;
        RenderSystem.blendFuncSeparate(source, destination, source, destination);
    }

    private static final class DepthColorBridge {
        private final MethodHandle isLocked, unlock, disable;
        private boolean failed;
        private boolean reportedUnlock;
        private DepthColorBridge(MethodHandle isLocked, MethodHandle unlock, MethodHandle disable) {
            this.isLocked = isLocked;
            this.unlock = unlock;
            this.disable = disable;
        }

        static DepthColorBridge discover() {
            try {
                Class<?> storage = Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage", false,
                        FxShaderInstance.class.getClassLoader());
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                return new DepthColorBridge(lookup.unreflect(storage.getMethod("isDepthColorLocked")),
                        lookup.unreflect(storage.getMethod("unlockDepthColor")),
                        lookup.unreflect(storage.getMethod("disableDepthColor")));
            } catch (ClassNotFoundException absent) {
                return null; // Oculus/Iris is optional.
            } catch (ReflectiveOperationException | LinkageError | SecurityException unavailable) {
                LogUtils.getLogger().warn("[TML FX] Optional shader depth/color bridge unavailable: {}",
                        unavailable.getClass().getSimpleName());
                return null;
            }
        }

        boolean locked() {
            if (failed) return true; // Unknown ownership must never be unlocked.
            try {
                return (boolean) isLocked.invokeExact();
            } catch (Throwable unavailable) {
                fail(unavailable);
                return true;
            }
        }

        boolean unlockNewLock() {
            if (failed) return false;
            try {
                if (!(boolean) isLocked.invokeExact()) return false;
                unlock.invokeExact();
                if (!reportedUnlock) {
                    reportedUnlock = true;
                    if (TmlDebug.ENABLED) {
                        LogUtils.getLogger().info("[TML FX] Restored Oculus depth/color mask captured by this FX shader apply; external locks remain owned by their caller.");
                    }
                }
                return true;
            } catch (Throwable unavailable) {
                fail(unavailable);
                return false;
            }
        }

        void relockExternal() {
            if (failed) return;
            try {
                if (!(boolean) isLocked.invokeExact()) disable.invokeExact();
            } catch (Throwable unavailable) {
                fail(unavailable);
            }
        }

        private void fail(Throwable error) {
            if (!failed) LogUtils.getLogger().warn("[TML FX] Optional shader depth/color bridge disabled: {}",
                    error.getClass().getSimpleName());
            failed = true;
        }
    }
}
