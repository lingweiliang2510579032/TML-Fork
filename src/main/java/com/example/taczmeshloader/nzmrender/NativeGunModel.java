package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.client.RenderedHand;
import com.example.taczmeshloader.client.TmlAsyncTexturePreloader;
import com.example.taczmeshloader.nzmfx.ExGunFxProfile;
import com.example.taczmeshloader.nzmfx.NzmScorpionFx;
import com.example.taczmeshloader.nzmrender.material.DrawState;
import com.example.taczmeshloader.nzmrender.material.NativeGpuMesh;
import com.example.taczmeshloader.nzmrender.material.NativeMaterials;
import com.example.taczmeshloader.nzmrender.material.NativeShadowGpuRoute;
import com.example.taczmeshloader.render.BloomPostProcessor;
import com.example.taczmeshloader.render.GpuStageTimer;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.scorpion.ScorpionClock;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.client.ScorpionClient;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import com.example.taczmeshloader.scorpion.client.ScorpionTracerAnchors;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.other.GunModelTypeManager;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.renderer.item.AnimateGeoItemRenderer;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import com.tacz.guns.compat.ar.ARCompat;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import com.example.taczmeshloader.util.TmlItemData;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/** Native NZM rig presentation; authoritative dual-wield state stays in scorpion/. */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT)
public final class NativeGunModel extends TaczPolyMeshGunModel {
    private static final Logger LOG = LogManager.getLogger("NZMNativeGun");
    private static final long GPU_WARM_BUDGET_NS = 1_200_000L;

    private record GpuWarmEntry(NativeSkeletalMesh mesh, boolean withFppFilter) {}
    private static final Queue<GpuWarmEntry> GPU_WARM_QUEUE = new ConcurrentLinkedQueue<>();

    private record LoadedBundle(NativePresentation presentation, NativeMaterials materials) {}
    private static final Object PRELOAD_STATE_LOCK = new Object();
    private static final AtomicInteger CACHE_GENERATION = new AtomicInteger();
    private static final ConcurrentHashMap<ResourceLocation, CompletableFuture<LoadedBundle>> PRELOAD_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ResourceLocation, LoadedBundle> COMPLETED_BUNDLES = new ConcurrentHashMap<>();
    private static volatile ResourceManager pendingPreloadRm;
    private static volatile Set<ResourceLocation> pendingPreloadModels;

    private NativePresentation presentation;
    private NativeMaterials materials;
    private final AtomicInteger loadGeneration = new AtomicInteger();
    private NativePresentation prioritizedPresentation;
    private String prioritizedSkinId;

    private final Map<String, Map<String, NativeSkeletalMesh.BonePose>> poses = new HashMap<>();
    private final Map<String, NativeAnimationPlayback> playing = new HashMap<>();
    private final Map<UUID, FirePair> firePairs = new HashMap<>();
    private final Map<Player, NativeSwitchInterruption> switchInterruptions = new WeakHashMap<>();
    private final Map<Player, NativeGeometrySwitch> geometrySwitches = new WeakHashMap<>();
    private final Map<Player, NativeHandSwitch> handSwitches = new WeakHashMap<>();
    private final Map<Player, NativePoseTransition> poseTransitions = new WeakHashMap<>();
    private final NativeSourceAnchors sourceAnchors = new NativeSourceAnchors();
    private final NativeHandPlacement handPlacement = new NativeHandPlacement();
    private final NativeShadowFrame shadowFrames = new NativeShadowFrame();
    private final Matrix4f placedLeft = new Matrix4f(), placedRight = new Matrix4f(), sourceBase = new Matrix4f();
    private final Matrix4f fxMvScratch = new Matrix4f(), fxViewLeftScratch = new Matrix4f(), fxViewRightScratch = new Matrix4f(), fxViewBaseScratch = new Matrix4f();
    private final NativeExternalAction externalClock = new NativeExternalAction();
    private final NativeMaterialTimeline.State materialTimeline = new NativeMaterialTimeline.State();
    private final Matrix4f nativeView = new Matrix4f();
    private final Matrix3f nativeViewNormal = new Matrix3f();
    private Player notificationHolder;
    private final NativeAnimationPlayback.NotificationSink remoteNotifications = (side, clip, time, start, now) ->
            NzmScorpionFx.animationRemote(notificationHolder, side, clip, time, start, now);
    private final long createdAtMs = ScorpionClock.nowMillis();
    private boolean wasLocalInspecting;
    private float prevInspectSeconds, prevInspectDuration;
    private long lastLocalLateFrameId;
    private UUID drawRollToken;
    private UUID lastLocalInstanceId;
    private UUID lastLocalEquipToken;
    private long lastLocalModeRevision;
    private boolean drawSpecialSelected;
    private long drawSpecialStartedAtMs = -1L;
    private float drawSpecialDurationSec;
    private UUID specialIdleToken;
    private long specialIdleReadyAtMs;
    private long specialIdleStartedAtMs = -1L;
    private String specialIdleMode;
    private float specialIdleDurationSec;
    private long localPutAwayStartedAtMs = -1L;
    private long localPutAwayLastSeenAtMs = -1L;
    private long localPutAwayDurationMs = 500L;
    private ItemStack localPutAwayStack = ItemStack.EMPTY;
    private long localWalkStartedAtMs = -1L;
    private long localSprintStartedAtMs = -1L;
    private boolean localWalkActive = false;
    private boolean localSprintActive = false;
    private final Matrix4f anchorCurrentScratch = new Matrix4f(), anchorRestScratch = new Matrix4f(), localPartScratch = new Matrix4f();
    private final Matrix4f identityLayoutScratch = new Matrix4f(), weaponProjectionScratch = new Matrix4f(), prevProjectionScratch = new Matrix4f();
    private final Matrix4f charmSocketMatScratch = new Matrix4f();
    private NativeSkeletalMesh charmBonesRightRef, charmBonesLeftRef;
    private java.util.List<String> charmCombinedBones = java.util.Collections.emptyList();

    private static boolean isShadowPass() {
        return com.example.taczmeshloader.render.OculusStateGuard.isShadowPass();
    }

    private static final class FirePair {
        final UUID token;
        final String skin, mode;
        final NativeFireTimeline left = new NativeFireTimeline(), right = new NativeFireTimeline();
        long lastUsed;

        FirePair(ScorpionClientView.View view, String skin, String mode) {
            token = view.equipToken();
            this.skin = skin;
            this.mode = mode;
        }
    }

    public NativeGunModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
        for (String rig : NativePresentation.RIGS) poses.put(rig, new LinkedHashMap<>());
    }

    public static void register() {
        GunModelTypeManager.registerModelType("nzm_native", NativeGunModel::new);
    }

    public static void invalidatePreloadCache() {
        CACHE_GENERATION.incrementAndGet();
        synchronized (PRELOAD_STATE_LOCK) {
            pendingPreloadRm = null;
            pendingPreloadModels = null;
        }
        PRELOAD_CACHE.clear();
        COMPLETED_BUNDLES.clear();
        GPU_WARM_QUEUE.clear();
    }

    public static void scheduleStartupPreload(ResourceManager rm, Set<ResourceLocation> modelIds) {
        if (rm == null || modelIds == null || modelIds.isEmpty()) return;
        synchronized (PRELOAD_STATE_LOCK) {
            pendingPreloadRm = rm;
            pendingPreloadModels = Set.copyOf(modelIds);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (pendingPreloadModels == null) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getOverlay() != null) return;
        ResourceManager rm;
        Set<ResourceLocation> models;
        synchronized (PRELOAD_STATE_LOCK) {
            rm = pendingPreloadRm;
            models = pendingPreloadModels;
            if (rm == null || models == null || models.isEmpty()) return;
            pendingPreloadRm = null;
            pendingPreloadModels = null;
        }
        for (ResourceLocation modelId : models) {
            getOrStartPreload(rm, modelId);
        }
    }

    @SubscribeEvent
    public static void onPlayerLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        if (RenderSystem.isOnRenderThread()) {
            requeueAllLoadedGpuPrewarm();
        } else {
            RenderSystem.recordRenderCall(NativeGunModel::requeueAllLoadedGpuPrewarm);
        }
    }

    @SubscribeEvent
    public static void onRenderTick(RenderFrameEvent.Post event) {
        if (GPU_WARM_QUEUE.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) return;
        try {
            if (!NativeGpuMesh.available()) return;
        } catch (Throwable ignored) {
            return;
        }
        long budget = (mc.level == null) ? 4_000_000L : GPU_WARM_BUDGET_NS;
        long deadline = System.nanoTime() + budget;
        while (!GPU_WARM_QUEUE.isEmpty()) {
            GpuWarmEntry head = GPU_WARM_QUEUE.peek();
            if (head == null) break;
            boolean more = false;
            try {
                more = head.mesh().warmNextGpuStep(head.withFppFilter());
            } catch (Throwable ex) {
                LOG.debug("Skipping NZM GPU mesh prewarm step: {}", ex.getMessage());
            }
            if (!more) {
                GPU_WARM_QUEUE.poll();
            }
            if (System.nanoTime() >= deadline) break;
        }
    }

    public static void requeueAllLoadedGpuPrewarm() {
        GPU_WARM_QUEUE.clear();
        for (LoadedBundle bundle : COMPLETED_BUNDLES.values()) {
            enqueueGpuPrewarm(bundle.presentation());
        }
    }

    private static void enqueueGpuPrewarm(NativePresentation loaded) {
        if (loaded == null) return;
        for (NativeSkeletalMesh weaponMesh : loaded.weaponMeshes()) {
            enqueueMeshPrewarm(weaponMesh, true);
        }
        for (NativeSkeletalMesh charMesh : loaded.inspectionMeshes()) {
            enqueueMeshPrewarm(charMesh, false);
        }
    }

    private static void enqueueMeshPrewarm(NativeSkeletalMesh mesh, boolean withFppFilter) {
        if (mesh == null) return;
        mesh.resetWarmCursor();
        for (GpuWarmEntry existing : GPU_WARM_QUEUE) {
            if (existing.mesh() == mesh && existing.withFppFilter() == withFppFilter) {
                return;
            }
        }
        GPU_WARM_QUEUE.add(new GpuWarmEntry(mesh, withFppFilter));
    }

    static void applyView(PoseStack stack, Matrix4f matrix, Matrix3f normalScratch) {
        stack.mulPose(matrix);
    }

    public void loadNative(ResourceLocation modelId) {
        int myGen = loadGeneration.incrementAndGet();
        presentation = null;
        materials = null;
        prioritizedPresentation = null;
        prioritizedSkinId = null;
        firePairs.clear();
        switchInterruptions.clear();
        geometrySwitches.clear();
        handSwitches.clear();
        poseTransitions.clear();
        shadowFrames.clear();
        externalClock.clear();
        wasLocalInspecting = false;
        prevInspectSeconds = 0f;
        prevInspectDuration = 0f;
        lastLocalLateFrameId = 0L;
        drawRollToken = null;
        lastLocalInstanceId = null;
        lastLocalEquipToken = null;
        lastLocalModeRevision = 0L;
        drawSpecialSelected = false;
        drawSpecialStartedAtMs = -1L;
        drawSpecialDurationSec = 0f;
        specialIdleToken = null;
        specialIdleReadyAtMs = 0L;
        specialIdleStartedAtMs = -1L;
        specialIdleMode = null;
        specialIdleDurationSec = 0f;
        localPutAwayStartedAtMs = -1L;
        localPutAwayLastSeenAtMs = -1L;
        localPutAwayDurationMs = 500L;
        localPutAwayStack = ItemStack.EMPTY;
        String namespace = modelId.getNamespace();
        ResourceLocation resource = ResourceLocation.fromNamespaceAndPath(namespace, "nzm_presentations/" + modelId.getPath() + ".json");
        ResourceLocation geo = ResourceLocation.fromNamespaceAndPath(namespace, "geo_models/" + modelId.getPath() + ".json");
        setSourceGeo(geo);
        loadPolyMesh(geo);

        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getResourceManager() == null) return;
        LoadedBundle ready = COMPLETED_BUNDLES.get(modelId);
        if (ready != null) {
            this.materials = ready.materials();
            this.presentation = ready.presentation();
            enqueueGpuPrewarm(ready.presentation());
            LOG.info("Bound preloaded NZM native presentation {} instantly ({} skins)",
                    resource, ready.presentation().skins.size());
            return;
        }
        var rm = mc.getResourceManager();
        getOrStartPreload(rm, modelId).thenAccept(bundle -> {
            if (bundle == null) return;
            mc.execute(() -> {
                if (loadGeneration.get() != myGen) return;
                this.materials = bundle.materials();
                this.presentation = bundle.presentation();
                enqueueGpuPrewarm(bundle.presentation());
            });
        });
    }

    private static CompletableFuture<LoadedBundle> getOrStartPreload(ResourceManager rm, ResourceLocation modelId) {
        final int cacheGen = CACHE_GENERATION.get();
        CompletableFuture<LoadedBundle> existing = PRELOAD_CACHE.get(modelId);
        if (existing != null) {
            return existing;
        }
        CompletableFuture<LoadedBundle> created = CompletableFuture.supplyAsync(() -> {
            long t0 = System.nanoTime();
            String namespace = modelId.getNamespace();
            ResourceLocation resource = ResourceLocation.fromNamespaceAndPath(namespace, "nzm_presentations/" + modelId.getPath() + ".json");
            try {
                if (CACHE_GENERATION.get() != cacheGen) return null;
                CompletableFuture<Map<ResourceLocation, Boolean>> fxFuture = CompletableFuture.supplyAsync(() -> {
                    try {
                        return NzmScorpionFx.preloadAsync(rm, namespace);
                    } catch (Throwable ex) {
                        LOG.warn("NZM native FX preload failed for {}", namespace, ex);
                        return Map.of();
                    }
                }, Util.backgroundExecutor());

                NativePresentation loaded = NativePresentation.load(rm, resource);
                if (CACHE_GENERATION.get() != cacheGen) return null;
                NativeMaterials loadedMaterials = NativeMaterials.load(rm, loaded.weaponMaterials);
                if (CACHE_GENERATION.get() != cacheGen) return null;

                Map<ResourceLocation, Boolean> fxTextures = fxFuture.join();
                if (CACHE_GENERATION.get() != cacheGen) return null;

                Map<ResourceLocation, Boolean> priorityWarm = new LinkedHashMap<>();
                for (ResourceLocation tex : loadedMaterials.texturesForAppearance("base")) {
                    priorityWarm.put(tex, Boolean.FALSE);
                }
                if (fxTextures != null) {
                    priorityWarm.putAll(fxTextures);
                }
                TmlAsyncTexturePreloader.enqueuePriority(rm, priorityWarm);

                Map<ResourceLocation, Boolean> asyncWarm = new LinkedHashMap<>();
                for (ResourceLocation tex : loadedMaterials.allTextures()) {
                    if (!priorityWarm.containsKey(tex)) {
                        asyncWarm.put(tex, Boolean.FALSE);
                    }
                }
                for (NativeInspectionCharacters ic : loaded.inspectionCharacters.values()) {
                    for (ResourceLocation tex : ic.allTextures()) {
                        if (!priorityWarm.containsKey(tex)) {
                            asyncWarm.put(tex, Boolean.FALSE);
                        }
                    }
                }
                if (!asyncWarm.isEmpty()) {
                    TmlAsyncTexturePreloader.enqueue(rm, asyncWarm);
                }

                LoadedBundle bundle = new LoadedBundle(loaded, loadedMaterials);
                if (CACHE_GENERATION.get() != cacheGen) return null;
                COMPLETED_BUNDLES.put(modelId, bundle);

                double ms = (System.nanoTime() - t0) / 1_000_000.0;
                Minecraft mc = Minecraft.getInstance();
                if (mc != null) {
                    mc.execute(() -> {
                        if (CACHE_GENERATION.get() != cacheGen) return;
                        enqueueGpuPrewarm(loaded);
                        LOG.info("Preloaded NZM native presentation {} in {} ms ({} skins, {} priority / {} async textures)",
                                resource, String.format(Locale.ROOT, "%.1f", ms),
                                loaded.skins.size(), priorityWarm.size(), asyncWarm.size());
                    });
                }
                return bundle;
            } catch (Throwable ex) {
                LOG.error("Cannot preload NZM native presentation {}", resource, ex);
                return null;
            }
        }, Util.backgroundExecutor());
        CompletableFuture<LoadedBundle> prev = PRELOAD_CACHE.putIfAbsent(modelId, created);
        if (prev != null) {
            return prev;
        }
        created.whenComplete((res, err) -> {
            if (res == null || err != null) {
                PRELOAD_CACHE.remove(modelId, created);
            }
        });
        return created;
    }

    public void collectWarmupTextures(ItemStack stack, Map<ResourceLocation, Boolean> out) {
        if (stack == null || out == null || materials == null) return;
        var warmTag = TmlItemData.getTag(stack);
        String skinId = warmTag != null ? warmTag.getString("MeshSkin") : "base";
        if (skinId.isEmpty()) skinId = "base";
        for (ResourceLocation tex : materials.texturesForAppearance(skinId)) {
            out.putIfAbsent(tex, Boolean.FALSE);
        }
        if (presentation != null) {
            NativeInspectionCharacters inspection = presentation.inspectionCharacters.get(skinId);
            if (inspection != null) {
                for (ResourceLocation tex : inspection.allTextures()) {
                    out.putIfAbsent(tex, Boolean.FALSE);
                }
            }
        }
    }

    private void ensurePriorityTexturesQueued(Minecraft mc, String skinId, NativeInspectionCharacters inspection) {
        if (prioritizedPresentation == presentation && Objects.equals(prioritizedSkinId, skinId)) return;
        prioritizedPresentation = presentation;
        prioritizedSkinId = skinId;
        var rm = mc.getResourceManager();
        if (rm == null || materials == null) return;
        Map<ResourceLocation, Boolean> priority = new LinkedHashMap<>();
        for (ResourceLocation tex : materials.texturesForAppearance(skinId)) {
            priority.put(tex, Boolean.FALSE);
        }
        if (inspection != null) {
            for (ResourceLocation tex : inspection.allTextures()) {
                priority.putIfAbsent(tex, Boolean.FALSE);
            }
        }
        for (ResourceLocation tex : materials.allTextures()) {
            priority.putIfAbsent(tex, Boolean.FALSE);
        }
        if (!priority.isEmpty()) {
            TmlAsyncTexturePreloader.enqueuePriority(rm, priority);
        }
    }

    @Override
    public void render(PoseStack stack, ItemStack gun, ItemDisplayContext context, RenderType type, int light, int overlay) {
        render(stack, gun, context, type, light, overlay, 1.0f, 1.0f, 1.0f, 1.0f,
                Minecraft.getInstance().renderBuffers().bufferSource());
    }

    @Override
    public void render(PoseStack stack, ItemStack gun, ItemDisplayContext context, RenderType type, int light, int overlay,
                       float red, float green, float blue, float alpha, MultiBufferSource bufferSource) {
        boolean inShadowPass = isShadowPass();
        int gpuStageTok = GpuStageTimer.push(inShadowPass ? GpuStageTimer.Stage.SHADOW : GpuStageTimer.Stage.NZM_GUN);
        NativeShadowFrame shadowFrame = null;
        try {
            long nzmWorkStarted = NativeWorkTiming.start();
            int nzmPreviousPass = nzmWorkStarted != 0 ? NativeWorkTiming.enter(context.firstPerson()) : -1;
            try {
                if (presentation == null || materials == null) {
                    super.render(stack, gun, context, type, light, overlay, red, green, blue, alpha, bufferSource);
                    return;
                }
                boolean firstPerson = context.firstPerson();
                boolean inScreen = ScreenRenderTracker.isRenderingScreen();
                if (firstPerson && !inShadowPass && !inScreen) {
                    Minecraft mcEarly = Minecraft.getInstance();
                    var earlyScope = NativeHeldItemScope.current(stack, gun, context);
                    var earlyHolder = earlyScope == null ? NativeRenderHolder.current(stack, context) : earlyScope.player();
                    if (earlyHolder != null && earlyHolder == mcEarly.player) {
                        long curFrameId = BloomPostProcessor.currentFrameId();
                        if (curFrameId != 0L && curFrameId == lastLocalLateFrameId && NativeLatePass.hasPendingFor(this)) {
                            return;
                        }
                        lastLocalLateFrameId = curFrameId;
                    }
                }
                boolean accelerated = ARCompat.shouldAccelerate();
                if (accelerated) ARCompat.disableAcceleration();
                boolean allowFirstPersonHands = firstPerson && getRenderHand();
                if (firstPerson) setRenderHand(false);
                try {
                    super.render(stack, gun, context, type, light, overlay, red, green, blue, alpha, bufferSource);
                    Minecraft mc = Minecraft.getInstance();
                    var itemScope = NativeHeldItemScope.current(stack, gun, context);
                    var holder = itemScope == null ? NativeRenderHolder.current(stack, context) : itemScope.player();
                    boolean local = holder != null && holder == mc.player;
                    boolean localSheathing = firstPerson && local && !inScreen && RenderedHand.isSheathing();
                    ItemStack liveGun = resolveLiveFirstPersonGun(holder, gun, firstPerson, local, localSheathing);
                    ScorpionClientView.View view = (holder == null || localSheathing)
                            ? null : ScorpionClientView.forEntity(holder, liveGun);
                    boolean localRenderedHand = firstPerson && local && !inScreen && gun != null && !gun.isEmpty()
                            && gun == RenderedHand.stack();
                    boolean mainHandMatches = holder != null && matchesMainHandGun(holder.getMainHandItem(), gun);
                    boolean outgoingLocalStow = localRenderedHand && view == null && (localSheathing || !mainHandMatches);
                    boolean incomingLocalEquip = localRenderedHand && view == null && !localSheathing && mainHandMatches;
                    if (!outgoingLocalStow && local && firstPerson && !inShadowPass && !inScreen) {
                        localPutAwayStartedAtMs = -1L;
                        localPutAwayLastSeenAtMs = -1L;
                        localPutAwayStack = ItemStack.EMPTY;
                    }
                    if (incomingLocalEquip && !inShadowPass) {
                        lastLocalInstanceId = null;
                        lastLocalEquipToken = null;
                        lastLocalModeRevision = 0L;
                    }
                    boolean playerThirdPerson = context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                            || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND;
                    // Old static 3P roots cannot silently masquerade as dual-hand bindings.
                    if (playerThirdPerson && (holder == null || presentation.thirdPersonHands == null)) return;
                    if (playerThirdPerson && itemScope != null && !itemScope.claimRender()) return;
                    var liveTag = TmlItemData.getTag(liveGun);
                    String skinId = liveTag != null ? liveTag.getString("MeshSkin") : "base";
                    if (view != null && view.reloadKind() != ScorpionState.Target.NONE) skinId = view.reloadSkinId();
                    if (!presentation.skins.containsKey(skinId)) skinId = "base";
                    NativePresentation.Skin skin = presentation.skins.get(skinId);
                    NativeInspectionCharacters inspection = presentation.inspectionCharacters.get(skinId);
                    if (local && firstPerson && !inShadowPass) {
                        ensurePriorityTexturesQueued(mc, skinId, inspection);
                    }
                    String inspectionAction = null;
                    String mode = view == null ? storedMode(liveGun) : view.mode().name();
                    if (!skin.modes().containsKey(mode)) mode = "SMG";
                    long now = ScorpionClock.nowMillis();
                    if (view != null && holder != null && !inShadowPass) {
                        if (local) NzmScorpionFx.update(view, now);
                        else NzmScorpionFx.updateRemote(holder, view, now);
                    }
                    NativePresentation.Action action = skin.action(mode, "idle");
                    float seconds = (now - createdAtMs) / 1000f;
                    long startedAt = createdAtMs;
                    float msPerSourceSecond = 1000f;
                    boolean loop = true;
                    boolean activeInspect = false;
                    boolean playingSpecialIdle = false;
                    boolean playingWalk = false;
                    boolean playingSprint = false;
                    float inspectDuration = 0f;
                    boolean reloading = view != null && view.reloadKind() != ScorpionState.Target.NONE;
                    boolean switchInterrupted = false;
                    boolean modeChangedThisFrame = false;
                    boolean activePutAway = false;
                    if (view != null && holder != null) {
                        if (local && firstPerson && !inShadowPass) {
                            lastLocalInstanceId = view.instanceId();
                            lastLocalEquipToken = view.equipToken();
                            lastLocalModeRevision = view.snapshot().modeChangedRevision();
                        }
                        NativeSwitchInterruption interruption = switchInterruptions.get(holder);
                        if (interruption == null) {
                            interruption = new NativeSwitchInterruption();
                            switchInterruptions.put(holder, interruption);
                        }
                        switchInterrupted = interruption.observe(view.instanceId(), view.equipToken(), view.snapshot());
                        if (local) {
                            modeChangedThisFrame = externalClock.observeMode(
                                    view.equipToken(), view.snapshot().modeChangedRevision(), view.modeChangedAtMs());
                            if (modeChangedThisFrame) {
                                suppressActiveControllerInspect(liveGun);
                                if (!inShadowPass) drawSpecialStartedAtMs = -1L;
                            }
                            if (!Objects.equals(drawRollToken, view.equipToken())) {
                                drawRollToken = view.equipToken();
                                float prob = ExGunFxProfile.get().specialDrawProbability();
                                drawSpecialSelected = prob > 0f && ThreadLocalRandom.current().nextFloat() < prob;
                                drawSpecialStartedAtMs = -1L;
                                drawSpecialDurationSec = 0f;
                            }
                        }
                    }
                    boolean splitReload = view != null && view.isSplitReload();
                    if (reloading) {
                        if (local && !inShadowPass) drawSpecialStartedAtMs = -1L;
                        if (splitReload) {
                            action = skin.action(mode, "idle");
                            seconds = (now - createdAtMs) / 1000f;
                            startedAt = createdAtMs;
                            loop = true;
                        } else {
                            action = skin.action(mode, "reload_" + view.reloadKind().name().toLowerCase(Locale.ROOT));
                            float elapsed = Math.max(0, now - view.reloadStartedAtMs());
                            long duration = Math.max(1, view.reloadEndsAtMs() - view.reloadStartedAtMs());
                            seconds = elapsed / duration * action.duration();
                            startedAt = view.reloadStartedAtMs();
                            msPerSourceSecond = action.duration() > 0 ? duration / action.duration() : 1000f;
                            loop = false;
                        }
                    } else {
                        NativePresentation.Action switching = skin.action(mode, "switch");
                        boolean switchWindow = view != null && switching != null && view.modeChangedAtMs() > 0
                                && now - view.modeChangedAtMs() < switching.duration() * 1000f;
                        if (switchWindow && !switchInterrupted) {
                            if (local && !inShadowPass) drawSpecialStartedAtMs = -1L;
                            action = switching;
                            seconds = Math.max(0, now - view.modeChangedAtMs()) / 1000f;
                            startedAt = view.modeChangedAtMs();
                            loop = false;
                        } else if (!switchWindow) {
                            // An interrupted switch uses idle + confirmed fire, not a stale host action.
                            if (outgoingLocalStow) {
                                // Outgoing first-person stow is driven by a monotonic local clock scaled to the host
                                // put-away duration so it never stalls when the host Lua controller delays or misses put_away.
                                NativePresentation.Action putAwayClip = skin.action(mode, "put_away");
                                if (putAwayClip != null && presentation.actionContexts.allows(skinId, mode, "put_away", context)) {
                                    boolean expiredGap = localPutAwayStartedAtMs >= 0L
                                            && now - localPutAwayStartedAtMs > localPutAwayDurationMs + 250L
                                            && (localPutAwayLastSeenAtMs < 0L || now - localPutAwayLastSeenAtMs > 250L);
                                    boolean initStow = localPutAwayStartedAtMs < 0L
                                            || localPutAwayStack != gun
                                            || now < localPutAwayStartedAtMs
                                            || expiredGap;
                                    long startMs = initStow ? now : localPutAwayStartedAtMs;
                                    long durMs = initStow
                                            ? resolvePutAwayDurationMs(liveGun, putAwayClip)
                                            : Math.max(1L, localPutAwayDurationMs);
                                    if (!inShadowPass) {
                                        if (initStow) {
                                            localPutAwayStartedAtMs = startMs;
                                            localPutAwayStack = gun;
                                            localPutAwayDurationMs = durMs;
                                        }
                                        localPutAwayLastSeenAtMs = now;
                                        drawSpecialStartedAtMs = -1L;
                                        externalClock.clearActive();
                                    }
                                    long elapsedMs = Math.max(0L, now - startMs);
                                    float clipDur = putAwayClip.duration();
                                    action = putAwayClip;
                                    seconds = clipDur > 0f ? Math.min(clipDur, (elapsedMs / (float) durMs) * clipDur) : 0f;
                                    startedAt = startMs;
                                    msPerSourceSecond = clipDur > 0f ? (float) durMs / clipDur : 1000f;
                                    loop = false;
                                    activePutAway = true;
                                }
                            } else {
                                UUID actionToken = view != null ? view.equipToken() : lastLocalEquipToken;
                                long actionModeChangedAtMs = view != null ? view.modeChangedAtMs() : 0L;
                                String external = local && (view != null || incomingLocalEquip)
                                        ? externalAction(liveGun, actionToken, actionModeChangedAtMs, now) : null;
                                if (view == null && !"draw".equals(external)) {
                                    external = null;
                                }
                                activePutAway = "put_away".equals(external);
                                boolean inspecting = "inspect".equals(external);
                                if (inspecting && view != null && inspection != null) {
                                    NativeMaterialTimeline skinTimeline = presentation.materialTimelines.get(skinId);
                                    external = inspection.select(view.equipToken(), externalClock.startedAtMs(),
                                            skinTimeline == null ? null : materialTimeline::preferredNext);
                                }
                                if ("draw".equals(external) && view != null && drawSpecialSelected) {
                                    NativePresentation.Action spDraw = skin.action(mode, "draw_special");
                                    if (spDraw != null && presentation.actionContexts.allows(skinId, mode, "draw_special", context)) {
                                        external = "draw_special";
                                        if (!inShadowPass) {
                                            drawSpecialStartedAtMs = externalClock.startedAtMs();
                                            drawSpecialDurationSec = spDraw.duration();
                                        }
                                    }
                                } else if (inspecting || activePutAway) {
                                    if (local && !inShadowPass) drawSpecialStartedAtMs = -1L;
                                }
                                NativePresentation.Action externalClip = external == null ? null : skin.action(mode, external);
                                if (externalClip != null && presentation.actionContexts.allows(skinId, mode, external, context)
                                        && (!inspecting || externalClock.seconds() < externalClip.duration())) {
                                    action = externalClip;
                                    if (inspecting) {
                                        inspectionAction = external;
                                        activeInspect = true;
                                        inspectDuration = externalClip.duration();
                                    }
                                    seconds = externalClock.seconds();
                                    startedAt = externalClock.startedAtMs();
                                    loop = false;
                                    if (!inShadowPass && view != null) {
                                        if ("draw".equals(external)) {
                                            NzmScorpionFx.actorEvent("Weapon.Event.BeginDrawOut", startedAt, now);
                                        } else if (inspecting) {
                                            NzmScorpionFx.actorEvent("Weapon.Event.BeginInspect", startedAt, now);
                                        }
                                    }
                                } else if (external == null && local && view != null && drawSpecialStartedAtMs > 0L) {
                                    boolean fireCancelled = modeChangedThisFrame
                                            || ScorpionClient.triggerHeld(liveGun, ScorpionState.Side.LEFT)
                                            || ScorpionClient.triggerHeld(liveGun, ScorpionState.Side.RIGHT)
                                            || view.leftFireStartedAtMs() > drawSpecialStartedAtMs
                                            || view.rightFireStartedAtMs() > drawSpecialStartedAtMs;
                                    float tailSec = (now - drawSpecialStartedAtMs) / 1000f;
                                    NativePresentation.Action spDraw = skin.action(mode, "draw_special");
                                    if (fireCancelled || tailSec < 0f || spDraw == null || tailSec >= drawSpecialDurationSec) {
                                        if (!inShadowPass || fireCancelled || tailSec >= drawSpecialDurationSec) {
                                            drawSpecialStartedAtMs = -1L;
                                        }
                                    } else if (presentation.actionContexts.allows(skinId, mode, "draw_special", context)) {
                                        action = spDraw;
                                        seconds = tailSec;
                                        startedAt = drawSpecialStartedAtMs;
                                        loop = false;
                                    }
                                }
                            }
                        }
                    }
                    if (!inShadowPass && local && firstPerson && view != null) {
                        if (wasLocalInspecting && !activeInspect) {
                            boolean interrupted = modeChangedThisFrame
                                    || (prevInspectDuration > 0f && prevInspectSeconds < prevInspectDuration - 0.15f);
                            NzmScorpionFx.endInspect(interrupted, now);
                        }
                        NzmScorpionFx.inspecting(activeInspect);
                        wasLocalInspecting = activeInspect;
                        if (activeInspect) {
                            prevInspectSeconds = seconds;
                            prevInspectDuration = inspectDuration;
                        }
                        if (!Objects.equals(specialIdleToken, view.equipToken())) {
                            specialIdleToken = view.equipToken();
                            resetSpecialIdleTimer(now);
                            localWalkActive = false;
                            localSprintActive = false;
                            localWalkStartedAtMs = -1L;
                            localSprintStartedAtMs = -1L;
                        }
                        NativePresentation.Action spIdle = !inScreen ? skin.action(mode, "idle_special") : null;
                        boolean spIdleAllowed = spIdle != null
                                && presentation.actionContexts.allows(skinId, mode, "idle_special", context);
                        boolean idleActionActive = !reloading && !modeChangedThisFrame && !activeInspect
                                && action == skin.action(mode, "idle");
                        boolean stationaryEligible = spIdleAllowed && idleActionActive
                                && isStationaryForSpecialIdle(mc, liveGun, view, now);
                        if (specialIdleStartedAtMs > 0L) {
                            boolean fireStarted = view.leftFireStartedAtMs() > specialIdleStartedAtMs
                                    || view.rightFireStartedAtMs() > specialIdleStartedAtMs;
                            float elapsed = (now - specialIdleStartedAtMs) / 1000f;
                            if (!stationaryEligible || fireStarted || !Objects.equals(specialIdleMode, mode)
                                    || elapsed < 0f || elapsed >= specialIdleDurationSec) {
                                resetSpecialIdleTimer(now);
                            } else {
                                action = spIdle;
                                seconds = elapsed;
                                startedAt = specialIdleStartedAtMs;
                                loop = false;
                                playingSpecialIdle = true;
                            }
                        } else if (stationaryEligible) {
                            if (specialIdleReadyAtMs <= 0L) {
                                resetSpecialIdleTimer(now);
                            } else if (now >= specialIdleReadyAtMs) {
                                specialIdleStartedAtMs = now;
                                specialIdleMode = mode;
                                specialIdleDurationSec = spIdle.duration();
                                action = spIdle;
                                seconds = 0f;
                                startedAt = now;
                                loop = false;
                                playingSpecialIdle = true;
                            }
                        } else {
                            resetSpecialIdleTimer(now);
                        }
                        if (!inScreen && idleActionActive && !playingSpecialIdle) {
                            int loco = detectLocalLocomotion(mc, liveGun, view, now, localWalkActive, localSprintActive);
                            NativePresentation.Action sprintClip = loco == 2 ? skin.action(mode, "sprint") : null;
                            boolean sprintAllowed = sprintClip != null
                                    && presentation.actionContexts.allows(skinId, mode, "sprint", context);
                            if (sprintAllowed) {
                                if (!localSprintActive || localSprintStartedAtMs < 0L) {
                                    localSprintStartedAtMs = now;
                                }
                                localSprintActive = true;
                                localWalkActive = false;
                                action = sprintClip;
                                seconds = Math.max(0f, (now - localSprintStartedAtMs) / 1000f);
                                startedAt = localSprintStartedAtMs;
                                loop = true;
                                playingSprint = true;
                            } else if (loco >= 1) {
                                NativePresentation.Action walkClip = skin.action(mode, "walk");
                                boolean walkAllowed = walkClip != null
                                        && presentation.actionContexts.allows(skinId, mode, "walk", context);
                                if (walkAllowed) {
                                    if (!localWalkActive || localWalkStartedAtMs < 0L) {
                                        localWalkStartedAtMs = now;
                                    }
                                    localWalkActive = true;
                                    localSprintActive = false;
                                    action = walkClip;
                                    seconds = Math.max(0f, (now - localWalkStartedAtMs) / 1000f);
                                    startedAt = localWalkStartedAtMs;
                                    loop = true;
                                    playingWalk = true;
                                } else {
                                    localWalkActive = false;
                                    localSprintActive = false;
                                }
                            } else {
                                localWalkActive = false;
                                localSprintActive = false;
                            }
                        } else {
                            localWalkActive = false;
                            localSprintActive = false;
                        }
                        NzmScorpionFx.walking(ExGunFxProfile.get().isWalkEasterSkin(skinId)
                                && (action == skin.action(mode, "idle") || playingSpecialIdle || playingWalk || playingSprint), now);
                    } else if (!inShadowPass && local) {
                        if (wasLocalInspecting) {
                            NzmScorpionFx.endInspect(true, now);
                            wasLocalInspecting = false;
                        }
                        if (specialIdleStartedAtMs > 0L) {
                            resetSpecialIdleTimer(now);
                        }
                        localWalkActive = false;
                        localSprintActive = false;
                    }
                    NativeModeGeometry geometry = presentation.geometry(skinId, mode);
                    if (view != null && holder != null) {
                        NativeGeometrySwitch switchingGeometry = geometrySwitches.get(holder);
                        if (switchingGeometry == null) {
                            switchingGeometry = new NativeGeometrySwitch();
                            geometrySwitches.put(holder, switchingGeometry);
                        }
                        geometry = switchingGeometry.select(view.instanceId(), view.equipToken(), skinId, mode,
                                view.snapshot().modeChangedRevision(), geometry, presentation.geometrySwitch(skinId, mode),
                                action == skin.action(mode, "switch"), seconds, action.duration());
                    }
                    shadowFrame = shadowFrames.begin(geometry, local
                            && ExGunFxProfile.get().supportsShadowAppearance(skinId)
                            && playerThirdPerson && !firstPerson
                            && inShadowPass);
                    playing.clear();
                    for (String rig : NativePresentation.RIGS) {
                        Map<String, NativeSkeletalMesh.BonePose> pose = poses.get(rig);
                        pose.clear();
                        copyInto(pose, action.sample(rig, seconds, loop));
                        playing.put(rig, new NativeAnimationPlayback(action, seconds, loop, startedAt, msPerSourceSecond));
                    }
                    if (splitReload) {
                        overlaySplitReload(skin, mode, view, now);
                    }
                    boolean independentReload = reloading && !splitReload && view.binding().control().singleSideAutoReload();
                    if (independentReload) overlayAvailableIdle(skin, mode, view, now);
                    if (view != null && (independentReload || !reloading && (action == skin.action(mode, "idle") || playingSpecialIdle || playingWalk)))
                        overlayFire(skin, skinId, mode, liveGun, view, now, local);
                    float settle = action == skin.action(mode, "switch")
                            ? NativeSwitchTransition.weight(seconds, action.duration()) : 0f;
                    float handWeight = "SHOTGUN".equals(mode) ? 1f : 0f;
                    boolean late = firstPerson && local && !inShadowPass && !inScreen;
                    boolean isSwitchAction = action == skin.action(mode, "switch");
                    boolean isDrawAction = action == skin.action(mode, "draw") || action == skin.action(mode, "draw_special");
                    boolean activeLocalEquipPending = incomingLocalEquip && isDrawAction;
                    if (firstPerson && local && (view != null || activePutAway || activeLocalEquipPending)) {
                        UUID poseInstance = view != null ? view.instanceId() : lastLocalInstanceId;
                        UUID poseToken = view != null ? view.equipToken() : lastLocalEquipToken;
                        long poseRevision = view != null ? view.snapshot().modeChangedRevision() : lastLocalModeRevision;
                        if (view != null) {
                            NativeHandSwitch handSwitch = handSwitches.get(holder);
                            if (handSwitch == null) {
                                handSwitch = new NativeHandSwitch();
                                handSwitches.put(holder, handSwitch);
                            }
                            handWeight = handSwitch.select(poseInstance, poseToken, skinId, mode,
                                    poseRevision, isSwitchAction, seconds, action.duration());
                            String releaseAction = splitReload ? "reload_left"
                                    : reloading ? "reload_" + view.reloadKind().name().toLowerCase(Locale.ROOT)
                                    : (activeInspect ? "inspect" : null);
                            handWeight = presentation.calibration.releaseWeight(skinId, releaseAction, seconds, action.duration(), handWeight);
                            if (playingSprint) {
                                handWeight = 0f;
                            }
                        }
                        Map<String, Map<String, NativeSkeletalMesh.BonePose>> resolved = new HashMap<>();
                        for (String rig : NativePresentation.RIGS) {
                            resolved.put(rig, geometry.resolvedPose(rig, poses.get(rig), settle > 0f
                                    ? skin.action(mode, "idle").sample(rig, (now - createdAtMs) / 1000f, true) : Map.of(), settle));
                        }
                        String transitionAction = splitReload ? "reload_split"
                                : reloading ? "reload_" + view.reloadKind().name()
                                : isSwitchAction ? "switch"
                                : activeInspect ? "inspect"
                                : activePutAway ? "put_away"
                                : playingSpecialIdle ? "idle_special"
                                : playingSprint ? "sprint"
                                : playingWalk ? "walk"
                                : isDrawAction ? "draw" : "idle";
                        NativePoseTransition transition = poseTransitions.get(holder);
                        if (transition == null) {
                            transition = new NativePoseTransition();
                            poseTransitions.put(holder, transition);
                        }
                        NativePoseTransition.Frame frame = transition.select(poseInstance, poseToken, skinId, mode,
                                poseRevision, transitionAction, isSwitchAction,
                                switchInterrupted || reloading, now, new NativePoseTransition.Frame(resolved, handWeight));
                        handWeight = frame.handWeight();

                        boolean fppDefer = late
                                && Boolean.parseBoolean(System.getProperty("tml.fppDeferredGeometry", "true"))
                                && Boolean.parseBoolean(System.getProperty("tml.fppFilteredRoute", "true"))
                                && ExGunFxProfile.get().supportsFppDeferredAppearance(skinId);
                        for (String rig : NativePresentation.RIGS) {
                            if (fppDefer) geometry.part(rig).mesh().poseDeferred(frame.poses().get(rig));
                            else geometry.part(rig).mesh().pose(frame.poses().get(rig));
                        }
                    } else {
                        boolean deferWorld = !inShadowPass && playerThirdPerson && NativeWorldLatePass.accepting();
                        for (String rig : NativePresentation.RIGS) {
                            if (shadowFrame != null) {
                                geometry.poseShadow(rig, poses.get(rig), settle > 0f
                                        ? skin.action(mode, "idle").sample(rig, (now - createdAtMs) / 1000f, true) : Map.of(), settle, shadowFrame);
                            } else if (deferWorld) {
                                geometry.poseDeferred(rig, poses.get(rig), settle > 0f
                                        ? skin.action(mode, "idle").sample(rig, (now - createdAtMs) / 1000f, true) : Map.of(), settle);
                            } else {
                                geometry.pose(rig, poses.get(rig), settle > 0f
                                        ? skin.action(mode, "idle").sample(rig, (now - createdAtMs) / 1000f, true) : Map.of(), settle);
                            }
                        }
                    }
                    NativeSkeletalMesh arms = geometry.part("arms").mesh();
                    NativeShadowPose shadowArms = shadowFrame == null ? null : shadowFrame.rig("arms").bones();
                    if (playerThirdPerson && !(itemScope != null
                            ? (shadowArms == null ? handPlacement.placeItemFrames(stack, itemScope.hands(), presentation, arms,
                            presentation.thirdPersonHands.calibration(skinId, mode)) : handPlacement.placeItemFrames(stack, itemScope.hands(), presentation, shadowArms,
                            presentation.thirdPersonHands.calibration(skinId, mode)))
                            : (shadowArms == null ? handPlacement.place(NativeRenderHolder.hands(stack, context),
                            context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND ? HumanoidArm.LEFT : HumanoidArm.RIGHT,
                            getThirdPersonHandOriginPath(), presentation, arms,
                            presentation.thirdPersonHands == null ? null : presentation.thirdPersonHands.calibration(skinId, mode)) : handPlacement.place(NativeRenderHolder.hands(stack, context),
                            context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND ? HumanoidArm.LEFT : HumanoidArm.RIGHT,
                            getThirdPersonHandOriginPath(), presentation, shadowArms,
                            presentation.thirdPersonHands == null ? null : presentation.thirdPersonHands.calibration(skinId, mode))))) {
                        return;
                    }
                    MultiBufferSource.BufferSource buffers = (bufferSource instanceof MultiBufferSource.BufferSource bs)
                            ? bs : mc.renderBuffers().bufferSource();
                    mc.gameRenderer.lightTexture().turnOnLightLayer();
                    Matrix4f previousProjection = firstPerson
                            ? prevProjectionScratch.set(RenderSystem.getProjectionMatrix()) : null;
                    var previousSorting = RenderSystem.getVertexSorting();
                    stack.pushPose();
                    try {
                        if (previousProjection != null) {
                            float focal = 1f / (float) Math.tan(Math.toRadians(45) * 0.5);
                            Matrix4f weaponProjection = weaponProjectionScratch.set(previousProjection);
                            weaponProjection.m00(previousProjection.m00() * focal / previousProjection.m11());
                            weaponProjection.m11(focal);
                            RenderSystem.setProjectionMatrix(weaponProjection, previousSorting);
                        }
                        if (!playerThirdPerson) {
                            applyView(stack, anchorDelta(), nativeViewNormal);
                            applyView(stack, presentation.viewMatrix(firstPerson, arms, nativeView), nativeViewNormal);
                        }
                        if (firstPerson && com.example.taczmeshloader.charm.CharmEditorSession.isOrbitMode()) {
                            com.example.taczmeshloader.charm.CharmEditorSession.applyFreeOrbitTransform(stack, -0.75f);
                        }
                        Matrix4f base = sourceBase.set(stack.last().pose());
                        Matrix4f leftLayout = firstPerson
                                ? presentation.calibration.correction(nativeView, skinId, true, handWeight)
                                : identityLayoutScratch.identity();
                        Matrix4f rightLayout = firstPerson
                                ? presentation.calibration.correction(nativeView, skinId, false, handWeight)
                                : identityLayoutScratch.identity();
                        DrawState drawState = DrawState.now(light, overlay, 1);
                        DrawState leftDraw = drawState, rightDraw = drawState;
                        if (local && (view != null || (firstPerson && !inScreen && activePutAway))) {
                            if (view != null) {
                                NativeMaterialTimeline skinTimeline = presentation.materialTimelines.get(skinId);
                                if (!inShadowPass) {
                                    materialTimeline.observe(skinTimeline, view.equipToken(),
                                            inspectionAction, seconds, now);
                                    if (skinTimeline != null && skinTimeline.hasStateVariable()) {
                                        Integer stateVal = materialTimeline.committedStateValue();
                                        if (stateVal != null) {
                                            NzmScorpionFx.sourceVariable(skinTimeline.stateVariable(), stateVal);
                                        }
                                    }
                                }
                            }
                            leftDraw = materialTimeline.apply(drawState, "left_weapon", now);
                            rightDraw = materialTimeline.apply(drawState, "right_weapon", now);
                        }
                        stack.pushPose();
                        try {
                            if (firstPerson) applyView(stack, leftLayout, nativeViewNormal);
                            applyView(stack, playerThirdPerson ? handPlacement.left() : arms.boneWorld(presentation.leftSocket), nativeViewNormal);
                            placedLeft.set(stack.last().pose());
                            if (shadowFrame == null)
                                drawPart(stack, buffers, geometry.part("left_weapon"), skinId, "left_weapon", leftDraw, late, playerThirdPerson, holder, gun);
                            else
                                drawShadowPart(stack, buffers, geometry.part("left_weapon"), skinId, "left_weapon", leftDraw, late, playerThirdPerson, holder, gun, shadowFrame.rig("left_weapon"));
                        } finally {
                            stack.popPose();
                        }
                        stack.pushPose();
                        try {
                            if (firstPerson) applyView(stack, rightLayout, nativeViewNormal);
                            applyView(stack, playerThirdPerson ? handPlacement.right() : arms.boneWorld(presentation.rightSocket), nativeViewNormal);
                            placedRight.set(stack.last().pose());
                            if (shadowFrame == null)
                                drawPart(stack, buffers, geometry.part("right_weapon"), skinId, "right_weapon", rightDraw, late, playerThirdPerson, holder, gun);
                            else
                                drawShadowPart(stack, buffers, geometry.part("right_weapon"), skinId, "right_weapon", rightDraw, late, playerThirdPerson, holder, gun, shadowFrame.rig("right_weapon"));
                        } finally {
                            stack.popPose();
                        }
                        if (firstPerson && local && inspection != null && inspectionAction != null) {
                            if (late) {
                                try (NativeLatePass.Capture capture = NativeLatePass.begin(this, RenderedHand.stack())) {
                                    inspection.render(inspectionAction, seconds, arms, stack, capture.buffers(), light, overlay);
                                    capture.enqueue();
                                }
                            } else {
                                inspection.render(inspectionAction, seconds, arms, stack, buffers, light, overlay);
                            }
                        }
                        if (allowFirstPersonHands && local) {
                            Matrix4f handLeftBase = new Matrix4f(base).mul(leftLayout);
                            Matrix4f handRightBase = new Matrix4f(base).mul(rightLayout);
                            boolean singleSideMode = view != null && view.binding().control().singleSideAutoReload();
                            boolean reloadLeft = singleSideMode && (view.isSplitReload() || view.reloadKind() == ScorpionState.Target.LEFT);
                            boolean reloadRight = singleSideMode && (view.isSplitReload() || view.reloadKind() == ScorpionState.Target.RIGHT);
                            if (late) {
                                final String fInspectAction = inspectionAction;
                                final String fSkinId = skinId;
                                final float fHandWeight = handWeight;
                                final NativeCalibration fCalibration = presentation.calibration;
                                final String fLeftSock = presentation.leftSocket;
                                final String fRightSock = presentation.rightSocket;
                                final boolean fActiveInspect = activeInspect;
                                final float fSeconds = seconds;
                                final float fInspectDur = inspectDuration;
                                final boolean fReloadLeft = reloadLeft;
                                final boolean fReloadRight = reloadRight;
                                NativeLatePass.deferHands(this, RenderedHand.stack(), () -> {
                                    if (!(fInspectAction != null && NativeFirstPersonHands.renderInspection(
                                            handLeftBase, handRightBase, arms, light, fSkinId, fHandWeight, fCalibration,
                                            fLeftSock, fRightSock, fActiveInspect, fSeconds, fInspectDur, false))) {
                                        NativeFirstPersonHands.render(handLeftBase, handRightBase, arms, light,
                                                fSkinId, fHandWeight, fCalibration, fLeftSock, fRightSock,
                                                fActiveInspect, fSeconds, fInspectDur, fReloadLeft, fReloadRight, false);
                                    }
                                });
                            } else {
                                if (!(inspectionAction != null && NativeFirstPersonHands.renderInspection(
                                        handLeftBase, handRightBase, arms, light, skinId, handWeight, presentation.calibration,
                                        presentation.leftSocket, presentation.rightSocket,
                                        activeInspect, seconds, inspectDuration, false))) {
                                    NativeFirstPersonHands.render(handLeftBase, handRightBase, arms, light,
                                            skinId, handWeight, presentation.calibration,
                                            presentation.leftSocket, presentation.rightSocket,
                                            activeInspect, seconds, inspectDuration, reloadLeft, reloadRight, false);
                                }
                            }
                        }
                        if (view != null && holder != null && !inShadowPass) {
                            if (local) {
                                NativeAnimationPlayback.reportFinal(playing, now, NzmScorpionFx::animation);
                            } else {
                                notificationHolder = holder;
                                try {
                                    NativeAnimationPlayback.reportFinal(playing, now, remoteNotifications);
                                } finally {
                                    notificationHolder = null;
                                }
                            }
                            fxMvScratch.set(RenderSystem.getModelViewMatrix());
                            if (!fxMvScratch.isFinite()) {
                                fxMvScratch.identity();
                            }
                            fxMvScratch.mul(placedLeft, fxViewLeftScratch);
                            fxMvScratch.mul(placedRight, fxViewRightScratch);
                            fxMvScratch.mul(base, fxViewBaseScratch);
                            if (shadowFrame != null) {
                                sourceAnchors.bindPlaced(fxViewLeftScratch, fxViewRightScratch,
                                        shadowFrame.rig("left_weapon").bones(), shadowFrame.rig("right_weapon").bones(),
                                        presentation.leftSocket, presentation.rightSocket, presentation.leftMuzzle, presentation.rightMuzzle);
                            } else if (playerThirdPerson || firstPerson) {
                                sourceAnchors.bindPlaced(fxViewLeftScratch, fxViewRightScratch,
                                        geometry.part("left_weapon").mesh(), geometry.part("right_weapon").mesh(),
                                        presentation.leftSocket, presentation.rightSocket, presentation.leftMuzzle, presentation.rightMuzzle);
                            } else {
                                sourceAnchors.bind(fxViewBaseScratch, arms, geometry.part("left_weapon").mesh(),
                                        geometry.part("right_weapon").mesh(), presentation.leftSocket, presentation.rightSocket, presentation.leftMuzzle, presentation.rightMuzzle);
                            }
                            sourceAnchors.setCarrierContext(fxViewBaseScratch, arms, inspection, inspectionAction, seconds);
                            if (local && firstPerson) ScorpionTracerAnchors.capture(sourceAnchors, now);
                            var mvStack = RenderSystem.getModelViewStack();
                            mvStack.pushMatrix();
                            mvStack.identity();
                            RenderSystem.applyModelViewMatrix();
                            try {
                                if (local && late) {
                                    try (NativeLatePass.Capture capture = NativeLatePass.begin(this, RenderedHand.stack())) {
                                        NzmScorpionFx.render(stack, capture.buffers(), sourceAnchors, now);
                                        capture.enqueue();
                                    }
                                } else if (local) {
                                    NzmScorpionFx.render(stack, buffers, sourceAnchors, now);
                                } else {
                                    NzmScorpionFx.renderRemote(holder, stack, buffers, sourceAnchors, now);
                                }
                            } finally {
                                mvStack.popMatrix();
                                RenderSystem.applyModelViewMatrix();
                            }
                        }
                        if (!inShadowPass && shadowFrame == null) {
                            renderNativeEquippedCharm(geometry, buffers, gun, skinId, firstPerson, local, late, context, light, overlay);
                        }
                    } finally {
                        if (previousProjection != null) {
                            RenderSystem.setProjectionMatrix(previousProjection, previousSorting);
                        }
                        stack.popPose();
                        mc.gameRenderer.lightTexture().turnOffLightLayer();
                    }
                } finally {
                    if (firstPerson) setRenderHand(allowFirstPersonHands);
                    if (accelerated) ARCompat.resetAcceleration();
                }
            } finally {
                NativeWorkTiming.end(0, nzmWorkStarted);
                NativeWorkTiming.leave(nzmPreviousPass);
            }
        } finally {
            try {
                if (shadowFrame != null) shadowFrame.close();
            } finally {
                GpuStageTimer.pop(gpuStageTok);
            }
        }
    }

    private static ItemStack resolveLiveFirstPersonGun(Player holder, ItemStack gun, boolean firstPerson,
                                                       boolean local, boolean localSheathing) {
        if (firstPerson && local && !localSheathing && holder != null && gun != null && !gun.isEmpty()
                && gun == RenderedHand.stack()) {
            ItemStack main = holder.getMainHandItem();
            if (matchesMainHandGun(main, gun)) {
                return main;
            }
        }
        return gun;
    }

    private static boolean matchesMainHandGun(ItemStack main, ItemStack rendered) {
        if (main == rendered) return main != null && !main.isEmpty();
        if (main == null || main.isEmpty() || rendered == null || rendered.isEmpty()) return false;
        if (!(main.getItem() instanceof IGun mainGun) || !(rendered.getItem() instanceof IGun renderedGun)) {
            return false;
        }
        ResourceLocation mainId = mainGun.getGunId(main);
        ResourceLocation renderedId = renderedGun.getGunId(rendered);
        if (mainId == null || !mainId.equals(renderedId)) return false;
        int[] renderedInst = scorpionInstanceTag(rendered);
        if (renderedInst != null) {
            int[] mainInst = scorpionInstanceTag(main);
            return mainInst != null && Arrays.equals(mainInst, renderedInst);
        }
        return true;
    }

    private static int[] scorpionInstanceTag(ItemStack stack) {
        var tag = TmlItemData.getTag(stack);
        if (tag == null || !tag.contains("TmlScorpion", Tag.TAG_COMPOUND)) return null;
        var data = tag.getCompound("TmlScorpion");
        if (!data.contains("Instance", Tag.TAG_INT_ARRAY)) return null;
        int[] id = data.getIntArray("Instance");
        return id.length == 4 ? id : null;
    }

    private static long resolvePutAwayDurationMs(ItemStack gun, NativePresentation.Action putAwayClip) {
        if (gun != null && !gun.isEmpty()) {
            try {
                var renderer = IClientItemExtensions.of(gun).getCustomRenderer();
                if (renderer instanceof AnimateGeoItemRenderer<?, ?> animated) {
                    long ms = animated.getPutAwayTime(gun);
                    if (ms > 0L) return ms;
                }
            } catch (Throwable ignored) {
            }
            if (gun.getItem() instanceof IGun iGun) {
                ResourceLocation gunId = iGun.getGunId(gun);
                if (gunId != null) {
                    float sec = TimelessAPI.getCommonGunIndex(gunId)
                            .map(idx -> idx.getGunData().getPutAwayTime())
                            .orElse(0f);
                    if (Float.isFinite(sec) && sec > 0f) {
                        return Math.max(1L, Math.round(sec * 1000f));
                    }
                }
            }
        }
        if (putAwayClip != null && Float.isFinite(putAwayClip.duration()) && putAwayClip.duration() > 0f) {
            return Math.max(1L, Math.round(putAwayClip.duration() * 1000f));
        }
        return 500L;
    }

    private static String storedMode(ItemStack gun) {
        var tag = TmlItemData.getTag(gun);
        if (tag != null && tag.contains("TmlScorpion")) {
            return tag.getCompound("TmlScorpion").getString("Mode");
        }
        return "SMG";
    }

    private void overlaySplitReload(NativePresentation.Skin skin, String mode,
                                    ScorpionClientView.View view, long now) {
        NativePresentation.Action leftAct = skin.action(mode, "reload_left");
        if (leftAct != null && view.leftReloadEndsAtMs() > 0L) {
            long lStart = view.leftReloadStartedAtMs();
            long lDur = Math.max(1L, view.leftReloadEndsAtMs() - lStart);
            float lElapsed = Math.max(0f, Math.min((float) lDur, (float) (now - lStart)));
            float lSec = lElapsed / lDur * leftAct.duration();
            float lMsPerSec = leftAct.duration() > 0f ? lDur / leftAct.duration() : 1000f;
            NativeSidePose.overlay(poses.get("arms"), leftAct.sample("arms", lSec, false),
                    ScorpionState.Side.LEFT, false, NativeGunModel::copy);
            poses.get("left_weapon").clear();
            copyInto(poses.get("left_weapon"), leftAct.sample("left_weapon", lSec, false));
            playing.put("left_weapon", new NativeAnimationPlayback(leftAct, lSec, false, lStart, lMsPerSec));
        }
        NativePresentation.Action rightAct = skin.action(mode, "reload_right");
        if (rightAct != null && view.rightReloadEndsAtMs() > 0L) {
            long rStart = view.rightReloadStartedAtMs();
            long rDur = Math.max(1L, view.rightReloadEndsAtMs() - rStart);
            float rElapsed = Math.max(0f, Math.min((float) rDur, (float) (now - rStart)));
            float rSec = rElapsed / rDur * rightAct.duration();
            float rMsPerSec = rightAct.duration() > 0f ? rDur / rightAct.duration() : 1000f;
            NativeSidePose.overlay(poses.get("arms"), rightAct.sample("arms", rSec, false),
                    ScorpionState.Side.RIGHT, false, NativeGunModel::copy);
            poses.get("right_weapon").clear();
            copyInto(poses.get("right_weapon"), rightAct.sample("right_weapon", rSec, false));
            playing.put("right_weapon", new NativeAnimationPlayback(rightAct, rSec, false, rStart, rMsPerSec));
        }
    }

    private void overlayAvailableIdle(NativePresentation.Skin skin, String mode,
                                      ScorpionClientView.View view, long now) {
        NativePresentation.Action idle = skin.action(mode, "idle");
        float t = (now - createdAtMs) / 1000f;
        Map<String, NativeSkeletalMesh.BonePose> idleArms = idle.sample("arms", t, true);
        if (view.reloadKind() == ScorpionState.Target.LEFT || view.reloadKind() == ScorpionState.Target.RIGHT) {
            // Keep shared torso and cam_FPP on the live idle clock so camera/torso never snap to static frame 0.
            NativeSidePose.overlayShared(poses.get("arms"), idleArms, NativeGunModel::copy);
        }
        for (ScorpionState.Side side : ScorpionState.Side.values()) {
            if (NativeSidePose.blocked(view.reloadKind(), side)) continue;
            NativeSidePose.overlay(poses.get("arms"), idleArms, side, false, NativeGunModel::copy);
            String rig = side == ScorpionState.Side.LEFT ? "left_weapon" : "right_weapon";
            poses.get(rig).clear();
            copyInto(poses.get(rig), idle.sample(rig, t, true));
            playing.put(rig, new NativeAnimationPlayback(idle, t, true, createdAtMs, 1000f));
        }
    }

    private void overlayFire(NativePresentation.Skin skin, String skinId, String mode, ItemStack gun,
                             ScorpionClientView.View view, long now, boolean local) {
        long left = view.leftFireStartedAtMs(), right = view.rightFireStartedAtMs();
        FirePair pair = firePairs.get(view.instanceId());
        if (pair == null || !pair.token.equals(view.equipToken()) || !pair.skin.equals(skinId) || !pair.mode.equals(mode)) {
            firePairs.values().removeIf(value -> now - value.lastUsed > 10000);
            pair = new FirePair(view, skinId, mode);
            firePairs.put(view.instanceId(), pair);
        }
        pair.lastUsed = now;
        var spec = view.rules().forMode(view.mode());
        for (boolean isLeft : new boolean[]{true, false}) {
            long firedAt = isLeft ? left : right;
            ScorpionState.Side side = isLeft ? ScorpionState.Side.LEFT : ScorpionState.Side.RIGHT;
            if (NativeSidePose.blocked(view.reloadKind(), side)) {
                (isLeft ? pair.left : pair.right).suppress(
                        isLeft ? view.leftFireSerial() : view.rightFireSerial(), firedAt);
                continue;
            }
            String name = isLeft ? "fire_left" : "fire_right";
            NativePresentation.Action first = skin.action(mode, name),
                    cycle = skin.action(mode, name + "_loop"),
                    end = skin.action(mode, name + "_end");
            if (first == null) continue;
            NativeFireTimeline.Frame frame = (isLeft ? pair.left : pair.right).sample(
                    isLeft ? view.leftFireSerial() : view.rightFireSerial(), firedAt, now, spec.intervalMs(),
                    view.nativeClientAutomatic(),
                    local, ScorpionClient.triggerHeld(gun, side), view.snapshot().ammo(side) >= spec.ammoCost(),
                    first.duration(), cycle == null ? 0f : cycle.duration(), end == null ? 0f : end.duration());
            if (frame == null) continue;
            NativePresentation.Action fire = skin.action(mode, name + frame.suffix());
            float t = frame.seconds();
            Map<String, NativeSkeletalMesh.BonePose> arms = poses.get("arms");
            boolean latest = isLeft ? left >= right : right > left;
            NativeSidePose.overlay(arms, fire.sample("arms", t, false), side,
                    latest && view.reloadKind() == ScorpionState.Target.NONE, NativeGunModel::copy);
            String rig = isLeft ? "left_weapon" : "right_weapon";
            copyInto(poses.get(rig), fire.sample(rig, t, false));
            NativeAnimationPlayback playback = new NativeAnimationPlayback(fire, t, false, frame.startedAtMs(), 1000f);
            playing.put(rig, playback);
            if (latest && view.reloadKind() == ScorpionState.Target.NONE) playing.put("arms", playback);
        }
    }

    /** A shared source clip owns a reusable sample buffer; independent sides must own their poses. */
    private static NativeSkeletalMesh.BonePose copy(NativeSkeletalMesh.BonePose value) {
        return new NativeSkeletalMesh.BonePose(new Vector3f(value.position()),
                new Quaternionf(value.rotation()), new Vector3f(value.scale()));
    }

    private static void copyInto(Map<String, NativeSkeletalMesh.BonePose> target,
                                 Map<String, NativeSkeletalMesh.BonePose> source) {
        source.forEach((name, value) -> target.put(name, copy(value)));
    }

    private void drawPart(PoseStack stack, MultiBufferSource.BufferSource buffers, NativePresentation.Part part,
                          String skin, String rig, DrawState state, boolean late, boolean thirdPerson,
                          Player holder, ItemStack gun) {
        if (NativeShadowGpuRoute.trySubmit(part.mesh(), materials, skin, rig, stack, state)) return;
        if (late) {
            try (NativeLatePass.Capture capture = NativeLatePass.begin(this, RenderedHand.stack())) {
                part.mesh().renderMaterials(stack, capture.buffers(), materials, skin, rig, state);
                capture.enqueue();
            }
        } else if (thirdPerson && NativeWorldLatePass.accepting()) {
            NativePresentation capturedPresentation = presentation;
            try (NativeWorldLatePass.Capture capture = NativeWorldLatePass.begin(this, holder, gun,
                    () -> presentation == capturedPresentation)) {
                part.mesh().renderMaterials(stack, capture.buffers(), materials, skin, rig, state);
                capture.enqueue();
            } catch (RuntimeException | Error failure) {
                NativeWorldLatePass.cancel();
                throw failure;
            }
        } else {
            part.mesh().renderMaterials(stack, buffers, materials, skin, rig, state);
        }
    }

    private void renderNativeEquippedCharm(
            NativeModeGeometry geometry,
            MultiBufferSource.BufferSource buffers,
            ItemStack gun,
            String skinId,
            boolean firstPerson,
            boolean local,
            boolean late,
            ItemDisplayContext context,
            int light,
            int overlay
    ) {
        String rawCharmId = com.example.taczmeshloader.charm.WeaponCharmItem.rawGunCharmId(gun);
        if (rawCharmId == null || context == ItemDisplayContext.GUI) {
            return;
        }
        ResourceLocation charmId = ResourceLocation.tryParse(rawCharmId);
        com.example.taczmeshloader.charm.CharmDefinition def = com.example.taczmeshloader.charm.CharmCatalog.get(charmId);
        if (def == null) {
            return;
        }
        com.example.taczmeshloader.charm.CharmSocketConfig socketCfg =
                com.example.taczmeshloader.charm.CharmSocketConfig.forStack(gun);
        if (socketCfg != null && socketCfg.isDisabled()) {
            return;
        }

        NativePresentation.Part rightPart = geometry.part("right_weapon");
        NativePresentation.Part leftPart = geometry.part("left_weapon");
        NativeSkeletalMesh rightMesh = rightPart != null ? rightPart.mesh() : null;
        NativeSkeletalMesh leftMesh = leftPart != null ? leftPart.mesh() : null;
        if (rightMesh == null && leftMesh == null) {
            return;
        }

        if (rightMesh != charmBonesRightRef || leftMesh != charmBonesLeftRef) {
            java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
            if (rightMesh != null) {
                names.add("right_weapon");
                names.addAll(rightMesh.getBoneNames());
            }
            if (leftMesh != null) {
                names.add("left_weapon");
                for (String lb : leftMesh.getBoneNames()) {
                    if (names.contains(lb)) {
                        names.add("left_weapon:" + lb);
                    } else {
                        names.add(lb);
                    }
                }
            }
            charmCombinedBones = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(names));
            charmBonesRightRef = rightMesh;
            charmBonesLeftRef = leftMesh;
        }

        if (firstPerson && com.example.taczmeshloader.charm.CharmEditorSession.isActive()
                && com.example.taczmeshloader.charm.CharmEditorSession.isEditingGun(gun, def.mountType())) {
            com.example.taczmeshloader.charm.CharmEditorSession.reportAvailableBones(charmCombinedBones, charmCombinedBones);
        }

        com.example.taczmeshloader.charm.CharmTransform effectiveTransform =
                com.example.taczmeshloader.charm.CharmEditorSession.effectiveTransformForRender(gun, def.mountType());
        com.example.taczmeshloader.charm.CharmSocketConfig.ResolvedSocket sock =
                com.example.taczmeshloader.charm.CharmSocketConfig.resolveEffectiveSocket(
                        socketCfg, charmCombinedBones, null, skinId, def.mountType(), effectiveTransform);
        if (sock == null) {
            return;
        }

        String bone = sock.bone();
        if ("left_weapon".equals(bone)) {
            charmSocketMatScratch.set(placedLeft);
        } else if ("right_weapon".equals(bone)) {
            charmSocketMatScratch.set(placedRight);
        } else if (bone.startsWith("left_weapon:") && leftMesh != null) {
            String realBone = bone.substring("left_weapon:".length());
            placedLeft.mul(leftMesh.boneWorld(realBone), charmSocketMatScratch);
        } else if (rightMesh != null && rightMesh.hasBone(bone)) {
            placedRight.mul(rightMesh.boneWorld(bone), charmSocketMatScratch);
        } else if (leftMesh != null && leftMesh.hasBone(bone)) {
            placedLeft.mul(leftMesh.boneWorld(bone), charmSocketMatScratch);
        } else {
            charmSocketMatScratch.set(rightMesh != null ? placedRight : placedLeft);
        }

        if (context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || context == ItemDisplayContext.HEAD) {
            float tx = charmSocketMatScratch.m30();
            float ty = charmSocketMatScratch.m31();
            float tz = charmSocketMatScratch.m32();
            if (tx * tx + ty * ty + tz * tz > 256.0f) {
                return;
            }
        }

        if (firstPerson && com.example.taczmeshloader.charm.CharmEditorSession.isActive()
                && com.example.taczmeshloader.charm.CharmEditorSession.isEditingGun(gun, def.mountType())) {
            com.example.taczmeshloader.charm.CharmEditorSession.setActiveResolvedBone(bone);
        }

        if (local && late) {
            try (NativeLatePass.Capture capture = NativeLatePass.begin(this, RenderedHand.stack())) {
                com.example.taczmeshloader.charm.CharmRenderer.renderAtSocketMatrix(
                        this, gun, charmSocketMatScratch, sock, def, effectiveTransform,
                        capture.buffers(), context, light, overlay);
                capture.enqueue();
            }
        } else {
            com.example.taczmeshloader.charm.CharmRenderer.renderAtSocketMatrix(
                    this, gun, charmSocketMatScratch, sock, def, effectiveTransform,
                    buffers, context, light, overlay);
        }
    }

    private void suppressActiveControllerInspect(ItemStack gun) {
        var controller = TimelessAPI.getGunDisplay(gun)
                .map(GunDisplayInstance::getAnimationStateMachine)
                .map(machine -> machine.getAnimationController()).orElse(null);
        if (controller == null) return;
        for (int track = 24; track >= 0; track--) {
            var runner = controller.getAnimation(track);
            if (runner == null) continue;
            if (runner.getTransitionTo() != null) runner = runner.getTransitionTo();
            if (runner.isStopped()) continue;
            String name = runner.getAnimation().name;
            if (name != null && name.contains("inspect")) {
                externalClock.suppressInspectRunner(runner, runner.getProgressNs() / 1e9f);
            }
        }
    }

    private String externalAction(ItemStack gun, UUID equipToken, long modeChangedAtMs, long now) {
        var controller = TimelessAPI.getGunDisplay(gun)
                .map(GunDisplayInstance::getAnimationStateMachine)
                .map(machine -> machine.getAnimationController()).orElse(null);
        if (controller == null) {
            externalClock.clearActive();
            return null;
        }
        for (int track = 24; track >= 0; track--) {
            var runner = controller.getAnimation(track);
            if (runner == null) continue;
            if (runner.getTransitionTo() != null) runner = runner.getTransitionTo();
            if (runner.isStopped()) continue;
            String name = runner.getAnimation().name;
            if (runner.isHolding() && (name == null || !name.contains("put_away"))) continue;
            String action = externalClock.observe(runner, name,
                    runner.getProgressNs() / 1e9f, equipToken, modeChangedAtMs, now);
            if (action != null) return action;
        }
        externalClock.clearActive();
        return null;
    }

    private Matrix4f anchorDelta() {
        Matrix4f current = anchorCurrentScratch.identity(), rest = anchorRestScratch.identity();
        for (String name : presentation.anchorPath) {
            BedrockPart part = getNode(name);
            if (part == null) continue;
            current.mul(local(part, true, localPartScratch));
            rest.mul(local(part, false, localPartScratch));
        }
        return current.mul(rest.invert());
    }

    private static Matrix4f local(BedrockPart part, boolean animated, Matrix4f out) {
        out.identity();
        if (animated) out.translate(part.offsetX, part.offsetY, part.offsetZ);
        out.translate(part.x / 16f, part.y / 16f, part.z / 16f);
        out.rotateZ(part.zRot).rotateY(part.yRot).rotateX(part.xRot);
        if (animated) out.rotate(part.additionalQuaternion);
        return out.scale(part.xScale, part.yScale, part.zScale);
    }

    private void drawShadowPart(PoseStack stack, MultiBufferSource.BufferSource buffers, NativePresentation.Part part,
                                String skin, String rig, DrawState state, boolean late, boolean thirdPerson,
                                Player holder, ItemStack gun, NativeShadowFrame.Rig shadowRig) {
        if (NativeShadowGpuRoute.trySubmit(part.mesh(), materials, skin, rig, stack, state, shadowRig.bones())) return;
        shadowRig.ensureCpuPose(part.mesh());
        if (late) {
            try (NativeLatePass.Capture capture = NativeLatePass.begin(this, RenderedHand.stack())) {
                part.mesh().renderMaterials(stack, capture.buffers(), materials, skin, rig, state);
                capture.enqueue();
            }
        } else if (thirdPerson && NativeWorldLatePass.accepting()) {
            NativePresentation capturedPresentation = presentation;
            try (NativeWorldLatePass.Capture capture = NativeWorldLatePass.begin(this, holder, gun,
                    () -> presentation == capturedPresentation)) {
                part.mesh().renderMaterials(stack, capture.buffers(), materials, skin, rig, state);
                capture.enqueue();
            } catch (RuntimeException | Error failure) {
                NativeWorldLatePass.cancel();
                throw failure;
            }
        } else {
            part.mesh().renderMaterials(stack, buffers, materials, skin, rig, state);
        }
    }

    private void resetSpecialIdleTimer(long now) {
        specialIdleStartedAtMs = -1L;
        specialIdleMode = null;
        specialIdleDurationSec = 0f;
        ExGunFxProfile fx = ExGunFxProfile.get();
        long minMs = fx.specialIdleMinMs();
        long maxMs = fx.specialIdleMaxMs();
        if (minMs <= 0L && maxMs <= 0L) {
            specialIdleReadyAtMs = Long.MAX_VALUE;
        } else {
            long delay = minMs + (maxMs > minMs ? ThreadLocalRandom.current().nextLong(maxMs - minMs + 1L) : 0L);
            specialIdleReadyAtMs = now + delay;
        }
    }

    private static boolean isStationaryForSpecialIdle(Minecraft mc, ItemStack gun, ScorpionClientView.View view, long now) {
        var player = mc.player;
        if (player == null || mc.screen != null || !mc.isWindowActive() || mc.isPaused()) return false;
        if (!player.isAlive() || player.isSpectator() || player.isPassenger()) return false;
        if (!player.onGround() || player.isSprinting() || player.isFallFlying() || player.isSwimming()) return false;
        if (player.input.forwardImpulse != 0f || player.input.leftImpulse != 0f || player.input.jumping) return false;
        double dx = player.getX() - player.xo;
        double dz = player.getZ() - player.zo;
        if (dx * dx + dz * dz > 1.0e-8) return false;
        if (ScorpionClient.triggerHeld(gun, ScorpionState.Side.LEFT)
                || ScorpionClient.triggerHeld(gun, ScorpionState.Side.RIGHT)) return false;
        long lastFire = Math.max(view.leftFireStartedAtMs(), view.rightFireStartedAtMs());
        return lastFire <= 0L || now - lastFire >= 1500L;
    }

    private static boolean isFiringRecently(ItemStack gun, ScorpionClientView.View view, long now) {
        if (ScorpionClient.triggerHeld(gun, ScorpionState.Side.LEFT)
                || ScorpionClient.triggerHeld(gun, ScorpionState.Side.RIGHT)) {
            return true;
        }
        long lastFire = Math.max(view.leftFireStartedAtMs(), view.rightFireStartedAtMs());
        return lastFire > 0L && now - lastFire < 220L;
    }

    private static int detectLocalLocomotion(Minecraft mc, ItemStack gun, ScorpionClientView.View view,
                                             long now, boolean wasWalk, boolean wasSprint) {
        var player = mc.player;
        if (player == null || mc.screen != null || !mc.isWindowActive() || mc.isPaused()) return 0;
        if (!player.isAlive() || player.isSpectator() || player.isPassenger()) return 0;
        if (player.isFallFlying() || player.isSwimming()) return 0;
        double dx = player.getX() - player.xo;
        double dz = player.getZ() - player.zo;
        double hSq = dx * dx + dz * dz;
        boolean hasInput = Math.abs(player.input.forwardImpulse) > 0.05f
                || Math.abs(player.input.leftImpulse) > 0.05f;
        if (player.isSprinting() && !isFiringRecently(gun, view, now)) {
            if (wasSprint ? (hasInput || hSq > 1.0e-4) : (hasInput && hSq > 4.0e-4)) {
                return 2;
            }
        }
        if (player.onGround() && !player.isSprinting()) {
            if (wasWalk ? (hasInput && hSq > 1.0e-4) : (hasInput && hSq > 4.0e-4)) {
                return 1;
            }
        }
        return 0;
    }
}
