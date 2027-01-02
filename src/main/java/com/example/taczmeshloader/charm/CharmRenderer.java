package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.animation.SpringBoneChainSolver;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyBuffers;
import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.example.taczmeshloader.render.ScreenRenderTracker;
import com.example.taczmeshloader.render.SmoothMeshRenderTypes;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import com.tacz.guns.api.client.animation.Animations;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.entity.ReloadState;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.model.BedrockAnimatedModel;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.ClientAssetsManager;
import com.tacz.guns.client.resource.pojo.animation.bedrock.BedrockAnimationFile;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import com.tacz.guns.client.resource.pojo.model.BonesItem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Collectors;

/**
 * Client-side 3D renderer for weapon charms and dolls.
 *
 * <p>Features a zero-cost fast-path for uncharmed weapons, zero-allocation per-frame
 * render scratch buffers, bounded LRU caches for 3D charm geometry and dynamic textures,
 * universal socket/fallback resolution across all weapon render backends, multi-state
 * animation playback, 3-level spring physics with anti-clipping planar limits, and a live
 * RGB XYZ socket gizmo when the interactive 3D charm editor is open.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CharmRenderer {

    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String SOCKET_CONSUMER_KEY = "charm_socket";
    private static final float LOD_SKIP_DIST_SQ = 16.0f * 16.0f;
    private static final int FULL_BRIGHT = 15728880;
    private static final int MAX_GEO_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ASSET_CACHE_ENTRIES = 24;
    private static final int MAX_TEXTURE_CACHE_ENTRIES = 64;
    private static final int MAX_STATE_ENTRIES = 128;
    private static final long STATE_EXPIRE_NS = 15_000_000_000L;
    private static final float ADS_HIDE_THRESHOLD = 0.45f;
    private static final float IMPULSE_DURATION_SEC = 0.20f;

    private static final Map<ResourceLocation, Optional<CharmAsset>> ASSET_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, Optional<CharmAsset>> eldest) {
                    if (size() > MAX_ASSET_CACHE_ENTRIES) {
                        eldest.getValue().ifPresent(CharmAsset::close);
                        return true;
                    }
                    return false;
                }
            });

    private static final Map<ResourceLocation, Optional<ResourceLocation>> TEXTURE_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, Optional<ResourceLocation>> eldest) {
                    if (size() > MAX_TEXTURE_CACHE_ENTRIES) {
                        eldest.getValue().ifPresent(CharmRenderer::releaseDynamicTexture);
                        return true;
                    }
                    return false;
                }
            });

    private static final Map<StateKey, StateEntry> STATE_CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<StateKey, StateEntry> eldest) {
            return size() > MAX_STATE_ENTRIES;
        }
    };

    private static final Map<BedrockGunModel, Map<String, String>> BEDROCK_PARENT_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final ThreadLocal<RenderScratch> SCRATCH = ThreadLocal.withInitial(RenderScratch::new);

    private static volatile boolean anchorSet = false;
    private static double anchorX;
    private static double anchorY;
    private static double anchorZ;
    private static long lastPruneNs = 0L;

    private CharmRenderer() {}

    /** Registers explicit socket bone names for capture on the given gun {@link PolyMeshModel}. */
    public static void registerSocketsForGun(@Nullable PolyMeshModel gunPolyModel, @Nullable CharmSocketConfig config) {
        if (gunPolyModel == null) return;
        SocketPoseProvider provider = gunPolyModel.getSocketPoseProvider();
        if (config == null || config.isDisabled() || config.allReferencedBones().isEmpty()) {
            provider.unregisterConsumer(SOCKET_CONSUMER_KEY);
            return;
        }
        provider.registerCaptureBones(SOCKET_CONSUMER_KEY, config.allReferencedBones());
    }

    /** Convenience overload parsing {@code extras.charm_socket}/{@code doll_socket} directly from raw gun geo JSON. */
    public static void registerSocketsForGun(@Nullable PolyMeshModel gunPolyModel, @Nullable JsonObject rawGeoJson) {
        registerSocketsForGun(gunPolyModel, CharmSocketConfig.fromGeo(rawGeoJson));
    }

    /** Overload retaining explicit gun model parameter for call-site symmetry. */
    public static void registerSocketsForGun(
            @Nullable TaczPolyMeshGunModel ignoredGunModel,
            @Nullable PolyMeshModel gunPolyModel,
            @Nullable CharmSocketConfig config
    ) {
        registerSocketsForGun(gunPolyModel, config);
    }

    /** Clears cached charm assets, dynamic textures, and spring states (called on resource reload). */
    public static void clearCaches() {
        synchronized (ASSET_CACHE) {
            for (Optional<CharmAsset> opt : ASSET_CACHE.values()) {
                opt.ifPresent(CharmAsset::close);
            }
            ASSET_CACHE.clear();
        }
        synchronized (TEXTURE_CACHE) {
            for (Optional<ResourceLocation> opt : TEXTURE_CACHE.values()) {
                opt.ifPresent(CharmRenderer::releaseDynamicTexture);
            }
            TEXTURE_CACHE.clear();
        }
        synchronized (STATE_CACHE) {
            STATE_CACHE.clear();
        }
        BEDROCK_PARENT_CACHE.clear();
        BrainlayersCharmCompat.clearCaches();
        BrainlayersBeadClient.clearCaches();
        anchorSet = false;
    }

    /**
     * Renders the equipped charm or doll on a {@link PolyMeshModel}-backed weapon
     * (TaCZ poly mesh guns, LRTactical melee weapons, and Rig poly guns).
     */
    public static void render(
            @Nullable TaczPolyMeshGunModel gunModel,
            @Nullable PolyMeshModel gunPolyModel,
            ItemStack gunStack,
            PoseStack poseStack,
            MultiBufferSource.BufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay
    ) {
        String rawCharmId = WeaponCharmItem.rawGunCharmId(gunStack);
        BrainlayersCharmCompat.BeadGrid externalGrid = null;
        if (rawCharmId == null) {
            externalGrid = resolveExternalBeadGrid(gunStack);
            if (externalGrid == null) {
                return;
            }
        }
        if (gunPolyModel == null || poseStack == null || buffers == null || ctx == ItemDisplayContext.GUI) {
            return;
        }
        if (com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow() || isOutOfThirdPersonLod(poseStack, ctx)) {
            return;
        }

        ResourceLocation charmId = rawCharmId != null ? ResourceLocation.tryParse(rawCharmId) : BrainlayersCharmCompat.SENTINEL_CHARM_ID;
        CharmDefinition def = rawCharmId != null ? CharmCatalog.get(charmId) : null;
        if (rawCharmId != null && def == null) {
            return;
        }
        String mountType = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;

        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gunStack);
        if (socketCfg != null && socketCfg.isDisabled()) {
            return;
        }

        List<String> availableBones = gunPolyModel.getAllBoneNames();
        Map<String, String> parentMap = gunPolyModel.getBoneParentMap();
        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.reportAvailableBones(gunPolyModel, availableBones, parentMap);
        }

        String activeSkinId = readActiveSkinId(gunStack);
        CharmTransform effectiveTransform = CharmEditorSession.effectiveTransformForRender(gunStack, mountType);
        CharmSocketConfig.ResolvedSocket sock = CharmSocketConfig.resolveEffectiveSocket(
                socketCfg, availableBones, parentMap, activeSkinId, mountType, effectiveTransform);
        if (sock == null) {
            return;
        }

        RenderScratch scratch = SCRATCH.get();
        Matrix4f socketMat = scratch.socketMat;
        if (!gunPolyModel.getSocketPoseProvider().copyCapturedPose(sock.bone(), socketMat)) {
            registerMissingCaptureBone(gunPolyModel.getSocketPoseProvider(), socketCfg, sock.bone(), scratch);
            return;
        }

        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.setActiveResolvedBone(sock.bone());
        }

        if (def != null) {
            renderCharmCore(gunModel, gunStack, def, charmId, sock, effectiveTransform, socketMat, buffers, ctx, light, overlay, scratch);
        } else if (externalGrid != null) {
            renderExternalBeadCore(gunStack, externalGrid, sock, effectiveTransform, socketMat, buffers, ctx, light, overlay, scratch);
        }
    }

    /**
     * Renders the equipped charm or doll directly on a vanilla/third-party TaCZ {@link BedrockGunModel}.
     */
    public static void renderForBedrock(
            @Nullable BedrockGunModel gunModel,
            ItemStack gunStack,
            PoseStack gunPoseStack,
            @Nullable MultiBufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay
    ) {
        String rawCharmId = WeaponCharmItem.rawGunCharmId(gunStack);
        BrainlayersCharmCompat.BeadGrid externalGrid = null;
        if (rawCharmId == null) {
            externalGrid = resolveExternalBeadGrid(gunStack);
            if (externalGrid == null) {
                return;
            }
        }
        if (gunModel == null || gunPoseStack == null || ctx == ItemDisplayContext.GUI) {
            return;
        }
        if (com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow() || isOutOfThirdPersonLod(gunPoseStack, ctx)) {
            return;
        }

        MultiBufferSource.BufferSource bufSrc = (buffers instanceof MultiBufferSource.BufferSource bs)
                ? bs
                : Minecraft.getInstance().renderBuffers().bufferSource();
        if (bufSrc == null) {
            return;
        }

        ResourceLocation charmId = rawCharmId != null ? ResourceLocation.tryParse(rawCharmId) : BrainlayersCharmCompat.SENTINEL_CHARM_ID;
        CharmDefinition def = rawCharmId != null ? CharmCatalog.get(charmId) : null;
        if (rawCharmId != null && def == null) {
            return;
        }
        String mountType = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;

        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gunStack);
        if (socketCfg != null && socketCfg.isDisabled()) {
            return;
        }

        Set<String> availableBones = gunModel.getIndexBones().keySet();
        Map<String, String> parentMap = getBedrockParentMap(gunModel);
        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.reportAvailableBones(gunModel, availableBones, parentMap);
        }

        String activeSkinId = readActiveSkinId(gunStack);
        CharmTransform effectiveTransform = CharmEditorSession.effectiveTransformForRender(gunStack, mountType);
        CharmSocketConfig.ResolvedSocket sock = CharmSocketConfig.resolveEffectiveSocket(
                socketCfg, availableBones, parentMap, activeSkinId, mountType, effectiveTransform);
        if (sock == null) {
            return;
        }

        BedrockPart target = gunModel.getNode(sock.bone());
        if (target == null) {
            return;
        }

        RenderScratch scratch = SCRATCH.get();
        ArrayList<BedrockPart> chain = scratch.bedrockChain;
        chain.clear();
        BedrockPart cursor = target;
        while (cursor != null) {
            chain.add(cursor);
            cursor = cursor.getParent();
        }

        Matrix4f socketMat = scratch.socketMat;
        gunPoseStack.pushPose();
        try {
            for (int i = chain.size() - 1; i >= 0; i--) {
                chain.get(i).translateAndRotateAndScale(gunPoseStack);
            }
            socketMat.set(gunPoseStack.last().pose());
        } finally {
            gunPoseStack.popPose();
            chain.clear();
        }

        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.setActiveResolvedBone(sock.bone());
        }

        if (def != null) {
            renderCharmCore(null, gunStack, def, charmId, sock, effectiveTransform, socketMat, bufSrc, ctx, light, overlay, scratch);
        } else if (externalGrid != null) {
            renderExternalBeadCore(gunStack, externalGrid, sock, effectiveTransform, socketMat, bufSrc, ctx, light, overlay, scratch);
        }
    }

    /**
     * Renders the equipped charm or doll directly on a {@link com.example.taczmeshloader.rig.RigSkinnedModel}
     * whose bone matrices are supplied via {@code copyBoneTransform}.
     */
    public static void renderForSkinnedRig(
            @Nullable TaczPolyMeshGunModel gunModel,
            @Nullable com.example.taczmeshloader.rig.RigSkinnedModel skinModel,
            ItemStack gunStack,
            PoseStack poseStack,
            @Nullable MultiBufferSource.BufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay
    ) {
        String rawCharmId = WeaponCharmItem.rawGunCharmId(gunStack);
        BrainlayersCharmCompat.BeadGrid externalGrid = null;
        if (rawCharmId == null) {
            externalGrid = resolveExternalBeadGrid(gunStack);
            if (externalGrid == null) {
                return;
            }
        }
        if (skinModel == null || poseStack == null || buffers == null || ctx == ItemDisplayContext.GUI) {
            return;
        }
        if (com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow() || isOutOfThirdPersonLod(poseStack, ctx)) {
            return;
        }
        ResourceLocation charmId = rawCharmId != null ? ResourceLocation.tryParse(rawCharmId) : BrainlayersCharmCompat.SENTINEL_CHARM_ID;
        CharmDefinition def = rawCharmId != null ? CharmCatalog.get(charmId) : null;
        if (rawCharmId != null && def == null) {
            return;
        }
        String mountType = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;
        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gunStack);
        if (socketCfg != null && socketCfg.isDisabled()) {
            return;
        }
        List<String> availableBones = skinModel.getBoneNames();
        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.reportAvailableBones(skinModel, availableBones);
        }
        String activeSkinId = readActiveSkinId(gunStack);
        CharmTransform effectiveTransform = CharmEditorSession.effectiveTransformForRender(gunStack, mountType);
        CharmSocketConfig.ResolvedSocket sock = CharmSocketConfig.resolveEffectiveSocket(
                socketCfg, availableBones, activeSkinId, mountType, effectiveTransform);
        if (sock == null) {
            return;
        }
        RenderScratch scratch = SCRATCH.get();
        Matrix4f boneLocal = scratch.springMat;
        if (!skinModel.copyBoneTransform(sock.bone(), boneLocal)) {
            return;
        }
        Matrix4f socketMat = scratch.socketMat;
        poseStack.last().pose().mul(boneLocal, socketMat);
        if (CharmEditorSession.isActive() && ctx.firstPerson() && CharmEditorSession.isEditingGun(gunStack, mountType)) {
            CharmEditorSession.setActiveResolvedBone(sock.bone());
        }
        if (def != null) {
            renderCharmCore(gunModel, gunStack, def, charmId, sock, effectiveTransform, socketMat, buffers, ctx, light, overlay, scratch);
        } else if (externalGrid != null) {
            renderExternalBeadCore(gunStack, externalGrid, sock, effectiveTransform, socketMat, buffers, ctx, light, overlay, scratch);
        }
    }

    /**
     * Generic entry point for render backends that provide an explicit bone/socket matrix
     * directly (e.g. {@code NativeGunModel} or skinned {@code RigGunModel}).
     */
    public static void renderAtSocketMatrix(
            @Nullable TaczPolyMeshGunModel gunModel,
            ItemStack gunStack,
            Matrix4f socketMat,
            CharmSocketConfig.ResolvedSocket sock,
            CharmDefinition def,
            @Nullable CharmTransform effectiveTransform,
            MultiBufferSource.BufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay
    ) {
        if (gunStack == null || gunStack.isEmpty() || socketMat == null || sock == null || def == null || buffers == null) {
            return;
        }
        if (ctx == ItemDisplayContext.GUI || com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()) {
            return;
        }
        RenderScratch scratch = SCRATCH.get();
        renderCharmCore(gunModel, gunStack, def, def.id(), sock, effectiveTransform, socketMat, buffers, ctx, light, overlay, scratch);
    }

    @Nullable
    private static BrainlayersCharmCompat.BeadGrid resolveExternalBeadGrid(ItemStack gunStack) {
        return BrainlayersCharmCompat.resolveEquippedBeadGridCached(gunStack);
    }

    private static void renderExternalBeadCore(
            ItemStack gunStack,
            BrainlayersCharmCompat.BeadGrid grid,
            CharmSocketConfig.ResolvedSocket sock,
            @Nullable CharmTransform effectiveTransform,
            Matrix4f socketMat,
            MultiBufferSource.BufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay,
            RenderScratch scratch
    ) {
        Minecraft mc = Minecraft.getInstance();
        boolean hideInAds = effectiveTransform != null && effectiveTransform.hideInAds();
        if (hideInAds && ctx.firstPerson() && !CharmEditorSession.isActive() && mc.player != null) {
            try {
                float aiming = IClientPlayerGunOperator.fromLocalPlayer(mc.player)
                        .getClientAimingProgress(mc.getFrameTime());
                if (aiming > ADS_HIDE_THRESHOLD) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        int stageTok = com.example.taczmeshloader.render.GpuStageTimer.push(
                com.example.taczmeshloader.render.GpuStageTimer.Stage.CHARM);
        try {
            PoseStack charmPose = scratch.charmPose;
            resetPoseStackToIdentity(charmPose);
            applySocketTransform(charmPose, socketMat, sock, 1.0f, scratch);

            if (CharmEditorSession.isActive()
                    && ctx.firstPerson()
                    && CharmEditorSession.isEditingGun(gunStack, CharmEditorSession.getMountType())) {
                CharmEditorSession.reportCharmAnchorFromPose(charmPose.last().pose());
                if (CharmEditorSession.isShowGizmo()) {
                    renderEditorGizmo(socketMat, sock, buffers, scratch);
                }
            }

            long nowNs = System.nanoTime();
            LivingEntity matchedEntity = resolveEntityForContext(mc, ctx, gunStack, socketMat);
            int entityId = resolveEntityKey(matchedEntity, ctx, gunStack);
            StateEntry entry = getOrCreateStateEntry(
                    entityId, ctx, gunStack.getItem().hashCode(),
                    BrainlayersCharmCompat.SENTINEL_CHARM_ID, null, nowNs, scratch);

            byte physMode = effectiveTransform != null ? effectiveTransform.physicsMode() : CharmTransform.PHYS_AUTO;
            applyBeadPendulum(mc, ctx, charmPose, physMode, entry, nowNs, scratch);

            BrainlayersBeadClient.render(grid, charmPose, buffers, light, overlay);
        } finally {
            com.example.taczmeshloader.render.GpuStageTimer.pop(stageTok);
        }
    }

    private static void applyBeadPendulum(
            Minecraft mc,
            ItemDisplayContext ctx,
            PoseStack charmPose,
            byte physMode,
            StateEntry entry,
            long nowNs,
            RenderScratch scratch
    ) {
        if (physMode == CharmTransform.PHYS_RIGID || ctx == ItemDisplayContext.GUI) {
            entry.beadAngleX = 0f;
            entry.beadAngleZ = 0f;
            entry.beadVelX = 0f;
            entry.beadVelZ = 0f;
            entry.beadHasPrev = false;
            return;
        }
        float dt = entry.beadHasPrev
                ? Math.min(0.05f, Math.max(0.0001f, (nowNs - entry.lastRenderNs) * 1e-9f))
                : 0.016f;
        entry.lastRenderNs = nowNs;

        float stiffness = 42.0f;
        float damping = 6.5f;
        float maxDeg = 28.0f;
        float gain = 14.0f;
        if (physMode == CharmTransform.PHYS_TIGHT) {
            stiffness = 78.0f;
            damping = 9.5f;
            maxDeg = 14.0f;
            gain = 8.5f;
        } else if (physMode == CharmTransform.PHYS_LOOSE) {
            stiffness = 26.0f;
            damping = 4.6f;
            maxDeg = 38.0f;
            gain = 20.0f;
        }

        Matrix4f m = scratch.springMat.set(charmPose.last().pose());
        float curX = m.m30();
        float curY = m.m31();
        float curZ = m.m32();
        if (ctx != ItemDisplayContext.GUI && mc.gameRenderer != null) {
            Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
            if (ctx.firstPerson()) {
                scratch.camRotMat.rotation(mc.gameRenderer.getMainCamera().rotation());
                scratch.camRotMat.mul(m, m);
                curX = m.m30();
                curY = m.m31();
                curZ = m.m32();
            }
            curX += (float) camPos.x;
            curY += (float) camPos.y;
            curZ += (float) camPos.z;
        }

        float accelX = 0f;
        float accelZ = 0f;
        if (entry.beadHasPrev) {
            float dx = curX - entry.beadPrevCamX;
            float dz = curZ - entry.beadPrevCamZ;
            if (dx * dx + dz * dz < 4.0f) {
                accelZ = Math.max(-60f, Math.min(60f, (dx / dt) * gain));
                accelX = Math.max(-60f, Math.min(60f, -(dz / dt) * gain));
            } else {
                entry.beadAngleX = 0f;
                entry.beadAngleZ = 0f;
                entry.beadVelX = 0f;
                entry.beadVelZ = 0f;
            }
        }
        entry.beadPrevCamX = curX;
        entry.beadPrevCamY = curY;
        entry.beadPrevCamZ = curZ;
        entry.beadHasPrev = true;

        long impSeq = CharmEditorSession.getImpulseSeq();
        if (impSeq != entry.lastImpulseSeq) {
            entry.lastImpulseSeq = impSeq;
            entry.beadVelZ += 4.2f;
            entry.beadVelX += 2.6f;
        }

        float forceX = -stiffness * entry.beadAngleX - damping * entry.beadVelX + accelX;
        float forceZ = -stiffness * entry.beadAngleZ - damping * entry.beadVelZ + accelZ;
        entry.beadVelX += forceX * dt;
        entry.beadVelZ += forceZ * dt;
        entry.beadAngleX += entry.beadVelX * dt;
        entry.beadAngleZ += entry.beadVelZ * dt;

        float maxRad = (float) Math.toRadians(maxDeg);
        entry.beadAngleX = Math.max(-maxRad, Math.min(maxRad, entry.beadAngleX));
        entry.beadAngleZ = Math.max(-maxRad, Math.min(maxRad, entry.beadAngleZ));

        if (Math.abs(entry.beadAngleZ) > 1e-4f) {
            charmPose.mulPose(Axis.ZP.rotation(entry.beadAngleZ));
        }
        if (Math.abs(entry.beadAngleX) > 1e-4f) {
            charmPose.mulPose(Axis.XP.rotation(entry.beadAngleX));
        }
    }

    private static void renderCharmCore(
            @Nullable TaczPolyMeshGunModel gunModel,
            ItemStack gunStack,
            CharmDefinition def,
            ResourceLocation charmId,
            CharmSocketConfig.ResolvedSocket sock,
            @Nullable CharmTransform effectiveTransform,
            Matrix4f socketMat,
            MultiBufferSource.BufferSource buffers,
            ItemDisplayContext ctx,
            int light,
            int overlay,
            RenderScratch scratch
    ) {
        Minecraft mc = Minecraft.getInstance();
        boolean hideInAds = effectiveTransform != null ? effectiveTransform.hideInAds() : def.hideInAds();
        if (hideInAds && ctx.firstPerson() && !CharmEditorSession.isActive() && mc.player != null) {
            try {
                float aiming = IClientPlayerGunOperator.fromLocalPlayer(mc.player)
                        .getClientAimingProgress(mc.getFrameTime());
                if (aiming > ADS_HIDE_THRESHOLD) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        int stageTok = com.example.taczmeshloader.render.GpuStageTimer.push(
                com.example.taczmeshloader.render.GpuStageTimer.Stage.CHARM);
        try {
            CharmAsset asset = getOrLoadAsset(def);
            if (asset == null) {
                return;
            }

            ResourceLocation baseTex = resolveClientTexture(def.texture());
            if (baseTex == null) {
                baseTex = WeaponCharmItem.FALLBACK_ICON;
            }

            PoseStack charmPose = scratch.charmPose;
            resetPoseStackToIdentity(charmPose);
            applySocketTransform(charmPose, socketMat, sock, def.scale(), scratch);

            if (CharmEditorSession.isActive()
                    && ctx.firstPerson()
                    && CharmEditorSession.isEditingGun(gunStack, def.mountType())) {
                CharmEditorSession.reportCharmAnchorFromPose(charmPose.last().pose());
                if (CharmEditorSession.isShowGizmo()) {
                    renderEditorGizmo(socketMat, sock, buffers, scratch);
                }
            }

            long nowNs = System.nanoTime();
            LivingEntity matchedEntity = resolveEntityForContext(mc, ctx, gunStack, socketMat);
            int entityId = resolveEntityKey(matchedEntity, ctx, gunStack);
            StateEntry stateEntry = getOrCreateStateEntry(entityId, ctx, gunStack.getItem().hashCode(), charmId, asset, nowNs, scratch);

            asset.bedrockModel.cleanAnimationTransform();
            applyStaticBoneScales(asset);

            updateStateDetectors(mc, gunModel, matchedEntity, ctx, stateEntry, nowNs);
            evaluateAnimations(asset, stateEntry, gunModel, gunStack, ctx, nowNs);

            byte physMode = effectiveTransform != null ? effectiveTransform.physicsMode() : CharmTransform.PHYS_AUTO;
            SpringBoneChainSolver.ChainConfig activeSpringCfg = selectSpringConfig(asset, def, physMode);
            stepAndApplySpringChain(mc, ctx, charmPose.last().pose(), asset, activeSpringCfg, stateEntry, nowNs, scratch);

            boolean useVBO = !ScreenRenderTracker.isRenderingScreen();
            boolean hasPoly = asset.polyMeshModel.hasAnyPolyMeshes();
            boolean deferCharmTrans = !CharmEditorSession.isActive()
                    && com.example.taczmeshloader.render.MeleeTranslucentHandPass.beginCaptureScope(
                            ScreenRenderTracker.isRenderingScreen(),
                            com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow(),
                            ctx.firstPerson(),
                            gunStack);
            try {
                if (hasPoly) {
                    asset.polyMeshModel.renderCutoutOnly(charmPose, buffers, baseTex, light, overlay, useVBO);
                    if (!asset.polyMeshModel.wasCutoutDirectVbo()) {
                        endBatch(buffers, RenderType.entityCutoutNoCull(baseTex));
                        if (asset.polyMeshModel.hasSmoothMeshes()) {
                            endBatch(buffers, SmoothMeshRenderTypes.cutout(baseTex));
                        }
                    }
                    if (asset.polyMeshModel.hasTranslucentMeshes()) {
                        final ResourceLocation finalBaseTex = baseTex;
                        boolean deferred = deferCharmTrans
                                && !asset.polyMeshModel.hasActiveDissolveThisFrame()
                                && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                        finalBaseTex,
                                        com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_LIT_GLASS,
                                        !asset.polyMeshModel.isTranslucentNoCull(),
                                        0f, 0f, 1f, 1f,
                                        vc -> asset.polyMeshModel.renderTranslucentConsumer(charmPose, vc, light, overlay));
                        if (!deferred) {
                            asset.polyMeshModel.renderTranslucentOnly(charmPose, buffers, baseTex, light, overlay, useVBO);
                            boolean transDirectVbo = useVBO && !asset.polyMeshModel.forceImmediate
                                    && (!asset.polyMeshModel.hasSmoothMeshes()
                                    || com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack());
                            if (!transDirectVbo) {
                                boolean noCull = asset.polyMeshModel.isTranslucentNoCull();
                                endBatch(buffers, noCull
                                        ? RenderType.entityTranslucent(baseTex)
                                        : RenderType.entityTranslucentCull(baseTex));
                                if (asset.polyMeshModel.hasSmoothMeshes()) {
                                    endBatch(buffers, noCull
                                            ? SmoothMeshRenderTypes.translucentNoCull(baseTex)
                                            : SmoothMeshRenderTypes.translucent(baseTex));
                                }
                            }
                        }
                    }
                }
                if (asset.hasCubes || !hasPoly) {
                    RenderType rt = RenderType.entityCutoutNoCull(baseTex);
                    asset.bedrockModel.render(charmPose, ctx, rt, light, overlay, buffers);
                    endBatch(buffers, rt);
                }

                if (def.emissiveTexture() != null) {
                    ResourceLocation emissiveTex = resolveClientTexture(def.emissiveTexture());
                    if (emissiveTex != null) {
                        boolean deferredEmissive = deferCharmTrans
                                && hasPoly
                                && !asset.hasCubes
                                && com.example.taczmeshloader.render.MeleeTranslucentHandPass.enqueue(
                                        emissiveTex,
                                        com.example.taczmeshloader.render.MeleeTranslucentHandPass.MODE_UNLIT_ADDITIVE,
                                        false,
                                        0f, 0f, 1f, 1f,
                                        vc -> asset.polyMeshModel.renderAllPolyMeshesConsumer(
                                                charmPose, vc, FULL_BRIGHT, OverlayTexture.NO_OVERLAY, 1f, 1f, 1f, 1f));
                        if (!deferredEmissive) {
                            RenderType emRt = MeshyRenderTypes.emissive(emissiveTex);
                            boolean renderedPolyViaVbo = false;
                            if (hasPoly) {
                                if (useVBO && !asset.polyMeshModel.forceImmediate) {
                                    final boolean restoreAr = com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
                                    if (restoreAr) com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
                                    try {
                                        renderedPolyViaVbo = asset.polyMeshModel.renderAllPolyMeshesEmissiveVbo(
                                                charmPose, emRt, 1f, 1f, 1f, 1f);
                                    } finally {
                                        if (restoreAr) com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
                                    }
                                }
                                if (!renderedPolyViaVbo) {
                                    asset.polyMeshModel.renderAllPolyMeshesConsumer(
                                            charmPose,
                                            buffers.getBuffer(emRt),
                                            FULL_BRIGHT,
                                            OverlayTexture.NO_OVERLAY,
                                            1f, 1f, 1f, 1f
                                    );
                                }
                            }
                            if (asset.hasCubes || !hasPoly) {
                                asset.bedrockModel.render(
                                        charmPose,
                                        ctx,
                                        emRt,
                                        FULL_BRIGHT,
                                        OverlayTexture.NO_OVERLAY,
                                        buffers
                                );
                            }
                            if (!renderedPolyViaVbo || asset.hasCubes || !hasPoly) {
                                endBatch(buffers, emRt);
                            }
                        }
                    }
                }
            } finally {
                if (deferCharmTrans) {
                    com.example.taczmeshloader.render.MeleeTranslucentHandPass.endCaptureScope();
                }
            }
        } finally {
            com.example.taczmeshloader.render.GpuStageTimer.pop(stageTok);
        }
    }

    /**
     * Pre-loads and returns the charm's {@link PolyMeshModel} (and warms its dynamic fallback textures if needed)
     * on the render thread so {@code HotbarGpuWarmup} can incrementally pre-upload its VBOs.
     */
    @Nullable
    public static PolyMeshModel prewarmAssetModel(@Nullable CharmDefinition def) {
        if (def == null) return null;
        if (def.texture() != null) {
            resolveClientTexture(def.texture());
        }
        if (def.emissiveTexture() != null) {
            resolveClientTexture(def.emissiveTexture());
        }
        CharmAsset asset = getOrLoadAsset(def);
        return asset != null ? asset.polyMeshModel : null;
    }

    private static boolean isOutOfThirdPersonLod(PoseStack poseStack, ItemDisplayContext ctx) {
        if (ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                && ctx != ItemDisplayContext.HEAD) {
            return false;
        }
        Matrix4f cur = poseStack.last().pose();
        float tx = cur.m30();
        float ty = cur.m31();
        float tz = cur.m32();
        return tx * tx + ty * ty + tz * tz > LOD_SKIP_DIST_SQ;
    }

    private static void registerMissingCaptureBone(
            SocketPoseProvider provider,
            @Nullable CharmSocketConfig cfg,
            String bone,
            RenderScratch scratch
    ) {
        if (cfg == null || cfg.allReferencedBones().isEmpty()) {
            scratch.singleBoneScratch.clear();
            scratch.singleBoneScratch.add(bone);
            provider.registerCaptureBones(SOCKET_CONSUMER_KEY, scratch.singleBoneScratch);
            return;
        }
        LinkedHashSet<String> merged = new LinkedHashSet<>(cfg.allReferencedBones());
        merged.add(bone);
        provider.registerCaptureBones(SOCKET_CONSUMER_KEY, merged);
    }

    private static void endBatch(MultiBufferSource.BufferSource buffers, RenderType rt) {
        if (!MeshyBuffers.endOculusBatch(buffers)) {
            buffers.endBatch(rt);
        }
    }

    private static void resetPoseStackToIdentity(PoseStack ps) {
        PoseStack.Pose entry = ps.last();
        entry.pose().identity();
        entry.normal().identity();
    }

    private static void applySocketTransform(
            PoseStack charmPose,
            Matrix4f socketMat,
            CharmSocketConfig.ResolvedSocket sock,
            float defScale,
            RenderScratch scratch
    ) {
        PoseStack.Pose entry = charmPose.last();
        entry.pose().set(socketMat);
        Matrix3f normalMat = scratch.normalMat.set(socketMat);
        float det = normalMat.determinant();
        if (Math.abs(det) > 1e-6f) {
            normalMat.invert().transpose();
            float invScale = 1.0f / (float) Math.cbrt(Math.abs(det));
            normalMat.scale(invScale);
        } else {
            normalMat.identity();
        }
        entry.normal().set(normalMat);

        if (sock.offsetX() != 0f || sock.offsetY() != 0f || sock.offsetZ() != 0f) {
            charmPose.translate(sock.offsetX(), sock.offsetY(), sock.offsetZ());
        }
        if (sock.rotZDeg() != 0f) {
            charmPose.mulPose(Axis.ZP.rotationDegrees(sock.rotZDeg()));
        }
        if (sock.rotYDeg() != 0f) {
            charmPose.mulPose(Axis.YP.rotationDegrees(sock.rotYDeg()));
        }
        if (sock.rotXDeg() != 0f) {
            charmPose.mulPose(Axis.XP.rotationDegrees(sock.rotXDeg()));
        }
        float totalScale = sock.scale() * defScale;
        if (Math.abs(totalScale - 1.0f) > 1e-4f) {
            charmPose.scale(totalScale, totalScale, totalScale);
        }
    }

    private static void renderEditorGizmo(
            Matrix4f socketMat,
            CharmSocketConfig.ResolvedSocket sock,
            MultiBufferSource.BufferSource buffers,
            RenderScratch scratch
    ) {
        PoseStack gizmoPose = scratch.charmPose;
        gizmoPose.pushPose();
        try {
            // Reapply socket origin without scaling so gizmo axes stay constant screen size.
            PoseStack.Pose entry = gizmoPose.last();
            entry.pose().set(socketMat);
            entry.normal().set(scratch.normalMat);
            if (sock.offsetX() != 0f || sock.offsetY() != 0f || sock.offsetZ() != 0f) {
                gizmoPose.translate(sock.offsetX(), sock.offsetY(), sock.offsetZ());
            }
            if (sock.rotZDeg() != 0f) gizmoPose.mulPose(Axis.ZP.rotationDegrees(sock.rotZDeg()));
            if (sock.rotYDeg() != 0f) gizmoPose.mulPose(Axis.YP.rotationDegrees(sock.rotYDeg()));
            if (sock.rotXDeg() != 0f) gizmoPose.mulPose(Axis.XP.rotationDegrees(sock.rotXDeg()));

            RenderType linesRt = RenderType.lines();
            VertexConsumer vc = buffers.getBuffer(linesRt);
            Matrix4f mat = entry.pose();
            Matrix3f norm = entry.normal();
            float len = 0.09f / Math.max(1.0f, (float) Math.sqrt(Math.max(1.0f, CharmEditorSession.getZoom())) * 0.55f);

            // +X Red
            vc.vertex(mat, 0f, 0f, 0f).color(255, 65, 65, 255).normal(norm, 1f, 0f, 0f).endVertex();
            vc.vertex(mat, len, 0f, 0f).color(255, 65, 65, 255).normal(norm, 1f, 0f, 0f).endVertex();
            // +Y Green
            vc.vertex(mat, 0f, 0f, 0f).color(75, 255, 90, 255).normal(norm, 0f, 1f, 0f).endVertex();
            vc.vertex(mat, 0f, len, 0f).color(75, 255, 90, 255).normal(norm, 0f, 1f, 0f).endVertex();
            // +Z Blue
            vc.vertex(mat, 0f, 0f, 0f).color(85, 165, 255, 255).normal(norm, 0f, 0f, 1f).endVertex();
            vc.vertex(mat, 0f, 0f, len).color(85, 165, 255, 255).normal(norm, 0f, 0f, 1f).endVertex();

            endBatch(buffers, linesRt);
        } finally {
            gizmoPose.popPose();
        }
    }

    private static void applyStaticBoneScales(CharmAsset asset) {
        if (asset.staticScales.isEmpty()) return;
        for (Map.Entry<String, float[]> e : asset.staticScales.entrySet()) {
            BedrockPart part = asset.bedrockModel.getNode(e.getKey());
            float[] s = e.getValue();
            if (part != null && s != null && s.length >= 3) {
                part.xScale *= s[0];
                part.yScale *= s[1];
                part.zScale *= s[2];
            }
        }
    }

    private static void evaluateAnimations(
            CharmAsset asset,
            StateEntry entry,
            @Nullable TaczPolyMeshGunModel gunModel,
            ItemStack gunStack,
            ItemDisplayContext ctx,
            long nowNs
    ) {
        if (asset.animations.isEmpty()) return;

        boolean hasIdle = false;
        String idleName = asset.def.idleAnimation();
        if (idleName != null) {
            ObjectAnimation idle = asset.animations.get(idleName);
            if (idle != null) {
                float endS = idle.getMaxEndTimeS();
                float timeS = endS > 1e-4f
                        ? ((nowNs - entry.createdNs) * 1e-9f) % endS
                        : 0f;
                idle.update(false, timeS * 1_000_000_000f);
                hasIdle = true;
            }
        }

        // Manual editor animation preview takes precedence while active.
        if (ctx.firstPerson() && CharmEditorSession.isActive() && entry.manualPreviewSlot != null && entry.manualPreviewStartNs > 0L) {
            String previewName = resolveAnimNameForSlot(asset.def, entry.manualPreviewSlot);
            if (previewName != null && !"idle".equals(entry.manualPreviewSlot)) {
                ObjectAnimation previewAnim = asset.animations.get(previewName);
                if (previewAnim != null) {
                    float elapsedS = (nowNs - entry.manualPreviewStartNs) * 1e-9f;
                    if (elapsedS >= 0f && elapsedS <= previewAnim.getMaxEndTimeS()) {
                        previewAnim.update(hasIdle, elapsedS * 1_000_000_000f);
                        return;
                    }
                }
            }
            entry.manualPreviewSlot = null;
            entry.manualPreviewStartNs = 0L;
        }

        // Inspect animation synced with gun inspect progress when available.
        String inspectName = asset.def.inspectAnimation();
        if (inspectName != null && gunModel != null) {
            float inspectS = gunModel.getInspectProgressSeconds(gunStack);
            if (inspectS >= 0f) {
                ObjectAnimation inspectAnim = asset.animations.get(inspectName);
                if (inspectAnim != null) {
                    float endS = inspectAnim.getMaxEndTimeS();
                    if (endS > 1e-4f) {
                        inspectAnim.update(hasIdle, Math.min(inspectS, endS) * 1_000_000_000f);
                    }
                }
            }
        }

        if (playOneShotAnim(asset.animations, asset.def.reloadAnimation(), entry.lastReloadTriggerNs, nowNs, hasIdle) == false) {
            entry.lastReloadTriggerNs = 0L;
        }
        if (playOneShotAnim(asset.animations, asset.def.drawAnimation(), entry.lastDrawTriggerNs, nowNs, hasIdle) == false) {
            entry.lastDrawTriggerNs = 0L;
        }
        if (playOneShotAnim(asset.animations, asset.def.fireAnimation(), entry.lastFireTriggerNs, nowNs, hasIdle) == false) {
            entry.lastFireTriggerNs = 0L;
        }
    }

    private static boolean playOneShotAnim(
            Map<String, ObjectAnimation> animations,
            @Nullable String animName,
            long triggerNs,
            long nowNs,
            boolean blend
    ) {
        if (animName == null || triggerNs <= 0L) return true;
        ObjectAnimation anim = animations.get(animName);
        if (anim == null) return false;
        float elapsedS = (nowNs - triggerNs) * 1e-9f;
        float endS = anim.getMaxEndTimeS();
        if (elapsedS >= 0f && elapsedS <= endS) {
            anim.update(blend, elapsedS * 1_000_000_000f);
            return true;
        }
        return false;
    }

    @Nullable
    private static String resolveAnimNameForSlot(CharmDefinition def, String slot) {
        return switch (slot) {
            case "fire" -> def.fireAnimation();
            case "reload" -> def.reloadAnimation();
            case "inspect" -> def.inspectAnimation();
            case "draw" -> def.drawAnimation();
            case "idle" -> def.idleAnimation();
            default -> null;
        };
    }

    private static void updateStateDetectors(
            Minecraft mc,
            @Nullable TaczPolyMeshGunModel ignoredGunModel,
            @Nullable LivingEntity entity,
            ItemDisplayContext ctx,
            StateEntry entry,
            long nowNs
    ) {
        if (ctx.firstPerson() && CharmEditorSession.isActive()) {
            long previewSeq = CharmEditorSession.getPreviewAnimSeq();
            if (previewSeq != entry.manualPreviewSeq) {
                entry.manualPreviewSeq = previewSeq;
                entry.manualPreviewSlot = CharmEditorSession.getPreviewAnimSlot();
                entry.manualPreviewStartNs = CharmEditorSession.getPreviewAnimStartNs();
            }
            long impSeq = CharmEditorSession.getImpulseSeq();
            if (impSeq != entry.lastImpulseSeq) {
                entry.lastImpulseSeq = impSeq;
                entry.impulseStartNs = nowNs;
                entry.impulseX = CharmEditorSession.getImpulseX();
                entry.impulseY = CharmEditorSession.getImpulseY();
                entry.impulseZ = CharmEditorSession.getImpulseZ();
            }
        }

        if ((ctx.firstPerson() || (mc.player != null && entity == mc.player)) && mc.player != null) {
            try {
                IClientPlayerGunOperator op = IClientPlayerGunOperator.fromLocalPlayer(mc.player);
                LocalPlayerDataHolder holder = op.getDataHolder();
                if (holder != null) {
                    long shootTs = holder.clientShootTimestamp;
                    if (entry.initialized && shootTs > 0L && shootTs != entry.prevClientShootTs) {
                        entry.lastFireTriggerNs = nowNs;
                    }
                    entry.prevClientShootTs = shootTs;

                    long drawTs = holder.clientDrawTimestamp;
                    if (entry.initialized && drawTs > 0L && drawTs != entry.prevClientDrawTs) {
                        entry.lastDrawTriggerNs = nowNs;
                    }
                    entry.prevClientDrawTs = drawTs;
                }
                IGunOperator synOp = IGunOperator.fromLivingEntity(mc.player);
                ReloadState reloadState = synOp.getSynReloadState();
                boolean reloadingNow = reloadState != null && reloadState.getStateType() != ReloadState.StateType.NOT_RELOADING;
                if (entry.initialized && reloadingNow && !entry.prevReloading) {
                    entry.lastReloadTriggerNs = nowNs;
                }
                entry.prevReloading = reloadingNow;
            } catch (Throwable ignored) {
            }
        } else if (entity != null) {
            try {
                IGunOperator synOp = IGunOperator.fromLivingEntity(entity);
                long cd = synOp.getSynShootCoolDown();
                if (entry.initialized && cd > 0L && cd > entry.prevSynShootCd) {
                    entry.lastFireTriggerNs = nowNs;
                }
                entry.prevSynShootCd = cd;

                long drawCd = synOp.getSynDrawCoolDown();
                if (entry.initialized && drawCd > 0L && drawCd > entry.prevSynDrawCd) {
                    entry.lastDrawTriggerNs = nowNs;
                }
                entry.prevSynDrawCd = drawCd;

                ReloadState reloadState = synOp.getSynReloadState();
                boolean reloadingNow = reloadState != null && reloadState.getStateType() != ReloadState.StateType.NOT_RELOADING;
                if (entry.initialized && reloadingNow && !entry.prevReloading) {
                    entry.lastReloadTriggerNs = nowNs;
                }
                entry.prevReloading = reloadingNow;
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static SpringBoneChainSolver.ChainConfig selectSpringConfig(
            CharmAsset asset,
            CharmDefinition def,
            byte physMode
    ) {
        if (physMode == CharmTransform.PHYS_RIGID) {
            return null;
        }
        if (physMode == CharmTransform.PHYS_AUTO) {
            return def.isDoll() ? null : asset.springNormal;
        }
        if (physMode == CharmTransform.PHYS_TIGHT) {
            return asset.springTight;
        }
        if (physMode == CharmTransform.PHYS_LOOSE) {
            return asset.springLoose;
        }
        return asset.springNormal;
    }

    private static void stepAndApplySpringChain(
            Minecraft mc,
            ItemDisplayContext ctx,
            Matrix4f charmSocketPoseMat,
            CharmAsset asset,
            @Nullable SpringBoneChainSolver.ChainConfig activeConfig,
            StateEntry entry,
            long nowNs,
            RenderScratch scratch
    ) {
        if (activeConfig == null) {
            entry.springState = null;
            entry.activeSpringConfig = null;
            entry.lastRenderNs = nowNs;
            entry.initialized = true;
            return;
        }
        if (entry.springState == null || entry.activeSpringConfig != activeConfig) {
            entry.springState = new SpringBoneChainSolver.ChainState(activeConfig);
            entry.activeSpringConfig = activeConfig;
            entry.initialized = false;
        }

        boolean forceReset = !entry.initialized;
        float dtSec = entry.initialized
                ? Math.min(0.05f, Math.max(0.0001f, (nowNs - entry.lastRenderNs) * 1e-9f))
                : 0.016f;
        entry.lastRenderNs = nowNs;
        entry.initialized = true;

        Matrix4f springMat = scratch.springMat.set(charmSocketPoseMat);
        if (ctx.firstPerson() && mc.gameRenderer != null) {
            Camera cam = mc.gameRenderer.getMainCamera();
            scratch.camRotMat.rotation(cam.rotation());
            scratch.camRotMat.mul(springMat, springMat);
        }
        if (ctx != ItemDisplayContext.GUI && mc.gameRenderer != null) {
            Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
            if (!anchorSet) {
                anchorX = camPos.x;
                anchorY = camPos.y;
                anchorZ = camPos.z;
                anchorSet = true;
            }
            float dx = (float) (camPos.x - anchorX);
            float dy = (float) (camPos.y - anchorY);
            float dz = (float) (camPos.z - anchorZ);
            springMat.m30(springMat.m30() + dx);
            springMat.m31(springMat.m31() + dy);
            springMat.m32(springMat.m32() + dz);
        }

        // Apply optional decaying test impulse triggered by the 3D editor UI.
        if (entry.impulseStartNs > 0L) {
            float impElapsed = (nowNs - entry.impulseStartNs) * 1e-9f;
            if (impElapsed >= 0f && impElapsed < IMPULSE_DURATION_SEC) {
                float wave = (float) Math.sin(Math.PI * (impElapsed / IMPULSE_DURATION_SEC))
                        * (1.0f - impElapsed / IMPULSE_DURATION_SEC);
                springMat.m30(springMat.m30() + entry.impulseX * wave);
                springMat.m31(springMat.m31() + entry.impulseY * wave);
                springMat.m32(springMat.m32() + entry.impulseZ * wave);
            } else {
                entry.impulseStartNs = 0L;
            }
        }

        // Align socket frame from TaCZ root rotZ(PI) (+Y down) into Blockbench Y-up (-Y down)
        springMat.rotateZ((float) Math.PI);

        entry.springState.step(dtSec, springMat, forceReset);

        Quaternionf tmpQ = scratch.springDeltaQ;
        for (int i = 0; i < asset.chainParts.size(); i++) {
            BedrockPart part = asset.chainParts.get(i);
            if (part == null) continue;
            entry.springState.getBoneLocalDeltaRotation(i, tmpQ);
            // Conjugate rotation back across rotZ(PI): (qx, qy, qz, qw) -> (-qx, -qy, qz, qw)
            tmpQ.set(-tmpQ.x, -tmpQ.y, tmpQ.z, tmpQ.w);
            part.additionalQuaternion.mul(tmpQ);
        }
    }

    private static StateEntry getOrCreateStateEntry(
            int entityId,
            ItemDisplayContext ctx,
            int gunItemHash,
            ResourceLocation charmId,
            CharmAsset asset,
            long nowNs,
            RenderScratch scratch
    ) {
        synchronized (STATE_CACHE) {
            if (nowNs - lastPruneNs > 5_000_000_000L) {
                lastPruneNs = nowNs;
                Iterator<Map.Entry<StateKey, StateEntry>> it = STATE_CACHE.entrySet().iterator();
                while (it.hasNext()) {
                    if (nowNs - it.next().getValue().lastRenderNs > STATE_EXPIRE_NS) {
                        it.remove();
                    }
                }
            }
            scratch.stateLookupKey.set(entityId, ctx, gunItemHash, charmId);
            StateEntry entry = STATE_CACHE.get(scratch.stateLookupKey);
            if (entry == null || entry.assetRef != asset) {
                entry = new StateEntry(asset, nowNs);
                STATE_CACHE.put(new StateKey(entityId, ctx, gunItemHash, charmId), entry);
            }
            return entry;
        }
    }

    @Nullable
    private static LivingEntity resolveEntityForContext(
            Minecraft mc,
            ItemDisplayContext ctx,
            ItemStack gunStack,
            Matrix4f socketCamMat
    ) {
        if (ctx.firstPerson()) {
            return mc.player;
        }
        if (mc.level == null || mc.gameRenderer == null) return null;
        if (ctx != ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                && ctx != ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                && ctx != ItemDisplayContext.HEAD) {
            return null;
        }
        Vec3 camPos = mc.gameRenderer.getMainCamera().getPosition();
        double wx = camPos.x + socketCamMat.m30();
        double wy = camPos.y + socketCamMat.m31();
        double wz = camPos.z + socketCamMat.m32();
        AABB box = new AABB(wx - 2.0, wy - 2.0, wz - 2.0, wx + 2.0, wy + 2.0, wz + 2.0);
        List<LivingEntity> candidates = mc.level.getEntitiesOfClass(LivingEntity.class, box);
        LivingEntity best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            LivingEntity e = candidates.get(i);
            if (!e.getMainHandItem().is(gunStack.getItem()) && !e.getOffhandItem().is(gunStack.getItem())) {
                continue;
            }
            double d = e.distanceToSqr(wx, wy, wz);
            if (d < bestDistSq) {
                bestDistSq = d;
                best = e;
            }
        }
        return best;
    }

    private static int resolveEntityKey(
            @Nullable LivingEntity matchedEntity,
            ItemDisplayContext ctx,
            ItemStack gunStack
    ) {
        if (matchedEntity != null) {
            return matchedEntity.getId();
        }
        if (ctx == ItemDisplayContext.GUI) {
            return -1;
        }
        return System.identityHashCode(gunStack);
    }

    private static String readActiveSkinId(ItemStack gunStack) {
        if (gunStack.getTag() == null) return "";
        try {
            String key = GunSkinCatalog.nbtKeyOfGun(gunStack);
            if (gunStack.getTag().contains(key)) {
                return gunStack.getTag().getString(key);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Nullable
    private static CharmAsset getOrLoadAsset(CharmDefinition def) {
        synchronized (ASSET_CACHE) {
            Optional<CharmAsset> cached = ASSET_CACHE.get(def.id());
            if (cached != null) return cached.orElse(null);
        }

        CharmAsset loaded = loadAsset(def);
        synchronized (ASSET_CACHE) {
            Optional<CharmAsset> existing = ASSET_CACHE.get(def.id());
            if (existing != null) {
                if (loaded != null) {
                    loaded.close();
                }
                return existing.orElse(null);
            }
            ASSET_CACHE.put(def.id(), Optional.ofNullable(loaded));
        }
        return loaded;
    }

    @Nullable
    private static CharmAsset loadAsset(CharmDefinition def) {
        if (def.model() == null) return null;
        String rawGeoText = readAssetText(def.model());
        if (rawGeoText == null || rawGeoText.isBlank()) {
            LOGGER.warn("[TML CharmRenderer] Missing charm geo '{}' for '{}'", def.model(), def.id());
            return null;
        }

        try {
            String strippedGeo = CharmDefinition.stripJsonComments(rawGeoText);
            JsonObject rawGeo = com.example.taczmeshloader.core.PolyMeshDiskCache.parseGeoJsonCached(
                    strippedGeo.getBytes(StandardCharsets.UTF_8));
            if (rawGeo == null) return null;

            BedrockModelPOJO pojo = ClientAssetsManager.GSON.fromJson(rawGeo, BedrockModelPOJO.class);
            if (pojo == null) return null;
            BedrockVersion version = BedrockVersion.isNewVersion(pojo) ? BedrockVersion.NEW : BedrockVersion.LEGACY;
            CharmBedrockModel bedModel = new CharmBedrockModel(pojo, version);

            IPolyMeshBone adaptedRoot = createAdaptedRoot(bedModel);
            PolyMeshModel polyModel = new PolyMeshModel(adaptedRoot, rawGeo);
            polyModel.setTranslucentNoCull(true);
            com.example.taczmeshloader.render.ShaderStateTracker.register(polyModel);
            Map<String, float[]> staticScales = new HashMap<>(polyModel.getStaticScales());

            Set<String> allBones = new LinkedHashSet<>();
            for (BedrockPart rootPart : bedModel.getShouldRender()) {
                collectBoneNames(rootPart, allBones);
            }

            Map<String, ObjectAnimation> animMap = loadAnimations(def.animation(), bedModel);

            SpringBoneChainSolver.ChainConfig springTight = null;
            SpringBoneChainSolver.ChainConfig springNormal = null;
            SpringBoneChainSolver.ChainConfig springLoose = null;
            List<BedrockPart> chainParts = Collections.emptyList();
            if (def.springChain() != null && !def.springChain().bones().isEmpty()) {
                CharmDefinition.SpringChainSpec spec = def.springChain();
                springNormal = buildSpringConfig(spec, rawGeo, 1.0f, 1.0f, 1.0f, 1.0f);
                springTight = buildSpringConfig(spec, rawGeo, 1.9f, 1.45f, 0.55f, 0.65f);
                springLoose = buildSpringConfig(spec, rawGeo, 0.55f, 0.68f, 1.55f, 1.30f);

                List<BedrockPart> resolvedParts = new ArrayList<>(spec.bones().size());
                for (String b : spec.bones()) {
                    resolvedParts.add(bedModel.getNode(b));
                }
                chainParts = Collections.unmodifiableList(resolvedParts);
            }

            boolean hasCubes = hasBedrockCubes(bedModel.getShouldRender());
            return new CharmAsset(
                    def, bedModel, polyModel, hasCubes,
                    Collections.unmodifiableSet(allBones),
                    Collections.unmodifiableMap(staticScales),
                    Collections.unmodifiableMap(animMap),
                    springTight,
                    springNormal,
                    springLoose,
                    chainParts
            );
        } catch (Exception e) {
            LOGGER.warn("[TML CharmRenderer] Failed loading charm asset '{}': {}", def.id(), e.getMessage());
            return null;
        }
    }

    private static Map<String, ObjectAnimation> loadAnimations(
            @Nullable ResourceLocation animLoc,
            CharmBedrockModel bedModel
    ) {
        if (animLoc == null) return Collections.emptyMap();
        String text = readAssetText(animLoc);
        if (text == null || text.isBlank()) return Collections.emptyMap();
        try {
            JsonElement el = JsonParser.parseString(CharmDefinition.stripJsonComments(text));
            BedrockAnimationFile animFile = ClientAssetsManager.GSON.fromJson(el, BedrockAnimationFile.class);
            if (animFile == null) return Collections.emptyMap();
            List<ObjectAnimation> list = Animations.createAnimationFromBedrock(animFile);
            if (list == null || list.isEmpty()) return Collections.emptyMap();
            Map<String, ObjectAnimation> out = new LinkedHashMap<>();
            for (ObjectAnimation anim : list) {
                anim.applyAnimationListeners(bedModel);
                out.put(anim.name, anim);
            }
            return out;
        } catch (Exception e) {
            LOGGER.warn("[TML CharmRenderer] Failed loading charm animation '{}': {}", animLoc, e.getMessage());
            return Collections.emptyMap();
        }
    }

    private static SpringBoneChainSolver.ChainConfig buildSpringConfig(
            CharmDefinition.SpringChainSpec spec,
            JsonObject rawGeo,
            float stiffMult,
            float dampMult,
            float coneMult,
            float velMult
    ) {
        Map<String, float[]> pivots = new HashMap<>();
        Map<String, List<float[]>> childPivots = new HashMap<>();
        extractGeoPivots(rawGeo, pivots, childPivots);

        List<String> bones = spec.bones();
        int n = bones.size();
        float[] segLengths = new float[n];
        Vector3f[] restDirs = new Vector3f[n];
        float prevLen = 0.08f;

        for (int i = 0; i < n; i++) {
            float[] cur = pivots.get(bones.get(i));
            float[] nxt = (i + 1 < n) ? pivots.get(bones.get(i + 1)) : null;
            if (nxt == null && i == n - 1) {
                List<float[]> kids = childPivots.get(bones.get(i));
                if (kids != null && !kids.isEmpty()) {
                    nxt = kids.get(0);
                }
            }
            if (cur != null && nxt != null) {
                float dx = (nxt[0] - cur[0]) / 16.0f;
                float dy = (nxt[1] - cur[1]) / 16.0f;
                float dz = (nxt[2] - cur[2]) / 16.0f;
                float dist = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
                if (dist > 1e-4f) {
                    segLengths[i] = Math.max(0.02f, dist);
                    prevLen = segLengths[i];
                    restDirs[i] = new Vector3f(dx / dist, dy / dist, dz / dist);
                    continue;
                }
            }
            segLengths[i] = Math.max(0.02f, i == n - 1 ? Math.max(0.08f, prevLen) : 0.03f);
            restDirs[i] = new Vector3f(0f, -1f, 0f);
        }

        SpringBoneChainSolver.ChainConfig.Builder builder = SpringBoneChainSolver.ChainConfig.builder()
                .bones(bones)
                .segmentLengths(segLengths)
                .restDirections(restDirs)
                .gravity(spec.gravity())
                .stiffness(spec.stiffness() * stiffMult)
                .damping(spec.damping() * dampMult)
                .coneLimitDeg(Math.max(2.0f, Math.min(175.0f, spec.coneLimitDeg() * coneMult)))
                .parentVelocityScale(Math.max(0f, Math.min(2.0f, spec.parentVelocityScale() * velMult)))
                .resetDistance(spec.resetDistance());

        if (spec.planarLimit()) {
            builder.planarLimit(
                    spec.planarNormalX(),
                    spec.planarNormalY(),
                    spec.planarNormalZ(),
                    spec.planarOffset()
            );
        }
        return builder.build();
    }

    private static void extractGeoPivots(
            JsonObject rawGeo,
            Map<String, float[]> pivots,
            Map<String, List<float[]>> childPivots
    ) {
        JsonArray bonesArr = null;
        if (rawGeo.has("minecraft:geometry") && rawGeo.get("minecraft:geometry").isJsonArray()) {
            JsonArray geos = rawGeo.getAsJsonArray("minecraft:geometry");
            if (!geos.isEmpty() && geos.get(0).isJsonObject()) {
                JsonObject g = geos.get(0).getAsJsonObject();
                if (g.has("bones") && g.get("bones").isJsonArray()) {
                    bonesArr = g.getAsJsonArray("bones");
                }
            }
        }
        if (bonesArr == null) return;
        for (JsonElement el : bonesArr) {
            if (!el.isJsonObject()) continue;
            JsonObject b = el.getAsJsonObject();
            String name = CharmDefinition.optString(b, "name");
            if (name == null) continue;
            float[] piv = new float[]{0f, 0f, 0f};
            if (b.has("pivot") && b.get("pivot").isJsonArray()) {
                JsonArray pa = b.getAsJsonArray("pivot");
                if (pa.size() >= 3) {
                    piv[0] = pa.get(0).getAsFloat();
                    piv[1] = pa.get(1).getAsFloat();
                    piv[2] = pa.get(2).getAsFloat();
                }
            }
            pivots.put(name, piv);
            String parent = CharmDefinition.optString(b, "parent");
            if (parent != null) {
                childPivots.computeIfAbsent(parent, k -> new ArrayList<>()).add(piv);
            }
        }
    }

    @Nullable
    private static ResourceLocation resolveClientTexture(@Nullable ResourceLocation texLoc) {
        if (texLoc == null) return null;
        synchronized (TEXTURE_CACHE) {
            Optional<ResourceLocation> cached = TEXTURE_CACHE.get(texLoc);
            if (cached != null) return cached.orElse(null);
        }

        ResourceLocation resolved = null;
        Minecraft mc = Minecraft.getInstance();
        if (mc.getResourceManager().getResource(texLoc).isPresent()) {
            resolved = texLoc;
        } else {
            byte[] bytes = CharmCatalog.readTaczAssetBytes(texLoc);
            if (bytes != null) {
                try {
                    NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                    ResourceLocation dynId = ResourceLocation.tryBuild(
                            "taczmeshloader",
                            "dynamic/charm_tex/" + texLoc.getNamespace() + "/" + texLoc.getPath()
                    );
                    if (dynId != null) {
                        mc.getTextureManager().register(dynId, new DynamicTexture(img));
                        resolved = dynId;
                    } else {
                        img.close();
                    }
                } catch (Exception ignored) {
                }
            }
        }
        synchronized (TEXTURE_CACHE) {
            TEXTURE_CACHE.putIfAbsent(texLoc, Optional.ofNullable(resolved));
        }
        return resolved;
    }

    private static void releaseDynamicTexture(@Nullable ResourceLocation loc) {
        if (loc == null) return;
        if (!"taczmeshloader".equals(loc.getNamespace()) || !loc.getPath().startsWith("dynamic/charm_tex/")) {
            return;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null && mc.getTextureManager() != null) {
                mc.getTextureManager().release(loc);
            }
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static String readAssetText(ResourceLocation loc) {
        try {
            Optional<Resource> res = Minecraft.getInstance().getResourceManager().getResource(loc);
            if (res.isPresent()) {
                try (InputStream is = res.get().open()) {
                    byte[] bytes = is.readNBytes(MAX_GEO_BYTES + 1);
                    if (bytes.length <= MAX_GEO_BYTES) {
                        return new String(bytes, StandardCharsets.UTF_8);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        byte[] fallback = CharmCatalog.readTaczAssetBytes(loc);
        return fallback != null ? new String(fallback, StandardCharsets.UTF_8) : null;
    }

    private static void collectBoneNames(BedrockPart part, Set<String> out) {
        if (part.name != null && !part.name.isEmpty()) {
            out.add(part.name);
        }
        if (part.children != null) {
            for (BedrockPart child : part.children) {
                collectBoneNames(child, out);
            }
        }
    }

    private static IPolyMeshBone createAdaptedRoot(CharmBedrockModel bedModel) {
        return new IPolyMeshBone() {
            private List<IPolyMeshBone> children;

            @Override public String getName() { return "root"; }
            @Override public float getPivotX() { return 0; }
            @Override public float getPivotY() { return 0; }
            @Override public float getPivotZ() { return 0; }
            @Override public float getRotX() { return 0; }
            @Override public float getRotY() { return 0; }
            @Override public float getRotZ() { return 0; }
            @Override public boolean isVisible() { return true; }
            @Override public void applyTransform(PoseStack ps) {}

            @Override
            public List<? extends IPolyMeshBone> getChildren() {
                if (children == null) {
                    children = bedModel.getShouldRender().stream()
                            .map(BedrockPartAdapter::new)
                            .collect(Collectors.toList());
                }
                return children;
            }
        };
    }

    private static final class CharmBedrockModel extends BedrockAnimatedModel {
        CharmBedrockModel(BedrockModelPOJO pojo, BedrockVersion version) {
            super(pojo, version);
        }

        @Override
        protected float convertPivot(BonesItem bones, int index) {
            // Root bones attach directly at gun socket origin rather than entity ground y=+24
            if (bones.getParent() == null && index == 1) {
                return -bones.getPivot().get(1);
            }
            return super.convertPivot(bones, index);
        }
    }

    private static final class BedrockPartAdapter implements IPolyMeshBone {
        private final BedrockPart part;
        private List<IPolyMeshBone> cachedChildren;

        BedrockPartAdapter(BedrockPart part) {
            this.part = part;
        }

        @Override public String getName() { return part.name != null ? part.name : ""; }
        @Override public float getPivotX() { return part.x; }
        @Override public float getPivotY() { return part.y; }
        @Override public float getPivotZ() { return part.z; }
        @Override public float getRotX() { return part.xRot; }
        @Override public float getRotY() { return part.yRot; }
        @Override public float getRotZ() { return part.zRot; }
        @Override public float getScaleX() { return part.xScale; }
        @Override public float getScaleY() { return part.yScale; }
        @Override public float getScaleZ() { return part.zScale; }
        @Override public float getOffsetX() { return part.offsetX; }
        @Override public float getOffsetY() { return part.offsetY; }
        @Override public float getOffsetZ() { return part.offsetZ; }
        @Override public Quaternionf getAdditionalQuaternion() { return part.additionalQuaternion; }
        @Override public boolean isVisible() { return part.visible; }
        @Override public boolean isIlluminated() { return part.illuminated; }

        @Override
        public List<? extends IPolyMeshBone> getChildren() {
            if (cachedChildren == null) {
                if (part.children == null || part.children.isEmpty()) {
                    cachedChildren = Collections.emptyList();
                } else {
                    cachedChildren = part.children.stream()
                            .map(BedrockPartAdapter::new)
                            .collect(Collectors.toList());
                }
            }
            return cachedChildren;
        }

        @Override
        public void applyTransform(PoseStack poseStack) {
            part.translateAndRotateAndScale(poseStack);
        }
    }

    private static Map<String, String> getBedrockParentMap(BedrockGunModel gunModel) {
        Map<String, String> cached = BEDROCK_PARENT_CACHE.get(gunModel);
        if (cached != null) {
            return cached;
        }
        Map<String, BonesItem> index = gunModel.getIndexBones();
        if (index == null || index.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> parentMap = new LinkedHashMap<>(index.size() * 2);
        for (Map.Entry<String, BonesItem> e : index.entrySet()) {
            String boneName = e.getKey();
            BonesItem item = e.getValue();
            if (boneName == null || boneName.isEmpty() || item == null) continue;
            String parent = item.getParent();
            if (parent != null && !parent.isEmpty()) {
                parentMap.put(boneName, parent);
            }
        }
        Map<String, String> unmod = Collections.unmodifiableMap(parentMap);
        BEDROCK_PARENT_CACHE.put(gunModel, unmod);
        return unmod;
    }

    private static boolean hasBedrockCubes(@Nullable List<BedrockPart> parts) {
        if (parts == null) return false;
        for (BedrockPart p : parts) {
            if (p.cubes != null && !p.cubes.isEmpty()) return true;
            if (p.children != null && hasBedrockCubes(p.children)) return true;
        }
        return false;
    }

    private static final class RenderScratch {
        final PoseStack charmPose = new PoseStack();
        final Matrix4f socketMat = new Matrix4f();
        final Matrix3f normalMat = new Matrix3f();
        final Matrix4f springMat = new Matrix4f();
        final Matrix4f camRotMat = new Matrix4f();
        final Quaternionf springDeltaQ = new Quaternionf();
        final ArrayList<BedrockPart> bedrockChain = new ArrayList<>(16);
        final ArrayList<String> singleBoneScratch = new ArrayList<>(1);
        final StateLookupKey stateLookupKey = new StateLookupKey();
    }

    private record CharmAsset(
            CharmDefinition def,
            CharmBedrockModel bedrockModel,
            PolyMeshModel polyMeshModel,
            boolean hasCubes,
            Set<String> allBoneNames,
            Map<String, float[]> staticScales,
            Map<String, ObjectAnimation> animations,
            @Nullable SpringBoneChainSolver.ChainConfig springTight,
            @Nullable SpringBoneChainSolver.ChainConfig springNormal,
            @Nullable SpringBoneChainSolver.ChainConfig springLoose,
            List<BedrockPart> chainParts
    ) {
        void close() {
            try {
                polyMeshModel.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Zero-alloc mutable lookup probe compatible with {@link StateKey#equals} and {@link StateKey#hashCode}. */
    private static final class StateLookupKey {
        int entityKey;
        ItemDisplayContext displayContext;
        int gunItemHash;
        ResourceLocation charmId;

        void set(int entityKey, ItemDisplayContext ctx, int gunItemHash, ResourceLocation charmId) {
            this.entityKey = entityKey;
            this.displayContext = ctx;
            this.gunItemHash = gunItemHash;
            this.charmId = charmId;
        }

        @Override
        public int hashCode() {
            int result = entityKey;
            result = 31 * result + (displayContext != null ? displayContext.hashCode() : 0);
            result = 31 * result + gunItemHash;
            result = 31 * result + (charmId != null ? charmId.hashCode() : 0);
            return result;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj instanceof StateKey sk) {
                return entityKey == sk.entityKey
                        && displayContext == sk.displayContext
                        && gunItemHash == sk.gunItemHash
                        && charmId.equals(sk.charmId);
            }
            if (obj instanceof StateLookupKey lk) {
                return entityKey == lk.entityKey
                        && displayContext == lk.displayContext
                        && gunItemHash == lk.gunItemHash
                        && charmId.equals(lk.charmId);
            }
            return false;
        }
    }

    private record StateKey(
            int entityKey,
            ItemDisplayContext displayContext,
            int gunItemHash,
            ResourceLocation charmId
    ) {
        @Override
        public int hashCode() {
            int result = entityKey;
            result = 31 * result + (displayContext != null ? displayContext.hashCode() : 0);
            result = 31 * result + gunItemHash;
            result = 31 * result + (charmId != null ? charmId.hashCode() : 0);
            return result;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj instanceof StateKey sk) {
                return entityKey == sk.entityKey
                        && displayContext == sk.displayContext
                        && gunItemHash == sk.gunItemHash
                        && charmId.equals(sk.charmId);
            }
            if (obj instanceof StateLookupKey lk) {
                return entityKey == lk.entityKey
                        && displayContext == lk.displayContext
                        && gunItemHash == lk.gunItemHash
                        && charmId.equals(lk.charmId);
            }
            return false;
        }
    }

    private static final class StateEntry {
        @Nullable final CharmAsset assetRef;
        @Nullable SpringBoneChainSolver.ChainConfig activeSpringConfig;
        @Nullable SpringBoneChainSolver.ChainState springState;
        final long createdNs;
        long lastRenderNs;
        long lastFireTriggerNs = 0L;
        long lastDrawTriggerNs = 0L;
        long lastReloadTriggerNs = 0L;
        long prevClientShootTs = 0L;
        long prevClientDrawTs = 0L;
        long prevSynShootCd = 0L;
        long prevSynDrawCd = 0L;
        boolean prevReloading = false;
        long manualPreviewSeq = 0L;
        @Nullable String manualPreviewSlot = null;
        long manualPreviewStartNs = 0L;
        long lastImpulseSeq = 0L;
        long impulseStartNs = 0L;
        float impulseX = 0f;
        float impulseY = 0f;
        float impulseZ = 0f;
        boolean initialized = false;
        boolean beadHasPrev = false;
        float beadPrevCamX = 0f;
        float beadPrevCamY = 0f;
        float beadPrevCamZ = 0f;
        float beadAngleX = 0f;
        float beadAngleZ = 0f;
        float beadVelX = 0f;
        float beadVelZ = 0f;

        StateEntry(@Nullable CharmAsset assetRef, long nowNs) {
            this.assetRef = assetRef;
            this.createdNs = nowNs;
            this.lastRenderNs = nowNs;
        }
    }
}
