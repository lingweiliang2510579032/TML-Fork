package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.render.FxCurveEvaluator;
import com.example.taczmeshloader.render.FxCurveMotion;
import com.example.taczmeshloader.render.FxEmissionSchedule;
import com.example.taczmeshloader.render.FxPresetRegistry;
import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.util.TmlDebug;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.bus.api.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client world-space KillFX renderer: plays Bedrock {@code poly_mesh} summon models via single-VBO
 * {@code killfx_summon} batches and renders up to 8,192 concurrent Cascade sprite particles via a
 * zero-allocation SoA pool + streaming single-VBO {@code killfx_particle} pipeline.
 */
@OnlyIn(Dist.CLIENT)
public final class KillFxWorldRenderer {

    public static final KillFxWorldRenderer INSTANCE = new KillFxWorldRenderer();

    private static final Logger LOG = LogManager.getLogger("TmlKillFx");
    private static final int MAX_ACTIVE_INSTANCES = 32;
    private static final int MAX_WORLD_PARTICLES = 8192;
    private static final int MAX_PARTICLE_QUADS = MAX_WORLD_PARTICLES * 2; // 16384 quads (supports subuv_blend)
    private static int findFreeVertexElementId() {
        for (int id = VertexFormatElement.MAX_COUNT - 1; id >= 0; id--) {
            if (VertexFormatElement.byId(id) == null) return id;
        }
        return VertexFormatElement.MAX_COUNT - 1;
    }
    private static final VertexFormatElement ELEMENT_HDR_GAIN = VertexFormatElement.register(
            findFreeVertexElementId(), 1, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.UV, 1);
    private static final VertexFormat PARTICLE_VERTEX_FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", ELEMENT_HDR_GAIN)
            .build();
    private static final int PARTICLE_VERTEX_STRIDE = 28; // 3f pos (12) + 4ub color (4) + 2f uv0 (8) + 1f hdrGain (4)
    private static final int PARTICLE_QUAD_BYTES = PARTICLE_VERTEX_STRIDE * 4; // 112 bytes/quad
    private static final int PARTICLE_VBO_BYTES = MAX_PARTICLE_QUADS * PARTICLE_QUAD_BYTES; // 1,835,008 bytes
    private static final long PREUPLOAD_FRAME_BUDGET_NS = 1_000_000L; // 1.0 ms per RenderTickEvent.Phase.END

    private static final float TWO_PI = (float) (Math.PI * 2.0);
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0);
    private static final Matrix4f IDENTITY_MAT4 = new Matrix4f();

    @Nullable
    private static volatile ShaderInstance particleShader;
    @Nullable
    private static volatile ShaderInstance summonShader;
    @Nullable
    private static volatile ShaderInstance distortionShader;

    // Single-flight async caches prevent duplicate JSON parsing on the client/render thread.
    private static final Map<ResourceLocation, CompletableFuture<SummonGeoModel>> GEO_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, CompletableFuture<BedrockAnimationClip>> ANIM_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, List<GunConfig.FxEmitter>> EMITTER_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Optional<ResourceLocation>> TEXTURE_CACHE = new ConcurrentHashMap<>();

    private static final AtomicLong PREWARM_EPOCH = new AtomicLong(0L);
    private static final ConcurrentLinkedDeque<SummonGeoModel> PENDING_VBO_UPLOADS = new ConcurrentLinkedDeque<>();
    private static final ConcurrentLinkedQueue<FallbackDecodedTexture> PENDING_FALLBACK_TEX_UPLOADS = new ConcurrentLinkedQueue<>();

    // Compact integer texture slot table for zero-HashMap particle bucketing.
    private static final Object SLOT_LOCK = new Object();
    private static final Map<ResourceLocation, Integer> PARTICLE_TEX_TO_SLOT = new ConcurrentHashMap<>();
    private static volatile ResourceLocation[] slotTextures = new ResourceLocation[128];
    private static volatile int[] slotFilteredGlIds = createMinusOneArray(128);
    private static volatile int particleTexSlotCount = 0;

    // Procedural victim-effect textures (generated once on render thread; zero gunpack literal dependencies).
    private static final ResourceLocation PROC_VORTEX_DARK_LOC =
            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "dynamic/killfx_victim/vortex_dark"));
    private static final ResourceLocation PROC_VORTEX_GLOW_LOC =
            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "dynamic/killfx_victim/vortex_glow"));
    private static final ResourceLocation PROC_PILLAR_BEAM_LOC =
            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "dynamic/killfx_victim/pillar_beam"));
    private static final ResourceLocation PROC_SHOCKWAVE_RING_LOC =
            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "dynamic/killfx_victim/shockwave_ring"));
    private static volatile boolean victimProcReady = false;
    private static volatile int procVortexDarkSlot = -1;
    private static volatile int procVortexGlowSlot = -1;
    private static volatile int procPillarBeamSlot = -1;
    private static volatile int procShockwaveRingSlot = -1;

    private static final int MAX_SUPPRESSED_POOF_IDS = 128;
    private static final long MIN_POOF_SUPPRESS_TTL_NS = 4_000_000_000L;

    private final List<ActiveInstance> activeInstances = new ArrayList<>(MAX_ACTIVE_INSTANCES);
    private final List<ActiveInstance> drawInstancesScratch = new ArrayList<>(MAX_ACTIVE_INSTANCES);
    private final Map<Integer, Long> suppressedPoofExpiryNanos = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Long> eldest) {
            return size() > MAX_SUPPRESSED_POOF_IDS;
        }
    };
    private final Random random = new Random();
    private long lastFrameNanos = 0L;
    private long lastHotbarSignature = 0L;

    // SoA primitive particle pool (capacity 8192, zero per-particle object allocations, O(1) swap-with-last removal).
    private int particleCount = 0;
    private final GunConfig.FxEmitter[] pEmitter = new GunConfig.FxEmitter[MAX_WORLD_PARTICLES];
    private final int[] pTexSlot = new int[MAX_WORLD_PARTICLES];
    private final byte[] pAdditive = new byte[MAX_WORLD_PARTICLES];
    private final double[] px = new double[MAX_WORLD_PARTICLES];
    private final double[] py = new double[MAX_WORLD_PARTICLES];
    private final double[] pz = new double[MAX_WORLD_PARTICLES];
    private final byte[] pHasAttr = new byte[MAX_WORLD_PARTICLES];
    private final double[] pAttrX = new double[MAX_WORLD_PARTICLES];
    private final double[] pAttrY = new double[MAX_WORLD_PARTICLES];
    private final double[] pAttrZ = new double[MAX_WORLD_PARTICLES];
    private final float[] pvx = new float[MAX_WORLD_PARTICLES];
    private final float[] pvy = new float[MAX_WORLD_PARTICLES];
    private final float[] pvz = new float[MAX_WORLD_PARTICLES];
    private final float[] pax = new float[MAX_WORLD_PARTICLES];
    private final float[] pay = new float[MAX_WORLD_PARTICLES];
    private final float[] paz = new float[MAX_WORLD_PARTICLES];
    private final float[] pAge = new float[MAX_WORLD_PARTICLES];
    private final float[] pLife = new float[MAX_WORLD_PARTICLES];
    private final float[] pSize = new float[MAX_WORLD_PARTICLES];
    private final float[] pSizeY = new float[MAX_WORLD_PARTICLES];
    private final float[] pAspect = new float[MAX_WORLD_PARTICLES];
    private final float[] pColorR = new float[MAX_WORLD_PARTICLES];
    private final float[] pColorG = new float[MAX_WORLD_PARTICLES];
    private final float[] pColorB = new float[MAX_WORLD_PARTICLES];
    private final float[] pAlphaMult = new float[MAX_WORLD_PARTICLES];
    private final float[] pRot = new float[MAX_WORLD_PARTICLES];
    private final float[] pSpin = new float[MAX_WORLD_PARTICLES];
    private final float[] pSeed = new float[MAX_WORLD_PARTICLES];
    private final float[] pAlphaSeed = new float[MAX_WORLD_PARTICLES];
    private final int[] pRandFrame = new int[MAX_WORLD_PARTICLES];
    private final int[] nextParticle = new int[MAX_WORLD_PARTICLES];

    // Reusable spawn scratch (guarded by synchronized(this)).
    private final Vector3f spawnOffsetScratch = new Vector3f();
    private final Vector3f spawnVelScratch = new Vector3f();
    @Nullable
    private ActiveInstance emitCtxInst;
    @Nullable
    private GunConfig.FxEmitter emitCtxEm;
    private double emitCtxElapsed;
    private final FxEmissionSchedule.Birth emitBirthConsumer = this::onScheduledParticleBirth;

    // Intrusive bucket arrays (render thread only).
    private int[] alphaBucketHead = createMinusOneArray(128);
    private int[] alphaBucketTail = createMinusOneArray(128);
    private int[] additiveBucketHead = createMinusOneArray(128);
    private int[] additiveBucketTail = createMinusOneArray(128);
    private int[] activeAlphaSlots = new int[128];
    private int[] activeAdditiveSlots = new int[128];
    private int[] drawRunSlot = new int[256];
    private int[] drawRunFirstQuad = new int[256];
    private int[] drawRunQuadCount = new int[256];
    private boolean[] drawRunAdditive = new boolean[256];

    // Persistent direct memory + streaming single VBO + static shared quad IBO.
    @Nullable
    private ByteBuffer particleDirectBuf;
    private long particleBufAddr = 0L;
    private int particleVao = 0;
    private int particleVbo = 0;
    private int particleIbo = 0;
    private boolean particleGlReady = false;

    // Captured camera/matrix state from AFTER_PARTICLES for AFTER_LEVEL compositing.
    private final Matrix4f capturedViewPose = new Matrix4f();
    private final Matrix4f capturedModelView = new Matrix4f();
    private final Matrix4f capturedProjection = new Matrix4f();
    private final Matrix4f combinedViewMat = new Matrix4f();
    private final Matrix4f savedProjection = new Matrix4f();
    private final Matrix4f summonRootPose = new Matrix4f();
    private final Matrix4f boneDrawMvPose = new Matrix4f();
    private Matrix4f[] evalPoseScratch = new Matrix4f[0];
    private boolean[] evalVisScratch = new boolean[0];
    private final float[] evalPosOffset = new float[3];
    private final float[] evalRotDeg = new float[3];
    private final float[] evalAnimScale = new float[3];
    private VertexSorting capturedSorting = VertexSorting.DISTANCE_TO_ORIGIN;
    private Vec3 capturedCamPos = Vec3.ZERO;
    private long capturedFrameId = -1L;

    private KillFxWorldRenderer() {}

    private static int[] createMinusOneArray(int len) {
        int[] arr = new int[len];
        Arrays.fill(arr, -1);
        return arr;
    }

    /** Registers dedicated {@code killfx_particle} and {@code killfx_summon} core shaders on the MOD event bus. */
    public static void onRegisterShaders(RegisterShadersEvent event) {
        try {
            event.registerShader(
                    new KillFxShaderInstance(
                            event.getResourceProvider(),
                            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "killfx_particle")),
                            PARTICLE_VERTEX_FORMAT),
                    s -> particleShader = s);
            event.registerShader(
                    new KillFxShaderInstance(
                            event.getResourceProvider(),
                            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "killfx_summon")),
                            DefaultVertexFormat.POSITION_TEX_COLOR),
                    s -> summonShader = s);
            event.registerShader(
                    new KillFxShaderInstance(
                            event.getResourceProvider(),
                            Objects.requireNonNull(ResourceLocation.tryBuild("taczmeshloader", "killfx_distortion")),
                            DefaultVertexFormat.POSITION_TEX),
                    s -> distortionShader = s);
        } catch (IOException e) {
            LOG.error("[KillFx] Failed registering KillFX core shaders", e);
        }
    }

    public static void clearAssetCaches() {
        PREWARM_EPOCH.incrementAndGet();
        PENDING_VBO_UPLOADS.clear();
        FallbackDecodedTexture fb;
        while ((fb = PENDING_FALLBACK_TEX_UPLOADS.poll()) != null) {
            fb.closeImage();
        }
        for (CompletableFuture<SummonGeoModel> fut : GEO_CACHE.values()) {
            fut.thenAccept(geo -> {
                if (geo != null) geo.close();
            });
        }
        GEO_CACHE.clear();
        ANIM_CACHE.clear();
        EMITTER_CACHE.clear();
        TEXTURE_CACHE.clear();
        synchronized (SLOT_LOCK) {
            Arrays.fill(slotFilteredGlIds, -1);
        }
        victimProcReady = false;
        INSTANCE.lastHotbarSignature = 0L;
    }

    /**
     * Asynchronously pre-parses summon models, animation clips, and emitters off the render thread,
     * enqueues all deduplicated ResourceManager textures into {@link TmlAsyncTexturePreloader},
     * and schedules single-VBO GPU uploads within a 1.0 ms per-frame render-tick budget.
     */
    public void scheduleBackgroundPrewarm() {
        final long epoch = PREWARM_EPOCH.get();
        final List<KillFxDefinition> defs = new ArrayList<>(KillFxRegistry.allDefinitions().values());
        if (defs.isEmpty()) return;

        CompletableFuture.runAsync(() -> {
            if (PREWARM_EPOCH.get() != epoch) return;
            Minecraft mc = Minecraft.getInstance();
            ResourceManager rm = mc != null ? mc.getResourceManager() : null;

            Map<ResourceLocation, Boolean> rmTexMap = new LinkedHashMap<>();
            Set<ResourceLocation> fallbackTexSet = new LinkedHashSet<>();

            for (KillFxDefinition def : defs) {
                if (PREWARM_EPOCH.get() != epoch) return;
                try {
                    collectDefinitionTextures(def, rm, rmTexMap, fallbackTexSet, true);
                    if (def.summonModel != null) {
                        getOrStartGeoFuture(def.summonModel.geo, epoch, false);
                        if (def.summonModel.animation != null) {
                            getOrStartAnimFuture(def.summonModel.animation, def.summonModel.clip, epoch);
                        }
                    }
                } catch (Throwable t) {
                    if (TmlDebug.ENABLED) {
                        LOG.debug("[KillFx] Background prewarm skipped {}: {}", def.id, t.toString());
                    }
                }
            }

            if (PREWARM_EPOCH.get() != epoch) return;
            if (rm != null && !rmTexMap.isEmpty()) {
                /* lazy load in 1.21.1 */
            }

            for (ResourceLocation fbLoc : fallbackTexSet) {
                if (PREWARM_EPOCH.get() != epoch) return;
                decodeFallbackTextureAsync(fbLoc, epoch);
            }

            if (mc != null && mc.player != null && PREWARM_EPOCH.get() == epoch) {
                lastHotbarSignature = 0L;
            }
        }, Util.backgroundExecutor());
    }

    private static void collectDefinitionTextures(
            KillFxDefinition def,
            @Nullable ResourceManager rm,
            Map<ResourceLocation, Boolean> rmTexOut,
            Set<ResourceLocation> fallbackOut,
            boolean assignParticleSlots) {
        addPrewarmTexture(def.icon, rm, rmTexOut, fallbackOut);
        if (def.hudBanner != null) {
            addPrewarmTexture(def.hudBanner.texture, rm, rmTexOut, fallbackOut);
        }
        if (def.summonModel != null) {
            addPrewarmTexture(def.summonModel.texture, rm, rmTexOut, fallbackOut);
            addPrewarmTexture(def.summonModel.emissiveTexture, rm, rmTexOut, fallbackOut);
            for (KillFxDefinition.SummonBoneOverride ov : def.summonModel.bones.values()) {
                addPrewarmTexture(ov.texture, rm, rmTexOut, fallbackOut);
                addPrewarmTexture(ov.twistTex, rm, rmTexOut, fallbackOut);
                addPrewarmTexture(ov.maskTex, rm, rmTexOut, fallbackOut);
                addPrewarmTexture(ov.dissolveTex, rm, rmTexOut, fallbackOut);
                addPrewarmTexture(ov.waveTex, rm, rmTexOut, fallbackOut);
                addPrewarmTexture(ov.motionVectorTex, rm, rmTexOut, fallbackOut);
            }
        }
        for (KillFxDefinition.VariantOverride v : def.variants.values()) {
            addPrewarmTexture(v.texture, rm, rmTexOut, fallbackOut);
            addPrewarmTexture(v.emissiveTexture, rm, rmTexOut, fallbackOut);
            addPrewarmTexture(v.hudBannerTexture, rm, rmTexOut, fallbackOut);
        }
        List<GunConfig.FxEmitter> emitters = resolveEmitters(def);
        for (GunConfig.FxEmitter em : emitters) {
            ResourceLocation emTex = KillFxDefinition.normalizeTexture(em.texture);
            if (emTex != null) {
                addPrewarmTexture(emTex, rm, rmTexOut, fallbackOut);
                if (assignParticleSlots && rm != null && rm.getResource(emTex).isPresent()) {
                    acquireParticleTextureSlot(emTex);
                }
            }
        }
    }

    private static void addPrewarmTexture(
            @Nullable ResourceLocation loc,
            @Nullable ResourceManager rm,
            Map<ResourceLocation, Boolean> rmTexOut,
            Set<ResourceLocation> fallbackOut) {
        if (loc == null) return;
        if (rm != null && rm.getResource(loc).isPresent()) {
            TEXTURE_CACHE.putIfAbsent(loc, Optional.of(loc));
            rmTexOut.putIfAbsent(loc, Boolean.FALSE);
        } else {
            fallbackOut.add(loc);
        }
    }

    private static void decodeFallbackTextureAsync(ResourceLocation texLoc, long epoch) {
        if (TEXTURE_CACHE.containsKey(texLoc)) return;
        byte[] bytes = CharmCatalog.readTaczAssetBytes(texLoc);
        if (bytes == null) {
            TEXTURE_CACHE.putIfAbsent(texLoc, Optional.of(texLoc));
            return;
        }
        try {
            NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
            if (PREWARM_EPOCH.get() != epoch) {
                img.close();
                return;
            }
            PENDING_FALLBACK_TEX_UPLOADS.offer(new FallbackDecodedTexture(texLoc, img, epoch));
        } catch (Throwable t) {
            if (TmlDebug.ENABLED) {
                LOG.warn("[KillFx] Failed decoding fallback texture {}: {}", texLoc, t.toString());
            }
            TEXTURE_CACHE.putIfAbsent(texLoc, Optional.of(texLoc));
        }
    }

    public static void onTriggerPacket(TriggerKillFxPayload msg) {
        INSTANCE.spawnFromPacket(msg);
    }

    @SubscribeEvent
    public void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        lastHotbarSignature = 0L;
        if (GEO_CACHE.isEmpty() && !KillFxRegistry.allDefinitions().isEmpty()) {
            scheduleBackgroundPrewarm();
        }
        prioritizeHotbarKillFxIfChanged(Minecraft.getInstance());
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.player != null) {
            prioritizeHotbarKillFxIfChanged(mc);
        }
    }

    @SubscribeEvent
    public void onRenderTick(RenderFrameEvent.Post event) {
        boolean needParticleGl = !particleGlReady && !GEO_CACHE.isEmpty();
        if (!needParticleGl && PENDING_FALLBACK_TEX_UPLOADS.isEmpty() && PENDING_VBO_UPLOADS.isEmpty()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getTextureManager() == null) return;

        long deadline = System.nanoTime() + PREUPLOAD_FRAME_BUDGET_NS;
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        int prevTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        try {
            if (needParticleGl) {
                ensureParticleGlResources();
                if (System.nanoTime() >= deadline) return;
            }

            while (!PENDING_FALLBACK_TEX_UPLOADS.isEmpty()) {
                FallbackDecodedTexture fb = PENDING_FALLBACK_TEX_UPLOADS.poll();
                if (fb == null) break;
                fb.registerOnRenderThread(mc.getTextureManager());
                if (System.nanoTime() >= deadline) return;
            }

            while (!PENDING_VBO_UPLOADS.isEmpty() && System.nanoTime() < deadline) {
                SummonGeoModel geo = PENDING_VBO_UPLOADS.peekFirst();
                if (geo == null) break;
                if (geo.closed || geo.uploadUntilDeadline(deadline)) {
                    PENDING_VBO_UPLOADS.pollFirst();
                    geo.vboQueued.set(false);
                }
            }
        } finally {
            VertexBuffer.unbind();
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(prevVao);
            GL30.glBindVertexArray(prevVao);
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            int safeTex0 = (prevTex0 > 0 && GL11.glIsTexture(prevTex0)) ? prevTex0 : 0;
            GlStateManager._bindTexture(safeTex0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, safeTex0);
            GlStateManager._activeTexture(prevActiveTex);
            GL13.glActiveTexture(prevActiveTex);
        }
    }

    private void prioritizeHotbarKillFxIfChanged(@Nullable Minecraft mc) {
        if (mc == null || mc.player == null || mc.getResourceManager() == null) return;
        LocalPlayer player = mc.player;
        Inventory inv = player.getInventory();

        long sig = 1469598103934665603L;
        sig = (sig ^ inv.selected) * 1099511628211L;
        int hotbarLimit = Math.min(9, inv.items.size());
        for (int i = 0; i < hotbarLimit; i++) {
            String raw = KillFxLogic.rawWeaponKillFxId(inv.items.get(i));
            sig = (sig ^ (raw != null ? raw.hashCode() : 0)) * 1099511628211L;
        }
        ItemStack offhand = inv.offhand.isEmpty() ? ItemStack.EMPTY : inv.offhand.get(0);
        String offRaw = KillFxLogic.rawWeaponKillFxId(offhand);
        sig = (sig ^ (offRaw != null ? offRaw.hashCode() : 0)) * 1099511628211L;
        if (sig == 0L) sig = 1L;
        if (sig == lastHotbarSignature) return;
        lastHotbarSignature = sig;

        Set<ResourceLocation> priorityFxIds = new LinkedHashSet<>(10);
        // Active main-hand & off-hand first, then remaining hotbar 0..8.
        if (inv.selected >= 0 && inv.selected < hotbarLimit) {
            ResourceLocation mainId = KillFxLogic.readWeaponKillFxId(inv.items.get(inv.selected));
            if (mainId != null) priorityFxIds.add(mainId);
        }
        ResourceLocation offId = KillFxLogic.readWeaponKillFxId(offhand);
        if (offId != null) priorityFxIds.add(offId);
        for (int i = 0; i < hotbarLimit; i++) {
            ResourceLocation id = KillFxLogic.readWeaponKillFxId(inv.items.get(i));
            if (id != null) priorityFxIds.add(id);
        }
        if (priorityFxIds.isEmpty()) return;

        ResourceManager rm = mc.getResourceManager();
        long epoch = PREWARM_EPOCH.get();
        Map<ResourceLocation, Boolean> prioTexMap = new LinkedHashMap<>();
        Set<ResourceLocation> fallbackSet = new LinkedHashSet<>();

        List<ResourceLocation> orderedIds = new ArrayList<>(priorityFxIds);
        for (ResourceLocation fxId : orderedIds) {
            KillFxDefinition def = KillFxRegistry.getDefinition(fxId);
            if (def == null) continue;
            collectDefinitionTextures(def, rm, prioTexMap, fallbackSet, true);
            if (def.summonModel != null) {
                getOrStartGeoFuture(def.summonModel.geo, epoch, true);
                if (def.summonModel.animation != null) {
                    getOrStartAnimFuture(def.summonModel.animation, def.summonModel.clip, epoch);
                }
            }
        }

        if (!prioTexMap.isEmpty()) {
            /* lazy load in 1.21.1 */
        }
        if (!fallbackSet.isEmpty()) {
            CompletableFuture.runAsync(() -> {
                for (ResourceLocation fbLoc : fallbackSet) {
                    if (PREWARM_EPOCH.get() != epoch) return;
                    decodeFallbackTextureAsync(fbLoc, epoch);
                }
            }, Util.backgroundExecutor());
        }
    }

    @SubscribeEvent
    public void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clearActive();
    }

    @SubscribeEvent
    public void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() != null && event.getLevel().isClientSide()) {
            clearActive();
        }
    }

    public void clearActive() {
        synchronized (this) {
            activeInstances.clear();
            suppressedPoofExpiryNanos.clear();
            Arrays.fill(pEmitter, 0, particleCount, null);
            particleCount = 0;
            lastFrameNanos = 0L;
            capturedFrameId = -1L;
            lastHotbarSignature = 0L;
        }
    }

    /** Returns true when vanilla death {@code POOF} particles should be suppressed for {@code entityId}. */
    public boolean shouldSuppressVanillaDeathPoof(int entityId) {
        if (entityId < 0) return false;
        long nowNanos = System.nanoTime();
        synchronized (this) {
            if (suppressedPoofExpiryNanos.isEmpty() && activeInstances.isEmpty()) {
                return false;
            }
            Long expiry = suppressedPoofExpiryNanos.get(entityId);
            if (expiry != null) {
                if (nowNanos <= expiry) {
                    return true;
                }
                suppressedPoofExpiryNanos.remove(entityId);
            }
            for (int i = activeInstances.size() - 1; i >= 0; i--) {
                ActiveInstance inst = activeInstances.get(i);
                if (inst.victimEntityId == entityId
                        && inst.def.victimEffect != null
                        && inst.def.victimEffect.enabled
                        && inst.def.victimEffect.suppressVanillaCorpse) {
                    return true;
                }
            }
            return false;
        }
    }

    private void spawnFromPacket(TriggerKillFxPayload msg) {
        KillFxDefinition def = KillFxRegistry.getDefinition(msg.effectId);
        if (def == null) {
            if (TmlDebug.ENABLED) {
                LOG.debug("[KillFx] Unknown effect id on client: {}", msg.effectId);
            }
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        long nowNanos = System.nanoTime();
        long epoch = PREWARM_EPOCH.get();
        double yOffset = def.summonModel != null ? def.summonModel.yOffset : 0.0;
        double particleBaseY = def.summonModel != null
                ? (msg.victimY + yOffset)
                : (msg.victimY + Math.max(0.6, msg.victimBbHeight * 0.55));
        boolean faceKiller = def.summonModel == null || def.summonModel.faceKiller;
        float[] colorScale = def.resolveColorScale(msg.skinId);

        CompletableFuture<SummonGeoModel> geoFuture = null;
        CompletableFuture<BedrockAnimationClip> animFuture = null;
        ResourceLocation baseTex = null;
        ResourceLocation emissiveTex = null;

        if (def.summonModel != null) {
            geoFuture = getOrStartGeoFuture(def.summonModel.geo, epoch, true);
            if (def.summonModel.animation != null) {
                animFuture = getOrStartAnimFuture(def.summonModel.animation, def.summonModel.clip, epoch);
            }
            baseTex = resolveClientTexture(def.resolveSummonTexture(msg.skinId));
            emissiveTex = resolveClientTexture(def.resolveSummonEmissiveTexture(msg.skinId));
        }

        boolean tintBaseWithColorScale = def.resolveVariant(msg.skinId).texture == null;
        List<GunConfig.FxEmitter> compiledEmitters = resolveEmitters(def);
        List<EmitterRuntime> runtimes = buildEmitterRuntimes(compiledEmitters);

        synchronized (this) {
            while (activeInstances.size() >= MAX_ACTIVE_INSTANCES) {
                activeInstances.remove(0);
            }
            activeInstances.add(new ActiveInstance(
                    def,
                    msg.victimX,
                    msg.victimY,
                    msg.victimY + yOffset,
                    particleBaseY,
                    msg.victimZ,
                    msg.victimBbHeight,
                    msg.victimBbWidth,
                    msg.victimEntityId,
                    faceKiller ? msg.killerYaw : 0.0f,
                    nowNanos,
                    geoFuture,
                    animFuture,
                    baseTex,
                    emissiveTex,
                    colorScale,
                    tintBaseWithColorScale,
                    runtimes));
            if (msg.victimEntityId >= 0
                    && def.victimEffect != null
                    && def.victimEffect.enabled
                    && def.victimEffect.suppressVanillaCorpse) {
                long ttlNs = (long) (Math.max(0.0f, def.victimEffect.maxDurationSec()) * 1_000_000_000.0) + 1_500_000_000L;
                suppressedPoofExpiryNanos.put(msg.victimEntityId, nowNanos + Math.max(MIN_POOF_SUPPRESS_TTL_NS, ttlNs));
            }
        }

        playEffectSound(mc, def, msg.skinId, msg.victimX, msg.victimY + 0.5, msg.victimZ);
    }

    private static void playEffectSound(
            Minecraft mc,
            KillFxDefinition def,
            String skinId,
            double x,
            double y,
            double z) {
        ResourceLocation soundId = def.resolveSound(skinId);
        if (soundId == null) return;
        try {
            SimpleSoundInstance sound = new SimpleSoundInstance(
                    soundId,
                    SoundSource.PLAYERS,
                    def.soundVolume,
                    def.soundPitch,
                    SoundInstance.createUnseededRandom(),
                    false,
                    0,
                    SoundInstance.Attenuation.LINEAR,
                    x, y, z,
                    false);
            mc.getSoundManager().play(sound);
        } catch (Throwable t) {
            if (TmlDebug.ENABLED) {
                LOG.debug("[KillFx] Failed playing sound {}: {}", soundId, t.toString());
            }
        }
    }

    @SubscribeEvent
    public void onRenderLivingPre(RenderLivingEvent.Pre<?, ?> event) {
        LivingEntity entity = event.getEntity();
        Minecraft mc = Minecraft.getInstance();
        if (entity == null || mc == null || entity == mc.player) return;

        int targetId = entity.getId();
        if (targetId < 0) return;

        ActiveInstance matched = null;
        synchronized (this) {
            if (activeInstances.isEmpty()) return;
            for (int i = activeInstances.size() - 1; i >= 0; i--) {
                ActiveInstance inst = activeInstances.get(i);
                if (inst.victimEntityId == targetId
                        && inst.def.victimEffect != null
                        && inst.def.victimEffect.enabled) {
                    matched = inst;
                    break;
                }
            }
        }
        if (matched == null) return;

        KillFxDefinition.VictimEffectConfig vc = matched.def.victimEffect;
        if (vc == null) return;

        float elapsed = (System.nanoTime() - matched.startNanos) / 1_000_000_000.0f;
        if (elapsed < 0.0f) return;

        // Standard vanilla mobs despawn at deathTime == 20 (~1.0s); blend deathTime progress so standard mobs
        // also complete levitation, shudder, and vortex implosion cleanly before removal.
        float deathProg = entity.deathTime > 0
                ? clamp((entity.deathTime + event.getPartialTick()) / 18.5f, 0.0f, 1.0f)
                : 0.0f;
        float consumeAt = Math.max(0.05f, vc.consumeDelaySec);
        if ((elapsed >= consumeAt || deathProg >= 1.0f) && vc.suppressVanillaCorpse) {
            event.setCanceled(true);
            return;
        }

        float tNorm = Math.max(clamp(elapsed / consumeAt, 0.0f, 1.0f), deathProg);
        float liftIn = smoothstep01(Math.min(1.0f, tNorm * 1.65f));
        float liftDrop = smoothstep01((tNorm - 0.68f) / 0.32f);
        float liftY = vc.liftHeight * liftIn * (1.0f - 0.40f * liftDrop);

        boolean shadowPass = com.tacz.guns.compat.iris.IrisCompat.isRenderShadow();
        float shakeEnv = shadowPass ? 0.0f : (smoothstep01((tNorm - 0.12f) / 0.78f) * vc.shakeAmplitude);
        float jitX = shakeEnv > 0.0f ? (float) Math.sin(elapsed * 53.0f + targetId) * shakeEnv : 0.0f;
        float jitZ = shakeEnv > 0.0f ? (float) Math.cos(elapsed * 61.0f + targetId * 1.7f) * shakeEnv : 0.0f;

        float dissolveStart = Math.max(0.0f, 1.0f - (vc.dissolveDurationSec / Math.max(0.1f, consumeAt)));
        float dProg = smoothstep01((tNorm - dissolveStart) / Math.max(0.08f, 1.0f - dissolveStart));
        float xzScale = Math.max(0.05f, 1.0f - 0.88f * dProg * dProg);
        float yScale = Math.max(0.08f, 1.0f + 0.16f * (float) Math.sin(dProg * Math.PI) - 0.84f * dProg * dProg);
        float centerPullY = Math.max(0.4f, entity.getBbHeight()) * 0.35f * (1.0f - yScale);

        PoseStack poseStack = event.getPoseStack();
        poseStack.translate(jitX, liftY + centerPullY, jitZ);
        if (dProg > 0.001f) {
            poseStack.mulPose(Axis.YP.rotation(dProg * dProg * 2.4f));
            poseStack.scale(xzScale, yScale, xzScale);
        }
    }

    static void captureViewMatrices(
            @Nullable PoseStack poseStack,
            Matrix4f modelViewMatrix,
            Matrix4f outViewPose,
            Matrix4f outModelView) {
        if (poseStack != null) {
            outViewPose.set(poseStack.last().pose());
        } else {
            outViewPose.identity();
        }
        outModelView.set(modelViewMatrix);
    }

    @SubscribeEvent
    public void onRenderLevelStage(RenderLevelStageEvent event) {
        if (com.tacz.guns.compat.iris.IrisCompat.isRenderShadow()) return;

        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            Camera cam = event.getCamera();
            captureViewMatrices(event.getPoseStack(), RenderSystem.getModelViewMatrix(), capturedViewPose, capturedModelView);
            capturedProjection.set(RenderSystem.getProjectionMatrix());
            capturedSorting = RenderSystem.getVertexSorting();
            capturedCamPos = cam.getPosition();
            capturedFrameId = BloomPostProcessor.currentFrameId();
            return;
        }

        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL
                || capturedFrameId != BloomPostProcessor.currentFrameId()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        long nowNanos = System.nanoTime();
        float dtSec = lastFrameNanos == 0L ? 0.016f : clamp((nowNanos - lastFrameNanos) / 1_000_000_000.0f, 0.0f, 0.1f);
        lastFrameNanos = nowNanos;

        boolean hasParticles;
        boolean hasVictimFx = false;
        synchronized (this) {
            if (activeInstances.isEmpty() && particleCount == 0) return;

            drawInstancesScratch.clear();
            Iterator<ActiveInstance> instIt = activeInstances.iterator();
            while (instIt.hasNext()) {
                ActiveInstance inst = instIt.next();
                double elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0;
                stepInstanceEmitters(inst, elapsed);
                boolean summonAlive = inst.def.summonModel != null && elapsed < inst.def.summonModel.durationSec;
                boolean emittersActive = !inst.allSchedulesDone();
                boolean victimFxAlive = inst.def.victimEffect != null
                        && inst.def.victimEffect.enabled
                        && elapsed < inst.def.victimEffect.maxDurationSec();
                if (!summonAlive && !emittersActive && !victimFxAlive) {
                    instIt.remove();
                } else {
                    drawInstancesScratch.add(inst);
                    if (victimFxAlive) {
                        hasVictimFx = true;
                    }
                }
            }

            stepParticles(dtSec);
            hasParticles = particleCount > 0;
            if (drawInstancesScratch.isEmpty() && !hasParticles) return;
        }

                savedProjection.set(RenderSystem.getProjectionMatrix());
        VertexSorting prevSorting = RenderSystem.getVertexSorting();
        ShaderInstance prevShader = RenderSystem.getShader();

        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArrayBuf = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        int prevElementBuf = prevVao != 0 ? GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING) : 0;
        int prevActiveTex = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int prevLogicalTex0 = RenderSystem.getShaderTexture(0);
        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        int prevHwTex0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int prevSampler0 = GL30.glGetIntegeri(GL33.GL_SAMPLER_BINDING, 0);

        boolean prevBlend = GL11.glIsEnabled(GL11.GL_BLEND);
        int prevSrcRgb = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
        int prevDstRgb = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
        int prevSrcA = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
        int prevDstA = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
        boolean prevDepthTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        int prevDepthFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
        boolean prevDepthMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
        boolean prevCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        boolean prevPolyOffset = GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL);
        boolean cmR, cmG, cmB, cmA;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            ByteBuffer mask = stack.malloc(4);
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, mask);
            cmR = mask.get(0) != 0;
            cmG = mask.get(1) != 0;
            cmB = mask.get(2) != 0;
            cmA = mask.get(3) != 0;
        }

        mc.getMainRenderTarget().bindWrite(true);
        OculusStateGuard.ensureUnlockedForComposite();
        RenderSystem.getModelViewStack().pushMatrix();
        try {
            RenderSystem.getModelViewStack().set(capturedModelView);
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(capturedProjection, capturedSorting);
            RenderSystem.enableDepthTest();

            for (int i = 0; i < drawInstancesScratch.size(); i++) {
                ActiveInstance inst = drawInstancesScratch.get(i);
                double elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0;
                renderSummonInstance(mc, capturedCamPos, inst, (float) elapsed);
            }
            if (hasParticles || hasVictimFx) {
                combinedViewMat.set(capturedModelView).mul(capturedViewPose);
                renderWorldParticles(mc, capturedCamPos, combinedViewMat, nowNanos, hasVictimFx);
            }
        } finally {
            drawInstancesScratch.clear();
            RenderSystem.polygonOffset(0.0f, 0.0f);
            if (prevPolyOffset) RenderSystem.enablePolygonOffset();
            else RenderSystem.disablePolygonOffset();
            RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

            VertexBuffer.unbind();
            BufferUploader.invalidate();
            GlStateManager._glBindVertexArray(prevVao);
            GL30.glBindVertexArray(prevVao);
            if (prevVao != 0) {
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevElementBuf);
            }
            GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArrayBuf);

            int safeLogical0 = (prevLogicalTex0 > 0 && GL11.glIsTexture(prevLogicalTex0)) ? prevLogicalTex0 : 0;
            RenderSystem.setShaderTexture(0, safeLogical0);
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            int safeHw0 = (prevHwTex0 > 0 && GL11.glIsTexture(prevHwTex0)) ? prevHwTex0 : 0;
            GlStateManager._bindTexture(safeHw0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, safeHw0);
            GL33.glBindSampler(0, prevSampler0);
            GlStateManager._activeTexture(prevActiveTex);
            GL13.glActiveTexture(prevActiveTex);

            RenderSystem.colorMask(cmR, cmG, cmB, cmA);
            GL30.glColorMaski(0, cmR, cmG, cmB, cmA);
            if (prevDepthTest) RenderSystem.enableDepthTest();
            else RenderSystem.disableDepthTest();
            RenderSystem.depthFunc(prevDepthFunc);
            RenderSystem.depthMask(prevDepthMask);
            if (prevCull) RenderSystem.enableCull();
            else RenderSystem.disableCull();
            if (prevBlend) RenderSystem.enableBlend();
            else RenderSystem.disableBlend();
            GlStateManager._blendFuncSeparate(prevSrcRgb, prevDstRgb, prevSrcA, prevDstA);

            RenderSystem.getModelViewStack().popMatrix();
            RenderSystem.applyModelViewMatrix();
            RenderSystem.setProjectionMatrix(savedProjection, prevSorting);
            RenderSystem.setShader(() -> prevShader);
            GlStateManager._glUseProgram(prevProgram);
                    }
    }

    private void stepInstanceEmitters(ActiveInstance inst, double elapsedSec) {
        emitCtxInst = inst;
        emitCtxElapsed = elapsedSec;
        for (int i = 0; i < inst.emitters.size(); i++) {
            EmitterRuntime rt = inst.emitters.get(i);
            GunConfig.FxEmitter em = rt.emitter;
            emitCtxEm = em;
            double maxLife = Math.max(0.01, em.lifeMax);
            rt.schedule.advance(elapsedSec, maxLife, 256, emitBirthConsumer);
        }
        emitCtxInst = null;
        emitCtxEm = null;
    }

    private void onScheduledParticleBirth(double birthTime) {
        if (particleCount >= MAX_WORLD_PARTICLES) return;
        ActiveInstance inst = emitCtxInst;
        GunConfig.FxEmitter em = emitCtxEm;
        if (inst == null || em == null) return;
        float age = (float) Math.max(0.0, emitCtxElapsed - birthTime);
        float emitterAge = (float) Math.max(0.0, birthTime - em.delay);
        spawnWorldParticle(inst, em, age, emitterAge);
    }

    private static int acquireParticleTextureSlot(ResourceLocation resolvedTex) {
        Integer existing = PARTICLE_TEX_TO_SLOT.get(resolvedTex);
        if (existing != null) return existing;
        synchronized (SLOT_LOCK) {
            Integer again = PARTICLE_TEX_TO_SLOT.get(resolvedTex);
            if (again != null) return again;
            int slot = particleTexSlotCount;
            if (slot >= slotTextures.length) {
                int newCap = slotTextures.length * 2;
                slotTextures = Arrays.copyOf(slotTextures, newCap);
                int[] nextGlIds = Arrays.copyOf(slotFilteredGlIds, newCap);
                Arrays.fill(nextGlIds, slot, newCap, -1);
                slotFilteredGlIds = nextGlIds;
            }
            slotTextures[slot] = resolvedTex;
            PARTICLE_TEX_TO_SLOT.put(resolvedTex, slot);
            particleTexSlotCount = slot + 1;
            return slot;
        }
    }

    private void spawnWorldParticle(
            ActiveInstance inst,
            GunConfig.FxEmitter em,
            float initialAge,
            float emitterAge) {
        if (particleCount >= MAX_WORLD_PARTICLES) return;
        ResourceLocation tex = resolveClientTexture(KillFxDefinition.normalizeTexture(em.texture));
        if (tex == null) return;

        float life = lerpRand(em.lifeMin, em.lifeMax);
        if (life <= 0.004f || initialAge >= life) return;

        int texSlot = acquireParticleTextureSlot(tex);

        Vector3f localOffset = spawnOffsetScratch.set(0.0f, 0.0f, 0.0f);
        boolean hasOffset = em.locationMin != null || em.locationCurve != null || em.locationCurveEval != null;
        if (hasOffset) {
            for (int axis = 0; axis < 3; axis++) {
                float val = (em.locationMin != null && em.locationMax != null)
                        ? lerpRand(em.locationMin[axis], em.locationMax[axis]) : 0.0f;
                if (em.locationCurveEval != null) {
                    val += em.locationCurveEval.eval(emitterAge, axis, random.nextFloat());
                } else if (em.locationCurve != null) {
                    val += FxCurveMotion.value(em.locationCurve, emitterAge, axis + 1);
                }
                localOffset.setComponent(axis, val);
            }
            if (em.motionBasis != null) {
                em.motionBasis.transformDirection(localOffset);
            }
            rotateYawDegrees(localOffset, -inst.yawDegrees);
        }

        Vector3f velocity = spawnVelScratch.set(0.0f, 0.0f, 0.0f);
        if (em.velocityMin != null && em.velocityMax != null) {
            velocity.set(
                    lerpRand(em.velocityMin[0], em.velocityMax[0]),
                    lerpRand(em.velocityMin[1], em.velocityMax[1]),
                    lerpRand(em.velocityMin[2], em.velocityMax[2]));
            if (em.motionBasis != null) {
                em.motionBasis.transformDirection(velocity);
            }
            rotateYawDegrees(velocity, -inst.yawDegrees);
        } else if (em.velMin != 0.0f || em.velMax != 0.0f) {
            float speed = lerpRand(em.velMin, em.velMax);
            velocity.set(
                    (random.nextFloat() * 2.0f - 1.0f) * speed,
                    (random.nextFloat() * 2.0f - 1.0f) * speed,
                    (random.nextFloat() * 2.0f - 1.0f) * speed);
        }

        float accelX = 0.0f;
        float accelY = -em.gravity;
        float accelZ = 0.0f;
        if (em.worldAccelerationMin != null && em.worldAccelerationMax != null) {
            accelX += lerpRand(em.worldAccelerationMin[0], em.worldAccelerationMax[0]);
            accelY += lerpRand(em.worldAccelerationMin[1], em.worldAccelerationMax[1]);
            accelZ += lerpRand(em.worldAccelerationMin[2], em.worldAccelerationMax[2]);
        }

        float sizeMultInit = lerpRand(em.sizeMultiplierMin, em.sizeMultiplierMax);
        float size = lerpRand(em.sizeMin, em.sizeMax) * sizeMultInit;
        float sizeY = (em.sizeYMin >= 0.0f && em.sizeYMax >= 0.0f)
                ? lerpRand(em.sizeYMin, em.sizeYMax) * sizeMultInit : -1.0f;

        float seed = random.nextFloat();
        float cr = lerpRand(em.colorScaleMin[0], em.colorScaleMax[0]) * inst.colorScale[0];
        float cg = lerpRand(em.colorScaleMin[1], em.colorScaleMax[1]) * inst.colorScale[1];
        float cb = lerpRand(em.colorScaleMin[2], em.colorScaleMax[2]) * inst.colorScale[2];
        if (em.colorSpawnCurveEval != null) {
            cr = em.colorSpawnCurveEval.eval(emitterAge, 0, seed) * em.colorScaleMin[0] * inst.colorScale[0];
            cg = em.colorSpawnCurveEval.eval(emitterAge, 1, seed) * em.colorScaleMin[1] * inst.colorScale[1];
            cb = em.colorSpawnCurveEval.eval(emitterAge, 2, seed) * em.colorScaleMin[2] * inst.colorScale[2];
        }

        float rot0 = lerpRand(em.rotationMin, em.rotationMax) * TWO_PI;
        float spin = Float.isNaN(em.rotationRateMin)
                ? (em.spinMax > 0.0f ? (random.nextFloat() * 2.0f - 1.0f) * em.spinMax : 0.0f)
                : lerpRand(em.rotationRateMin, Float.isNaN(em.rotationRateMax) ? em.rotationRateMin : em.rotationRateMax) * TWO_PI;

        int totalFrames = Math.max(1, em.subCols * em.subRows);
        int randFrame = em.subRandom ? random.nextInt(totalFrames) : 0;

        int idx = particleCount++;
        pEmitter[idx] = em;
        pTexSlot[idx] = texSlot;
        pAdditive[idx] = (byte) (!"alpha".equalsIgnoreCase(em.blend) ? 1 : 0);
        px[idx] = inst.x + localOffset.x;
        py[idx] = inst.particleBaseY + localOffset.y;
        pz[idx] = inst.z + localOffset.z;
        if (em.attractor != null) {
            GunConfig.FxAttractor attr = em.attractor;
            Vector3f attrOff = spawnOffsetScratch.set(attr.offset[0], attr.offset[1], attr.offset[2]);
            rotateYawDegrees(attrOff, -inst.yawDegrees);
            pHasAttr[idx] = 1;
            pAttrX[idx] = inst.x + attrOff.x;
            pAttrY[idx] = inst.particleBaseY + attrOff.y;
            pAttrZ[idx] = inst.z + attrOff.z;
        } else {
            pHasAttr[idx] = 0;
        }
        pvx[idx] = velocity.x;
        pvy[idx] = velocity.y;
        pvz[idx] = velocity.z;
        pax[idx] = accelX;
        pay[idx] = accelY;
        paz[idx] = accelZ;
        pAge[idx] = 0.0f;
        pLife[idx] = life;
        pSize[idx] = size;
        pSizeY[idx] = sizeY;
        pAspect[idx] = em.aspect;
        pColorR[idx] = cr;
        pColorG[idx] = cg;
        pColorB[idx] = cb;
        pAlphaMult[idx] = em.alphaMultiplier;
        pRot[idx] = rot0;
        pSpin[idx] = spin;
        pSeed[idx] = seed;
        pAlphaSeed[idx] = random.nextFloat();
        pRandFrame[idx] = randFrame;

        if (initialAge > 0.0f) {
            advanceParticleAt(idx, initialAge);
            if (pAge[idx] >= pLife[idx]) {
                pEmitter[idx] = null;
                particleCount--;
            }
        }
    }

    private void stepParticles(float dt) {
        if (dt <= 0.0f) return;
        int i = 0;
        while (i < particleCount) {
            advanceParticleAt(i, dt);
            if (pAge[i] >= pLife[i]) {
                int last = --particleCount;
                if (i != last) {
                    copyParticleSlot(last, i);
                }
                pEmitter[last] = null;
            } else {
                i++;
            }
        }
    }

    private void copyParticleSlot(int src, int dst) {
        pEmitter[dst] = pEmitter[src];
        pTexSlot[dst] = pTexSlot[src];
        pAdditive[dst] = pAdditive[src];
        px[dst] = px[src];
        py[dst] = py[src];
        pz[dst] = pz[src];
        pHasAttr[dst] = pHasAttr[src];
        pAttrX[dst] = pAttrX[src];
        pAttrY[dst] = pAttrY[src];
        pAttrZ[dst] = pAttrZ[src];
        pvx[dst] = pvx[src];
        pvy[dst] = pvy[src];
        pvz[dst] = pvz[src];
        pax[dst] = pax[src];
        pay[dst] = pay[src];
        paz[dst] = paz[src];
        pAge[dst] = pAge[src];
        pLife[dst] = pLife[src];
        pSize[dst] = pSize[src];
        pSizeY[dst] = pSizeY[src];
        pAspect[dst] = pAspect[src];
        pColorR[dst] = pColorR[src];
        pColorG[dst] = pColorG[src];
        pColorB[dst] = pColorB[src];
        pAlphaMult[dst] = pAlphaMult[src];
        pRot[dst] = pRot[src];
        pSpin[dst] = pSpin[src];
        pSeed[dst] = pSeed[src];
        pAlphaSeed[dst] = pAlphaSeed[src];
        pRandFrame[dst] = pRandFrame[src];
    }

    private void advanceParticleAt(int i, float dt) {
        GunConfig.FxEmitter em = pEmitter[i];
        float age = pAge[i] + dt;
        pAge[i] = age;
        float t = clamp(age / pLife[i], 0.0f, 1.0f);
        float vx = pvx[i], vy = pvy[i], vz = pvz[i];
        float ax = pax[i], ay = pay[i], az = paz[i];
        if (pHasAttr[i] != 0 && em.attractor != null) {
            GunConfig.FxAttractor attr = em.attractor;
            double dx = pAttrX[i] - px[i];
            double dy = pAttrY[i] - py[i];
            double dz = pAttrZ[i] - pz[i];
            double distSq = dx * dx + dy * dy + dz * dz;
            double dist = Math.sqrt(distSq);
            if (attr.killRadius > 0.0f && dist <= attr.killRadius) {
                pAge[i] = pLife[i];
                return;
            }
            if (dist > 1e-4 && (attr.radius <= 0.0f || dist <= attr.radius)) {
                float strength = attr.strength;
                if (attr.strengthCurve != null) {
                    strength *= attr.strengthCurve.eval(t, 0, pSeed[i]);
                }
                float falloffMul = 1.0f;
                if ("linear".equals(attr.falloff) && attr.radius > 0.0f) {
                    falloffMul = Math.max(0.0f, 1.0f - (float) (dist / attr.radius));
                } else if ("inverse".equals(attr.falloff)) {
                    falloffMul = (float) (1.0 / Math.max(0.25, dist));
                } else if ("inverse_sq".equals(attr.falloff)) {
                    falloffMul = (float) (1.0 / Math.max(0.25, distSq));
                }
                double inv = (strength * falloffMul) / dist;
                ax += (float) (dx * inv);
                ay += (float) (dy * inv);
                az += (float) (dz * inv);
            }
        }
        if (em.drag > 0.0f || em.dragCurveEval != null) {
            float drag = em.dragCurveEval != null
                    ? Math.max(0.0f, (em.drag > 0.0f ? em.drag : 1.0f) * em.dragCurveEval.eval(t, 0, pSeed[i]))
                    : em.drag;
            float damp = (float) Math.exp(-drag * dt);
            vx = (vx + ax * dt) * damp;
            vy = (vy + ay * dt) * damp;
            vz = (vz + az * dt) * damp;
            px[i] += vx * dt;
            py[i] += vy * dt;
            pz[i] += vz * dt;
        } else {
            vx += ax * dt;
            vy += ay * dt;
            vz += az * dt;
            px[i] += (vx - 0.5f * ax * dt) * dt;
            py[i] += (vy - 0.5f * ay * dt) * dt;
            pz[i] += (vz - 0.5f * az * dt) * dt;
        }
        pvx[i] = vx;
        pvy[i] = vy;
        pvz[i] = vz;
    }

    private void renderSummonInstance(
            Minecraft mc,
            Vec3 camPos,
            ActiveInstance inst,
            float elapsed) {
        KillFxDefinition.SummonModelConfig cfg = inst.def.summonModel;
        SummonGeoModel geo = inst.geoFuture != null ? inst.geoFuture.getNow(null) : null;
        if (cfg == null || geo == null || geo.allBones.isEmpty() || elapsed < 0.0f || elapsed >= cfg.durationSec) {
            return;
        }

        ShaderInstance shader = summonShader;
        if (shader == null) return;

        float fadeIn = Math.min(0.18f, cfg.durationSec * 0.15f);
        float fadeOut = Math.min(0.40f, cfg.durationSec * 0.25f);
        float aIn = fadeIn > 0.0f ? clamp(elapsed / fadeIn, 0.0f, 1.0f) : 1.0f;
        float aOut = fadeOut > 0.0f ? clamp((cfg.durationSec - elapsed) / fadeOut, 0.0f, 1.0f) : 1.0f;
        float alpha = Math.min(aIn, aOut);
        if (alpha <= 0.01f) return;

        BlockPos lightPos = BlockPos.containing(inst.x, inst.y + 0.5, inst.z);
        int maxLight = 15;
        if (mc.level != null) {
            int worldLight = LevelRenderer.getLightColor(mc.level, lightPos);
            int blockL = LightTexture.block(worldLight);
            int effSkyL = Math.max(0, LightTexture.sky(worldLight) - mc.level.getSkyDarken());
            maxLight = Math.max(blockL, effSkyL);
        }
        float worldBright = clamp(0.58f + 0.42f * (maxLight / 15.0f), 0.58f, 1.0f);

        BedrockAnimationClip animClip = inst.animFuture != null ? inst.animFuture.getNow(null) : null;
        float animTime = animClip != null
                ? (animClip.loop && animClip.length > 0.0f ? (elapsed % animClip.length) : Math.min(elapsed, animClip.length))
                : elapsed;

        summonRootPose.set(capturedViewPose);
        summonRootPose.translate((float) (inst.x - camPos.x), (float) (inst.y - camPos.y), (float) (inst.z - camPos.z));
        if (cfg.faceKiller) {
            summonRootPose.rotateY(-inst.yawDegrees * DEG_TO_RAD);
        }
        summonRootPose.scale(cfg.scale, cfg.scale, cfg.scale);
        // SummonVboMesh bakes vertices in Y-down Entity space; 180 deg around Z aligns back to world +Y up.
        summonRootPose.rotateZ(180.0f * DEG_TO_RAD);

        int boneCount = geo.allBones.size();
        ensureEvalScratch(boneCount);
        boolean anyBase = false;
        boolean anyAdditive = false;

        for (int i = 0; i < boneCount; i++) {
            GeoBone bone = geo.allBones.get(i);
            if (bone.parentIndex >= 0 && !evalVisScratch[bone.parentIndex]) {
                evalVisScratch[i] = false;
                continue;
            }
            evalPosOffset[0] = 0.0f; evalPosOffset[1] = 0.0f; evalPosOffset[2] = 0.0f;
            evalRotDeg[0] = 0.0f; evalRotDeg[1] = 0.0f; evalRotDeg[2] = 0.0f;
            evalAnimScale[0] = 1.0f; evalAnimScale[1] = 1.0f; evalAnimScale[2] = 1.0f;
            if (animClip != null) {
                BoneAnimChannels ch = animClip.bones.get(bone.name);
                if (ch != null) {
                    if (ch.position != null) ch.position.evaluate(animTime, evalPosOffset);
                    if (ch.rotation != null) ch.rotation.evaluate(animTime, evalRotDeg);
                    if (ch.scale != null) ch.scale.evaluate(animTime, evalAnimScale);
                }
            }

            float sx = bone.restScale[0] * evalAnimScale[0];
            float sy = bone.restScale[1] * evalAnimScale[1];
            float sz = bone.restScale[2] * evalAnimScale[2];
            if (Math.abs(sx) < 1e-5f || Math.abs(sy) < 1e-5f || Math.abs(sz) < 1e-5f) {
                evalVisScratch[i] = false;
                continue;
            }
            evalVisScratch[i] = true;

            Matrix4f parentMat = bone.parentIndex >= 0 ? evalPoseScratch[bone.parentIndex] : summonRootPose;
            Matrix4f m = evalPoseScratch[i].set(parentMat);
            m.translate(
                    bone.relPivotYDown[0] + evalPosOffset[0] / 16.0f,
                    bone.relPivotYDown[1] - evalPosOffset[1] / 16.0f,
                    bone.relPivotYDown[2] + evalPosOffset[2] / 16.0f);
            float rx = bone.restRotRad[0] + evalRotDeg[0] * DEG_TO_RAD;
            float ry = bone.restRotRad[1] + evalRotDeg[1] * DEG_TO_RAD;
            float rz = bone.restRotRad[2] + evalRotDeg[2] * DEG_TO_RAD;
            if (rz != 0.0f) m.rotateZ(rz);
            if (ry != 0.0f) m.rotateY(ry);
            if (rx != 0.0f) m.rotateX(rx);
            if (sx != 1.0f || sy != 1.0f || sz != 1.0f) {
                m.scale(sx, sy, sz);
            }

            if (bone.vboMesh != null) {
                bone.vboMesh.ensureUploaded();
                if (bone.additiveOnly) anyAdditive = true;
                else anyBase = true;
            }
        }

        if (!anyBase && !anyAdditive) return;

        // Hue-preserving HDR normalization for variant colorScale (maxC > 1 ? c / maxC : c).
        float cs0 = Math.max(0.0f, inst.colorScale[0]);
        float cs1 = Math.max(0.0f, inst.colorScale[1]);
        float cs2 = Math.max(0.0f, inst.colorScale[2]);
        float maxCs = Math.max(cs0, Math.max(cs1, cs2));
        if (maxCs > 1.0f) {
            cs0 /= maxCs;
            cs1 /= maxCs;
            cs2 /= maxCs;
        }

        float baseR = clamp((inst.tintBaseWithColorScale ? cs0 : 1.0f) * worldBright, 0.0f, 1.0f);
        float baseG = clamp((inst.tintBaseWithColorScale ? cs1 : 1.0f) * worldBright, 0.0f, 1.0f);
        float baseB = clamp((inst.tintBaseWithColorScale ? cs2 : 1.0f) * worldBright, 0.0f, 1.0f);

        TextureManager tm = mc.getTextureManager();
        boolean hasOverrides = !cfg.bones.isEmpty();

        if (hasOverrides) {
            // 3-pass explicit volumetric order: opaque(0) -> alpha_blend(1) -> additive(2).
            renderSummonOverridePass(tm, shader, geo, boneCount, cfg, inst, elapsed, alpha,
                    worldBright, cs0, cs1, cs2, maxCs, 0, false);
            renderSummonOverridePass(tm, shader, geo, boneCount, cfg, inst, elapsed, alpha,
                    worldBright, cs0, cs1, cs2, maxCs, 1, false);
            renderSummonOverridePass(tm, shader, geo, boneCount, cfg, inst, elapsed, alpha,
                    worldBright, cs0, cs1, cs2, maxCs, 2, false);
        } else {
            // Pass 1: Base lit mesh (uLitMix = 1.0f; skipped for additiveOnly energy bones).
            if (inst.baseTex != null && anyBase) {
                int baseGlId = tm.getTexture(inst.baseTex).getId();
                if (alpha < 0.99f) {
                    // Depth pre-pass so fading 3D models never bleed internal backfaces.
                    drawSummonBatch(
                            shader, geo, boneCount, baseGlId,
                            1.0f, 1.0f, 1.0f, 1.0f,
                            1.0f,
                            false, true, 0, false,
                            SummonBoneFilter.BASE_ONLY, elapsed, cfg);
                    drawSummonBatch(
                            shader, geo, boneCount, baseGlId,
                            baseR, baseG, baseB, alpha,
                            1.0f,
                            true, false, 1, false,
                            SummonBoneFilter.BASE_ONLY, elapsed, cfg);
                } else {
                    drawSummonBatch(
                            shader, geo, boneCount, baseGlId,
                            baseR, baseG, baseB, 1.0f,
                            1.0f,
                            true, true, 0, false,
                            SummonBoneFilter.BASE_ONLY, elapsed, cfg);
                }
            }

            // Pass 2: Additive emissive overlay + additiveOnly energy bones (uLitMix = 0.0f).
            float emHdrBoost = maxCs > 1.0f ? Math.min(2.5f, maxCs) : 1.0f;
            float emR = cs0 * emHdrBoost;
            float emG = cs1 * emHdrBoost;
            float emB = cs2 * emHdrBoost;
            if (inst.emissiveTex != null) {
                int emGlId = tm.getTexture(inst.emissiveTex).getId();
                drawSummonBatch(
                        shader, geo, boneCount, emGlId,
                        emR, emG, emB, alpha,
                        0.0f,
                        true, false, 2, true,
                        SummonBoneFilter.ALL_VISIBLE, elapsed, cfg);
            } else if (anyAdditive && inst.baseTex != null) {
                int baseGlId = tm.getTexture(inst.baseTex).getId();
                drawSummonBatch(
                        shader, geo, boneCount, baseGlId,
                        emR, emG, emB, alpha,
                        0.0f,
                        true, false, 2, true,
                        SummonBoneFilter.ADDITIVE_ONLY, elapsed, cfg);
            }
        }

        // Optional HDR Bloom pass for volumetric glowing summon meshes.
        if (cfg.bloom.enabled && cfg.bloom.intensity > 0.0f
                && com.example.taczmeshloader.render.FxDiagnostics.bloomEnabled()
                && BloomPostProcessor.currentFrameId() != 0) {
            int winW = mc.getWindow().getWidth();
            int winH = mc.getWindow().getHeight();
            int restoreFbo = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            var bloomRt = BloomPostProcessor.beginEmissivePass(winW, winH, restoreFbo);
            if (bloomRt != null) {
                try {
                    if (hasOverrides) {
                        renderSummonOverridePass(tm, shader, geo, boneCount, cfg, inst, elapsed, alpha,
                                worldBright, cs0, cs1, cs2, maxCs, 2, true);
                        renderSummonOverridePass(tm, shader, geo, boneCount, cfg, inst, elapsed, alpha,
                                worldBright, cs0, cs1, cs2, maxCs, 1, true);
                    } else if (inst.emissiveTex != null) {
                        drawSummonBatch(shader, geo, boneCount, tm.getTexture(inst.emissiveTex).getId(),
                                cs0 * cfg.hdrEmissiveScale, cs1 * cfg.hdrEmissiveScale, cs2 * cfg.hdrEmissiveScale, alpha,
                                0.0f, true, false, 2, true, SummonBoneFilter.ALL_VISIBLE, elapsed, cfg);
                    } else if (anyAdditive && inst.baseTex != null) {
                        drawSummonBatch(shader, geo, boneCount, tm.getTexture(inst.baseTex).getId(),
                                cs0 * cfg.hdrEmissiveScale, cs1 * cfg.hdrEmissiveScale, cs2 * cfg.hdrEmissiveScale, alpha,
                                0.0f, true, false, 2, true, SummonBoneFilter.ADDITIVE_ONLY, elapsed, cfg);
                    }
                } finally {
                    BloomPostProcessor.endEmissivePass(restoreFbo, winW, winH, cfg.bloom.intensity);
                }
            }
        }

        // Optional world-space gravitational distortion lensing quad routed through FxSceneCapture.
        if (cfg.distortion.enabled && cfg.distortion.strength > 0.0f && distortionShader != null) {
            renderSummonDistortion(mc, geo, boneCount, cfg, elapsed, alpha);
        }
    }

    private void renderSummonDistortion(
            Minecraft mc,
            SummonGeoModel geo,
            int boneCount,
            KillFxDefinition.SummonModelConfig cfg,
            float elapsed,
            float alpha) {
        ShaderInstance dShader = distortionShader;
        if (dShader == null) return;
        int winW = mc.getWindow().getWidth();
        int winH = mc.getWindow().getHeight();
        if (winW <= 0 || winH <= 0) return;

        // Locate optional target bone matrix; otherwise default to summon center.
        Matrix4f anchor = summonRootPose;
        if (!cfg.distortion.bone.isEmpty()) {
            for (int i = 0; i < boneCount; i++) {
                if (evalVisScratch[i] && cfg.distortion.bone.equals(geo.allBones.get(i).name)) {
                    anchor = evalPoseScratch[i];
                    break;
                }
            }
        }
        boneDrawMvPose.set(capturedModelView).mul(anchor);
        float cx = boneDrawMvPose.m30();
        float cy = boneDrawMvPose.m31();
        float cz = boneDrawMvPose.m32();
        float halfSize = Math.max(0.4f, cfg.distortion.radiusPx / 16.0f) * cfg.scale;

        com.example.taczmeshloader.render.FxSceneCapture.requireSceneColorThisFrame();
        if (!com.example.taczmeshloader.render.FxSceneCapture.beginFrame(winW, winH)) {
            return;
        }
        boolean ended = false;
        try {
            if (!com.example.taczmeshloader.render.FxSceneCapture.beginDistortion()) {
                return;
            }
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE,
                    GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);

            dShader.safeGetUniform("ProjMat").set(capturedProjection);
            dShader.safeGetUniform("ModelViewMat").set(IDENTITY_MAT4);
            Uniform uStr = dShader.getUniform("uDistortStrength");
            if (uStr != null) uStr.set(cfg.distortion.strength * 24.0f * alpha);
            Uniform uFall = dShader.getUniform("uDistortFalloff");
            if (uFall != null) uFall.set(cfg.distortion.falloff);
            Uniform uTime = dShader.getUniform("uTime");
            if (uTime != null) uTime.set(elapsed);
            Uniform uSpd = dShader.getUniform("uSpeed");
            if (uSpd != null) uSpd.set(cfg.distortion.speed);
            RenderSystem.setShader(() -> dShader);
            dShader.apply();

            var mvStack = RenderSystem.getModelViewStack();
            mvStack.pushMatrix();
            mvStack.identity();
            RenderSystem.applyModelViewMatrix();
            try {
                BufferBuilder bb = com.mojang.blaze3d.vertex.Tesselator.getInstance().begin(
                        VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
                bb.addVertex(cx - halfSize, cy - halfSize, cz).setUv(0.0f, 0.0f);
                bb.addVertex(cx + halfSize, cy - halfSize, cz).setUv(1.0f, 0.0f);
                bb.addVertex(cx + halfSize, cy + halfSize, cz).setUv(1.0f, 1.0f);
                bb.addVertex(cx - halfSize, cy + halfSize, cz).setUv(0.0f, 1.0f);
                BufferUploader.draw(bb.buildOrThrow());
            } finally {
                VertexBuffer.unbind();
                mvStack.popMatrix();
                RenderSystem.applyModelViewMatrix();
                dShader.clear();
            }

            com.example.taczmeshloader.render.FxSceneCapture.compositeDistortion();
            com.example.taczmeshloader.render.FxSceneCapture.endFrame();
            ended = true;
        } finally {
            if (!ended) {
                com.example.taczmeshloader.render.FxSceneCapture.endFrame();
            }
        }
    }

    private void renderSummonOverridePass(
            TextureManager tm,
            ShaderInstance shader,
            SummonGeoModel geo,
            int boneCount,
            KillFxDefinition.SummonModelConfig cfg,
            ActiveInstance inst,
            float elapsed,
            float alpha,
            float worldBright,
            float cs0, float cs1, float cs2, float maxCs,
            int targetBlend, // 0=opaque, 1=alpha_blend, 2=additive
            boolean bloomOnly) {
        Uniform mvUniform = shader.getUniform("ModelViewMat");
        for (int i = 0; i < boneCount; i++) {
            if (!evalVisScratch[i]) continue;
            GeoBone bone = geo.allBones.get(i);
            if (bone.vboMesh == null || bone.vboMesh.vbo == null || bone.vboMesh.vbo.isInvalid()) continue;
            KillFxDefinition.SummonBoneOverride ov = cfg.bones.get(bone.name);
            int boneBlend;
            if (ov != null && !ov.blend.isEmpty()) {
                boneBlend = "additive".equals(ov.blend) ? 2 : ("alpha_blend".equals(ov.blend) ? 1 : 0);
            } else {
                boneBlend = bone.additiveOnly ? 2 : 0;
            }
            if (boneBlend != targetBlend) continue;
            if (bloomOnly && (ov == null || !ov.bloom)) continue;

            ResourceLocation texLoc = (ov != null && ov.texture != null)
                    ? ov.texture
                    : (boneBlend == 2 && inst.emissiveTex != null ? inst.emissiveTex : inst.baseTex);
            if (texLoc == null) continue;
            int texGlId = tm.getTexture(texLoc).getId();
            boolean emissive = (ov != null ? ov.emissive : boneBlend == 2);
            boolean depthWrite = !bloomOnly && (ov != null && ov.depthWrite != null
                    ? ov.depthWrite : (boneBlend == 0 && alpha >= 0.99f));
            float litMix = emissive ? 0.0f : 1.0f;
            float hdrScale = ov != null ? ov.hdrEmissiveScale : cfg.hdrEmissiveScale;
            float emBoost = maxCs > 1.0f ? Math.min(2.5f, maxCs) : 1.0f;
            float mr = emissive ? cs0 * emBoost : clamp((inst.tintBaseWithColorScale ? cs0 : 1.0f) * worldBright, 0.0f, 1.0f);
            float mg = emissive ? cs1 * emBoost : clamp((inst.tintBaseWithColorScale ? cs1 : 1.0f) * worldBright, 0.0f, 1.0f);
            float mb = emissive ? cs2 * emBoost : clamp((inst.tintBaseWithColorScale ? cs2 : 1.0f) * worldBright, 0.0f, 1.0f);
            float ma = (boneBlend == 0 && alpha >= 0.99f) ? 1.0f : alpha;

            RenderSystem.setShaderTexture(0, texGlId);
            shader.setSampler("Sampler0", texGlId);
            shader.safeGetUniform("ProjMat").set(capturedProjection);
            shader.safeGetUniform("ModelViewMat").set(IDENTITY_MAT4);
            shader.safeGetUniform("ColorModulator").set(mr, mg, mb, ma);
            shader.safeGetUniform("uLitMix").set(litMix);
            applySummonExtUniforms(shader, elapsed,
                    ov != null ? ov.uvScrollU : 0.0f,
                    ov != null ? ov.uvScrollV : 0.0f,
                    ov != null ? ov.twistScale : 0.0f,
                    ov != null ? ov.twistAxis : 1,
                    ov != null ? ov.twistSpeed : 0.0f,
                    hdrScale,
                    ov != null ? ov.fresnelColor : cfg.fresnelColor,
                    ov != null ? ov.fresnelIntensity : cfg.fresnelIntensity,
                    ov != null ? ov.fresnelPower : cfg.fresnelPower);
            applySummonMsUniforms(tm, shader, ov, worldBright, texGlId, elapsed, cfg.durationSec, depthWrite);
            shader.apply();

            OculusStateGuard.ensureUnlockedForComposite();
            RenderSystem.colorMask(true, true, true, true);
            GL30.glColorMaski(0, true, true, true, true);
            RenderSystem.depthMask(depthWrite);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            boolean pmaAlpha = ov != null && ov.vfxProfile.enabled && ov.vfxProfile.premultiplyAlpha;
            if (boneBlend == 0 && ma >= 0.99f) {
                RenderSystem.disableBlend();
            } else if (boneBlend == 2) {
                RenderSystem.enableBlend();
                RenderSystem.blendFuncSeparate(
                        GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE,
                        GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            } else {
                RenderSystem.enableBlend();
                RenderSystem.blendFuncSeparate(
                        pmaAlpha ? GlStateManager.SourceFactor.ONE : GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                        GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }
            if (boneBlend == 2) {
                RenderSystem.enablePolygonOffset();
                RenderSystem.polygonOffset(-0.5f, -0.5f);
            } else {
                RenderSystem.polygonOffset(0.0f, 0.0f);
                RenderSystem.disablePolygonOffset();
            }
            GlStateManager._activeTexture(GL13.GL_TEXTURE0);
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            GL33.glBindSampler(0, 0);
            GlStateManager._bindTexture(texGlId);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texGlId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);

            try {
                boneDrawMvPose.set(capturedModelView).mul(evalPoseScratch[i]);
                if (mvUniform != null) {
                    mvUniform.set(boneDrawMvPose);
                    mvUniform.upload();
                    bone.vboMesh.vbo.bind();
                    bone.vboMesh.vbo.draw();
                } else {
                    bone.vboMesh.vbo.bind();
                    bone.vboMesh.vbo.drawWithShader(boneDrawMvPose, capturedProjection, shader);
                }
            } finally {
                VertexBuffer.unbind();
                shader.clear();
            }
        }
    }

    private static void applySummonExtUniforms(
            ShaderInstance shader, float elapsed,
            float scrollU, float scrollV,
            float twistScale, int twistAxis, float twistSpeed,
            float hdrScale, float[] rimColor, float rimIntensity, float rimPower) {
        Uniform uTime = shader.getUniform("uTime");
        if (uTime != null) uTime.set(elapsed);
        Uniform uScroll = shader.getUniform("uUvScroll");
        if (uScroll != null) uScroll.set(scrollU, scrollV, 0.0f, 0.0f);
        Uniform uTwist = shader.getUniform("uTwist");
        if (uTwist != null) uTwist.set(twistScale, (float) twistAxis, twistSpeed, 0.0f);
        Uniform uHdr = shader.getUniform("uHdrScale");
        if (uHdr != null) uHdr.set(hdrScale);
        Uniform uRim = shader.getUniform("uFresnelRim");
        if (uRim != null) uRim.set(rimColor[0], rimColor[1], rimColor[2], rimIntensity);
        Uniform uRimPow = shader.getUniform("uFresnelPower");
        if (uRimPow != null) uRimPow.set(rimPower);
    }

    private static void bindKillFxAuxSampler(
            TextureManager tm, ShaderInstance shader, int unit, String samplerName,
            @Nullable ResourceLocation texLoc, int fallbackGlId) {
        int id = texLoc != null ? tm.getTexture(texLoc).getId() : fallbackGlId;
        if (texLoc != null && id > 0) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
            GL33.glBindSampler(unit, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        }
        RenderSystem.setShaderTexture(unit, id);
        shader.setSampler(samplerName, id);
    }

    private static void applySummonMsUniforms(
            TextureManager tm, ShaderInstance shader,
            @Nullable KillFxDefinition.SummonBoneOverride ov, float worldBright, int fallbackTexGlId,
            float elapsed, float durationSec, boolean depthWrite) {
        boolean hasTwist = ov != null && ov.twistTex != null;
        int twistTexId = hasTwist ? tm.getTexture(ov.twistTex).getId() : fallbackTexGlId;
        if (hasTwist && twistTexId > 0) {
            GL13.glActiveTexture(GL13.GL_TEXTURE1);
            GL33.glBindSampler(1, 0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, twistTexId);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        }
        RenderSystem.setShaderTexture(1, twistTexId);
        shader.setSampler("Sampler1", twistTexId);

        Minecraft mc = Minecraft.getInstance();
        float softFade = ov != null ? ov.softParticleFade : 0.0f;
        int depthTexId = 0;
        if (softFade > 1e-4f) {
            depthTexId = com.example.taczmeshloader.render.FxSceneCapture.depthTexture();
            if (depthTexId <= 0 && !depthWrite && mc != null && mc.getMainRenderTarget() != null) {
                depthTexId = mc.getMainRenderTarget().getDepthTextureId();
            }
            if (depthTexId > 0) {
                RenderSystem.setShaderTexture(2, depthTexId);
                shader.setSampler("Sampler2", depthTexId);
            }
        }
        boolean hasMask = ov != null && ov.maskTex != null;
        boolean hasDissolve = ov != null && ov.dissolveTex != null;
        boolean hasWave = ov != null && ov.waveTex != null;
        boolean hasMv = ov != null && ov.motionVectorTex != null;
        bindKillFxAuxSampler(tm, shader, 3, "Sampler3", hasMask ? ov.maskTex : null, fallbackTexGlId);
        bindKillFxAuxSampler(tm, shader, 4, "Sampler4", hasDissolve ? ov.dissolveTex : null, fallbackTexGlId);
        bindKillFxAuxSampler(tm, shader, 5, "Sampler5", hasWave ? ov.waveTex : null, fallbackTexGlId);
        bindKillFxAuxSampler(tm, shader, 6, "Sampler6", hasMv ? ov.motionVectorTex : null, fallbackTexGlId);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);

        boolean onePass = ov != null && ov.vfxProfile.enabled && ov.vfxProfile.onePassLinearHdr;
        boolean toneAces = (ov == null || ov.toneMappingAces);
        if (onePass) {
            int colorFmt = com.example.taczmeshloader.engine.material.TonePipelineContract.queryBoundColorAttachmentFormat();
            var mode = com.example.taczmeshloader.engine.material.TonePipelineContract.resolve(
                    true, OculusStateGuard.isShaderPipelineLoaded(), colorFmt);
            toneAces = (mode == com.example.taczmeshloader.engine.material.TonePipelineContract.Mode.LEGACY_DEFAULT);
        }

        Uniform uMainT = shader.getUniform("uMainTiling");
        if (uMainT != null) {
            uMainT.set(ov != null ? ov.mainTileX : 1.0f, ov != null ? ov.mainTileY : 1.0f, 0.0f, 0.0f);
        }
        Uniform uTwistUv = shader.getUniform("uTwistUv");
        if (uTwistUv != null) {
            uTwistUv.set(
                    ov != null ? ov.twistUvScaleX : 0.0f,
                    ov != null ? ov.twistUvScaleY : 0.0f,
                    ov != null ? ov.twistTileX : 1.0f,
                    ov != null ? ov.twistTileY : 1.0f);
        }
        Uniform uScrollMt = shader.getUniform("uUvScrollMt");
        if (uScrollMt != null) {
            uScrollMt.set(
                    ov != null ? ov.scrollMtMainU : 0.0f,
                    ov != null ? ov.scrollMtMainV : 0.0f,
                    ov != null ? ov.scrollMtTwistU : 0.0f,
                    ov != null ? ov.scrollMtTwistV : 0.0f);
        }
        Uniform uMs = shader.getUniform("uMsParams");
        if (uMs != null) {
            uMs.set(
                    hasTwist ? 1.0f : 0.0f,
                    ov != null ? ov.todLight : 0.0f,
                    depthTexId > 0 ? softFade : 0.0f,
                    toneAces ? 1.0f : 0.0f);
        }
        Uniform uRf = shader.getUniform("uRevFresnel");
        if (uRf != null) {
            uRf.set(
                    ov != null && ov.revFresnelEnabled ? 1.0f : 0.0f,
                    ov != null ? ov.revFresnelValue : 1.0f,
                    ov != null ? ov.revFresnelPower : 1.0f,
                    ov != null ? ov.revFresnelIntensity : 1.0f);
        }
        Uniform uVp = shader.getUniform("uViewport");
        if (uVp != null && mc != null && mc.getWindow() != null) {
            uVp.set((float) Math.max(1, mc.getWindow().getWidth()), (float) Math.max(1, mc.getWindow().getHeight()));
        }
        Uniform uNf = shader.getUniform("uNearFar");
        if (uNf != null && mc != null && mc.gameRenderer != null) {
            float farP = Math.max(16.0f, mc.gameRenderer.getDepthFar());
            uNf.set(0.05f, farP);
        }
        Uniform uTod = shader.getUniform("uTodLuma");
        if (uTod != null) {
            uTod.set(clamp(worldBright, 0.3f, 1.0f));
        }

        Uniform uVfxF = shader.getUniform("uVfxFlags");
        if (uVfxF != null) {
            uVfxF.set(hasMask ? 1.0f : 0.0f, hasDissolve ? 1.0f : 0.0f, hasWave ? 1.0f : 0.0f, hasMv ? 1.0f : 0.0f);
        }
        Uniform uFb = shader.getUniform("uFlipbook");
        if (uFb != null) {
            boolean useFb = ov != null && ov.vfxProfile.enabled
                    && (ov.vfxProfile.flipbookCols > 1 || ov.vfxProfile.flipbookRows > 1);
            uFb.set(
                    useFb ? (float) ov.vfxProfile.flipbookCols : 1.0f,
                    useFb ? (float) ov.vfxProfile.flipbookRows : 1.0f,
                    useFb ? ov.vfxProfile.flipbookFps : 0.0f,
                    ov != null ? ov.motionVectorStrength : 0.08f);
        }
        Uniform uDw = shader.getUniform("uDissolveWave");
        if (uDw != null) {
            float dissolveProg = 0.0f;
            if (ov != null && hasDissolve) {
                dissolveProg = ov.dissolveAutoProgress
                        ? clamp(elapsed / Math.max(0.05f, durationSec), 0.0f, 1.0f)
                        : ov.dissolveThreshold;
            }
            uDw.set(
                    dissolveProg,
                    ov != null ? ov.dissolveEdgeWidth : 0.08f,
                    ov != null ? ov.waveStrength : 0.05f,
                    ov != null ? ov.waveScrollU : 0.0f);
        }
        Uniform uVm = shader.getUniform("uVfxMode");
        if (uVm != null) {
            boolean pma = ov != null && ov.vfxProfile.enabled && ov.vfxProfile.premultiplyAlpha;
            uVm.set(
                    pma ? 1.0f : 0.0f,
                    onePass ? 1.0f : 0.0f,
                    0.0f,
                    ov != null ? ov.dissolveEdgeIntensity : 1.5f);
        }
        Uniform uDc = shader.getUniform("uDissolveColor");
        if (uDc != null) {
            float[] ec = ov != null ? ov.dissolveEdgeColor : null;
            uDc.set(
                    ec != null ? ec[0] : 1.0f,
                    ec != null ? ec[1] : 1.0f,
                    ec != null ? ec[2] : 1.0f,
                    ov != null ? ov.waveScrollV : 0.0f);
        }
    }

    private enum SummonBoneFilter {
        BASE_ONLY,
        ADDITIVE_ONLY,
        ALL_VISIBLE
    }

    private void drawSummonBatch(
            ShaderInstance shader,
            SummonGeoModel geo,
            int boneCount,
            int texGlId,
            float modR, float modG, float modB, float modA,
            float litMix,
            boolean writeColor,
            boolean writeDepth,
            int blendMode, // 0 = off, 1 = translucent, 2 = premultiplied emissive (ONE, ONE_MINUS_SRC_ALPHA)
            boolean polyOffset,
            SummonBoneFilter filter,
            float elapsed,
            KillFxDefinition.SummonModelConfig cfg) {
        RenderSystem.setShaderTexture(0, texGlId);
        shader.setSampler("Sampler0", texGlId);
        shader.safeGetUniform("ProjMat").set(capturedProjection);
        shader.safeGetUniform("ModelViewMat").set(IDENTITY_MAT4);
        shader.safeGetUniform("ColorModulator").set(modR, modG, modB, modA);
        shader.safeGetUniform("uLitMix").set(litMix);
        applySummonExtUniforms(shader, elapsed, 0.0f, 0.0f, 0.0f, 1, 0.0f,
                cfg.hdrEmissiveScale, cfg.fresnelColor, cfg.fresnelIntensity, cfg.fresnelPower);
        applySummonMsUniforms(Minecraft.getInstance().getTextureManager(), shader, null, 1.0f, texGlId,
                elapsed, cfg.durationSec, writeDepth);
        shader.apply();

        OculusStateGuard.ensureUnlockedForComposite();
        RenderSystem.colorMask(writeColor, writeColor, writeColor, writeColor);
        GL30.glColorMaski(0, writeColor, writeColor, writeColor, writeColor);
        RenderSystem.depthMask(writeDepth);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.disableCull();

        if (blendMode == 0) {
            RenderSystem.disableBlend();
        } else if (blendMode == 1) {
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.SRC_ALPHA,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        } else {
            RenderSystem.enableBlend();
            RenderSystem.blendFuncSeparate(
                    GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                    GlStateManager.SourceFactor.ONE,
                    GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        }

        if (polyOffset) {
            RenderSystem.enablePolygonOffset();
            RenderSystem.polygonOffset(-0.5f, -0.5f);
        } else {
            RenderSystem.polygonOffset(0.0f, 0.0f);
            RenderSystem.disablePolygonOffset();
        }

        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL33.glBindSampler(0, 0);
        GlStateManager._bindTexture(texGlId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texGlId);
        // Summon meshes frequently mirror/tile UVs in [0, 2]; force GL_REPEAT so tiled halves never clamp-stretch.
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);

        Uniform mvUniform = shader.getUniform("ModelViewMat");
        try {
            for (int i = 0; i < boneCount; i++) {
                if (!evalVisScratch[i]) continue;
                GeoBone bone = geo.allBones.get(i);
                if (bone.vboMesh == null) continue;
                if (filter == SummonBoneFilter.BASE_ONLY && bone.additiveOnly) continue;
                if (filter == SummonBoneFilter.ADDITIVE_ONLY && !bone.additiveOnly) continue;

                VertexBuffer vb = bone.vboMesh.vbo;
                if (vb == null || vb.isInvalid()) continue;

                boneDrawMvPose.set(capturedModelView).mul(evalPoseScratch[i]);
                if (mvUniform != null) {
                    mvUniform.set(boneDrawMvPose);
                    mvUniform.upload();
                    vb.bind();
                    vb.draw();
                } else {
                    vb.bind();
                    vb.drawWithShader(boneDrawMvPose, capturedProjection, shader);
                }
            }
        } finally {
            VertexBuffer.unbind();
            shader.clear();
        }
    }

    private void ensureEvalScratch(int needed) {
        if (evalPoseScratch.length >= needed) return;
        Matrix4f[] nextPoses = new Matrix4f[needed];
        System.arraycopy(evalPoseScratch, 0, nextPoses, 0, evalPoseScratch.length);
        for (int i = evalPoseScratch.length; i < needed; i++) {
            nextPoses[i] = new Matrix4f();
        }
        evalPoseScratch = nextPoses;
        evalVisScratch = new boolean[needed];
    }

    private void ensureParticleBucketCapacity(int slotCap) {
        if (alphaBucketHead.length < slotCap) {
            int newCap = Math.max(slotCap, alphaBucketHead.length * 2);
            alphaBucketHead = createMinusOneArray(newCap);
            alphaBucketTail = createMinusOneArray(newCap);
            additiveBucketHead = createMinusOneArray(newCap);
            additiveBucketTail = createMinusOneArray(newCap);
            activeAlphaSlots = new int[newCap];
            activeAdditiveSlots = new int[newCap];
        }
        int maxRuns = Math.max(512, slotCap * 4 + MAX_ACTIVE_INSTANCES * 8);
        if (drawRunSlot.length < maxRuns) {
            drawRunSlot = new int[maxRuns];
            drawRunFirstQuad = new int[maxRuns];
            drawRunQuadCount = new int[maxRuns];
            drawRunAdditive = new boolean[maxRuns];
        }
    }

    private void ensureParticleGlResources() {
        if (particleGlReady) return;
        if (particleDirectBuf == null) {
            particleDirectBuf = MemoryUtil.memAlloc(PARTICLE_VBO_BYTES);
            particleBufAddr = MemoryUtil.memAddress(particleDirectBuf);
        }
        particleVao = GL30.glGenVertexArrays();
        particleVbo = GL15.glGenBuffers();
        particleIbo = GL15.glGenBuffers();

        GlStateManager._glBindVertexArray(particleVao);
        GL30.glBindVertexArray(particleVao);

        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, particleVbo);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, particleVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, PARTICLE_VBO_BYTES, GL15.GL_STREAM_DRAW);

        // PARTICLE_VERTEX_FORMAT layout: Position (3f @ 0), Color (4ub normalized @ 12), UV0 (2f @ 16), UV1/HdrGain (1f @ 24).
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, GL11.GL_FLOAT, false, PARTICLE_VERTEX_STRIDE, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, PARTICLE_VERTEX_STRIDE, 12L);
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 2, GL11.GL_FLOAT, false, PARTICLE_VERTEX_STRIDE, 16L);
        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 1, GL11.GL_FLOAT, false, PARTICLE_VERTEX_STRIDE, 24L);

        // Static shared quad index buffer bound inside particleVao (GL_UNSIGNED_INT handles all 65,536 vertices).
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, particleIbo);
        IntBuffer idxBuf = MemoryUtil.memAllocInt(MAX_PARTICLE_QUADS * 6);
        try {
            for (int q = 0; q < MAX_PARTICLE_QUADS; q++) {
                int v0 = q * 4;
                idxBuf.put(v0).put(v0 + 1).put(v0 + 2);
                idxBuf.put(v0 + 2).put(v0 + 3).put(v0);
            }
            idxBuf.flip();
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, idxBuf, GL15.GL_STATIC_DRAW);
        } finally {
            MemoryUtil.memFree(idxBuf);
        }

        GlStateManager._glBindVertexArray(0);
        GL30.glBindVertexArray(0);
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        particleGlReady = true;
    }

    private void renderWorldParticles(
            Minecraft mc,
            Vec3 camPos,
            Matrix4f viewMat,
            long nowNanos,
            boolean hasVictimFx) {
        ShaderInstance shader = particleShader;
        if (shader == null) return;

        ensureParticleGlResources();
        if (hasVictimFx) {
            ensureVictimProceduralTextures(mc.getTextureManager());
        }

        int slotCap = Math.max(1, particleTexSlotCount);
        ensureParticleBucketCapacity(slotCap);

        int alphaSlotCount = 0;
        int additiveSlotCount = 0;
        int totalQuads = 0;
        int runCount = 0;

        float m00 = viewMat.m00(), m10 = viewMat.m10(), m20 = viewMat.m20(), m30 = viewMat.m30();
        float m01 = viewMat.m01(), m11 = viewMat.m11(), m21 = viewMat.m21(), m31 = viewMat.m31();
        float m02 = viewMat.m02(), m12 = viewMat.m12(), m22 = viewMat.m22(), m32 = viewMat.m32();
        double camX = camPos.x, camY = camPos.y, camZ = camPos.z;

        synchronized (this) {
            if (particleCount == 0 && !hasVictimFx) return;

            for (int i = 0; i < particleCount; i++) {
                int slot = pTexSlot[i];
                if (slot < 0 || slot >= slotCap) continue;
                nextParticle[i] = -1;
                if (pAdditive[i] != 0) {
                    int prevTail = additiveBucketTail[slot];
                    if (prevTail < 0) {
                        additiveBucketHead[slot] = i;
                        activeAdditiveSlots[additiveSlotCount++] = slot;
                    } else {
                        nextParticle[prevTail] = i;
                    }
                    additiveBucketTail[slot] = i;
                } else {
                    int prevTail = alphaBucketTail[slot];
                    if (prevTail < 0) {
                        alphaBucketHead[slot] = i;
                        activeAlphaSlots[alphaSlotCount++] = slot;
                    } else {
                        nextParticle[prevTail] = i;
                    }
                    alphaBucketTail[slot] = i;
                }
            }

            long writePtr = particleBufAddr;

            // Alpha buckets first, then additive buckets.
            for (int pass = 0; pass < 2; pass++) {
                boolean wantAdditive = (pass == 1);
                if (hasVictimFx && victimProcReady && totalQuads < MAX_PARTICLE_QUADS) {
                    int vWritten = emitVictimEffectsPass(
                            wantAdditive,
                            nowNanos,
                            camX, camY, camZ,
                            m00, m10, m20, m30,
                            m01, m11, m21, m31,
                            m02, m12, m22, m32,
                            writePtr,
                            totalQuads,
                            runCount);
                    if (vWritten > 0) {
                        int addedQuads = vWritten & 0xFFFF;
                        int addedRuns = (vWritten >>> 16) & 0xFFFF;
                        totalQuads += addedQuads;
                        writePtr += (long) addedQuads * PARTICLE_QUAD_BYTES;
                        runCount += addedRuns;
                    }
                }

                int bucketCount = wantAdditive ? additiveSlotCount : alphaSlotCount;
                int[] activeSlots = wantAdditive ? activeAdditiveSlots : activeAlphaSlots;
                int[] heads = wantAdditive ? additiveBucketHead : alphaBucketHead;
                int[] tails = wantAdditive ? additiveBucketTail : alphaBucketTail;

                for (int sIdx = 0; sIdx < bucketCount; sIdx++) {
                    int slot = activeSlots[sIdx];
                    int pIdx = heads[slot];
                    heads[slot] = -1;
                    tails[slot] = -1;
                    if (totalQuads >= MAX_PARTICLE_QUADS) continue;

                    int firstQuad = totalQuads;
                    while (pIdx >= 0 && totalQuads < MAX_PARTICLE_QUADS) {
                        int cur = pIdx;
                        pIdx = nextParticle[cur];
                        int written = emitParticleToBuffer(
                                cur, wantAdditive,
                                camX, camY, camZ,
                                m00, m10, m20, m30,
                                m01, m11, m21, m31,
                                m02, m12, m22, m32,
                                writePtr, MAX_PARTICLE_QUADS - totalQuads);
                        if (written > 0) {
                            totalQuads += written;
                            writePtr += (long) written * PARTICLE_QUAD_BYTES;
                        }
                    }

                    int bucketQuads = totalQuads - firstQuad;
                    if (bucketQuads > 0 && runCount < drawRunSlot.length) {
                        drawRunSlot[runCount] = slot;
                        drawRunFirstQuad[runCount] = firstQuad;
                        drawRunQuadCount[runCount] = bucketQuads;
                        drawRunAdditive[runCount] = wantAdditive;
                        runCount++;
                    }
                }
            }
        }

        if (totalQuads == 0 || runCount == 0) return;

        // Single glBufferSubData upload for the entire frame's particle geometry.
        particleDirectBuf.position(0).limit(totalQuads * PARTICLE_QUAD_BYTES);
        GlStateManager._glBindBuffer(GL15.GL_ARRAY_BUFFER, particleVbo);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, particleVbo);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, PARTICLE_VBO_BYTES, GL15.GL_STREAM_DRAW);
        GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, particleDirectBuf);

        TextureManager tm = mc.getTextureManager();
        ResourceLocation[] texArray = slotTextures;
        int[] filteredGlIds = slotFilteredGlIds;

        int firstGlTex = bindAndFilterParticleTexture(tm, texArray, filteredGlIds, drawRunSlot[0]);
        float currentAlphaMode = drawRunAdditive[0] ? 0.0f : 1.0f;

        RenderSystem.setShaderTexture(0, firstGlTex);
        shader.setSampler("Sampler0", firstGlTex);
        shader.safeGetUniform("ModelViewMat").set(IDENTITY_MAT4);
        shader.safeGetUniform("ProjMat").set(capturedProjection);
        shader.safeGetUniform("ColorModulator").set(1.0f, 1.0f, 1.0f, 1.0f);
        shader.safeGetUniform("uAlphaMode").set(currentAlphaMode);
        shader.apply();

        OculusStateGuard.ensureUnlockedForComposite();
        RenderSystem.colorMask(true, true, true, true);
        GL30.glColorMaski(0, true, true, true, true);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.enableBlend();
        // Unified premultiplied blend: alpha pass outputs a = effA (uAlphaMode=1.0), additive outputs a = 0.0 (uAlphaMode=0.0).
        RenderSystem.blendFuncSeparate(
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA,
                GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        GlStateManager._activeTexture(GL13.GL_TEXTURE0);
        GL13.glActiveTexture(GL13.GL_TEXTURE0);
        GL33.glBindSampler(0, 0);

        GlStateManager._glBindVertexArray(particleVao);
        GL30.glBindVertexArray(particleVao);
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, particleIbo);

        Uniform alphaModeUniform = shader.getUniform("uAlphaMode");
        try {
            for (int r = 0; r < runCount; r++) {
                float mode = drawRunAdditive[r] ? 0.0f : 1.0f;
                if (mode != currentAlphaMode) {
                    currentAlphaMode = mode;
                    if (alphaModeUniform != null) {
                        alphaModeUniform.set(mode);
                        alphaModeUniform.upload();
                    }
                }
                int glTex = (r == 0)
                        ? firstGlTex
                        : bindAndFilterParticleTexture(tm, texArray, filteredGlIds, drawRunSlot[r]);
                GlStateManager._bindTexture(glTex);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, glTex);

                long byteOffset = (long) drawRunFirstQuad[r] * 6L * 4L;
                GL11.glDrawElements(GL11.GL_TRIANGLES, drawRunQuadCount[r] * 6, GL11.GL_UNSIGNED_INT, byteOffset);
            }
        } finally {
            GlStateManager._glBindVertexArray(0);
            GL30.glBindVertexArray(0);
            shader.clear();
        }
    }

    private static int bindAndFilterParticleTexture(
            TextureManager tm,
            ResourceLocation[] texArray,
            int[] filteredGlIds,
            int slot) {
        if (slot < 0 || slot >= texArray.length) return 0;
        ResourceLocation loc = texArray[slot];
        if (loc == null) return 0;
        AbstractTexture tex = tm.getTexture(loc);
        int glId = tex.getId();
        GlStateManager._bindTexture(glId);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, glId);
        if (slot < filteredGlIds.length && filteredGlIds[slot] != glId) {
            tex.setFilter(true, false);
            filteredGlIds[slot] = glId;
        }
        // Keep sprite particles strictly clamped to edge even if another pass touched wrap state.
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return glId;
    }

    private int emitParticleToBuffer(
            int i,
            boolean wantAdditive,
            double camX, double camY, double camZ,
            float m00, float m10, float m20, float m30,
            float m01, float m11, float m21, float m31,
            float m02, float m12, float m22, float m32,
            long writePtr,
            int maxRemainingQuads) {
        GunConfig.FxEmitter em = pEmitter[i];
        float seed = pSeed[i];
        float t = clamp(pAge[i] / pLife[i], 0.0f, 1.0f);

        int cols = Math.max(1, em.subCols);
        int rows = Math.max(1, em.subRows);
        float sizeMult = eval1(em.sizeCurveEval, em.sizeCurve, t, 1.0f, seed);
        float baseHalf = Math.max(0.0f, pSize[i] * sizeMult) / 32.0f;
        float halfX;
        float halfY;
        if (pSizeY[i] >= 0.0f) {
            halfX = baseHalf;
            halfY = Math.max(0.0f, pSizeY[i] * eval1(em.sizeYCurveEval, em.sizeYCurve, t, 1.0f, seed)) / 32.0f;
        } else if (cols != rows && Math.abs(pAspect[i] - 1.0f) < 1e-4f) {
            // Preserve true sub-cell aspect ratio (e.g. 4x1 spark cell is 1:4 narrow rather than 1:1 square).
            if (cols > rows) {
                halfY = baseHalf;
                halfX = baseHalf * ((float) rows / cols);
            } else {
                halfX = baseHalf;
                halfY = baseHalf * ((float) cols / rows);
            }
        } else {
            halfX = baseHalf;
            halfY = baseHalf * Math.max(0.05f, pAspect[i]);
        }
        if (halfX <= 1e-4f && halfY <= 1e-4f) return 0;

        float alpha = Math.max(0.0f, eval1(em.alphaCurveEval, em.alphaCurve, t, 1.0f, seed)) * pAlphaMult[i];
        if (em.alphaScaleCurveMin != null && em.alphaScaleCurveMax != null) {
            float low = eval1(em.alphaScaleCurveMinEval, em.alphaScaleCurveMin, t, 1.0f, seed);
            float high = eval1(em.alphaScaleCurveMaxEval, em.alphaScaleCurveMax, t, 1.0f, seed);
            alpha *= low + (high - low) * pAlphaSeed[i];
        } else if (em.alphaScaleCurveEval != null) {
            alpha *= em.alphaScaleCurveEval.eval(t, 0, seed);
        } else if (em.alphaScaleCurve != null) {
            alpha *= eval1(null, em.alphaScaleCurve, t, 1.0f, seed);
        }
        alpha = clamp(alpha, 0.0f, 1.0f);
        if (alpha <= 0.004f) return 0;

        float rawR = Math.max(0.0f, evalColor(em.colorCurveEval, em.colorCurve, t, 1, seed) * pColorR[i]);
        float rawG = Math.max(0.0f, evalColor(em.colorCurveEval, em.colorCurve, t, 2, seed) * pColorG[i]);
        float rawB = Math.max(0.0f, evalColor(em.colorCurveEval, em.colorCurve, t, 3, seed) * pColorB[i]);
        if (!Float.isFinite(rawR)) rawR = 0.0f;
        if (!Float.isFinite(rawG)) rawG = 0.0f;
        if (!Float.isFinite(rawB)) rawB = 0.0f;
        if (wantAdditive && rawR <= 0.002f && rawG <= 0.002f && rawB <= 0.002f) {
            return 0;
        }

        // Hue-preserving HDR separation: keep pure chromaticity in 8-bit Color and pass HDR intensity (up to 8x) in UV1.
        float maxC = Math.max(rawR, Math.max(rawG, rawB));
        float r, g, b, hdrGain;
        if (maxC > 1.0f) {
            r = rawR / maxC;
            g = rawG / maxC;
            b = rawB / maxC;
            hdrGain = Math.min(8.0f, maxC);
        } else {
            r = rawR;
            g = rawG;
            b = rawB;
            hdrGain = 1.0f;
        }

        float ex = (float) (px[i] - camX);
        float ey = (float) (py[i] - camY);
        float ez = (float) (pz[i] - camZ);

        if (em.cameraOffset != 0.0f) {
            float dist = (float) Math.sqrt(ex * ex + ey * ey + ez * ez);
            if (dist <= Math.max(0.0f, em.cameraOffset)) return 0;
            float factor = (dist - em.cameraOffset) / dist;
            ex *= factor;
            ey *= factor;
            ez *= factor;
        }

        // Single center matrix multiply into view space, then direct 2D corner expansion in view plane.
        float vx = m00 * ex + m10 * ey + m20 * ez + m30;
        float vy = m01 * ex + m11 * ey + m21 * ez + m31;
        float vz = m02 * ex + m12 * ey + m22 * ez + m32;

        float cs;
        float sn;
        if (em.velocityAlign) {
            float vvx = m00 * pvx[i] + m10 * pvy[i] + m20 * pvz[i];
            float vvy = m01 * pvx[i] + m11 * pvy[i] + m21 * pvz[i];
            float vLenSq = vvx * vvx + vvy * vvy;
            if (vLenSq > 1e-5f) {
                float invLen = 1.0f / (float) Math.sqrt(vLenSq);
                sn = -vvx * invLen;
                cs = vvy * invLen;
            } else {
                float angle = pRot[i] + pSpin[i] * pAge[i];
                cs = (float) Math.cos(angle);
                sn = (float) Math.sin(angle);
            }
        } else {
            float angle = pRot[i] + pSpin[i] * pAge[i];
            cs = (float) Math.cos(angle);
            sn = (float) Math.sin(angle);
        }
        float rxX = cs * halfX;
        float rxY = sn * halfX;
        float uxX = -sn * halfY;
        float uxY = cs * halfY;

        float x0 = vx - rxX - uxX, y0 = vy - rxY - uxY;
        float x1 = vx + rxX - uxX, y1 = vy + rxY - uxY;
        float x2 = vx + rxX + uxX, y2 = vy + rxY + uxY;
        float x3 = vx - rxX + uxX, y3 = vy - rxY + uxY;

        int count = cols * rows;
        float frameVal = resolveFrameIndex(em, pRandFrame[i], seed, t, count);
        int first = Math.max(0, Math.min(count - 1, (int) frameVal));
        float blend = (em.subBlend && !em.subRandom && first + 1 < count) ? (frameVal - first) : 0.0f;

        if (blend > 0.01f && maxRemainingQuads >= 2) {
            float a2 = alpha * blend;
            float a1 = wantAdditive
                    ? alpha * (1.0f - blend)
                    : clamp((alpha * (1.0f - blend)) / Math.max(1e-4f, 1.0f - a2), 0.0f, 1.0f);
            writeSpriteQuad(writePtr, x0, y0, x1, y1, x2, y2, x3, y3, vz, cols, rows, first, r, g, b, a1, hdrGain);
            writeSpriteQuad(writePtr + PARTICLE_QUAD_BYTES, x0, y0, x1, y1, x2, y2, x3, y3, vz, cols, rows, first + 1, r, g, b, a2, hdrGain);
            return 2;
        }

        writeSpriteQuad(writePtr, x0, y0, x1, y1, x2, y2, x3, y3, vz, cols, rows, first, r, g, b, alpha, hdrGain);
        return 1;
    }

    private static void writeSpriteQuad(
            long ptr,
            float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
            float vz,
            int cols, int rows, int frame,
            float r, float g, float b, float a, float hdrGain) {
        int cx = frame % cols;
        int cy = frame / cols;
        float u0 = (float) cx / cols;
        float u1 = (float) (cx + 1) / cols;
        float vT = (float) (cy + 1) / rows;
        float vB = (float) cy / rows;

        int ir = Math.min(255, Math.max(0, (int) (r * 255.0f + 0.5f)));
        int ig = Math.min(255, Math.max(0, (int) (g * 255.0f + 0.5f)));
        int ib = Math.min(255, Math.max(0, (int) (b * 255.0f + 0.5f)));
        int ia = Math.min(255, Math.max(0, (int) (a * 255.0f + 0.5f)));
        int abgr = (ia << 24) | (ib << 16) | (ig << 8) | ir;

        putVertex(ptr, x0, y0, vz, abgr, u0, vT, hdrGain);
        putVertex(ptr + 28L, x1, y1, vz, abgr, u1, vT, hdrGain);
        putVertex(ptr + 56L, x2, y2, vz, abgr, u1, vB, hdrGain);
        putVertex(ptr + 84L, x3, y3, vz, abgr, u0, vB, hdrGain);
    }

    private static void putVertex(long ptr, float x, float y, float z, int abgrColor, float u, float v, float hdrGain) {
        MemoryUtil.memPutFloat(ptr, x);
        MemoryUtil.memPutFloat(ptr + 4L, y);
        MemoryUtil.memPutFloat(ptr + 8L, z);
        MemoryUtil.memPutInt(ptr + 12L, abgrColor);
        MemoryUtil.memPutFloat(ptr + 16L, u);
        MemoryUtil.memPutFloat(ptr + 20L, v);
        MemoryUtil.memPutFloat(ptr + 24L, hdrGain);
    }

    private static synchronized void ensureVictimProceduralTextures(TextureManager tm) {
        if (victimProcReady || tm == null) return;
        final int size = 128;

        // 1. Dark abyssal vortex disc (alpha pass: dark obsidian-crimson ground rim & spiral arms).
        NativeImage darkImg = new NativeImage(NativeImage.Format.RGBA, size, size, false);
        // 2. Glowing spiral vortex sigil (additive pass: concentric rune ring + 6 curved spiral arms).
        NativeImage glowImg = new NativeImage(NativeImage.Format.RGBA, size, size, false);
        // 3. Expanding shockwave ring (additive pass: crisp outer wavefront + soft inner wake).
        NativeImage waveImg = new NativeImage(NativeImage.Format.RGBA, size, size, false);

        float half = (size - 1) * 0.5f;
        for (int y = 0; y < size; y++) {
            float dy = (y - half) / half;
            for (int x = 0; x < size; x++) {
                float dx = (x - half) / half;
                float r = (float) Math.sqrt(dx * dx + dy * dy);
                float theta = (float) Math.atan2(dy, dx);

                if (r >= 1.0f) {
                    darkImg.setPixelRGBA(x, y, 0);
                    glowImg.setPixelRGBA(x, y, 0);
                    waveImg.setPixelRGBA(x, y, 0);
                    continue;
                }

                // Dark vortex disc
                float outerFade = 1.0f - smoothstep01((r - 0.64f) / 0.34f);
                float spiral5 = 0.5f + 0.5f * (float) Math.sin(5.0f * theta - 7.5f * r);
                float rimBand = (float) Math.exp(-16.0f * (r - 0.62f) * (r - 0.62f));
                float darkAlpha = clamp(outerFade * (0.68f + 0.24f * rimBand + 0.12f * spiral5 * r), 0.0f, 0.92f);
                float darkRidge = clamp(0.06f + 0.28f * rimBand * spiral5, 0.0f, 1.0f);
                darkImg.setPixelRGBA(x, y, packAbgr(darkRidge, darkRidge * 0.10f, darkRidge * 0.10f, darkAlpha));

                // Glowing spiral vortex sigil (neutral mask -> tinted by vertexColor * hdrGain)
                float spiralArm = (float) Math.pow(Math.max(0.0, Math.cos(3.0 * theta + 5.6 * r)), 4.0);
                float armEnv = smoothstep01((r - 0.10f) / 0.22f) * (1.0f - smoothstep01((r - 0.62f) / 0.34f));
                float innerRing = (float) Math.exp(-90.0f * (r - 0.34f) * (r - 0.34f));
                float outerRing = (float) Math.exp(-110.0f * (r - 0.76f) * (r - 0.76f));
                float centerCore = (float) Math.exp(-18.0f * r * r) * 0.65f;
                float glowMask = clamp(centerCore + 0.78f * spiralArm * armEnv + 0.62f * innerRing + 0.72f * outerRing, 0.0f, 1.0f);
                glowImg.setPixelRGBA(x, y, packAbgr(glowMask, glowMask, glowMask, glowMask));

                // Shockwave ring
                float front = (float) Math.exp(-85.0f * (r - 0.82f) * (r - 0.82f));
                float wake = 0.36f * smoothstep01((r - 0.38f) / 0.44f) * (1.0f - smoothstep01((r - 0.80f) / 0.14f));
                float waveMask = clamp(front + wake, 0.0f, 1.0f);
                waveImg.setPixelRGBA(x, y, packAbgr(waveMask, waveMask, waveMask, waveMask));
            }
        }

        // 4. Vertical energy pillar beam (64x128: v=0 ground base, v=1 top feather; u=0.5 hot axis).
        final int bw = 64, bh = 128;
        NativeImage beamImg = new NativeImage(NativeImage.Format.RGBA, bw, bh, false);
        for (int y = 0; y < bh; y++) {
            float v = y / (float) (bh - 1); // v=0 bottom, v=1 top
            float groundSoft = smoothstep01(v / 0.035f);
            float baseFlare = 1.0f + 0.42f * (float) Math.exp(-5.5f * v);
            float topTaper = (float) Math.pow(Math.max(0.0f, 1.0f - v), 0.70);
            float vProfile = groundSoft * baseFlare * topTaper;
            for (int x = 0; x < bw; x++) {
                float u = x / (float) (bw - 1);
                float dx = Math.abs(u - 0.5f) * 2.0f;
                if (dx >= 1.0f) {
                    beamImg.setPixelRGBA(x, y, 0);
                    continue;
                }
                float core = (float) Math.exp(-6.2f * dx * dx);
                float halo = 0.42f * (float) Math.pow(1.0f - dx, 2.2);
                float streak = 0.88f + 0.12f * (float) Math.cos(dx * 14.0f);
                float m = clamp((core + halo) * streak * vProfile, 0.0f, 1.0f);
                beamImg.setPixelRGBA(x, y, packAbgr(m, m, m, m));
            }
        }

        registerProcTex(tm, PROC_VORTEX_DARK_LOC, darkImg);
        registerProcTex(tm, PROC_VORTEX_GLOW_LOC, glowImg);
        registerProcTex(tm, PROC_PILLAR_BEAM_LOC, beamImg);
        registerProcTex(tm, PROC_SHOCKWAVE_RING_LOC, waveImg);

        procVortexDarkSlot = acquireParticleTextureSlot(PROC_VORTEX_DARK_LOC);
        procVortexGlowSlot = acquireParticleTextureSlot(PROC_VORTEX_GLOW_LOC);
        procPillarBeamSlot = acquireParticleTextureSlot(PROC_PILLAR_BEAM_LOC);
        procShockwaveRingSlot = acquireParticleTextureSlot(PROC_SHOCKWAVE_RING_LOC);
        victimProcReady = true;
    }

    private static void registerProcTex(TextureManager tm, ResourceLocation loc, NativeImage img) {
        DynamicTexture dyn = new DynamicTexture(img);
        dyn.setFilter(true, false);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        tm.register(loc, dyn);
        TEXTURE_CACHE.put(loc, Optional.of(loc));
    }

    private int emitVictimEffectsPass(
            boolean wantAdditive,
            long nowNanos,
            double camX, double camY, double camZ,
            float m00, float m10, float m20, float m30,
            float m01, float m11, float m21, float m31,
            float m02, float m12, float m22, float m32,
            long baseWritePtr,
            int baseTotalQuads,
            int baseRunCount) {
        int addedQuads = 0;
        int addedRuns = 0;
        long ptr = baseWritePtr;

        if (!wantAdditive) {
            // Pass 0 (premultiplied alpha): dark obsidian-crimson ground vortex disc for all active instances.
            int firstQ = baseTotalQuads + addedQuads;
            int runQ = 0;
            for (int i = 0; i < drawInstancesScratch.size(); i++) {
                if (baseTotalQuads + addedQuads >= MAX_PARTICLE_QUADS) break;
                ActiveInstance inst = drawInstancesScratch.get(i);
                KillFxDefinition.VictimEffectConfig vc = inst.def.victimEffect;
                if (vc == null || !vc.enabled) continue;
                float elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0f;
                if (elapsed < 0.0f || elapsed >= vc.vortexDurationSec) continue;

                float entityScale = clamp(Math.max(inst.victimBbWidth / 0.6f, inst.victimBbHeight / 1.8f), 0.75f, 3.0f);
                float inEnv = smoothstep01(elapsed / 0.35f);
                float outEnv = smoothstep01((vc.vortexDurationSec - elapsed) / 0.55f);
                float env = Math.min(inEnv, outEnv);
                if (env <= 0.01f) continue;

                float strikeSurge = (elapsed >= vc.consumeDelaySec && elapsed < vc.consumeDelaySec + 0.55f)
                        ? (1.0f + 0.14f * (1.0f - (elapsed - vc.consumeDelaySec) / 0.55f))
                        : 1.0f;
                float finaleSurge = (elapsed >= vc.pillarDelaySec && elapsed < vc.pillarDelaySec + 0.65f)
                        ? (1.0f + 0.18f * (1.0f - (elapsed - vc.pillarDelaySec) / 0.65f))
                        : 1.0f;
                float surge = Math.max(strikeSurge, finaleSurge);
                float radius = vc.vortexRadius * entityScale * (0.72f + 0.28f * inEnv) * surge;
                float angle = elapsed * vc.vortexSpinSpeed * 0.55f;
                float cr = clamp(vc.vortexColor[0] * inst.colorScale[0], 0.15f, 1.0f);
                float cg = clamp(vc.vortexColor[1] * inst.colorScale[1] + 0.04f, 0.02f, 1.0f);
                float cb = clamp(vc.vortexColor[2] * inst.colorScale[2] + 0.04f, 0.02f, 1.0f);
                int abgr = packAbgr(cr, cg, cb, 0.92f * env);

                putHorizontalRotQuad(
                        ptr,
                        (float) (inst.x - camX), (float) (inst.groundY + 0.032 - camY), (float) (inst.z - camZ),
                        radius, angle, abgr, 1.35f,
                        m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                ptr += PARTICLE_QUAD_BYTES;
                addedQuads++;
                runQ++;
            }
            if (runQ > 0 && baseRunCount + addedRuns < drawRunSlot.length) {
                int rIdx = baseRunCount + addedRuns;
                drawRunSlot[rIdx] = procVortexDarkSlot;
                drawRunFirstQuad[rIdx] = firstQ;
                drawRunQuadCount[rIdx] = runQ;
                drawRunAdditive[rIdx] = false;
                addedRuns++;
            }
            return (addedRuns << 16) | (addedQuads & 0xFFFF);
        }

        // Pass 1 (HDR additive): group by procedural texture slot for minimal draw runs.
        // Group 1A: Counter-rotating glowing vortex sigil + pillar base flare (procVortexGlowSlot).
        int firstGlowQ = baseTotalQuads + addedQuads;
        int glowQ = 0;
        for (int i = 0; i < drawInstancesScratch.size(); i++) {
            ActiveInstance inst = drawInstancesScratch.get(i);
            KillFxDefinition.VictimEffectConfig vc = inst.def.victimEffect;
            if (vc == null || !vc.enabled) continue;
            float elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0f;
            if (elapsed < 0.0f) continue;

            float entityScale = clamp(Math.max(inst.victimBbWidth / 0.6f, inst.victimBbHeight / 1.8f), 0.75f, 3.0f);
            float ex = (float) (inst.x - camX);
            float eyGround = (float) (inst.groundY - camY);
            float ez = (float) (inst.z - camZ);

            if (elapsed < vc.vortexDurationSec && baseTotalQuads + addedQuads + 2 <= MAX_PARTICLE_QUADS) {
                float inEnv = smoothstep01(elapsed / 0.35f);
                float outEnv = smoothstep01((vc.vortexDurationSec - elapsed) / 0.50f);
                float env = Math.min(inEnv, outEnv);
                if (env > 0.01f) {
                    float vr = vc.vortexColor[0] * inst.colorScale[0];
                    float vg = vc.vortexColor[1] * inst.colorScale[1];
                    float vb = vc.vortexColor[2] * inst.colorScale[2];
                    float maxV = Math.max(1.0f, Math.max(vr, Math.max(vg, vb)));
                    int abgrOuter = packAbgr(vr / maxV, vg / maxV, vb / maxV, 0.88f * env);
                    int abgrInner = packAbgr(
                            clamp(vr / maxV + 0.12f, 0.0f, 1.0f),
                            clamp(vg / maxV + 0.16f, 0.0f, 1.0f),
                            clamp(vb / maxV + 0.14f, 0.0f, 1.0f),
                            0.92f * env);

                    float pillarBoost = (elapsed >= vc.pillarDelaySec && elapsed < vc.pillarDelaySec + vc.pillarDurationSec) ? 1.45f : 1.0f;
                    float radOuter = vc.vortexRadius * entityScale * (0.76f + 0.24f * inEnv);
                    putHorizontalRotQuad(
                            ptr, ex, eyGround + 0.045f, ez,
                            radOuter, elapsed * vc.vortexSpinSpeed, abgrOuter, 2.7f * maxV * pillarBoost,
                            m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                    ptr += PARTICLE_QUAD_BYTES;
                    addedQuads++;
                    glowQ++;

                    putHorizontalRotQuad(
                            ptr, ex, eyGround + 0.056f, ez,
                            radOuter * 0.66f, -elapsed * vc.vortexSpinSpeed * 1.45f, abgrInner, 3.3f * maxV * pillarBoost,
                            m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                    ptr += PARTICLE_QUAD_BYTES;
                    addedQuads++;
                    glowQ++;
                }
            }

            float pTime = elapsed - vc.pillarDelaySec;
            if (pTime >= 0.0f && pTime < vc.pillarDurationSec && baseTotalQuads + addedQuads < MAX_PARTICLE_QUADS) {
                float pIn = smoothstep01(pTime / 0.08f);
                float pOut = smoothstep01((vc.pillarDurationSec - pTime) / 0.50f);
                float pEnv = Math.min(pIn, pOut);
                if (pEnv > 0.01f) {
                    int abgrCore = packAbgr(1.0f, 0.38f, 0.28f, 0.78f * pEnv);
                    putHorizontalRotQuad(
                            ptr, ex, eyGround + 0.068f, ez,
                            vc.pillarRadius * entityScale * 1.45f, -pTime * 4.2f, abgrCore, 2.5f,
                            m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                    ptr += PARTICLE_QUAD_BYTES;
                    addedQuads++;
                    glowQ++;
                }
            }
        }
        if (glowQ > 0 && baseRunCount + addedRuns < drawRunSlot.length) {
            int rIdx = baseRunCount + addedRuns;
            drawRunSlot[rIdx] = procVortexGlowSlot;
            drawRunFirstQuad[rIdx] = firstGlowQ;
            drawRunQuadCount[rIdx] = glowQ;
            drawRunAdditive[rIdx] = true;
            addedRuns++;
        }

        // Group 1B: Expanding ground crimson shockwave rings (procShockwaveRingSlot) at strike + finale pillar.
        int firstWaveQ = baseTotalQuads + addedQuads;
        int waveQ = 0;
        for (int i = 0; i < drawInstancesScratch.size(); i++) {
            ActiveInstance inst = drawInstancesScratch.get(i);
            KillFxDefinition.VictimEffectConfig vc = inst.def.victimEffect;
            if (vc == null || !vc.enabled || vc.shockwaveRadius <= 0.05f) continue;
            float elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0f;

            float entityScale = clamp(Math.max(inst.victimBbWidth / 0.6f, inst.victimBbHeight / 1.8f), 0.75f, 3.0f);
            float ex = (float) (inst.x - camX);
            float eyGround = (float) (inst.groundY - camY);
            float ez = (float) (inst.z - camZ);
            float pr = vc.pillarColor[0] * inst.colorScale[0];
            float pg = vc.pillarColor[1] * inst.colorScale[1];
            float pb = vc.pillarColor[2] * inst.colorScale[2];
            float maxP = Math.max(1.0f, Math.max(pr, Math.max(pg, pb)));

            float[] waveStarts = {
                    vc.consumeDelaySec,
                    vc.pillarDelaySec,
                    vc.pillarDelaySec + 0.22f
            };
            for (int wIdx = 0; wIdx < waveStarts.length; wIdx++) {
                if (baseTotalQuads + addedQuads >= MAX_PARTICLE_QUADS) break;
                float wt = elapsed - waveStarts[wIdx];
                float wDur = wIdx == 0 ? 0.65f : (wIdx == 1 ? 0.68f : 0.78f);
                if (wt < 0.0f || wt >= wDur) continue;
                float u = wt / wDur;
                float easeOut = 1.0f - (1.0f - u) * (1.0f - u) * (1.0f - u);
                float alpha = (1.0f - u) * (wIdx <= 1 ? 0.88f : 0.68f);
                if (alpha <= 0.01f) continue;
                float scaleMul = wIdx == 0 ? 0.76f : (wIdx == 1 ? 1.0f : 0.84f);
                float rad = vc.shockwaveRadius * entityScale * (0.20f + 0.85f * easeOut) * scaleMul;
                int abgr = packAbgr(pr / maxP, pg / maxP, pb / maxP, alpha);
                putHorizontalRotQuad(
                        ptr, ex, eyGround + 0.050f + wIdx * 0.006f, ez,
                        rad, wt * 1.5f, abgr, 2.8f * maxP,
                        m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                ptr += PARTICLE_QUAD_BYTES;
                addedQuads++;
                waveQ++;
            }
        }
        if (waveQ > 0 && baseRunCount + addedRuns < drawRunSlot.length) {
            int rIdx = baseRunCount + addedRuns;
            drawRunSlot[rIdx] = procShockwaveRingSlot;
            drawRunFirstQuad[rIdx] = firstWaveQ;
            drawRunQuadCount[rIdx] = waveQ;
            drawRunAdditive[rIdx] = true;
            addedRuns++;
        }

        // Group 1C: Towering 3-plane crossed vertical crimson sky pillar (procPillarBeamSlot), tuned not to occlude summon.
        int firstBeamQ = baseTotalQuads + addedQuads;
        int beamQ = 0;
        for (int i = 0; i < drawInstancesScratch.size(); i++) {
            ActiveInstance inst = drawInstancesScratch.get(i);
            KillFxDefinition.VictimEffectConfig vc = inst.def.victimEffect;
            if (vc == null || !vc.enabled) continue;
            float elapsed = (nowNanos - inst.startNanos) / 1_000_000_000.0f;
            float pTime = elapsed - vc.pillarDelaySec;
            if (pTime < 0.0f || pTime >= vc.pillarDurationSec) continue;

            float inEnv = smoothstep01(pTime / 0.085f);
            float outEnv = smoothstep01((vc.pillarDurationSec - pTime) / 0.55f);
            float env = Math.min(inEnv, outEnv);
            if (env <= 0.01f) continue;

            float entityScale = clamp(Math.max(inst.victimBbWidth / 0.6f, inst.victimBbHeight / 1.8f), 0.75f, 3.0f);
            float pulse = 0.90f + 0.10f * (float) Math.sin(pTime * 30.0f);
            float widthScale = (0.35f + 0.65f * outEnv) * (0.65f + 0.35f * inEnv) * pulse;
            float outerHalfW = vc.pillarRadius * entityScale * widthScale;
            float innerHalfW = outerHalfW * 0.40f;
            float outerH = vc.pillarHeight * entityScale * (0.55f + 0.45f * smoothstep01(pTime / 0.14f));
            float innerH = outerH * 0.78f;

            float pr = vc.pillarColor[0] * inst.colorScale[0];
            float pg = vc.pillarColor[1] * inst.colorScale[1];
            float pb = vc.pillarColor[2] * inst.colorScale[2];
            float maxP = Math.max(1.0f, Math.max(pr, Math.max(pg, pb)));
            float nr = pr / maxP, ng = pg / maxP, nb = pb / maxP;

            int abgrOuter = packAbgr(nr, ng, nb, 0.52f * env);
            int abgrCore = packAbgr(
                    clamp(0.45f + 0.55f * nr, 0.0f, 1.0f),
                    clamp(0.28f + 0.10f * ng, 0.0f, 1.0f),
                    clamp(0.22f + 0.08f * nb, 0.0f, 1.0f),
                    0.62f * env);

            float ex = (float) (inst.x - camX);
            float eyBase = (float) (inst.groundY + 0.02 - camY);
            float ez = (float) (inst.z - camZ);
            float baseAzimuth = pTime * 0.75f;

            for (int plane = 0; plane < 3; plane++) {
                if (baseTotalQuads + addedQuads + 2 > MAX_PARTICLE_QUADS) break;
                float angle = baseAzimuth + plane * ((float) Math.PI / 3.0f);
                putVerticalAxialQuad(
                        ptr, ex, eyBase, ez, outerHalfW, outerH, angle, abgrOuter, 1.55f * maxP,
                        m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                ptr += PARTICLE_QUAD_BYTES;
                addedQuads++;
                beamQ++;

                putVerticalAxialQuad(
                        ptr, ex, eyBase, ez, innerHalfW, innerH, angle + 0.26f, abgrCore, 2.05f,
                        m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
                ptr += PARTICLE_QUAD_BYTES;
                addedQuads++;
                beamQ++;
            }
        }
        if (beamQ > 0 && baseRunCount + addedRuns < drawRunSlot.length) {
            int rIdx = baseRunCount + addedRuns;
            drawRunSlot[rIdx] = procPillarBeamSlot;
            drawRunFirstQuad[rIdx] = firstBeamQ;
            drawRunQuadCount[rIdx] = beamQ;
            drawRunAdditive[rIdx] = true;
            addedRuns++;
        }

        return (addedRuns << 16) | (addedQuads & 0xFFFF);
    }

    private static void putHorizontalRotQuad(
            long ptr,
            float cx, float cy, float cz,
            float radius, float angleRad,
            int abgr, float hdrGain,
            float m00, float m10, float m20, float m30,
            float m01, float m11, float m21, float m31,
            float m02, float m12, float m22, float m32) {
        float c = (float) Math.cos(angleRad) * radius;
        float s = (float) Math.sin(angleRad) * radius;
        // Local corners (-1,-1), (+1,-1), (+1,+1), (-1,+1) rotated in XZ plane
        putWorldVertexToView(ptr, cx - c + s, cy, cz - s - c, abgr, 0.0f, 0.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 28L, cx + c + s, cy, cz + s - c, abgr, 1.0f, 0.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 56L, cx + c - s, cy, cz + s + c, abgr, 1.0f, 1.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 84L, cx - c - s, cy, cz - s + c, abgr, 0.0f, 1.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
    }

    private static void putVerticalAxialQuad(
            long ptr,
            float bx, float by, float bz,
            float halfWidth, float height, float azimuthRad,
            int abgr, float hdrGain,
            float m00, float m10, float m20, float m30,
            float m01, float m11, float m21, float m31,
            float m02, float m12, float m22, float m32) {
        float dx = (float) Math.cos(azimuthRad) * halfWidth;
        float dz = (float) Math.sin(azimuthRad) * halfWidth;
        float topY = by + height;
        // Bottom-left (u=0,v=0), bottom-right (u=1,v=0), top-right (u=1,v=1), top-left (u=0,v=1)
        putWorldVertexToView(ptr, bx - dx, by, bz - dz, abgr, 0.0f, 0.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 28L, bx + dx, by, bz + dz, abgr, 1.0f, 0.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 56L, bx + dx, topY, bz + dz, abgr, 1.0f, 1.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
        putWorldVertexToView(ptr + 84L, bx - dx, topY, bz - dz, abgr, 0.0f, 1.0f, hdrGain,
                m00, m10, m20, m30, m01, m11, m21, m31, m02, m12, m22, m32);
    }

    private static void putWorldVertexToView(
            long ptr,
            float rx, float ry, float rz,
            int abgr, float u, float v, float hdrGain,
            float m00, float m10, float m20, float m30,
            float m01, float m11, float m21, float m31,
            float m02, float m12, float m22, float m32) {
        float vx = m00 * rx + m10 * ry + m20 * rz + m30;
        float vy = m01 * rx + m11 * ry + m21 * rz + m31;
        float vz = m02 * rx + m12 * ry + m22 * rz + m32;
        putVertex(ptr, vx, vy, vz, abgr, u, v, hdrGain);
    }

    private static float smoothstep01(float x) {
        float t = clamp(x, 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    private static int packAbgr(float r, float g, float b, float a) {
        int ir = Math.min(255, Math.max(0, (int) (r * 255.0f + 0.5f)));
        int ig = Math.min(255, Math.max(0, (int) (g * 255.0f + 0.5f)));
        int ib = Math.min(255, Math.max(0, (int) (b * 255.0f + 0.5f)));
        int ia = Math.min(255, Math.max(0, (int) (a * 255.0f + 0.5f)));
        return (ia << 24) | (ib << 16) | (ig << 8) | ir;
    }

    private static float resolveFrameIndex(GunConfig.FxEmitter em, int randFrame, float seed, float normAge, int total) {
        if (total <= 1) return 0.0f;
        if (em.subRandom) return Math.max(0, Math.min(total - 1, randFrame));
        if (em.subImageCurveEval != null) {
            return clamp(em.subImageCurveEval.eval(normAge, 0, seed), 0.0f, total - 1.0f);
        }
        return clamp(eval1(null, em.subImageCurve, normAge, normAge * total, seed), 0.0f, total - 1.0f);
    }

    private static List<GunConfig.FxEmitter> resolveEmitters(KillFxDefinition def) {
        return EMITTER_CACHE.computeIfAbsent(def.id, id -> {
            List<JsonObject> expanded = new ArrayList<>();
            for (JsonElement presetEl : def.rawFxPresets) {
                JsonObject presetObj = null;
                if (presetEl.isJsonPrimitive() && presetEl.getAsJsonPrimitive().isString()) {
                    presetObj = new JsonObject();
                    presetObj.addProperty("preset", presetEl.getAsString());
                } else if (presetEl.isJsonObject()) {
                    presetObj = presetEl.getAsJsonObject();
                }
                if (presetObj != null) {
                    try {
                        FxPresetRegistry.resolvePresetEmitters(presetObj, expanded);
                    } catch (Throwable t) {
                        if (TmlDebug.ENABLED) {
                            LOG.debug("[KillFx] Failed expanding preset for {}: {}", id, t.toString());
                        }
                    }
                }
            }
            for (JsonObject emitterObj : def.rawEmitters) {
                try {
                    FxPresetRegistry.resolvePresetEmitters(emitterObj, expanded);
                } catch (Throwable t) {
                    if (TmlDebug.ENABLED) {
                        LOG.debug("[KillFx] Failed expanding emitter for {}: {}", id, t.toString());
                    }
                }
            }
            if (expanded.isEmpty()) return Collections.emptyList();

            JsonArray arr = new JsonArray();
            for (JsonObject raw : expanded) {
                JsonObject copy = raw.deepCopy();
                if (!copy.has("bone") || !copy.get("bone").isJsonPrimitive() || copy.get("bone").getAsString().isBlank()) {
                    copy.addProperty("bone", "killfx_origin");
                }
                arr.add(copy);
            }

            List<GunConfig.FxEmitter> parsed = new ArrayList<>();
            for (JsonElement el : arr) {
                JsonArray single = new JsonArray();
                single.add(el);
                JsonObject fxObj = new JsonObject();
                fxObj.add("emitters", single);
                JsonObject root = new JsonObject();
                root.add("fx", fxObj);
                try {
                    GunConfig cfg = GunConfig.parse(root);
                    parsed.addAll(cfg.fxEmitters);
                } catch (Throwable t) {
                    if (TmlDebug.ENABLED) {
                        LOG.warn("[KillFx] Skipping incompatible emitter in {}: {}", id, t.toString());
                    }
                }
            }
            return Collections.unmodifiableList(parsed);
        });
    }

    private static List<EmitterRuntime> buildEmitterRuntimes(List<GunConfig.FxEmitter> emitters) {
        if (emitters.isEmpty()) return Collections.emptyList();
        List<EmitterRuntime> list = new ArrayList<>(emitters.size());
        for (GunConfig.FxEmitter em : emitters) {
            if (!em.enabled) continue;
            float[][] bursts = em.bursts;
            if (em.duration <= 0.0f && (bursts == null || bursts.length == 0) && em.count > 0) {
                bursts = new float[][]{{0.0f, (float) em.count}};
            }
            FxEmissionSchedule schedule = new FxEmissionSchedule(
                    Math.max(0.0, em.delay),
                    Math.max(0.0, em.duration),
                    Math.max(0.0, em.rate),
                    bursts,
                    em.rateCurve,
                    em.rateScaleCurve,
                    Math.max(1.0, em.rateLimit));
            list.add(new EmitterRuntime(em, schedule));
        }
        return list;
    }

    @Nullable
    private static CompletableFuture<SummonGeoModel> getOrStartGeoFuture(
            @Nullable ResourceLocation geoLoc,
            long epoch,
            boolean priority) {
        if (geoLoc == null) return null;
        CompletableFuture<SummonGeoModel> fut = GEO_CACHE.computeIfAbsent(geoLoc, loc ->
                CompletableFuture.supplyAsync(() -> {
                    if (PREWARM_EPOCH.get() != epoch) return null;
                    SummonGeoModel parsed = SummonGeoModel.load(loc, true);
                    if (parsed == null) return null;
                    if (PREWARM_EPOCH.get() != epoch) {
                        parsed.close();
                        return null;
                    }
                    enqueueGeoVboUpload(parsed, priority);
                    return parsed;
                }, Util.backgroundExecutor()));

        if (priority) {
            fut.thenAccept(geo -> {
                if (geo != null && PREWARM_EPOCH.get() == epoch && !geo.isFullyUploaded()) {
                    enqueueGeoVboUpload(geo, true);
                }
            });
        }
        return fut;
    }

    private static void enqueueGeoVboUpload(SummonGeoModel geo, boolean priority) {
        if (geo.closed || geo.isFullyUploaded()) return;
        if (geo.vboQueued.compareAndSet(false, true)) {
            if (priority) {
                PENDING_VBO_UPLOADS.addFirst(geo);
            } else {
                PENDING_VBO_UPLOADS.offerLast(geo);
            }
        } else if (priority) {
            if (PENDING_VBO_UPLOADS.remove(geo)) {
                PENDING_VBO_UPLOADS.addFirst(geo);
            }
        }
    }

    @Nullable
    private static CompletableFuture<BedrockAnimationClip> getOrStartAnimFuture(
            @Nullable ResourceLocation animLoc,
            String clipName,
            long epoch) {
        if (animLoc == null) return null;
        String cacheKey = animLoc + "#" + clipName;
        return ANIM_CACHE.computeIfAbsent(cacheKey, k ->
                CompletableFuture.supplyAsync(() -> {
                    if (PREWARM_EPOCH.get() != epoch) return null;
                    return BedrockAnimationClip.load(animLoc, clipName, true);
                }, Util.backgroundExecutor()));
    }

    private float lerpRand(float min, float max) {
        if (max <= min) return min;
        return min + random.nextFloat() * (max - min);
    }

    private static void rotateYawDegrees(Vector3f v, float degrees) {
        if (degrees == 0.0f) return;
        double rad = Math.toRadians(degrees);
        float c = (float) Math.cos(rad);
        float s = (float) Math.sin(rad);
        float x = v.x * c + v.z * s;
        float z = -v.x * s + v.z * c;
        v.x = x;
        v.z = z;
    }

    private static float eval1(@Nullable FxCurveEvaluator eval, @Nullable float[][] arr, float t, float dflt, float seed) {
        if (eval != null) return eval.eval(t, 0, seed);
        if (arr == null || arr.length == 0 || arr[0].length < 2) return dflt;
        return evalChannel(arr, t, 1);
    }

    private static float evalColor(@Nullable FxCurveEvaluator eval, @Nullable float[][] arr, float t, int col, float seed) {
        if (eval != null) return eval.eval(t, Math.max(0, col - 1), seed);
        if (arr == null || arr.length == 0 || arr[0].length <= col) return 1.0f;
        return evalChannel(arr, t, col);
    }

    private static float evalChannel(float[][] c, float t, int col) {
        if (t <= c[0][0]) return c[0][col];
        if (t >= c[c.length - 1][0]) return c[c.length - 1][col];
        int low = 1;
        int high = c.length - 1;
        while (low < high) {
            int mid = (low + high) >>> 1;
            if (c[mid][0] < t) low = mid + 1;
            else high = mid;
        }
        float t0 = c[low - 1][0];
        float t1 = c[low][0];
        float u = (t1 - t0) < 1e-6f ? 1.0f : (t - t0) / (t1 - t0);
        return c[low - 1][col] + (c[low][col] - c[low - 1][col]) * u;
    }

    private static float clamp(float v, float min, float max) {
        if (!Float.isFinite(v)) return min;
        return Math.max(min, Math.min(max, v));
    }

    @Nullable
    public static ResourceLocation resolveClientTexture(@Nullable ResourceLocation texLoc) {
        if (texLoc == null) return null;
        Optional<ResourceLocation> cached = TEXTURE_CACHE.get(texLoc);
        if (cached != null) return cached.orElse(texLoc);

        ResourceLocation resolved = texLoc;
        Minecraft mc = Minecraft.getInstance();
        if (mc != null && mc.getResourceManager() != null
                && mc.getResourceManager().getResource(texLoc).isEmpty()) {
            byte[] bytes = CharmCatalog.readTaczAssetBytes(texLoc);
            if (bytes != null) {
                try {
                    NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                    ResourceLocation dynId = ResourceLocation.tryBuild(
                            "taczmeshloader",
                            "dynamic/killfx_tex/" + texLoc.getNamespace() + "/" + texLoc.getPath());
                    if (dynId != null && RenderSystem.isOnRenderThread()) {
                        DynamicTexture dyn = new DynamicTexture(img);
                        dyn.setFilter(true, false);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
                        mc.getTextureManager().register(dynId, dyn);
                        resolved = dynId;
                    } else if (dynId != null) {
                        PENDING_FALLBACK_TEX_UPLOADS.offer(new FallbackDecodedTexture(texLoc, img, PREWARM_EPOCH.get()));
                        return dynId;
                    } else {
                        img.close();
                    }
                } catch (Throwable t) {
                    if (TmlDebug.ENABLED) {
                        LOG.warn("[KillFx] Failed loading fallback texture {}: {}", texLoc, t.toString());
                    }
                }
            }
        }
        TEXTURE_CACHE.put(texLoc, Optional.of(resolved));
        return resolved;
    }

    @Nullable
    private static JsonObject readJson(ResourceLocation loc, boolean allowResourceManager) {
        if (allowResourceManager) {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getResourceManager() != null) {
                Optional<Resource> res = mc.getResourceManager().getResource(loc);
                if (res.isPresent()) {
                    try (InputStream is = res.get().open();
                         JsonReader jr = new JsonReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                        jr.setLenient(true);
                        JsonElement el = JsonParser.parseReader(jr);
                        if (el != null && el.isJsonObject()) return el.getAsJsonObject();
                    } catch (Throwable t) {
                        if (TmlDebug.ENABLED) {
                            LOG.warn("[KillFx] Failed reading resource {}: {}", loc, t.toString());
                        }
                    }
                }
            }
        }
        byte[] fallback = CharmCatalog.readTaczAssetBytes(loc);
        if (fallback == null) return null;
        try (JsonReader jr = new JsonReader(new StringReader(new String(fallback, StandardCharsets.UTF_8)))) {
            jr.setLenient(true);
            JsonElement el = JsonParser.parseReader(jr);
            return (el != null && el.isJsonObject()) ? el.getAsJsonObject() : null;
        } catch (Throwable t) {
            if (TmlDebug.ENABLED) {
                LOG.warn("[KillFx] Failed parsing fallback resource {}: {}", loc, t.toString());
            }
            return null;
        }
    }

    private static final class KillFxShaderInstance extends ShaderInstance {
        KillFxShaderInstance(ResourceProvider provider, ResourceLocation loc, VertexFormat format) throws IOException {
            super(provider, loc, format);
        }

        @Override
        public void apply() {
            int tex0 = RenderSystem.getShaderTexture(0);
            if (tex0 > 0 && !GL11.glIsTexture(tex0)) {
                RenderSystem.setShaderTexture(0, 0);
            }
            super.apply();
            if (!OculusStateGuard.shouldOverrideShaders()) {
                if (OculusStateGuard.isDepthColorLocked()) {
                    OculusStateGuard.unlockDepthColor();
                }
                if (OculusStateGuard.isBlendLocked()) {
                    OculusStateGuard.unlockBlend();
                }
            }
        }
    }

    private static final class FallbackDecodedTexture {
        final ResourceLocation origLoc;
        @Nullable
        NativeImage image;
        final long epoch;

        FallbackDecodedTexture(ResourceLocation origLoc, NativeImage image, long epoch) {
            this.origLoc = origLoc;
            this.image = image;
            this.epoch = epoch;
        }

        void registerOnRenderThread(TextureManager tm) {
            NativeImage img = this.image;
            this.image = null;
            if (img == null) return;
            if (PREWARM_EPOCH.get() != epoch) {
                img.close();
                return;
            }
            ResourceLocation dynId = ResourceLocation.tryBuild(
                    "taczmeshloader",
                    "dynamic/killfx_tex/" + origLoc.getNamespace() + "/" + origLoc.getPath());
            if (dynId != null) {
                DynamicTexture dyn = new DynamicTexture(img);
                dyn.setFilter(true, false);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
                GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
                tm.register(dynId, dyn);
                TEXTURE_CACHE.put(origLoc, Optional.of(dynId));
                acquireParticleTextureSlot(dynId);
            } else {
                img.close();
                TEXTURE_CACHE.putIfAbsent(origLoc, Optional.of(origLoc));
            }
        }

        void closeImage() {
            NativeImage img = this.image;
            this.image = null;
            if (img != null) {
                try {
                    img.close();
                } catch (Throwable ignored) {}
            }
        }
    }

    private static final class ActiveInstance {
        final KillFxDefinition def;
        final double x, groundY, y, particleBaseY, z;
        final float victimBbHeight;
        final float victimBbWidth;
        final int victimEntityId;
        final float yawDegrees;
        final long startNanos;
        @Nullable final CompletableFuture<SummonGeoModel> geoFuture;
        @Nullable final CompletableFuture<BedrockAnimationClip> animFuture;
        @Nullable final ResourceLocation baseTex;
        @Nullable final ResourceLocation emissiveTex;
        final float[] colorScale;
        final boolean tintBaseWithColorScale;
        final List<EmitterRuntime> emitters;

        ActiveInstance(
                KillFxDefinition def,
                double x, double groundY, double y, double particleBaseY, double z,
                float victimBbHeight, float victimBbWidth, int victimEntityId,
                float yawDegrees,
                long startNanos,
                @Nullable CompletableFuture<SummonGeoModel> geoFuture,
                @Nullable CompletableFuture<BedrockAnimationClip> animFuture,
                @Nullable ResourceLocation baseTex,
                @Nullable ResourceLocation emissiveTex,
                float[] colorScale,
                boolean tintBaseWithColorScale,
                List<EmitterRuntime> emitters) {
            this.def = def;
            this.x = x;
            this.groundY = groundY;
            this.y = y;
            this.particleBaseY = particleBaseY;
            this.z = z;
            this.victimBbHeight = victimBbHeight;
            this.victimBbWidth = victimBbWidth;
            this.victimEntityId = victimEntityId;
            this.yawDegrees = yawDegrees;
            this.startNanos = startNanos;
            this.geoFuture = geoFuture;
            this.animFuture = animFuture;
            this.baseTex = baseTex;
            this.emissiveTex = emissiveTex;
            this.colorScale = colorScale;
            this.tintBaseWithColorScale = tintBaseWithColorScale;
            this.emitters = emitters;
        }

        boolean allSchedulesDone() {
            for (int i = 0; i < emitters.size(); i++) {
                if (!emitters.get(i).schedule.done()) return false;
            }
            return true;
        }
    }

    private record EmitterRuntime(GunConfig.FxEmitter emitter, FxEmissionSchedule schedule) {}

    /**
     * Single-VBO static hardware triangle mesh ({@code POSITION_COLOR_TEX}).
     * Vertex color stores baked 3-point hemispherical {@code shade}; {@code killfx_summon.fsh} switches between
     * lit base ({@code uLitMix = 1.0}) and unlit emissive ({@code uLitMix = 0.0}). Releases CPU arrays once uploaded.
     */
    private static final class SummonVboMesh {
        private static ByteBufferBuilder sharedUploadAllocator;

        final int vertexCount;
        @Nullable private float[] posX, posY, posZ;
        @Nullable private float[] shades;
        @Nullable private float[] uvU, uvV;
        @Nullable VertexBuffer vbo;

        private SummonVboMesh(int vertexCount, float[] posX, float[] posY, float[] posZ,
                              float[] shades, float[] uvU, float[] uvV) {
            this.vertexCount = vertexCount;
            this.posX = posX;
            this.posY = posY;
            this.posZ = posZ;
            this.shades = shades;
            this.uvU = uvU;
            this.uvV = uvV;
        }

        @Nullable
        static SummonVboMesh parse(JsonObject pm, float texW, float texH, float[] pivot) {
            JsonArray posArr = pm.getAsJsonArray("positions");
            JsonArray uvArr = pm.getAsJsonArray("uvs");
            JsonArray polyArr = pm.getAsJsonArray("polys");
            if (posArr == null || uvArr == null || polyArr == null || polyArr.size() == 0) {
                return null;
            }
            boolean normalizedUvs = !pm.has("normalized_uvs") || pm.get("normalized_uvs").getAsBoolean();
            JsonArray normArr = pm.has("normals") && pm.get("normals").isJsonArray()
                    ? pm.getAsJsonArray("normals") : null;

            float[][] positions = parseFloat2D(posArr, 3);
            float[][] normals = normArr != null ? parseFloat2D(normArr, 3) : new float[0][0];
            float[][] uvs = parseFloat2D(uvArr, 2);

            int triCount = 0;
            for (int p = 0; p < polyArr.size(); p++) {
                JsonElement pe = polyArr.get(p);
                if (pe != null && pe.isJsonArray()) {
                    int n = pe.getAsJsonArray().size();
                    if (n >= 3) triCount += (n - 2);
                }
            }
            if (triCount == 0) return null;

            int vCount = triCount * 3;
            float[] px = new float[vCount];
            float[] py = new float[vCount];
            float[] pz = new float[vCount];
            float[] nxArr = new float[vCount];
            float[] nyArr = new float[vCount];
            float[] nzArr = new float[vCount];
            float[] u = new float[vCount];
            float[] v = new float[vCount];
            boolean[] needsSmooth = new boolean[vCount];
            Map<Long, float[]> smoothAccum = null;

            float pivX = pivot[0];
            float pivY = pivot[1];
            float pivZ = pivot[2];
            int out = 0;

            for (int p = 0; p < polyArr.size(); p++) {
                JsonElement pe = polyArr.get(p);
                if (pe == null || !pe.isJsonArray()) continue;
                JsonArray face = pe.getAsJsonArray();
                int fn = face.size();
                if (fn < 3) continue;

                for (int k = 1; k + 1 < fn; k++) {
                    int[] cornerIndices = {0, k, k + 1};
                    float[] triVx = new float[3], triVy = new float[3], triVz = new float[3];
                    float[] triNx = new float[3], triNy = new float[3], triNz = new float[3];
                    float[] triU = new float[3], triV = new float[3];
                    boolean[] triNeedSmooth = new boolean[3];
                    boolean valid = true;

                    for (int c = 0; c < 3; c++) {
                        JsonArray vd = face.get(cornerIndices[c]).getAsJsonArray();
                        int pi = vd.size() > 0 ? vd.get(0).getAsInt() : 0;
                        int ni = vd.size() > 1 ? vd.get(1).getAsInt() : -1;
                        int ui = vd.size() > 2 ? vd.get(2).getAsInt() : 0;
                        if (pi < 0 || pi >= positions.length) {
                            valid = false;
                            break;
                        }
                        float[] rawPos = positions[pi];
                        triVx[c] = (rawPos[0] - pivX) / 16.0f;
                        triVy[c] = -(rawPos[1] - pivY) / 16.0f;
                        triVz[c] = (rawPos[2] - pivZ) / 16.0f;

                        if (ui >= 0 && ui < uvs.length) {
                            float[] rawUv = uvs[ui];
                            float ru = normalizedUvs ? rawUv[0] : (rawUv[0] / texW);
                            float rv = normalizedUvs ? rawUv[1] : (rawUv[1] / texH);
                            triU[c] = Float.isFinite(ru) ? ru : 0.0f;
                            triV[c] = Float.isFinite(rv) ? (1.0f - rv) : 0.0f;
                        }

                        if (ni >= 0 && ni < normals.length) {
                            float[] rn = normals[ni];
                            float x = rn[0], y = -rn[1], z = rn[2];
                            float len = (float) Math.sqrt(x * x + y * y + z * z);
                            if (Float.isFinite(len) && len > 1e-6f) {
                                triNx[c] = x / len;
                                triNy[c] = y / len;
                                triNz[c] = z / len;
                            } else {
                                triNeedSmooth[c] = true;
                            }
                        } else {
                            triNeedSmooth[c] = true;
                        }
                    }
                    if (!valid) continue;

                    float fux = triVx[1] - triVx[0], fuy = triVy[1] - triVy[0], fuz = triVz[1] - triVz[0];
                    float fvx = triVx[2] - triVx[0], fvy = triVy[2] - triVy[0], fvz = triVz[2] - triVz[0];
                    float fnx = fuy * fvz - fuz * fvy;
                    float fny = fuz * fvx - fux * fvz;
                    float fnz = fux * fvy - fuy * fvx;
                    float flen = (float) Math.sqrt(fnx * fnx + fny * fny + fnz * fnz);
                    if (Float.isFinite(flen) && flen > 1e-7f) {
                        fnx /= flen; fny /= flen; fnz /= flen;
                    } else {
                        fnx = 0.0f; fny = -1.0f; fnz = 0.0f;
                    }

                    for (int c = 0; c < 3; c++) {
                        int idx = out++;
                        px[idx] = triVx[c];
                        py[idx] = triVy[c];
                        pz[idx] = triVz[c];
                        u[idx] = triU[c];
                        v[idx] = triV[c];
                        if (triNeedSmooth[c]) {
                            needsSmooth[idx] = true;
                            if (smoothAccum == null) smoothAccum = new HashMap<>();
                            long key = quantizePosKey(triVx[c], triVy[c], triVz[c]);
                            float[] acc = smoothAccum.computeIfAbsent(key, kk -> new float[3]);
                            acc[0] += fnx;
                            acc[1] += fny;
                            acc[2] += fnz;
                        } else {
                            nxArr[idx] = triNx[c];
                            nyArr[idx] = triNy[c];
                            nzArr[idx] = triNz[c];
                        }
                    }
                }
            }

            if (out == 0) return null;
            float[] shades = new float[out];
            for (int i = 0; i < out; i++) {
                float nx = nxArr[i], ny = nyArr[i], nz = nzArr[i];
                if (needsSmooth[i] && smoothAccum != null) {
                    float[] acc = smoothAccum.get(quantizePosKey(px[i], py[i], pz[i]));
                    if (acc != null) {
                        float len = (float) Math.sqrt(acc[0] * acc[0] + acc[1] * acc[1] + acc[2] * acc[2]);
                        if (Float.isFinite(len) && len > 1e-6f) {
                            nx = acc[0] / len;
                            ny = acc[1] / len;
                            nz = acc[2] / len;
                        }
                    }
                }
                shades[i] = clamp(0.68f + 0.20f * (-ny) + 0.12f * nz, 0.52f, 1.0f);
            }

            if (out < vCount) {
                return new SummonVboMesh(
                        out,
                        Arrays.copyOf(px, out),
                        Arrays.copyOf(py, out),
                        Arrays.copyOf(pz, out),
                        shades,
                        Arrays.copyOf(u, out),
                        Arrays.copyOf(v, out));
            }
            return new SummonVboMesh(out, px, py, pz, shades, u, v);
        }

        private static long quantizePosKey(float x, float y, float z) {
            long qx = Math.round(x * 1024.0f) & 0x1FFFFFL;
            long qy = Math.round(y * 1024.0f) & 0x1FFFFFL;
            long qz = Math.round(z * 1024.0f) & 0x1FFFFFL;
            return (qx << 42) | (qy << 21) | qz;
        }

        private static float[][] parseFloat2D(JsonArray arr, int cols) {
            float[][] out = new float[arr.size()][cols];
            for (int i = 0; i < arr.size(); i++) {
                JsonElement el = arr.get(i);
                if (el != null && el.isJsonArray()) {
                    JsonArray row = el.getAsJsonArray();
                    for (int c = 0; c < cols && c < row.size(); c++) {
                        float val = row.get(c).getAsFloat();
                        out[i][c] = Float.isFinite(val) ? val : 0.0f;
                    }
                }
            }
            return out;
        }

        private static ByteBufferBuilder acquireUploadAllocator(int minBytes) {
            if (RenderSystem.isOnRenderThread()) {
                if (sharedUploadAllocator == null) {
                    sharedUploadAllocator = new ByteBufferBuilder(Math.max(8192, minBytes));
                }
                sharedUploadAllocator.discard();
                return sharedUploadAllocator;
            }
            return new ByteBufferBuilder(Math.max(256, minBytes));
        }

        void ensureUploaded() {
            if (vertexCount == 0 || vbo != null) return;
            float[] lx = this.posX, ly = this.posY, lz = this.posZ;
            float[] ls = this.shades, lu = this.uvU, lv = this.uvV;
            if (lx == null || ly == null || lz == null || ls == null || lu == null || lv == null) return;

            VertexBuffer vb = new VertexBuffer(VertexBuffer.Usage.STATIC);
            ByteBufferBuilder alloc = acquireUploadAllocator(vertexCount * DefaultVertexFormat.POSITION_TEX_COLOR.getVertexSize());
            BufferBuilder builder = new BufferBuilder(alloc, VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_TEX_COLOR);
            for (int i = 0; i < vertexCount; i++) {
                int c = Math.max(0, Math.min(255, Math.round(ls[i] * 255.0f)));
                builder.addVertex(lx[i], ly[i], lz[i])
                        .setColor(c, c, c, 255)
                        .setUv(lu[i], lv[i]);
            }
            MeshData mesh = builder.build();
            if (mesh != null) {
                vb.bind();
                vb.upload(mesh);
                VertexBuffer.unbind();
                this.vbo = vb;
            } else {
                vb.close();
            }
            if (alloc != sharedUploadAllocator) {
                alloc.close();
            }
            // Release CPU heap arrays immediately after static GPU VBO upload.
            this.posX = null;
            this.posY = null;
            this.posZ = null;
            this.shades = null;
            this.uvU = null;
            this.uvV = null;
        }

        void close() {
            VertexBuffer vb = this.vbo;
            this.vbo = null;
            this.posX = null;
            this.posY = null;
            this.posZ = null;
            this.shades = null;
            this.uvU = null;
            this.uvV = null;
            if (vb != null) {
                if (RenderSystem.isOnRenderThread()) {
                    vb.close();
                } else {
                    RenderSystem.recordRenderCall(vb::close);
                }
            }
        }
    }

    private static final class GeoBone {
        final String name;
        @Nullable final String parentName;
        int parentIndex = -1;
        final float[] absPivot;
        final float[] relPivotYDown = new float[3];
        final float[] restRotRad;
        final float[] restScale;
        final boolean additiveOnly;
        @Nullable final SummonVboMesh vboMesh;
        final List<GeoBone> children = new ArrayList<>();

        GeoBone(String name, @Nullable String parentName, float[] absPivot, float[] restRotRad,
                float[] restScale, boolean additiveOnly, @Nullable SummonVboMesh vboMesh) {
            this.name = name;
            this.parentName = parentName;
            this.absPivot = absPivot;
            this.restRotRad = restRotRad;
            this.restScale = restScale;
            this.additiveOnly = additiveOnly;
            this.vboMesh = vboMesh;
        }
    }

    private static final class SummonGeoModel {
        final List<GeoBone> rootBones;
        final List<GeoBone> allBones;
        final AtomicBoolean vboQueued = new AtomicBoolean(false);
        volatile boolean closed = false;
        private int preuploadCursor = 0;

        SummonGeoModel(List<GeoBone> rootBones, List<GeoBone> allBones) {
            this.rootBones = rootBones;
            this.allBones = allBones;
        }

        boolean isFullyUploaded() {
            return preuploadCursor >= allBones.size();
        }

        boolean uploadUntilDeadline(long deadlineNs) {
            while (preuploadCursor < allBones.size()) {
                if (closed) return true;
                GeoBone b = allBones.get(preuploadCursor++);
                if (b.vboMesh != null && b.vboMesh.vbo == null) {
                    b.vboMesh.ensureUploaded();
                    if (System.nanoTime() >= deadlineNs) {
                        break;
                    }
                }
            }
            return preuploadCursor >= allBones.size();
        }

        void close() {
            closed = true;
            for (GeoBone b : allBones) {
                if (b.vboMesh != null) b.vboMesh.close();
            }
        }

        @Nullable
        static SummonGeoModel load(ResourceLocation loc, boolean allowResourceManager) {
            JsonObject root = readJson(loc, allowResourceManager);
            if (root == null) return null;
            JsonObject geom = findGeometryObject(root);
            if (geom == null || !geom.has("bones") || !geom.get("bones").isJsonArray()) return null;

            float texW = 64.0f;
            float texH = 64.0f;
            if (geom.has("description") && geom.get("description").isJsonObject()) {
                JsonObject desc = geom.getAsJsonObject("description");
                texW = desc.has("texture_width") ? Math.max(1.0f, desc.get("texture_width").getAsFloat()) : 64.0f;
                texH = desc.has("texture_height") ? Math.max(1.0f, desc.get("texture_height").getAsFloat()) : 64.0f;
            }

            Map<String, GeoBone> byName = new LinkedHashMap<>();
            List<GeoBone> rawList = new ArrayList<>();
            for (JsonElement el : geom.getAsJsonArray("bones")) {
                if (el == null || !el.isJsonObject()) continue;
                JsonObject bo = el.getAsJsonObject();
                String name = bo.has("name") ? bo.get("name").getAsString() : "";
                if (name.isEmpty()) continue;
                String parent = bo.has("parent") && bo.get("parent").isJsonPrimitive() ? bo.get("parent").getAsString() : null;
                float[] pivot = readVec3(bo.get("pivot"), 0.0f);
                float[] rotDeg = readVec3(bo.get("rotation"), 0.0f);
                float[] rotRad = {rotDeg[0] * DEG_TO_RAD, rotDeg[1] * DEG_TO_RAD, rotDeg[2] * DEG_TO_RAD};
                float[] scale = readVec3(bo.get("scale"), 1.0f);
                boolean additiveOnly = (bo.has("render_mode") && bo.get("render_mode").isJsonPrimitive()
                        && "additive".equalsIgnoreCase(bo.get("render_mode").getAsString()))
                        || (bo.has("additive") && bo.get("additive").isJsonPrimitive() && bo.get("additive").getAsBoolean());

                SummonVboMesh vboMesh = null;
                if (bo.has("poly_mesh") && bo.get("poly_mesh").isJsonObject()) {
                    JsonObject pm = bo.getAsJsonObject("poly_mesh");
                    if (pm.has("polys") && pm.get("polys").isJsonArray() && pm.getAsJsonArray("polys").size() > 0) {
                        try {
                            vboMesh = SummonVboMesh.parse(pm, texW, texH, pivot);
                        } catch (Throwable t) {
                            if (TmlDebug.ENABLED) {
                                LOG.warn("[KillFx] Failed building VBO mesh for bone {} in {}: {}", name, loc, t.toString());
                            }
                        }
                    }
                }

                GeoBone bone = new GeoBone(name, parent, pivot, rotRad, scale, additiveOnly, vboMesh);
                byName.put(name, bone);
                rawList.add(bone);
            }

            List<GeoBone> roots = new ArrayList<>();
            for (GeoBone bone : rawList) {
                GeoBone parent = bone.parentName != null ? byName.get(bone.parentName) : null;
                if (parent != null) {
                    bone.relPivotYDown[0] = (bone.absPivot[0] - parent.absPivot[0]) / 16.0f;
                    bone.relPivotYDown[1] = (parent.absPivot[1] - bone.absPivot[1]) / 16.0f;
                    bone.relPivotYDown[2] = (bone.absPivot[2] - parent.absPivot[2]) / 16.0f;
                    parent.children.add(bone);
                } else {
                    bone.relPivotYDown[0] = bone.absPivot[0] / 16.0f;
                    bone.relPivotYDown[1] = -bone.absPivot[1] / 16.0f;
                    bone.relPivotYDown[2] = bone.absPivot[2] / 16.0f;
                    roots.add(bone);
                }
            }

            List<GeoBone> ordered = new ArrayList<>(rawList.size());
            for (GeoBone rootBone : roots) {
                appendTopological(rootBone, -1, ordered);
            }
            return new SummonGeoModel(roots, ordered);
        }

        private static void appendTopological(GeoBone bone, int parentIndex, List<GeoBone> out) {
            int myIndex = out.size();
            bone.parentIndex = parentIndex;
            out.add(bone);
            for (GeoBone child : bone.children) {
                appendTopological(child, myIndex, out);
            }
        }

        @Nullable
        private static JsonObject findGeometryObject(JsonObject root) {
            if (root.has("minecraft:geometry") && root.get("minecraft:geometry").isJsonArray()) {
                JsonArray arr = root.getAsJsonArray("minecraft:geometry");
                if (arr.size() > 0 && arr.get(0).isJsonObject()) {
                    return arr.get(0).getAsJsonObject();
                }
            }
            for (Map.Entry<String, JsonElement> e : root.entrySet()) {
                if (e.getKey().startsWith("geometry.") && e.getValue().isJsonObject()) {
                    return e.getValue().getAsJsonObject();
                }
            }
            return null;
        }

        private static float[] readVec3(@Nullable JsonElement el, float fallback) {
            float[] out = {fallback, fallback, fallback};
            if (el == null || !el.isJsonArray()) return out;
            JsonArray arr = el.getAsJsonArray();
            for (int i = 0; i < 3 && i < arr.size(); i++) {
                JsonElement c = arr.get(i);
                if (c != null && c.isJsonPrimitive() && c.getAsJsonPrimitive().isNumber()) {
                    float v = c.getAsFloat();
                    out[i] = Float.isFinite(v) ? v : fallback;
                }
            }
            return out;
        }
    }

    private static final class BoneAnimChannels {
        @Nullable final Vec3Track position;
        @Nullable final Vec3Track rotation;
        @Nullable final Vec3Track scale;

        BoneAnimChannels(@Nullable Vec3Track position, @Nullable Vec3Track rotation, @Nullable Vec3Track scale) {
            this.position = position;
            this.rotation = rotation;
            this.scale = scale;
        }
    }

    private static final class BedrockAnimationClip {
        final float length;
        final boolean loop;
        final Map<String, BoneAnimChannels> bones;

        BedrockAnimationClip(float length, boolean loop, Map<String, BoneAnimChannels> bones) {
            this.length = length;
            this.loop = loop;
            this.bones = bones;
        }

        @Nullable
        static BedrockAnimationClip load(ResourceLocation loc, String desiredClip, boolean allowResourceManager) {
            JsonObject root = readJson(loc, allowResourceManager);
            if (root == null || !root.has("animations") || !root.get("animations").isJsonObject()) {
                return null;
            }
            JsonObject anims = root.getAsJsonObject("animations");
            JsonObject clipObj = null;
            if (desiredClip != null && !desiredClip.isEmpty() && anims.has(desiredClip) && anims.get(desiredClip).isJsonObject()) {
                clipObj = anims.getAsJsonObject(desiredClip);
            } else {
                for (Map.Entry<String, JsonElement> e : anims.entrySet()) {
                    if (e.getValue() != null && e.getValue().isJsonObject()) {
                        clipObj = e.getValue().getAsJsonObject();
                        break;
                    }
                }
            }
            if (clipObj == null) return null;

            float length = clipObj.has("animation_length") ? Math.max(0.01f, clipObj.get("animation_length").getAsFloat()) : 0.0f;
            boolean loop = clipObj.has("loop") && clipObj.get("loop").isJsonPrimitive() && clipObj.get("loop").getAsBoolean();
            Map<String, BoneAnimChannels> bones = new HashMap<>();

            if (clipObj.has("bones") && clipObj.get("bones").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : clipObj.getAsJsonObject("bones").entrySet()) {
                    if (!e.getValue().isJsonObject()) continue;
                    JsonObject bo = e.getValue().getAsJsonObject();
                    Vec3Track pos = Vec3Track.parse(bo.get("position"));
                    Vec3Track rot = Vec3Track.parse(bo.get("rotation"));
                    Vec3Track scl = Vec3Track.parse(bo.get("scale"));
                    if (pos != null || rot != null || scl != null) {
                        bones.put(e.getKey(), new BoneAnimChannels(pos, rot, scl));
                    }
                }
            }
            if (length <= 0.0f) {
                for (BoneAnimChannels ch : bones.values()) {
                    if (ch.position != null) length = Math.max(length, ch.position.maxTime());
                    if (ch.rotation != null) length = Math.max(length, ch.rotation.maxTime());
                    if (ch.scale != null) length = Math.max(length, ch.scale.maxTime());
                }
            }
            return new BedrockAnimationClip(length, loop, bones);
        }
    }

    private static final class Vec3Track {
        final float[] times;
        final float[][] preValues;
        final float[][] postValues;
        final boolean[] catmull;

        Vec3Track(float[] times, float[][] preValues, float[][] postValues, boolean[] catmull) {
            this.times = times;
            this.preValues = preValues;
            this.postValues = postValues;
            this.catmull = catmull;
        }

        float maxTime() {
            return times.length > 0 ? times[times.length - 1] : 0.0f;
        }

        @Nullable
        static Vec3Track parse(@Nullable JsonElement el) {
            if (el == null || el.isJsonNull()) return null;
            if (el.isJsonArray() || el.isJsonPrimitive()) {
                float[] v = readKeyVec(el);
                return new Vec3Track(new float[]{0.0f}, new float[][]{v}, new float[][]{v}, new boolean[]{false});
            }
            if (!el.isJsonObject()) return null;

            JsonObject obj = el.getAsJsonObject();
            List<KeyframeEntry> entries = new ArrayList<>();
            for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                float t;
                try {
                    t = Float.parseFloat(e.getKey());
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (!Float.isFinite(t)) continue;
                JsonElement val = e.getValue();
                if (val == null || val.isJsonNull()) continue;

                float[] pre;
                float[] post;
                boolean isCatmull = false;
                if (val.isJsonObject()) {
                    JsonObject kf = val.getAsJsonObject();
                    isCatmull = kf.has("lerp_mode")
                            && kf.get("lerp_mode").isJsonPrimitive()
                            && "catmullrom".equalsIgnoreCase(kf.get("lerp_mode").getAsString());
                    JsonElement postEl = kf.has("post") ? kf.get("post") : kf.get("vector");
                    JsonElement preEl = kf.has("pre") ? kf.get("pre") : postEl;
                    if (postEl == null && preEl != null) postEl = preEl;
                    if (preEl == null) continue;
                    pre = readKeyVec(preEl);
                    post = readKeyVec(postEl);
                } else {
                    pre = readKeyVec(val);
                    post = pre;
                }
                entries.add(new KeyframeEntry(t, pre, post, isCatmull));
            }
            if (entries.isEmpty()) return null;
            entries.sort((a, b) -> Float.compare(a.t, b.t));

            int n = entries.size();
            float[] times = new float[n];
            float[][] preVals = new float[n][];
            float[][] postVals = new float[n][];
            boolean[] cats = new boolean[n];
            for (int i = 0; i < n; i++) {
                KeyframeEntry k = entries.get(i);
                times[i] = k.t;
                preVals[i] = k.pre;
                postVals[i] = k.post;
                cats[i] = k.catmull;
            }
            return new Vec3Track(times, preVals, postVals, cats);
        }

        private static float[] readKeyVec(JsonElement el) {
            if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                float v = sanitizeFinite(el.getAsFloat());
                return new float[]{v, v, v};
            }
            if (el.isJsonArray()) {
                JsonArray arr = el.getAsJsonArray();
                float[] v = new float[3];
                for (int i = 0; i < 3 && i < arr.size(); i++) {
                    JsonElement c = arr.get(i);
                    v[i] = (c != null && c.isJsonPrimitive() && c.getAsJsonPrimitive().isNumber())
                            ? sanitizeFinite(c.getAsFloat()) : 0.0f;
                }
                return v;
            }
            return new float[]{0.0f, 0.0f, 0.0f};
        }

        private static float sanitizeFinite(float v) {
            return Float.isFinite(v) ? v : 0.0f;
        }

        void evaluate(float t, float[] out) {
            int n = times.length;
            if (n == 0) return;
            if (t <= times[0] || n == 1) {
                System.arraycopy(postValues[0], 0, out, 0, 3);
                return;
            }
            if (t >= times[n - 1]) {
                System.arraycopy(preValues[n - 1], 0, out, 0, 3);
                return;
            }
            int lo = 1;
            int hi = n - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] < t) lo = mid + 1;
                else hi = mid;
            }
            int i0 = lo - 1;
            int i1 = lo;
            float dt = times[i1] - times[i0];
            float u = dt < 1e-6f ? 1.0f : (t - times[i0]) / dt;

            if (catmull[i0] || catmull[i1]) {
                float[] p0 = i0 > 0 ? postValues[i0 - 1] : postValues[i0];
                float[] p1 = postValues[i0];
                float[] p2 = preValues[i1];
                float[] p3 = (i1 + 1 < n) ? preValues[i1 + 1] : preValues[i1];
                float u2 = u * u;
                float u3 = u2 * u;
                for (int a = 0; a < 3; a++) {
                    out[a] = 0.5f * ((2.0f * p1[a])
                            + (-p0[a] + p2[a]) * u
                            + (2.0f * p0[a] - 5.0f * p1[a] + 4.0f * p2[a] - p3[a]) * u2
                            + (-p0[a] + 3.0f * p1[a] - 3.0f * p2[a] + p3[a]) * u3);
                }
            } else {
                float[] a = postValues[i0];
                float[] b = preValues[i1];
                for (int axis = 0; axis < 3; axis++) {
                    out[axis] = a[axis] + (b[axis] - a[axis]) * u;
                }
            }
        }

        private record KeyframeEntry(float t, float[] pre, float[] post, boolean catmull) {}
    }
}
