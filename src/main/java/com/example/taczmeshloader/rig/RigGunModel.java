package com.example.taczmeshloader.rig;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.SmoothMeshRenderTypes;
import com.example.taczmeshloader.tacz.GunConfig;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.client.animation.AnimationController;
import com.tacz.guns.api.client.animation.ObjectAnimationRunner;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Gun model driven by a native rig (pose tracks + optional skinned mesh) defined in
 * the gunpack. All presentation meta (action mapping / anchor chain / fire stretch /
 * part visibility / crossfade / additive tracks) is read from the per-gun geo model
 * JSON (top-level extras); with no config the model simply renders its rigs with
 * identity/pose data and no special actions.
 */
@OnlyIn(Dist.CLIENT)
public class RigGunModel extends TaczPolyMeshGunModel {

    private static final Logger LOG = LogManager.getLogger("RigGun");
    private static final int MAX_TRACKS = 16;
    private static final int LAYER_POOL_SIZE = MAX_TRACKS * 2;
    private static volatile long lastActionLogNs;

    private static final Field CONTROLLER_BLENDING_FIELD;
    static {
        Field f = null;
        try {
            f = AnimationController.class.getDeclaredField("blending");
            f.setAccessible(true);
        } catch (Throwable ignored) {
        }
        CONTROLLER_BLENDING_FIELD = f;
    }

    private final Map<String, String> actionMap = new HashMap<>();
    private final List<String> anchorPath = new ArrayList<>();
    private final Set<Integer> additiveTracks = new HashSet<>();
    private final Set<String> additiveActions = new HashSet<>();
    private float fireSeconds = -1f;
    private float shootSeconds = -1f;
    private float crossfadeSec = RigPoseModel.DEFAULT_CROSSFADE_SEC;

    private RigPoseModel poseModel;
    private RigSkinnedModel skinModel;

    // Reusable per-instance zero-GC state
    private final List<RigPoseModel.TrackLayer> activeLayers = new ArrayList<>(LAYER_POOL_SIZE);
    private final RigPoseModel.TrackLayer[] layerPool = new RigPoseModel.TrackLayer[LAYER_POOL_SIZE];
    private final ObjectAnimationRunner[] lastEffectiveRunners = new ObjectAnimationRunner[MAX_TRACKS];
    private int layerPoolCursor = 0;
    private long lastRenderNs = 0L;

    private final Matrix4f anchorCurrent = new Matrix4f();
    private final Matrix4f anchorRest = new Matrix4f();
    private final Matrix4f anchorRestInv = new Matrix4f();
    private final Matrix4f anchorPartMat = new Matrix4f();
    private final Matrix4f anchorResult = new Matrix4f();
    private final Quaternionf anchorQuat = new Quaternionf();

    public RigGunModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
        for (int i = 0; i < LAYER_POOL_SIZE; i++) {
            layerPool[i] = new RigPoseModel.TrackLayer();
        }
    }

    public static void register() {
        com.tacz.guns.api.client.other.GunModelTypeManager.registerModelType(
                "rig", RigGunModel::new);
        LOG.info("Registered gun model type: rig");
    }

    public void loadRig(ResourceLocation modelId) {
        try {
            ResourceLocation geo = new ResourceLocation(
                    modelId.getNamespace(), "geo_models/" + modelId.getPath() + ".json");
            ResourceLocation rig = new ResourceLocation(
                    modelId.getNamespace(), "rigs/" + modelId.getPath() + ".json");
            ResourceLocation mesh = new ResourceLocation(
                    modelId.getNamespace(), "rig_native/" + modelId.getPath() + ".json");

            // 每枪配置（可选）来自 geo 顶部 "extras"：动作映射 / 锚链 / 开火拉伸 /
            // 部件显隐 / crossfade / additive 轨都从这里来。
            GunConfig cfg = null;
            JsonObject geoRoot = null;
            try {
                var geoRes = Minecraft.getInstance().getResourceManager().getResource(geo);
                if (geoRes.isPresent()) {
                    try (var gr = new InputStreamReader(geoRes.get().open(), StandardCharsets.UTF_8)) {
                        geoRoot = JsonParser.parseReader(gr).getAsJsonObject();
                        cfg = GunConfig.fromGeo(geoRoot);
                    }
                }
            } catch (Exception ignoredCfg) {
                cfg = null;
            }

            actionMap.clear();
            anchorPath.clear();
            additiveTracks.clear();
            additiveActions.clear();
            Arrays.fill(lastEffectiveRunners, null);
            lastRenderNs = 0L;
            fireSeconds = shootSeconds = -1f;
            crossfadeSec = RigPoseModel.DEFAULT_CROSSFADE_SEC;
            if (cfg != null) {
                actionMap.putAll(cfg.rigActionMap);
                anchorPath.addAll(cfg.rigAnchorPath);
                fireSeconds = cfg.rigFireSeconds;
                shootSeconds = cfg.rigShootSeconds;
            }
            parseRigBlendingExtras(geoRoot);

            poseModel = new RigPoseModel();
            poseModel.setParts(cfg != null ? cfg.rigParts : new ArrayList<>());
            poseModel.setCrossfadeSeconds(crossfadeSec);
            poseModel.load(geo, rig);
            try {
                skinModel = new RigSkinnedModel();
                skinModel.setCrossfadeSeconds(crossfadeSec);
                skinModel.load(mesh, rig);
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    LOG.info("Loaded native skinned mesh from {}", mesh);
                }
            } catch (Exception skinErr) {
                skinModel = null;
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    LOG.warn("No native skin mesh, using pose model: {}", skinErr.toString());
                }
            }
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                LOG.info("Loaded rig from {} (crossfade={}s)", rig, crossfadeSec);
            }
        } catch (Exception e) {
            LOG.error("Failed to load rig for {}", modelId, e);
            poseModel = null;
        }
    }

    private void parseRigBlendingExtras(@Nullable JsonObject geoRoot) {
        if (geoRoot == null || !geoRoot.has("extras") || !geoRoot.get("extras").isJsonObject()) return;
        JsonObject extras = geoRoot.getAsJsonObject("extras");
        if (extras.has("crossfade_sec") && extras.get("crossfade_sec").isJsonPrimitive()) {
            crossfadeSec = Math.max(0f, extras.get("crossfade_sec").getAsFloat());
        } else if (extras.has("crossfade_ms") && extras.get("crossfade_ms").isJsonPrimitive()) {
            crossfadeSec = Math.max(0f, extras.get("crossfade_ms").getAsFloat() / 1000f);
        }
        if (!extras.has("rig") || !extras.get("rig").isJsonObject()) return;
        JsonObject rigObj = extras.getAsJsonObject("rig");
        if (rigObj.has("crossfade_sec") && rigObj.get("crossfade_sec").isJsonPrimitive()) {
            crossfadeSec = Math.max(0f, rigObj.get("crossfade_sec").getAsFloat());
        } else if (rigObj.has("crossfade_ms") && rigObj.get("crossfade_ms").isJsonPrimitive()) {
            crossfadeSec = Math.max(0f, rigObj.get("crossfade_ms").getAsFloat() / 1000f);
        }
        if (rigObj.has("additive_tracks") && rigObj.get("additive_tracks").isJsonArray()) {
            for (JsonElement el : rigObj.getAsJsonArray("additive_tracks")) {
                if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber()) {
                    additiveTracks.add(el.getAsInt());
                }
            }
        }
        if (rigObj.has("additive_actions") && rigObj.get("additive_actions").isJsonArray()) {
            for (JsonElement el : rigObj.getAsJsonArray("additive_actions")) {
                if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                    additiveActions.add(el.getAsString());
                }
            }
        }
    }

    public boolean hasRig() {
        return poseModel != null;
    }

    @Nullable
    public RigPoseModel getPoseModel() {
        return poseModel;
    }

    @Nullable
    public RigSkinnedModel getSkinModel() {
        return skinModel;
    }

    @Nullable
    public SocketPoseProvider getSocketPoseProvider() {
        return poseModel != null ? poseModel.getSocketPoseProvider() : null;
    }

    @Override
    public void render(PoseStack poseStack, ItemStack stack, ItemDisplayContext transformType,
                       RenderType renderType, int light, int overlay) {
        if (poseModel == null) {
            super.render(poseStack, stack, transformType, renderType, light, overlay);
            return;
        }

        boolean shouldRestoreAcceleration = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (shouldRestoreAcceleration) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            long nowNs = System.nanoTime();
            float dtSec = lastRenderNs == 0L ? 0f : Math.max(0f, Math.min(0.1f, (nowNs - lastRenderNs) / 1_000_000_000f));
            lastRenderNs = nowNs;

            boolean forceCrossfade = collectActiveLayers(stack, nowNs);

            // 全部隐藏玩家手臂（第一人称），避免遮挡模型 / 与自带手套重复；
            // 自带的对应手套随动画可见，由它表现操作动作。
            boolean firstPerson = transformType.firstPerson();
            if (firstPerson) {
                setRenderHand(false);
            }
            try {
                // 壳模型：视角/双手/附件/镜片模板照常。
                super.render(poseStack, stack, transformType, renderType, light, overlay);

                if (skinModel != null) {
                    skinModel.updateTracks(activeLayers, dtSec, forceCrossfade);
                } else if (poseModel != null) {
                    poseModel.updateTracks(activeLayers, dtSec, forceCrossfade);
                }

                ResourceLocation texture = TimelessAPI.getGunDisplay(stack)
                        .map(GunDisplayInstance::getModelTexture).orElse(null);
                if (texture != null) {
                    Minecraft mc = Minecraft.getInstance();
                    MultiBufferSource.BufferSource bufferSource = mc.renderBuffers().bufferSource();
                    mc.gameRenderer.lightTexture().turnOnLightLayer();
                    try {
                        poseStack.pushPose();
                        poseStack.mulPoseMatrix(ancestorDynamicMatrix());
                        if (skinModel != null) {
                            skinModel.render(poseStack, bufferSource,
                                    SmoothMeshRenderTypes.cutout(texture), light, overlay);
                            flushRigBatch(bufferSource, texture, true);
                            com.example.taczmeshloader.charm.CharmRenderer.renderForSkinnedRig(
                                    this, skinModel, stack, poseStack, bufferSource, transformType, light, overlay);
                        } else {
                            poseModel.render(poseStack, bufferSource, texture, light, overlay, false);
                            flushRigBatch(bufferSource, texture, false);
                            if (poseModel.getPolyModel() != null) {
                                com.example.taczmeshloader.charm.CharmRenderer.render(
                                        this, poseModel.getPolyModel(), stack, poseStack, bufferSource, transformType, light, overlay);
                            }
                        }
                        poseStack.popPose();
                    } finally {
                        mc.gameRenderer.lightTexture().turnOffLightLayer();
                    }
                }
            } finally {
                if (firstPerson) {
                    setRenderHand(true);
                }
            }
        } finally {
            if (shouldRestoreAcceleration) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    private static void flushRigBatch(MultiBufferSource.BufferSource bufferSource, ResourceLocation texture, boolean smooth) {
        if (!MeshyBuffers.endOculusBatch(bufferSource)) {
            if (smooth) {
                bufferSource.endBatch(SmoothMeshRenderTypes.cutout(texture));
            } else {
                bufferSource.endBatch(RenderType.entityCutoutNoCull(texture));
            }
        }
    }

    /**
     * 原生网格按“静止成品坐标”烘焙，外层再叠根/手链的动态相对变换，
     * 使枪体跟随第一人称视角与手部动画。锚链由 gun_config 的 anchor_path 给出（geo extras）。
     */
    private Matrix4f ancestorDynamicMatrix() {
        anchorCurrent.identity();
        anchorRest.identity();
        if (anchorPath.isEmpty()) {
            return anchorCurrent;
        }
        for (int i = 0; i < anchorPath.size(); i++) {
            BedrockPart part = getNode(anchorPath.get(i));
            if (part == null) continue;
            anchorCurrent.mul(writeLocalMatrix(part, true, anchorPartMat));
            anchorRest.mul(writeLocalMatrix(part, false, anchorPartMat));
        }
        anchorRest.invert(anchorRestInv);
        return anchorCurrent.mul(anchorRestInv, anchorResult);
    }

    private Matrix4f writeLocalMatrix(BedrockPart part, boolean animated, Matrix4f dest) {
        dest.identity();
        if (animated) {
            dest.translate(part.offsetX, part.offsetY, part.offsetZ);
        }
        dest.translate(part.x / 16f, part.y / 16f, part.z / 16f);
        if (part.zRot != 0f) dest.rotateZ(part.zRot);
        if (part.yRot != 0f) dest.rotateY(part.yRot);
        if (part.xRot != 0f) dest.rotateX(part.xRot);
        if (animated) {
            anchorQuat.set(part.additionalQuaternion);
            dest.rotate(anchorQuat);
        }
        if (part.xScale != 1f || part.yScale != 1f || part.zScale != 1f) {
            dest.scale(part.xScale, part.yScale, part.zScale);
        }
        return dest;
    }

    private boolean collectActiveLayers(ItemStack stack, long nowNs) {
        activeLayers.clear();
        layerPoolCursor = 0;
        if (!TimelessAPI.getGunDisplay(stack).isPresent()) {
            Arrays.fill(lastEffectiveRunners, null);
            return false;
        }
        GunDisplayInstance display = TimelessAPI.getGunDisplay(stack).get();
        var stateMachine = display.getAnimationStateMachine();
        if (stateMachine == null) {
            Arrays.fill(lastEffectiveRunners, null);
            return false;
        }
        AnimationController controller = stateMachine.getAnimationController();
        if (controller == null) {
            Arrays.fill(lastEffectiveRunners, null);
            return false;
        }

        boolean debugThisTick = com.example.taczmeshloader.util.TmlDebug.ENABLED && (nowNs - lastActionLogNs > 500_000_000L);
        boolean forceCrossfade = false;

        for (int track = 0; track < MAX_TRACKS; track++) {
            ObjectAnimationRunner runner = controller.getAnimation(track);
            if (runner == null || (runner.isStopped() && !runner.isTransitioning())) {
                lastEffectiveRunners[track] = null;
                continue;
            }

            boolean trackBlending = isTrackAdditive(controller, track);
            ObjectAnimationRunner transitionTo = runner.isTransitioning() ? runner.getTransitionTo() : null;
            ObjectAnimationRunner effectiveRunner = transitionTo != null ? transitionTo : runner;

            if (transitionTo != null) {
                long tTime = runner.getTransitionTimeNs();
                float tAlpha = tTime > 0L
                        ? Math.max(0f, Math.min(1f, (float) runner.getTransitionProgressNs() / (float) tTime))
                        : 1f;
                String fromKey = runner.getAnimation() != null ? runner.getAnimation().name : null;
                String toKey = transitionTo.getAnimation() != null ? transitionTo.getAnimation().name : null;
                String fromRig = fromKey != null ? actionMap.get(fromKey) : null;
                String toRig = toKey != null ? actionMap.get(toKey) : null;

                if (fromRig != null && toRig != null && tAlpha < 1f && !runner.isStopped()) {
                    float fromProg = stretchedProgress(fromKey, runner);
                    float toProg = stretchedProgress(toKey, transitionTo);
                    RigPoseModel.BlendMode fromMode = resolveBlendMode(trackBlending, fromKey, fromRig);
                    RigPoseModel.BlendMode toMode = resolveBlendMode(trackBlending, toKey, toRig);
                    float fromWeight = fromMode == RigPoseModel.BlendMode.ADDITIVE ? (1f - tAlpha) : 1f;
                    pushLayer(track, fromRig, fromProg, fromWeight, fromMode);
                    pushLayer(track, toRig, toProg, tAlpha, toMode);
                } else if (toRig != null) {
                    float toProg = stretchedProgress(toKey, transitionTo);
                    RigPoseModel.BlendMode toMode = resolveBlendMode(trackBlending, toKey, toRig);
                    float w = (toMode == RigPoseModel.BlendMode.ADDITIVE && tAlpha < 1f) ? tAlpha : 1f;
                    pushLayer(track, toRig, toProg, w, toMode);
                } else if (fromRig != null && !runner.isStopped()) {
                    float fromProg = stretchedProgress(fromKey, runner);
                    RigPoseModel.BlendMode fromMode = resolveBlendMode(trackBlending, fromKey, fromRig);
                    pushLayer(track, fromRig, fromProg, 1f - tAlpha, fromMode);
                }

                if (toRig != null || fromRig != null) {
                    ObjectAnimationRunner prev = lastEffectiveRunners[track];
                    if (prev != null && prev != effectiveRunner) {
                        forceCrossfade = true;
                    }
                    lastEffectiveRunners[track] = effectiveRunner;
                } else {
                    lastEffectiveRunners[track] = null;
                }
            } else {
                String key = runner.getAnimation() != null ? runner.getAnimation().name : null;
                String rigAction = key != null ? actionMap.get(key) : null;
                float progress = stretchedProgress(key, runner);
                if (rigAction != null) {
                    RigPoseModel.BlendMode mode = resolveBlendMode(trackBlending, key, rigAction);
                    pushLayer(track, rigAction, progress, 1f, mode);
                    ObjectAnimationRunner prev = lastEffectiveRunners[track];
                    if (prev != null && prev != effectiveRunner) {
                        forceCrossfade = true;
                    }
                    lastEffectiveRunners[track] = effectiveRunner;
                    if (debugThisTick) {
                        lastActionLogNs = nowNs;
                        LOG.info("runner track={} key={} action={} mode={} progress={}s",
                                track, key, rigAction, mode, progress);
                    }
                } else {
                    lastEffectiveRunners[track] = null;
                    if (debugThisTick && key != null) {
                        lastActionLogNs = nowNs;
                        LOG.info("runner track={} key={} progress={}s mapped=false", track, key, progress);
                    }
                }
            }
        }

        if (debugThisTick && activeLayers.isEmpty()) {
            lastActionLogNs = nowNs;
            LOG.info("no active mapped runner; tracks count sample done");
        }
        return forceCrossfade;
    }

    private void pushLayer(int track, String rigAction, float progressSec, float weight, RigPoseModel.BlendMode mode) {
        if (layerPoolCursor >= LAYER_POOL_SIZE || weight <= 1e-6f) return;
        activeLayers.add(layerPool[layerPoolCursor++].set(track, rigAction, progressSec, weight, mode));
    }

    private float stretchedProgress(@Nullable String key, ObjectAnimationRunner runner) {
        float progress = runner.getProgressNs() / 1e9f;
        if ("shoot".equals(key) && shootSeconds > 0f && fireSeconds > 0f) {
            float stretch = fireSeconds / shootSeconds;
            return Math.min(progress * stretch, fireSeconds);
        }
        return progress;
    }

    private RigPoseModel.BlendMode resolveBlendMode(boolean trackBlending, @Nullable String key, String rigAction) {
        if (trackBlending || (key != null && additiveActions.contains(key)) || additiveActions.contains(rigAction)) {
            return RigPoseModel.BlendMode.ADDITIVE;
        }
        return RigPoseModel.BlendMode.OVERRIDE;
    }

    @SuppressWarnings("unchecked")
    private boolean isTrackAdditive(AnimationController controller, int track) {
        if (additiveTracks.contains(track)) return true;
        if (CONTROLLER_BLENDING_FIELD != null) {
            try {
                Object val = CONTROLLER_BLENDING_FIELD.get(controller);
                if (val instanceof List<?> list && track >= 0 && track < list.size()) {
                    Object elem = list.get(track);
                    if (elem instanceof Boolean b) return b;
                }
            } catch (IllegalAccessException ignored) {
            }
        }
        return false;
    }
}
