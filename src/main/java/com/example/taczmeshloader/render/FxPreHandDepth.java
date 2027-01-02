package com.example.taczmeshloader.render;

import com.mojang.blaze3d.platform.GlStateManager;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Optional Oculus bridge: its regular depth already contains the compressed hand pass. */
public final class FxPreHandDepth {
    private static FxParticleSource requestedSource;
    private static long requestedFrame = -1;
    private static boolean requested;
    private static boolean worldOcclusion = true;
    private static Method managerMethod, pipelineMethod, textureMethod, idMethod, widthMethod, heightMethod;
    private static Field targetsField;
    private static boolean discovered, available;
    private static final float[] CLEAR_DEPTH_ONE = {1f};
    private static int readFbo, drawFbo;
    private static int boundDrawDest, boundDrawAttachment;
    private static WeakReference<Object> cachedPipeline = new WeakReference<>(null);
    private static int cachedSrcTex, cachedDstTex, cachedW, cachedH;
    private static boolean cachedMainStencil;
    private static int cachedMainDepthId = -1;
    private static int cachedVmDstTex, cachedVmW, cachedVmH, cachedVmAttachment;
    private static long copies, failures;
    private FxPreHandDepth() {}

    /** Resets cached validation state and detaches persistent private FBO textures. */
    public static void invalidateCache() {
        cachedPipeline = new WeakReference<>(null);
        cachedSrcTex = cachedDstTex = cachedW = cachedH = 0;
        cachedMainStencil = false;
        cachedMainDepthId = -1;
        cachedVmDstTex = cachedVmW = cachedVmH = cachedVmAttachment = 0;
        if (drawFbo != 0 && boundDrawDest != 0) {
            int prevRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int prevDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER,
                    boundDrawAttachment != 0 ? boundDrawAttachment : GL30.GL_DEPTH_ATTACHMENT,
                    GL11.GL_TEXTURE_2D, 0, 0);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, prevRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, prevDraw);
        }
        boundDrawDest = 0;
        boundDrawAttachment = 0;
    }

    /** Only this pack's explicitly enabled normal-pose projection requests the bridge. */
    public static void request(FxParticleSource source, boolean enabled) {
        request(source, enabled, true);
    }

    /** World occlusion remains the default; viewmodel-only packs explicitly opt out. */
    public static void request(FxParticleSource source, boolean enabled, boolean occludeWorld) {
        requestedSource = source;
        requestedFrame = BloomPostProcessor.currentFrameId();
        requested = enabled;
        worldOcclusion = occludeWorld;
    }

    private static void discover() throws ReflectiveOperationException {
        ClassLoader loader = FxPreHandDepth.class.getClassLoader();
        Class<?> iris;
        try { iris = Class.forName("net.irisshaders.iris.Iris", false, loader); }
        catch (ClassNotFoundException absent) { discovered = true; return; }
        managerMethod = iris.getMethod("getPipelineManager");
        pipelineMethod = Class.forName("net.irisshaders.iris.pipeline.PipelineManager", false, loader).getMethod("getPipelineNullable");
        Class<?> pipeline = Class.forName("net.irisshaders.iris.pipeline.IrisRenderingPipeline", false, loader);
        targetsField = pipeline.getDeclaredField("renderTargets");
        targetsField.setAccessible(true);
        Class<?> targets = Class.forName("net.irisshaders.iris.targets.RenderTargets", false, loader);
        textureMethod = targets.getMethod("getDepthTextureNoHand");
        widthMethod = targets.getMethod("getCurrentWidth");
        heightMethod = targets.getMethod("getCurrentHeight");
        idMethod = Class.forName("net.irisshaders.iris.targets.DepthTexture", false, loader).getMethod("getTextureId");
        available = discovered = true;
    }

    /** Copy depth only into our private FX texture; never write an Oculus attachment. */
    public static boolean repair(FxParticleSource source, int destination, int width, int height) {
        if (!requested || requestedSource != source || requestedFrame != BloomPostProcessor.currentFrameId()) return true;
        if (!worldOcclusion) return prepareViewmodelDepth(destination, width, height);
        try {
            if (!discovered) discover();
            if (!available) return true;
            Object pipeline = pipelineMethod.invoke(managerMethod.invoke(null));
            // Vanilla pipeline / shaders disabled: the existing world snapshot is already correct.
            if (pipeline == null || !targetsField.getDeclaringClass().isInstance(pipeline)) return true;
            Object targets = targetsField.get(pipeline);
            if ((Integer)widthMethod.invoke(targets) != width || (Integer)heightMethod.invoke(targets) != height)
                return failure("pre-hand dimensions differ");
            int texture = (Integer)idMethod.invoke(textureMethod.invoke(targets));
            if (texture <= 0 || destination <= 0 || texture == destination) return failure("invalid depth texture");
            int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int boundTexture = SurfaceGlState.currentTexBinding(0);
            if (boundTexture < 0) boundTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            boolean scissor = SurfaceGlState.mirrorScissorEnabled();
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            com.mojang.blaze3d.pipeline.RenderTarget main = mc == null ? null : mc.getMainRenderTarget();
            boolean mainStencil = main != null && main.isStencilEnabled();
            int mainDepthId = main != null ? main.getDepthTextureId() : -1;
            boolean cacheHit = cachedPipeline.get() == pipeline
                    && cachedSrcTex == texture && cachedDstTex == destination
                    && cachedW == width && cachedH == height
                    && mainStencil == cachedMainStencil && mainDepthId == cachedMainDepthId;
            try {
                if (!cacheHit) {
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                    int format = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                    if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != width
                            || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) != height)
                        return failure("pre-hand texture size differs");
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, destination);
                    if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT) != format)
                        return failure("pre-hand depth format differs");
                }
                if (readFbo == 0) {
                    readFbo = GL30.glGenFramebuffers();
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, readFbo);
                    GL11.glReadBuffer(GL11.GL_NONE);
                    GL11.glDrawBuffer(GL11.GL_NONE);
                }
                if (drawFbo == 0) {
                    drawFbo = GL30.glGenFramebuffers();
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, drawFbo);
                    GL11.glReadBuffer(GL11.GL_NONE);
                    GL11.glDrawBuffer(GL11.GL_NONE);
                }
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
                GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, texture, 0);
                if (!cacheHit) {
                    if (GL30.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                        return failure("pre-hand read framebuffer incomplete");
                }
                if (boundDrawDest != destination || boundDrawAttachment != GL30.GL_DEPTH_ATTACHMENT) {
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
                    if (boundDrawAttachment != 0 && boundDrawAttachment != GL30.GL_DEPTH_ATTACHMENT) {
                        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, boundDrawAttachment, GL11.GL_TEXTURE_2D, 0, 0);
                    }
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, destination, 0);
                    if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                        GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
                        boundDrawDest = 0; boundDrawAttachment = 0;
                        return failure("FX depth framebuffer incomplete");
                    }
                    boundDrawDest = destination;
                    boundDrawAttachment = GL30.GL_DEPTH_ATTACHMENT;
                } else {
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
                }
                if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                if (!FramebufferCompatLayer.blitDepthChecked(readFbo, drawFbo, width, height, "FxPreHandDepth")) {
                    cachedSrcTex = 0;
                    return failure("pre-hand depth format incompatible");
                }
                if (!cacheHit) {
                    int error = GL11.glGetError();
                    if (error != GL11.GL_NO_ERROR) return failure("depth copy GL " + error);
                    cachedPipeline = new WeakReference<>(pipeline);
                    cachedSrcTex = texture;
                    cachedDstTex = destination;
                    cachedW = width;
                    cachedH = height;
                    cachedMainStencil = mainStencil;
                    cachedMainDepthId = mainDepthId;
                }
                if (++copies == 1 && com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    com.mojang.logging.LogUtils.getLogger().info("[HeldWorldDepth] using Oculus noHand depth; hand/knife depth excluded from world FX test");
                }
                return true;
            } finally {
                // Always detach borrowed Oculus texture immediately; owned destination stays cached on drawFbo.
                if (readFbo != 0) {
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFbo);
                    GL30.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL11.GL_TEXTURE_2D, 0, 0);
                }
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
                if (!cacheHit) SurfaceGlState.safeBindTexture2D(boundTexture);
                if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            }
        } catch (ReflectiveOperationException | RuntimeException error) { return failure(error.toString()); }
    }

    /** Match the viewmodel layer in vanilla and Oculus, in our own depth texture only. */
    private static boolean prepareViewmodelDepth(int destination, int width, int height) {
        if (destination <= 0 || width <= 0 || height <= 0)
            return failure("invalid viewmodel depth target");
        boolean cacheHit = cachedVmDstTex == destination && cachedVmW == width && cachedVmH == height
                && cachedVmAttachment != 0 && boundDrawDest == destination && boundDrawAttachment == cachedVmAttachment;
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int boundTexture = cacheHit ? -1 : SurfaceGlState.currentTexBinding(0);
        if (!cacheHit && boundTexture < 0) boundTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int vx = GlStateManager.Viewport.x();
        int vy = GlStateManager.Viewport.y();
        int vw = GlStateManager.Viewport.width();
        int vh = GlStateManager.Viewport.height();
        boolean scissor = SurfaceGlState.mirrorScissorEnabled();
        boolean depthMask = SurfaceGlState.mirrorDepthMask();
        int attachment = cacheHit ? cachedVmAttachment : GL30.GL_DEPTH_ATTACHMENT;
        try {
            if (!cacheHit) {
                if (!GL11.glIsTexture(destination))
                    return failure("invalid viewmodel depth target");
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, destination);
                if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH) != width
                        || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT) != height)
                    return failure("viewmodel depth size differs");
                int internalFormat = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                boolean stencil = internalFormat == GL30.GL_DEPTH24_STENCIL8 || internalFormat == GL30.GL_DEPTH32F_STENCIL8;
                attachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
                if (drawFbo == 0) {
                    drawFbo = GL30.glGenFramebuffers();
                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, drawFbo);
                    GL11.glDrawBuffer(GL11.GL_NONE);
                    GL11.glReadBuffer(GL11.GL_NONE);
                }
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
                if (boundDrawAttachment != 0 && boundDrawAttachment != attachment) {
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, boundDrawAttachment, GL11.GL_TEXTURE_2D, 0, 0);
                }
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, destination, 0);
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, 0, 0);
                    boundDrawDest = 0; boundDrawAttachment = 0;
                    return failure("viewmodel depth framebuffer incomplete");
                }
                boundDrawDest = destination;
                boundDrawAttachment = attachment;
            } else {
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFbo);
            }
            if (vx != 0 || vy != 0 || vw != width || vh != height) {
                GL11.glViewport(0, 0, width, height);
            }
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (!depthMask) GL11.glDepthMask(true);
            GL11.glClearDepth(1.0);
            GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
            if (!cacheHit) {
                int error = GL11.glGetError();
                if (error != GL11.GL_NO_ERROR) return failure("viewmodel depth clear GL " + error);
                cachedVmDstTex = destination;
                cachedVmW = width;
                cachedVmH = height;
                cachedVmAttachment = attachment;
            }
            return true;
        } catch (RuntimeException error) { return failure(error.toString()); }
        finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            if (vx != 0 || vy != 0 || vw != width || vh != height) {
                GL11.glViewport(vx, vy, vw, vh);
            }
            if (!cacheHit) SurfaceGlState.safeBindTexture2D(boundTexture);
            if (!depthMask) GL11.glDepthMask(false);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST); else GL11.glDisable(GL11.GL_SCISSOR_TEST);
        }
    }

    private static boolean failure(String reason) {
        if (++failures <= 3) com.mojang.logging.LogUtils.getLogger().warn("[HeldWorldDepth] skip incompatible normal held FX: {}", reason);
        return false;
    }
}
