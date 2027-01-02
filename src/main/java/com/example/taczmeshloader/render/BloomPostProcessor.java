package com.example.taczmeshloader.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EffectInstance;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Unit;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

/**
 * 4-stage effect-only HDR bloom post-processor:
 * <ol>
 *   <li>{@code bloom_prefilter}: symmetric Karis average + soft threshold/knee (full -> 1/2)</li>
 *   <li>{@code bloom_down}: 4-level dual-filter downsample pyramid (1/2 -> 1/4 -> 1/8 -> 1/16 -> 1/32)</li>
 *   <li>{@code bloom_up}: 4-level 9-tap tent upsample chain with scatter energy preservation</li>
 *   <li>{@code bloom_composite}: luminance-adaptive HDR blend with Oculus/Iris shaderpack synergy</li>
 * </ol>
 *
 * <p>No submitted emissive source means zero passes and zero allocations on idle frames.
 * The main scene is never blurred directly; when an Oculus/Iris shaderpack owns the scene
 * post-chain, intensity is scaled down and the conflicting full-screen blit is bypassed in
 * favor of direct additive glow blending so the screen never washes out white.</p>
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class BloomPostProcessor {

    private BloomPostProcessor() {}

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final ResourceLocation CHAIN =
            new ResourceLocation("taczmeshloader", "shaders/post/bloom.json");
    private static final int MIP_LEVELS = 4; // mip0(1/2) -> mip1(1/4) -> mip2(1/8) -> mip3(1/16) -> mip4(1/32)
    private static final long IDLE_RELEASE_NANOS = 300_000_000_000L;

    private static final BloomSourceRequest<RenderTarget> REQUESTS = new BloomSourceRequest<>();
    private static final BloomSourceRequest.Target<RenderTarget> SOURCE_INFO = new BloomSourceRequest.Target<>();
    private static final BloomSourceRequest.Target<RenderTarget> MAIN_INFO = new BloomSourceRequest.Target<>();

    private static final boolean OCULUS_LOADED = ModList.get().isLoaded("oculus");
    private static final IrisBridge IRIS_BRIDGE = OCULUS_LOADED ? IrisBridge.discover() : null;

    private static PostChain chain;
    private static RenderTarget chainSource;
    private static RenderTarget chainMain;
    private static int chainW = -1;
    private static int chainH = -1;
    private static boolean chainShaderPackMode;
    private static boolean broken;

    private static PostPass passPrefilter;
    private static final PostPass[] passUp = new PostPass[MIP_LEVELS];
    private static PostPass passComposite;
    private static RenderTarget finalBloomTarget;
    private static EffectInstance additiveComposite;

    private static EmissiveTarget emissiveTarget;
    private static int emissiveDepthFormat;
    private static int emissiveSharedDepthTex;
    private static boolean emissiveDepthBlitVerified;
    private static int cachedDepthFbo = -1, cachedDepthW = -1, cachedDepthH = -1, cachedDepthFmt = 0;
    private static int cachedDepthObjId = 0;
    private static boolean cachedDepthMainStencil;
    private static int cachedDepthMainTex = -1, cachedDepthSceneTex = -1, cachedDepthPipeVer = -1;
    private static long lastEmissiveUseNs;
    private static Object lastWorld;
    private static Object prewarmedWorld;
    private static int prewarmDelayFrames;

    public static void invalidateDepthFormatCache() {
        cachedDepthFbo = -1;
        cachedDepthFmt = 0;
        cachedDepthMainTex = -1;
        cachedDepthSceneTex = -1;
        cachedDepthPipeVer = -1;
        emissiveDepthBlitVerified = false;
    }

    public static void onPipelineTransition() {
        invalidateDepthFormatCache();
        FxPreHandDepth.invalidateCache();
    }

    @SubscribeEvent
    public static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(new PreparableReloadListener() {
            @Override
            public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager rm,
                                                  ProfilerFiller prepProfiler, ProfilerFiller reloadProfiler,
                                                  Executor prepExecutor, Executor applyExecutor) {
                return barrier.wait(Unit.INSTANCE).thenRunAsync(() -> {
                    if (RenderSystem.isOnRenderThread()) {
                        invalidateAll();
                    } else {
                        RenderSystem.recordRenderCall(BloomPostProcessor::invalidateAll);
                    }
                }, applyExecutor);
            }

            @Override
            public String getName() {
                return "taczmeshloader_bloom_post";
            }
        });
    }

    /** GameRenderer.render HEAD: invalidate requests even if this frame skips rendering. */
    public static void beginFrame() {
        REQUESTS.beginFrame();
        Minecraft mc = Minecraft.getInstance();
        Object world = mc == null ? null : mc.level;
        if (world != lastWorld) {
            lastWorld = world;
            prewarmedWorld = null;
            prewarmDelayFrames = 0;
            cachedDepthFbo = -1;
            cachedDepthFmt = 0;
            if (world == null) {
                releaseEmissiveTarget();
                destroy();
            }
        } else if (world != null && prewarmedWorld != world && !broken && FxDiagnostics.bloomEnabled()
                && mc.screen == null && !mc.isPaused()) {
            // Eagerly pre-allocate EmissiveTarget + 4-mip bloom chain a few frames after joining world
            // so the very first particle burst never incurs a 4.5 ms FBO allocation spike!
            if (++prewarmDelayFrames >= 4) {
                prewarmedWorld = world;
                RenderTarget main = mc.getMainRenderTarget();
                if (main != null && main.width > 0 && main.height > 0 && main.frameBufferId > 0) {
                    try {
                        int fmt = inspectDepthFormatCached(main.frameBufferId, main.width, main.height);
                        if (emissiveTarget == null || emissiveTarget.width != main.width || emissiveTarget.height != main.height) {
                            releaseEmissiveTarget();
                            emissiveTarget = new EmissiveTarget(main.width, main.height, fmt);
                            emissiveDepthFormat = fmt;
                            emissiveDepthBlitVerified = false;
                        }
                        lastEmissiveUseNs = System.nanoTime();
                        boolean sp = isShaderPackActive();
                        if (chain == null || chainW != main.width || chainH != main.height || chainSource != emissiveTarget) {
                            rebuild(mc, emissiveTarget, main, sp);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            }
        } else if (emissiveTarget != null && System.nanoTime() - lastEmissiveUseNs > IDLE_RELEASE_NANOS) {
            releaseEmissiveTarget();
        }
    }

    /** Zero outside the submission window. Tokens cannot be reused across frames. */
    public static long currentFrameId() {
        return REQUESTS.currentFrameId();
    }

    /** Returns true when an Oculus/Iris shaderpack currently owns the world post-chain. */
    public static boolean isShaderPackActive() {
        if (!OCULUS_LOADED) return false;
        try {
            if (com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack()) return true;
        } catch (Throwable ignored) {
        }
        return IRIS_BRIDGE != null && IRIS_BRIDGE.isShaderPackInUse();
    }

    /**
     * Submits an explicitly cleared, effect-only emissive target for bloom this frame.
     * First valid submission wins.
     */
    public static boolean submitSource(long frameId, RenderTarget source, float intensity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || broken || !FxDiagnostics.bloomEnabled()) return false;
        if (ScreenRenderTracker.isRenderingScreen()) return false;
        try {
            if (OCULUS_LOADED && com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()) return false;
        } catch (Throwable ignored) {
        }
        return REQUESTS.submit(frameId, describe(source, SOURCE_INFO),
                describe(mc.getMainRenderTarget(), MAIN_INFO), intensity);
    }

    /**
     * Prepares and binds a private, black-cleared emissive RenderTarget matching the caller's
     * viewport and depth format, copying world/scene depth from {@code depthSourceFbo} so
     * bloomed particles behind walls stay properly occluded.
     */
    public static RenderTarget beginEmissivePass(int width, int height, int depthSourceFbo) {
        return beginEmissivePass(width, height, depthSourceFbo, 0, 0);
    }

    /**
     * Prepares and binds a private, black-cleared emissive RenderTarget matching the caller's
     * viewport and depth format. When {@code sharedDepthTexId > 0 && sharedDepthFmt != 0},
     * attaches that read-only depth texture directly (zero duplicate depth texture, zero per-frame depth blit).
     */
    public static RenderTarget beginEmissivePass(int width, int height, int depthSourceFbo,
                                                 int sharedDepthTexId, int sharedDepthFmt) {
        RenderSystem.assertOnRenderThread();
        if (width <= 0 || height <= 0 || broken || !FxDiagnostics.bloomEnabled()) return null;

        int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.BLOOM);
        int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int oldTex = SurfaceGlState.currentTexBinding(0);
        if (oldTex < 0) oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        boolean scissor = SurfaceGlState.mirrorScissorEnabled();

        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                boolean useSharedDepth = (attempt == 0) && sharedDepthTexId > 0 && sharedDepthFmt != 0;
                int depthFmt = useSharedDepth
                        ? sharedDepthFmt
                        : (depthSourceFbo > 0 ? inspectDepthFormatCached(depthSourceFbo, width, height) : 0);
                if (emissiveTarget == null || emissiveTarget.width != width || emissiveTarget.height != height
                        || emissiveTarget.sharedDepthMode != useSharedDepth
                        || (!useSharedDepth && depthFmt != 0 && emissiveDepthFormat != depthFmt)) {
                    releaseEmissiveTarget();
                    emissiveTarget = new EmissiveTarget(width, height, depthFmt, useSharedDepth);
                    emissiveDepthFormat = depthFmt;
                    emissiveSharedDepthTex = 0;
                    emissiveDepthBlitVerified = false;
                }
                lastEmissiveUseNs = System.nanoTime();

                if (useSharedDepth) {
                    emissiveTarget.bindWrite(true);
                    if (emissiveSharedDepthTex != sharedDepthTexId || emissiveDepthFormat != sharedDepthFmt) {
                        boolean ok = emissiveTarget.attachSharedDepth(sharedDepthTexId, sharedDepthFmt);
                        if (!ok) {
                            // Driver rejected shared read-only depth attachment; fall back iteratively to private depth copy.
                            releaseEmissiveTarget();
                            continue;
                        }
                        emissiveSharedDepthTex = sharedDepthTexId;
                        emissiveDepthFormat = sharedDepthFmt;
                        if (!emissiveDepthBlitVerified) {
                            emissiveDepthBlitVerified = true;
                            while (GL11.glGetError() != GL11.GL_NO_ERROR) {}
                        }
                    }
                    if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                    GL11.glColorMask(true, true, true, true);
                    GL11.glClearColor(0f, 0f, 0f, 0f);
                    GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                    return emissiveTarget;
                }

                emissiveTarget.bindWrite(true);
                if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glColorMask(true, true, true, true);
                GL11.glClearColor(0f, 0f, 0f, 0f);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);

                if (depthSourceFbo > 0 && depthFmt != 0 && emissiveTarget.getDepthTextureId() > 0) {
                    // Verify live source/destination internal formats match before blitting to prevent GL_INVALID_OPERATION.
                    int liveSrcFmt = inspectDepthFormat(depthSourceFbo, width, height);
                    int dstFmt = inspectDepthFormat(emissiveTarget.frameBufferId, width, height);
                    if (liveSrcFmt != 0 && liveSrcFmt != dstFmt) {
                        cachedDepthFbo = depthSourceFbo;
                        cachedDepthFmt = liveSrcFmt;
                        releaseEmissiveTarget();
                        emissiveTarget = new EmissiveTarget(width, height, liveSrcFmt, false);
                        emissiveDepthFormat = liveSrcFmt;
                        emissiveSharedDepthTex = 0;
                        emissiveDepthBlitVerified = true;
                        emissiveTarget.bindWrite(true);
                        if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                        GL11.glColorMask(true, true, true, true);
                        GL11.glClearColor(0f, 0f, 0f, 0f);
                        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                        dstFmt = liveSrcFmt;
                    }
                    if (liveSrcFmt != 0 && liveSrcFmt == dstFmt) {
                        emissiveDepthBlitVerified = FramebufferCompatLayer.blitDepthChecked(
                                depthSourceFbo, emissiveTarget.frameBufferId, width, height, "BloomPostProcessor");
                    }
                }
                emissiveTarget.bindWrite(true);
                return emissiveTarget;
            }
            return null;
        } catch (Throwable error) {
            LOG.warn("[BloomPost] Failed preparing emissive bloom pass: {}", error.toString());
            releaseEmissiveTarget();
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            return null;
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
            if (!emissiveDepthBlitVerified) {
                SurfaceGlState.safeBindTexture2D(oldTex);
            }
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
            else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GpuStageTimer.pop(timerTok);
        }
    }

    /** Restores the previous framebuffer and submits the populated emissive target for this frame. */
    public static void endEmissivePass(int restoreDrawFbo, int width, int height, float intensity) {
        RenderSystem.assertOnRenderThread();
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc != null ? mc.getMainRenderTarget() : null;
        if (main != null && restoreDrawFbo == main.frameBufferId) {
            main.bindWrite(false);
        } else {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, restoreDrawFbo);
        }
        if (width > 0 && height > 0) {
            GL11.glViewport(0, 0, width, height);
        }
        if (emissiveTarget != null && intensity > 0f) {
            submitSource(currentFrameId(), emissiveTarget, intensity);
        }
    }

    private static BloomSourceRequest.Target<RenderTarget> describe(RenderTarget target,
            BloomSourceRequest.Target<RenderTarget> result) {
        return target == null ? result.set(null, 0, 0, 0, 0) : result.set(target, target.width,
                target.height, target.getColorTextureId(), target.frameBufferId);
    }

    /** Existing pre-GUI hook: consume once, even if disabled or the world has disappeared. */
    public static void render(float partialTick) {
        BloomSourceRequest.Request<RenderTarget> request = REQUESTS.consume();
        if (request == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || broken || !FxDiagnostics.bloomEnabled()) return;
        if (ScreenRenderTracker.isRenderingScreen()) return;

        RenderTarget main = mc.getMainRenderTarget();
        RenderTarget source = request.source().target();
        describe(source, SOURCE_INFO);
        describe(main, MAIN_INFO);
        if (!request.source().matches(SOURCE_INFO) || !request.main().matches(MAIN_INFO)
                || !BloomSourceRequest.legalTargets(SOURCE_INFO, MAIN_INFO)) {
            return;
        }

        boolean shaderPackMode = isShaderPackActive();
        if (chain == null || chainW != main.width || chainH != main.height
                || chainSource != source || chainMain != main) {
            rebuild(mc, source, main, shaderPackMode);
            if (chain == null) return;
        }
        chainShaderPackMode = shaderPackMode;

        int timerTok = GpuStageTimer.push(GpuStageTimer.Stage.BLOOM);
        long renderStart = System.nanoTime();
        boolean depthTestWas = SurfaceGlState.mirrorDepthEnabled();
        boolean blendWas = SurfaceGlState.mirrorBlendEnabled();
        boolean cullWas = SurfaceGlState.mirrorCullEnabled();
        boolean depthMaskWas = SurfaceGlState.mirrorDepthMask();
        try {
            OculusStateGuard.ensureUnlockedForComposite();
            pushUniforms(request.intensity(), shaderPackMode);
            RenderSystem.disableBlend();
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.resetTextureMatrix();
            chain.process(partialTick);
            if (finalBloomTarget != null && additiveComposite != null) {
                compositeAdditiveOntoMain(finalBloomTarget, main, request.intensity(), shaderPackMode);
            }
        } catch (Throwable error) {
            broken = true;
            destroy();
            LOG.warn("requested bloom failed and is disabled: {}", error.toString());
        } finally {
            main.bindWrite(true);
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(depthMaskWas);
            if (depthTestWas) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
            if (cullWas) RenderSystem.enableCull();
            else RenderSystem.disableCull();
            // Restore Mojang's BlendMode.lastApplied cache after EffectInstance.apply() (bloom_up opaque=true -> bloom_additive opaque=false)
            // so Gui.renderVignette (position_tex) never inherits a stale additive BlendMode cache when shaders are OFF.
            OculusStateGuard.resetVanillaBlendModeCache();
            if (blendWas) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
            RenderSystem.defaultBlendFunc();
            GpuStageTimer.pop(timerTok);
            MeshPerf.recordEffect(MeshPerf.BLOOM, System.nanoTime() - renderStart);
        }
    }

    /**
     * Direct additive HDR glow composite onto {@code main} in both Shader ON and Shader OFF modes.
     * Avoids allocating a full-screen {@code bloomSwap} FBO and avoids {@code PostPass} clearing {@code main}'s
     * color/depth attachments during a {@code swap -> main} blit!
     */
    private static void compositeAdditiveOntoMain(RenderTarget bloomTexTarget, RenderTarget main,
                                                  float intensity, boolean shaderPackMode) {
        OculusStateGuard.ensureUnlockedForComposite();
        float scaled = shaderPackMode
                ? Math.min(0.24f, Math.max(0f, intensity) * 0.45f)
                : Math.min(0.45f, Math.max(0f, intensity) * 0.85f);
        if (scaled <= 1e-4f) return;

        main.bindWrite(true);
        RenderSystem.viewport(0, 0, main.width, main.height);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        RenderSystem.colorMask(true, true, true, false);

        Matrix4f orthoMat = new Matrix4f().setOrtho(0f, main.width, 0f, main.height, 0.1f, 1000f);
        additiveComposite.setSampler("DiffuseSampler", bloomTexTarget::getColorTextureId);
        additiveComposite.setSampler("Background", bloomTexTarget::getColorTextureId);
        additiveComposite.safeGetUniform("ProjMat").set(orthoMat);
        additiveComposite.safeGetUniform("OutSize").set((float) main.width, (float) main.height);
        additiveComposite.safeGetUniform("BloomIntensive").set(scaled);
        additiveComposite.safeGetUniform("BloomBase").set(0f);
        additiveComposite.safeGetUniform("BloomThresholdUp").set(1f);
        additiveComposite.safeGetUniform("BloomThresholdDown").set(1f);
        additiveComposite.safeGetUniform("AdditiveOnly").set(1);

        additiveComposite.apply();
        RenderSystem.enableBlend();
        RenderSystem.blendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE);
        RenderSystem.colorMask(true, true, true, false);
        try {
            BufferBuilder builder = Tesselator.getInstance().getBuilder();
            builder.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION);
            builder.vertex(0.0, 0.0, 500.0).endVertex();
            builder.vertex(main.width, 0.0, 500.0).endVertex();
            builder.vertex(main.width, main.height, 500.0).endVertex();
            builder.vertex(0.0, main.height, 500.0).endVertex();
            BufferUploader.draw(builder.end());
        } finally {
            additiveComposite.clear();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableBlend();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            bloomTexTarget.unbindRead();
            main.unbindWrite();
        }
    }

    private static void rebuild(Minecraft mc, RenderTarget source, RenderTarget main, boolean shaderPackMode) {
        destroy();
        PostChain candidate = null;
        try {
            int w = main.width;
            int h = main.height;
            candidate = new PostChain(mc.getTextureManager(), mc.getResourceManager(), main, CHAIN);

            RenderTarget[] downMips = new RenderTarget[MIP_LEVELS + 1];
            int mw = w;
            int mh = h;
            for (int level = 0; level <= MIP_LEVELS; level++) {
                mw = Math.max(1, mw >> 1);
                mh = Math.max(1, mh >> 1);
                String name = "bloomDown" + level;
                candidate.addTempTarget(name, mw, mh);
                RenderTarget t = candidate.getTempTarget(name);
                configureMipTarget(t, true);
                downMips[level] = t;
            }

            RenderTarget[] upMips = new RenderTarget[MIP_LEVELS];
            for (int level = 0; level < MIP_LEVELS; level++) {
                RenderTarget match = downMips[level];
                String name = "bloomUp" + level;
                candidate.addTempTarget(name, match.width, match.height);
                RenderTarget t = candidate.getTempTarget(name);
                configureMipTarget(t, true);
                upMips[level] = t;
            }

            // Ensure source itself also uses smooth linear clamp filtering when sampled by prefilter.
            configureSamplerParams(source.getColorTextureId());

            // Stage 1: Karis prefilter (source -> downMips[0] at 1/2 res)
            passPrefilter = candidate.addPass("taczmeshloader:bloom_prefilter", source, downMips[0]);
            ortho(passPrefilter, downMips[0]);

            // Stage 2: 4-level dual-filter downsample pyramid (1/2 -> 1/4 -> 1/8 -> 1/16 -> 1/32)
            for (int level = 0; level < MIP_LEVELS; level++) {
                PostPass down = candidate.addPass("taczmeshloader:bloom_down", downMips[level], downMips[level + 1]);
                ortho(down, downMips[level + 1]);
            }

            // Stage 3: 4-level 9-tap tent upsample chain (1/32 -> 1/16 -> 1/8 -> 1/4 -> 1/2)
            RenderTarget currentUpInput = downMips[MIP_LEVELS];
            for (int level = MIP_LEVELS - 1; level >= 0; level--) {
                RenderTarget detailMip = downMips[level];
                RenderTarget outUp = upMips[level];
                PostPass up = candidate.addPass("taczmeshloader:bloom_up", currentUpInput, outUp);
                up.addAuxAsset("AddTexture", detailMip::getColorTextureId, detailMip.width, detailMip.height);
                ortho(up, outUp);
                passUp[level] = up;
                currentUpInput = outUp;
            }

            finalBloomTarget = upMips[0];

            // Stage 4: Unified direct additive EffectInstance onto main (zero swap FBO, zero main clear,
            // zero pipeline rebuild on shaderpack toggle!)
            additiveComposite = new EffectInstance(mc.getResourceManager(), "taczmeshloader:bloom_additive");

            chain = candidate;
            chainSource = source;
            chainMain = main;
            chainW = w;
            chainH = h;
            chainShaderPackMode = shaderPackMode;
            LOG.info("4-stage HDR bloom ready: {}x{}, mips={} (1/2..1/32), GL_LINEAR+CLAMP_TO_EDGE, shaderPackMode={}",
                    w, h, MIP_LEVELS, shaderPackMode);
        } catch (Throwable error) {
            if (candidate != null) {
                try { candidate.close(); } catch (Throwable ignored) {}
            }
            LOG.warn("requested bloom chain build failed, bloom disabled: {}", error.toString());
            broken = true;
            destroy();
        } finally {
            main.bindWrite(true);
        }
    }

    private static void configureMipTarget(RenderTarget target, boolean tryHdrFloat) {
        target.setFilterMode(GL11.GL_LINEAR);
        int tex = target.getColorTextureId();
        if (tex <= 0) return;

        int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int oldUnpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
        try {
            if (tryHdrFloat) {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F,
                        target.width, target.height, 0, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (ByteBuffer) null);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
                if (GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE
                        || GL11.glGetError() != GL11.GL_NO_ERROR) {
                    // Fallback gracefully to RGBA8 if driver rejects RGBA16F on this FBO.
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8,
                            target.width, target.height, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                    while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                        // drain
                    }
                }
            }
            configureSamplerParams(tex);
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, oldUnpack);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            SurfaceGlState.safeBindTexture2D(oldTex);
        }
    }

    private static void configureSamplerParams(int texId) {
        if (texId <= 0) return;
        int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texId);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        SurfaceGlState.safeBindTexture2D(oldTex);
    }

    private static void ortho(PostPass pass, RenderTarget out) {
        pass.setOrthoMatrix(new Matrix4f().setOrtho(0f, out.width, 0f, out.height, 0.1f, 1000f));
    }

    private static void pushUniforms(float intensity, boolean shaderPackMode) {
        if (passPrefilter != null) {
            passPrefilter.getEffect().safeGetUniform("BloomThreshold").set(shaderPackMode ? 0.32f : 0.15f);
            passPrefilter.getEffect().safeGetUniform("BloomSoftKnee").set(0.60f);
        }
        for (int i = 0; i < MIP_LEVELS; i++) {
            if (passUp[i] != null) {
                passUp[i].getEffect().safeGetUniform("BloomSpread").set(1.0f);
                passUp[i].getEffect().safeGetUniform("BloomScatter").set(0.62f);
            }
        }
        if (!shaderPackMode && passComposite != null) {
            passComposite.getEffect().safeGetUniform("BloomIntensive").set(intensity * 1.45f);
            passComposite.getEffect().safeGetUniform("BloomBase").set(0f);
            passComposite.getEffect().safeGetUniform("BloomThresholdUp").set(1.25f);
            passComposite.getEffect().safeGetUniform("BloomThresholdDown").set(0.35f);
            passComposite.getEffect().safeGetUniform("AdditiveOnly").set(0);
        }
    }

    private static void invalidateAll() {
        broken = false;
        destroy();
        releaseEmissiveTarget();
    }

    private static void destroy() {
        if (chain != null) {
            try { chain.close(); } catch (Throwable ignored) {}
        }
        if (additiveComposite != null) {
            try { additiveComposite.close(); } catch (Throwable ignored) {}
        }
        chain = null;
        chainSource = null;
        chainMain = null;
        passPrefilter = null;
        for (int i = 0; i < MIP_LEVELS; i++) passUp[i] = null;
        passComposite = null;
        finalBloomTarget = null;
        additiveComposite = null;
        chainW = -1;
        chainH = -1;
        chainShaderPackMode = false;
    }

    private static void releaseEmissiveTarget() {
        if (emissiveTarget != null) {
            try {
                emissiveTarget.detachSharedDepth();
                emissiveTarget.destroyBuffers();
            } catch (Throwable ignored) {}
            emissiveTarget = null;
        }
        emissiveDepthFormat = 0;
        emissiveSharedDepthTex = 0;
        emissiveDepthBlitVerified = false;
        lastEmissiveUseNs = 0L;
    }

    private static int inspectDepthFormatCached(int sourceFbo, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        RenderTarget main = mc == null ? null : mc.getMainRenderTarget();
        boolean mainStencil = main != null && main.isStencilEnabled();
        int mainDepthId = main != null ? main.getDepthTextureId() : -1;
        int sceneDepthTex = FxSceneCapture.depthTexture();
        int pipeVer = OculusStateGuard.pipelineVersion();
        int liveObjId = peekDepthAttachmentObjId(sourceFbo);
        if (sourceFbo == cachedDepthFbo && width == cachedDepthW && height == cachedDepthH && cachedDepthFmt != 0
                && liveObjId != 0 && liveObjId == cachedDepthObjId
                && mainStencil == cachedDepthMainStencil && mainDepthId == cachedDepthMainTex
                && sceneDepthTex == cachedDepthSceneTex && pipeVer == cachedDepthPipeVer) {
            return cachedDepthFmt;
        }
        int fmt = inspectDepthFormat(sourceFbo, width, height);
        cachedDepthFbo = sourceFbo;
        cachedDepthW = width;
        cachedDepthH = height;
        cachedDepthFmt = fmt;
        cachedDepthObjId = liveObjId;
        cachedDepthMainStencil = mainStencil;
        cachedDepthMainTex = mainDepthId;
        cachedDepthSceneTex = sceneDepthTex;
        cachedDepthPipeVer = pipeVer;
        return fmt;
    }

    private static int peekDepthAttachmentObjId(int sourceFbo) {
        if (sourceFbo <= 0) return 0;
        int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFbo);
            return GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
        }
    }

    private static int inspectDepthFormat(int sourceFbo, int width, int height) {
        int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int oldRb = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, sourceFbo);
            int type = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
            int obj = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                    GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
            if (obj == 0) return 0;
            int fmt, w, h;
            if (type == GL11.GL_TEXTURE) {
                int level = GL30.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                        GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, obj);
                fmt = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_INTERNAL_FORMAT);
                w = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH);
                h = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT);
            } else if (type == GL30.GL_RENDERBUFFER) {
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, obj);
                fmt = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_INTERNAL_FORMAT);
                w = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_WIDTH);
                h = GL30.glGetRenderbufferParameteri(GL30.GL_RENDERBUFFER, GL30.GL_RENDERBUFFER_HEIGHT);
            } else {
                return 0;
            }
            if (w != width || h != height) return 0;
            return switch (fmt) {
                case GL11.GL_DEPTH_COMPONENT, GL14.GL_DEPTH_COMPONENT16, GL14.GL_DEPTH_COMPONENT24,
                     GL14.GL_DEPTH_COMPONENT32, GL30.GL_DEPTH_COMPONENT32F,
                     GL30.GL_DEPTH24_STENCIL8, GL30.GL_DEPTH32F_STENCIL8 -> fmt;
                default -> 0;
            };
        } finally {
            SurfaceGlState.safeBindTexture2D(oldTex);
            GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, oldRb);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
        }
    }

    /** Private emissive HDR RenderTarget supporting matched or borrowed read-only depth attachments. */
    private static final class EmissiveTarget extends RenderTarget {
        private final int matchedDepthFormat;
        final boolean sharedDepthMode;
        private int attachedDepthAttachment;

        EmissiveTarget(int width, int height, int matchedDepthFormat) {
            this(width, height, matchedDepthFormat, false);
        }

        EmissiveTarget(int width, int height, int matchedDepthFormat, boolean sharedDepthMode) {
            super(!sharedDepthMode);
            this.matchedDepthFormat = matchedDepthFormat;
            this.sharedDepthMode = sharedDepthMode;
            this.setClearColor(0f, 0f, 0f, 0f);
            this.resize(width, height, Minecraft.ON_OSX);
            this.setFilterMode(GL11.GL_LINEAR);
        }

        boolean attachSharedDepth(int depthTexId, int depthFmt) {
            if (!sharedDepthMode || this.frameBufferId <= 0 || depthTexId <= 0) return false;
            boolean stencil = depthFmt == GL30.GL_DEPTH24_STENCIL8 || depthFmt == GL30.GL_DEPTH32F_STENCIL8;
            int attachment = stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT;
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, this.frameBufferId);
            if (attachedDepthAttachment != 0 && attachedDepthAttachment != attachment) {
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachedDepthAttachment, GL11.GL_TEXTURE_2D, 0, 0);
            }
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, depthTexId, 0);
            int status = GL30.glCheckFramebufferStatus(GL30.GL_DRAW_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachment, GL11.GL_TEXTURE_2D, 0, 0);
                attachedDepthAttachment = 0;
                return false;
            }
            attachedDepthAttachment = attachment;
            return true;
        }

        void detachSharedDepth() {
            if (!sharedDepthMode || attachedDepthAttachment == 0 || this.frameBufferId <= 0) return;
            int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, this.frameBufferId);
            GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, attachedDepthAttachment, GL11.GL_TEXTURE_2D, 0, 0);
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            attachedDepthAttachment = 0;
        }

        @Override
        public void createBuffers(int width, int height, boolean checkError) {
            if (sharedDepthMode) {
                this.width = width;
                this.height = height;
                this.viewWidth = width;
                this.viewHeight = height;
                int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
                int oldUnpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
                try {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                    this.frameBufferId = GL30.glGenFramebuffers();
                    this.colorTextureId = GL11.glGenTextures();
                    this.depthBufferId = -1;

                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.colorTextureId);
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, width, height, 0,
                            GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (ByteBuffer) null);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                    GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

                    GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.frameBufferId);
                    GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                            GL11.GL_TEXTURE_2D, this.colorTextureId, 0);
                    if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                        GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.colorTextureId);
                        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                    }
                    this.checkStatus();
                    this.unbindRead();
                } finally {
                    GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, oldUnpack);
                    SurfaceGlState.safeBindTexture2D(oldTex);
                    GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
                    GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
                }
                return;
            }
            if (matchedDepthFormat == 0) {
                super.createBuffers(width, height, checkError);
                configureMipTarget(this, true);
                return;
            }
            this.width = width;
            this.height = height;
            this.viewWidth = width;
            this.viewHeight = height;

            int oldRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
            int oldDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            int oldTex = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int oldUnpack = GL11.glGetInteger(GL21.GL_PIXEL_UNPACK_BUFFER_BINDING);
            try {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
                this.frameBufferId = GL30.glGenFramebuffers();
                this.colorTextureId = GL11.glGenTextures();
                this.depthBufferId = GL11.glGenTextures();

                GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.colorTextureId);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RGBA16F, width, height, 0,
                        GL11.GL_RGBA, GL30.GL_HALF_FLOAT, (ByteBuffer) null);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);

                boolean stencil = matchedDepthFormat == GL30.GL_DEPTH24_STENCIL8
                        || matchedDepthFormat == GL30.GL_DEPTH32F_STENCIL8;
                int dataType = matchedDepthFormat == GL30.GL_DEPTH24_STENCIL8 ? GL30.GL_UNSIGNED_INT_24_8
                        : matchedDepthFormat == GL30.GL_DEPTH32F_STENCIL8 ? GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV
                        : GL11.GL_FLOAT;
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.depthBufferId);
                GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, matchedDepthFormat, width, height, 0,
                        stencil ? GL30.GL_DEPTH_STENCIL : GL11.GL_DEPTH_COMPONENT, dataType, (ByteBuffer) null);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_COMPARE_MODE, GL11.GL_NONE);

                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, this.frameBufferId);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                        GL11.GL_TEXTURE_2D, this.colorTextureId, 0);
                GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER,
                        stencil ? GL30.GL_DEPTH_STENCIL_ATTACHMENT : GL30.GL_DEPTH_ATTACHMENT,
                        GL11.GL_TEXTURE_2D, this.depthBufferId, 0);

                if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                    // Fallback to RGBA8 color texture if RGBA16F + matched depth was rejected.
                    GL11.glBindTexture(GL11.GL_TEXTURE_2D, this.colorTextureId);
                    GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, width, height, 0,
                            GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
                }
                this.checkStatus();
                this.clear(checkError);
                this.unbindRead();
            } finally {
                GL15.glBindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, oldUnpack);
                SurfaceGlState.safeBindTexture2D(oldTex);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, oldRead);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, oldDraw);
            }
        }
    }

    /** Optional reflection bridge for IrisApi & DepthColorStorage without hard runtime classloading. */
    private static final class IrisBridge {
        private final MethodHandle getInstance;
        private final MethodHandle isShaderPackInUse;
        private final MethodHandle isDepthColorLocked;
        private boolean failed;

        private IrisBridge(MethodHandle getInstance, MethodHandle isShaderPackInUse, MethodHandle isDepthColorLocked) {
            this.getInstance = getInstance;
            this.isShaderPackInUse = isShaderPackInUse;
            this.isDepthColorLocked = isDepthColorLocked;
        }

        static IrisBridge discover() {
            try {
                ClassLoader loader = BloomPostProcessor.class.getClassLoader();
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi", false, loader);
                MethodHandle inst = lookup.unreflect(api.getMethod("getInstance"));
                MethodHandle inUse = lookup.unreflect(api.getMethod("isShaderPackInUse"));
                MethodHandle locked = null;
                try {
                    Class<?> storage = Class.forName("net.irisshaders.iris.gl.blending.DepthColorStorage", false, loader);
                    locked = lookup.unreflect(storage.getMethod("isDepthColorLocked"));
                } catch (Throwable ignored) {
                }
                return new IrisBridge(inst, inUse, locked);
            } catch (Throwable ignored) {
                return null;
            }
        }

        boolean isShaderPackInUse() {
            if (failed) return false;
            try {
                Object api = getInstance.invoke();
                return api != null && (boolean) isShaderPackInUse.invoke(api);
            } catch (Throwable t) {
                failed = true;
                return false;
            }
        }

        boolean isDepthColorLocked() {
            if (failed || isDepthColorLocked == null) return false;
            try {
                return (boolean) isDepthColorLocked.invoke();
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
