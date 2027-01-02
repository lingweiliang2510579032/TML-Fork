package com.example.taczmeshloader.render;

import com.example.taczmeshloader.util.TmlDebug;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.lwjgl.opengl.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;

/** Read-only snapshot of actual hand depth, used only by held particles outside inspect. */
public final class FxHeldDepth {
    private static int fbo, oculusReadFbo, texture, width, height, format;
    private static int cachedOculusTex = -1, cachedOculusW = -1, cachedOculusH = -1, cachedOculusFmt = 0;
    private static boolean cachedMainStencil;
    private static int cachedMainDepthId = -1, cachedPipeVer = -1;
    private static int glErrorBudget = 4;
    private static long readyFrame = -1, lastTargetUse;
    private static Object world, owner, emitters;
    private static FxParticleSource source;
    private static float capturedWeight, drawWeight;
    private static boolean capturedOculus;
    private static float handDepthMin = 0.0f;
    private static float handDepthMax = 1.0f;
    private static final double[] depthRange = new double[2];
    private static final int[] viewport = new int[4];
    private static final Matrix4f handFromWorld = new Matrix4f(), fxToHand = new Matrix4f(), inverseWorld = new Matrix4f();
    private static final Matrix4f handClipScratch = new Matrix4f(), heldToWorldScratch = new Matrix4f(), worldFromLocalScratch = new Matrix4f();
    private static final Quaternionf inverseCamera = new Quaternionf();
    private static boolean savedSampler;
    private static int oldTexture3, oldSampler3, oldLogical3;
    private static int oldTexture6, oldSampler6, oldLogical6;

    private static Method irisManagerMethod, irisPipelineMethod, irisDepthTexMethod, irisWidthMethod, irisHeightMethod;
    private static Field irisTargetsField;
    private static boolean irisDiscovered, irisAvailable;
    private static boolean reportedSuccess;
    private static boolean reportedPrepare;
    private static int failWarnings;

    private FxHeldDepth() {}

    public static void invalidate() {
        readyFrame = -1; drawWeight = 0; capturedWeight = 0;
        capturedOculus = false; handDepthMin = 0.0f; handDepthMax = 1.0f;
        world = owner = emitters = null; source = null;
    }

    public static boolean hasOculusCaptureThisFrame() {
        long cur = BloomPostProcessor.currentFrameId();
        return cur > 0 && readyFrame == cur && capturedOculus;
    }

    public static void release() {
        invalidate();
        if (oculusReadFbo != 0) GL30.glDeleteFramebuffers(oculusReadFbo);
        if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
        if (texture != 0) GL11.glDeleteTextures(texture);
        oculusReadFbo = fbo = texture = width = height = format = 0;
        cachedOculusTex = cachedOculusW = cachedOculusH = -1;
        cachedOculusFmt = 0;
        cachedMainStencil = false;
        cachedMainDepthId = -1;
        cachedPipeVer = -1;
        glErrorBudget = 4;
        lastTargetUse = 0;
    }

    static void trimIdle(long now) {
        if (now - lastTargetUse >= FxTargetCleanup.IDLE_NANOS) release();
    }

    private static void discoverIris() {
        irisDiscovered = true;
        try {
            ClassLoader loader = FxHeldDepth.class.getClassLoader();
            Class<?> iris;
            try { iris = Class.forName("net.irisshaders.iris.Iris", false, loader); }
            catch (ClassNotFoundException absent) { return; }
            irisManagerMethod = iris.getMethod("getPipelineManager");
            irisPipelineMethod = Class.forName("net.irisshaders.iris.pipeline.PipelineManager", false, loader).getMethod("getPipelineNullable");
            Class<?> pipeline = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline", false, loader);
            irisTargetsField = pipeline.getDeclaredField("renderTargets");
            irisTargetsField.setAccessible(true);
            Class<?> targets = Class.forName("net.irisshaders.iris.targets.RenderTargets", false, loader);
            irisDepthTexMethod = targets.getMethod("getDepthTexture");
            irisWidthMethod = targets.getMethod("getCurrentWidth");
            irisHeightMethod = targets.getMethod("getCurrentHeight");
            irisAvailable = true;
        } catch (ReflectiveOperationException | RuntimeException err) {
            warnFail("iris reflection discovery failed: " + err);
        }
    }

    private static int resolveOculusHandDepthTexture(int expectedW, int expectedH) {
        if (!OculusStateGuard.isOculusHandPass()) return 0;
        return resolveOculusDepthForComposite(expectedW, expectedH);
    }

    /** Returns Oculus/Iris active depth texture (including hand depth) matching the viewport size, or 0. */
    static int resolveOculusDepthForComposite(int expectedW, int expectedH) {
        if (!OculusStateGuard.isShaderPipelineLoaded()) return 0;
        if (!irisDiscovered) discoverIris();
        if (!irisAvailable) return 0;
        try {
            Object pm = irisManagerMethod.invoke(null);
            if (pm == null) return 0;
            Object pipeline = irisPipelineMethod.invoke(pm);
            if (pipeline == null || !irisTargetsField.getDeclaringClass().isInstance(pipeline)) return 0;
            Object targets = irisTargetsField.get(pipeline);
            if (targets == null) return 0;
            if ((Integer) irisWidthMethod.invoke(targets) != expectedW
                    || (Integer) irisHeightMethod.invoke(targets) != expectedH) {
                return 0;
            }
            int tex = (Integer) irisDepthTexMethod.invoke(targets);
            return (tex > 0 && GL11.glIsTexture(tex)) ? tex : 0;
        } catch (ReflectiveOperationException | RuntimeException err) {
            warnFail("iris depth lookup failed: " + err);
            return 0;
        }
    }

    /** Copies updated composite depth (hand + deferred gun surfaces) into FxHeldDepth for held particles. */
    static void syncFromOculusCompositeDepth(int srcFbo, int srcW, int srcH, int srcFmt) {
        long cur = BloomPostProcessor.currentFrameId();
        if (cur <= 0 || readyFrame != cur || !capturedOculus || fbo == 0 || srcFbo == 0
                || width != srcW || height != srcH || format != srcFmt) {
            return;
        }
        int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        try {
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            FramebufferCompatLayer.blitDepthChecked(srcFbo, fbo, srcW, srcH, "FxHeldDepth.syncOpaque");
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static void warnFail(String reason) {
        if (failWarnings < 3) {
            failWarnings++;
            LogUtils.getLogger().warn("[FxHeldDepth] {}", reason);
        }
    }

    /** Called synchronously after the first-person weapon and arms have been flushed. */
    public static void capture(FxParticleSource input, float weight, float fovScale, boolean directVbo) {
        if (com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()) return;
        long curFrame = BloomPostProcessor.currentFrameId();
        boolean oculusHandNow = OculusStateGuard.isOculusHandPass();
        if (curFrame > 0 && readyFrame == curFrame && capturedOculus && !oculusHandNow) {
            return;
        }
        readyFrame = -1;
        if (!FxDiagnostics.particlesEnabled() || weight <= 0 || !Float.isFinite(fovScale) || fovScale <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (!input.validLocalOwner(mc) || ScreenRenderTracker.isRenderingScreen()) return;
        var main = mc.getMainRenderTarget();
        boolean mainStencil = main != null && main.isStencilEnabled();
        int mainDepthId = main != null ? main.getDepthTextureId() : -1;
        int pipeVer = OculusStateGuard.pipelineVersion();
        if (mainStencil != cachedMainStencil || mainDepthId != cachedMainDepthId || pipeVer != cachedPipeVer) {
            cachedOculusTex = -1;
            cachedOculusFmt = 0;
            glErrorBudget = 4;
            cachedMainStencil = mainStencil;
            cachedMainDepthId = mainDepthId;
            cachedPipeVer = pipeVer;
        }
        int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.SCENE_CAP);
        int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int oldTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int oldRenderbuffer = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        int oldUnpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        boolean usingOculusDepth = false;
        int oculusDepthTex = 0;
        int oculusAttachment = GL30.GL_DEPTH_ATTACHMENT;
        try {
            viewport[0] = GlStateManager.Viewport.x();
            viewport[1] = GlStateManager.Viewport.y();
            viewport[2] = GlStateManager.Viewport.width();
            viewport[3] = GlStateManager.Viewport.height();
            if (viewport[0] != 0 || viewport[1] != 0 || viewport[2] != mc.getWindow().getWidth()
                    || viewport[3] != mc.getWindow().getHeight()) return;

            int internal, w, h, readFboToBlit;
            oculusDepthTex = resolveOculusHandDepthTexture(viewport[2], viewport[3]);
            if (oculusDepthTex > 0) {
                if (oculusDepthTex != cachedOculusTex || viewport[2] != cachedOculusW
                        || viewport[3] != cachedOculusH || cachedOculusFmt == 0) {
                    // Drain stale upstream GL errors only when inspecting metadata or checking GL errors.
                    while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, oculusDepthTex);
                    internal = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                    w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
                    h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
                    if (w != viewport[2] || h != viewport[3] || !supported(internal)) {
                        cachedOculusTex = -1;
                        cachedOculusFmt = 0;
                        warnFail("unsupported Oculus depth format/size: fmt=" + internal + " " + w + "x" + h);
                        return;
                    }
                    cachedOculusTex = oculusDepthTex;
                    cachedOculusW = w;
                    cachedOculusH = h;
                    cachedOculusFmt = internal;
                    glErrorBudget = 4;
                } else {
                    if (glErrorBudget > 0) {
                        while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
                    }
                    internal = cachedOculusFmt;
                    w = cachedOculusW;
                    h = cachedOculusH;
                }
                if (oculusReadFbo == 0) oculusReadFbo = GL30.glGenFramebuffers();
                boolean stencil = internal == GL30.GL_DEPTH24_STENCIL8 || internal == GL30.GL_DEPTH32F_STENCIL8;
                oculusAttachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
                usingOculusDepth = true;
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, oculusReadFbo);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, oculusAttachment,
                        GL11.GL_TEXTURE_2D, oculusDepthTex, 0);
                GL11.glReadBuffer(GL11.GL_NONE);
                GL11.glDrawBuffer(GL11.GL_NONE);
                if (glErrorBudget > 0 && GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    cachedOculusTex = -1;
                    cachedOculusFmt = 0;
                    warnFail("Oculus read FBO incomplete");
                    return;
                }
                readFboToBlit = oculusReadFbo;
            } else {
                while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
                if (oldDraw == 0 || GL11.glGetInteger(GL13.GL_SAMPLES) != 0) return;
                int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                        GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
                int object = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                        GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
                if (object == 0) return;
                if (type == GL11.GL_TEXTURE) {
                    int level = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                            GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, object);
                    internal = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                    w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
                    h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT);
                } else if (type == GL30.GL_RENDERBUFFER) {
                    GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, object);
                    internal = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
                    w = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_WIDTH);
                    h = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_HEIGHT);
                } else return;
                if (w != viewport[2] || h != viewport[3] || !supported(internal)) return;
                readFboToBlit = oldDraw;
            }

            GL11.glGetDoublev(GL11.GL_DEPTH_RANGE, depthRange);
            if (!(depthRange[1] > depthRange[0])) return;
            // Fallback matrix for sources that do not supply exact captured hand matrices.
            handFromWorld.set(RenderSystem.getProjectionMatrix());
            if (!directVbo) handFromWorld.mul(RenderSystem.getModelViewMatrix());
            handFromWorld.scale(-1f, 1f, -1f/fovScale)
                    .rotate(inverseCamera.set(mc.gameRenderer.getMainCamera().rotation()).conjugate());
            if (!handFromWorld.isFinite()) return;

            boolean recreated = ensureTarget(w, h, internal);
            if (recreated) glErrorBudget = 4;
            lastTargetUse = System.nanoTime();
            if (usingOculusDepth && recreated) {
                // Re-bind only when ensureTarget released/recreated our private FBO.
                if (oculusReadFbo == 0) oculusReadFbo = GL30.glGenFramebuffers();
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, oculusReadFbo);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, oculusAttachment,
                        GL11.GL_TEXTURE_2D, oculusDepthTex, 0);
                GL30.glReadBuffer(GL11.GL_NONE);
                GL11.glDrawBuffer(GL11.GL_NONE);
                readFboToBlit = oculusReadFbo;
                cachedOculusTex = oculusDepthTex;
                cachedOculusW = w;
                cachedOculusH = h;
                cachedOculusFmt = internal;
            }
            if (usingOculusDepth && recreated && irisAvailable) {
                try {
                    Object pm = irisManagerMethod.invoke(null);
                    Object pl = pm != null ? irisPipelineMethod.invoke(pm) : null;
                    Object tg = (pl != null && irisTargetsField.getDeclaringClass().isInstance(pl)) ? irisTargetsField.get(pl) : null;
                    if (tg != null) {
                        FramebufferCompatLayer.syncIrisDepthFormatIfStale(tg, w, h, internal);
                    }
                } catch (Throwable ignored) {}
            }
            if (TmlDebug.ENABLED && recreated) {
                int mainTexId = main != null ? main.getDepthTextureId() : -1;
                LogUtils.getLogger().info("[FxHeldDepth] target recreated: {}x{} fmt=0x{} oculus={} oculusTex={} mainTex={} mainStencil={}",
                        w, h, Integer.toHexString(internal), usingOculusDepth, oculusDepthTex, mainTexId, mainStencil);
            }
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (!FramebufferCompatLayer.blitDepthChecked(readFboToBlit, fbo, w, h, "FxHeldDepth")) {
                cachedOculusTex = -1;
                cachedOculusFmt = 0;
                int liveFmt = FramebufferCompatLayer.inspectDepthFormat(readFboToBlit, w, h);
                if (liveFmt == 0) {
                    warnFail("depth format unavailable on live FBO");
                    return;
                }
                ensureTarget(w, h, liveFmt);
                if (!FramebufferCompatLayer.blitDepthChecked(readFboToBlit, fbo, w, h, "FxHeldDepth.retry")) {
                    warnFail("depth format mismatch after recreate fmt=0x" + Integer.toHexString(liveFmt));
                    return;
                }
            }
            if (glErrorBudget > 0) {
                glErrorBudget--;
                int err = GL11.glGetError();
                if (err != GL11.GL_NO_ERROR) {
                    cachedOculusTex = -1;
                    cachedOculusFmt = 0;
                    warnFail("depth blit GL error " + err + " oculus=" + usingOculusDepth);
                    return;
                }
            }
            source = input; world = mc.level; owner = input.ownershipToken(); emitters = input.activeFxEmitters();
            capturedWeight = Math.max(0, Math.min(1, weight));
            capturedOculus = usingOculusDepth;
            readyFrame = BloomPostProcessor.currentFrameId();
            if (!reportedSuccess) {
                reportedSuccess = true;
                LogUtils.getLogger().info("[FxHeldDepth] Active: {}x{} fmt=0x{} oculus={} range=[{},{}]",
                        w, h, Integer.toHexString(internal), usingOculusDepth, depthRange[0], depthRange[1]);
            }
        } catch (RuntimeException unsupported) {
            readyFrame = -1;
            warnFail("capture exception: " + unsupported);
        } finally {
            if (usingOculusDepth && oculusReadFbo != 0) {
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oculusReadFbo);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, oculusAttachment,
                        GL11.GL_TEXTURE_2D, 0, 0);
            }
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            SurfaceGlState.safeBindTexture2D(oldTexture);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, oldRenderbuffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, oldUnpack);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GpuStageTimer.pop(timerTok);
        }
    }

    private static boolean supported(int f) {
        return f == GL11.GL_DEPTH_COMPONENT || f == GL14.GL_DEPTH_COMPONENT16 || f == GL14.GL_DEPTH_COMPONENT24
                || f == GL14.GL_DEPTH_COMPONENT32 || f == GL30.GL_DEPTH_COMPONENT32F
                || f == GL30.GL_DEPTH24_STENCIL8 || f == GL30.GL_DEPTH32F_STENCIL8;
    }
    private static boolean ensureTarget(int w, int h, int f) {
        if (fbo != 0 && width == w && height == h && format == f) return false;
        release(); width = w; height = h; format = f;
        boolean stencil = f == GL30.GL_DEPTH24_STENCIL8 || f == GL30.GL_DEPTH32F_STENCIL8;
        texture = GL11.glGenTextures(); GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, f, w, h, 0,
                stencil ? GL30.GL_DEPTH_STENCIL : GL11.GL_DEPTH_COMPONENT,
                f == GL30.GL_DEPTH32F_STENCIL8 ? GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                        : stencil ? GL30.GL_UNSIGNED_INT_24_8 : GL11.GL_FLOAT, (ByteBuffer)null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);
        fbo = GL30.glGenFramebuffers(); GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT,
                GL11.GL_TEXTURE_2D, texture, 0);
        GL11.glDrawBuffer(GL11.GL_NONE); GL11.glReadBuffer(GL11.GL_NONE);
        return true;
    }

    public static void prepare(FxParticleSource current, Matrix4f levelModelView, Matrix4f levelPose) {
        drawWeight = 0;
        Minecraft mc = Minecraft.getInstance();
        // Preserve caller bindings on both sampler #3 (fx_source) and sampler #6 (fx_cascade).
        if (!savedSampler) {
            int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GlStateManager._activeTexture(GL13.GL_TEXTURE3);
            oldTexture3 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            oldSampler3 = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 3);
            oldLogical3 = RenderSystem.getShaderTexture(3);
            GL33.glBindSampler(3, 0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE6);
            oldTexture6 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            oldSampler6 = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 6);
            oldLogical6 = RenderSystem.getShaderTexture(6);
            GL33.glBindSampler(6, 0);
            GlStateManager._activeTexture(active);
            savedSampler = true;
        }
        if (readyFrame != BloomPostProcessor.currentFrameId() || current != source || world != mc.level
                || owner != current.ownershipToken() || emitters != current.activeFxEmitters()
                || width != mc.getWindow().getWidth() || height != mc.getWindow().getHeight()) return;
        if (current.copyFxHeldHandTransform(handClipScratch, heldToWorldScratch)) {
            worldFromLocalScratch.set(levelModelView).mul(levelPose).mul(heldToWorldScratch);
            if (Math.abs(worldFromLocalScratch.determinant()) > 1e-12f) {
                worldFromLocalScratch.invert();
                fxToHand.set(handClipScratch).mul(worldFromLocalScratch);
                if (fxToHand.isFinite()) {
                    boolean compressedProj = Math.abs(handClipScratch.m22()) < 0.25f;
                    if (capturedOculus && !compressedProj) {
                        drawWeight = 0;
                        handDepthMin = 0.0f;
                        handDepthMax = 1.0f;
                        warnFail("projection/depth compression mismatch: oculus=true m22=" + handClipScratch.m22());
                        return;
                    }
                    drawWeight = capturedWeight;
                    boolean compressedHand = capturedOculus && compressedProj;
                    handDepthMin = compressedHand ? 0.435f : 0.0f;
                    handDepthMax = compressedHand ? 0.565f : 0.99999f;
                    if (!reportedPrepare && drawWeight > 0) {
                        reportedPrepare = true;
                        LogUtils.getLogger().info("[FxHeldDepth] Prepared: exact=true drawWeight={} m22={} m32={} minHandDepth={} maxHandDepth={} oculus={}",
                                drawWeight, handClipScratch.m22(), handClipScratch.m32(), handDepthMin, handDepthMax, capturedOculus);
                    }
                    return;
                }
            }
        }
        inverseWorld.set(levelModelView).mul(levelPose).invert();
        fxToHand.set(handFromWorld).mul(inverseWorld);
        if (fxToHand.isFinite()) {
            boolean compressedProj = Math.abs(handFromWorld.m22()) < 0.25f;
            if (capturedOculus && !compressedProj) {
                drawWeight = 0;
                handDepthMin = 0.0f;
                handDepthMax = 1.0f;
                warnFail("projection/depth compression mismatch (fallback): oculus=true m22=" + handFromWorld.m22());
                return;
            }
            drawWeight = capturedWeight;
            boolean compressedHand = capturedOculus && compressedProj;
            handDepthMin = compressedHand ? 0.435f : 0.0f;
            handDepthMax = compressedHand ? 0.565f : 0.99999f;
            if (!reportedPrepare && drawWeight > 0) {
                reportedPrepare = true;
                LogUtils.getLogger().info("[FxHeldDepth] Prepared: exact=false drawWeight={} m22={} m32={} minHandDepth={} maxHandDepth={} oculus={}",
                        drawWeight, handFromWorld.m22(), handFromWorld.m32(), handDepthMin, handDepthMax, capturedOculus);
            }
        }
    }

    static void uniforms(ShaderInstance shader, int fallbackDepth) {
        int depthId = (drawWeight > 0 && texture > 0 && GL11.glIsTexture(texture)) ? texture : fallbackDepth;
        if (depthId > 0 && GL11.glIsTexture(depthId)) {
            shader.setSampler("FxHeldDepth", depthId);
        }
        shader.safeGetUniform("FxHeldOcclusion").set(drawWeight);
        shader.safeGetUniform("FxToHandClip").set(fxToHand);
        shader.safeGetUniform("FxHandDepthRange").set((float)depthRange[0], (float)depthRange[1]);
        var minDepthU = shader.getUniform("FxHandDepthMin");
        if (minDepthU != null) minDepthU.set(handDepthMin);
        var maxDepthU = shader.getUniform("FxHandDepthMax");
        if (maxDepthU != null) maxDepthU.set(handDepthMax);
    }
    public static void endDraw() {
        drawWeight = 0;
        handDepthMin = 0.0f;
        handDepthMax = 1.0f;
        if (!savedSampler) return;
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE3);
        SurfaceGlState.safeBindTexture2DState(oldTexture3);
        GL33.glBindSampler(3, (oldSampler3 > 0 && GL33.glIsSampler(oldSampler3)) ? oldSampler3 : 0);
        RenderSystem.setShaderTexture(3, (oldLogical3 > 0 && GL11.glIsTexture(oldLogical3)) ? oldLogical3 : 0);
        GlStateManager._activeTexture(GL13.GL_TEXTURE6);
        SurfaceGlState.safeBindTexture2DState(oldTexture6);
        GL33.glBindSampler(6, (oldSampler6 > 0 && GL33.glIsSampler(oldSampler6)) ? oldSampler6 : 0);
        RenderSystem.setShaderTexture(6, (oldLogical6 > 0 && GL11.glIsTexture(oldLogical6)) ? oldLogical6 : 0);
        GlStateManager._activeTexture(active);
        savedSampler = false;
    }
}
