package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.animation.SpringBoneChainSolver;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.MeshyRenderTypes;
import com.example.taczmeshloader.render.SmoothMeshRenderTypes;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import com.tacz.guns.api.client.animation.Animations;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.client.gameplay.IClientPlayerGunOperator;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.client.gameplay.LocalPlayerDataHolder;
import com.tacz.guns.client.model.BedrockAnimatedModel;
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
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Client-side 3D renderer for equipped weapon charms.
 *
 * <p>Attaches to a gun's captured {@link SocketPoseProvider} bone ({@code "charm_socket"}),
 * drives optional sub-part Bedrock keyframe animations ({@code idle_animation} /
 * {@code fire_animation}), simulates the charm's {@link SpringBoneChainSolver} chain in
 * world-aligned gravity &amp; inertia space, and draws {@link PolyMeshModel} cutout +
 * optional fullbright emissive passes.
 */
@OnlyIn(Dist.CLIENT)
public final class CharmRenderer {

    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String SOCKET_CONSUMER_KEY = "charm_socket";
    private static final float LOD_SKIP_DIST_SQ = 16.0f * 16.0f;
    private static final int FULL_BRIGHT = 15728880;
    private static final int MAX_GEO_BYTES = 16 * 1024 * 1024;
    private static final int MAX_STATE_ENTRIES = 128;
    private static final long STATE_EXPIRE_NS = 15_000_000_000L;

    private static final Map<ResourceLocation, Optional<CharmAsset>> ASSET_CACHE = new ConcurrentHashMap<>();
    private static final Map<ResourceLocation, Optional<ResourceLocation>> TEXTURE_CACHE = new ConcurrentHashMap<>();
    private static final Map<StateKey, StateEntry> STATE_CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<StateKey, StateEntry> eldest) {
            return size() > MAX_STATE_ENTRIES;
        }
    };

    private static volatile boolean anchorSet = false;
    private static double anchorX;
    private static double anchorY;
    private static double anchorZ;
    private static long lastPruneNs = 0L;

    private CharmRenderer() {}

    /** Registers all charm socket bone names for capture on the given gun {@link PolyMeshModel}. */
    public static void registerSocketsForGun(@Nullable PolyMeshModel gunPolyModel, @Nullable CharmSocketConfig config) {
        if (gunPolyModel == null) return;
        SocketPoseProvider provider = gunPolyModel.getSocketPoseProvider();
        if (config == null || config.allReferencedBones().isEmpty()) {
            provider.unregisterConsumer(SOCKET_CONSUMER_KEY);
            return;
        }
        provider.registerCaptureBones(SOCKET_CONSUMER_KEY, config.allReferencedBones());
    }

    /** Convenience overload parsing {@code extras.charm_socket} directly from raw gun geo JSON. */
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

    /** Clears cached charm assets, textures, and spring states (called on resource reload). */
    public static void clearCaches() {
        for (Optional<CharmAsset> opt : ASSET_CACHE.values()) {
            opt.ifPresent(CharmAsset::close);
        }
        ASSET_CACHE.clear();
        TEXTURE_CACHE.clear();
        synchronized (STATE_CACHE) {
            STATE_CACHE.clear();
        }
        anchorSet = false;
    }

    /**
     * Renders the charm equipped on {@code gunStack} if present, socketed, and within LOD range.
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
        if (gunPolyModel == null || gunStack == null || gunStack.isEmpty() || poseStack == null || buffers == null) {
            return;
        }
        if (com.tacz.guns.compat.oculus.OculusCompat.isRenderShadow()) {
            return;
        }

        String rawCharmId = WeaponCharmItem.rawGunCharmId(gunStack);
        if (rawCharmId == null) {
            return;
        }

        if (ctx == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                || ctx == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                || ctx == ItemDisplayContext.HEAD) {
            Matrix4f cur = poseStack.last().pose();
            float tx = cur.m30();
            float ty = cur.m31();
            float tz = cur.m32();
            if (tx * tx + ty * ty + tz * tz > LOD_SKIP_DIST_SQ) {
                return;
            }
        }

        ResourceLocation charmId = ResourceLocation.tryParse(rawCharmId);
        CharmDefinition def = CharmCatalog.get(charmId);
        if (def == null) {
            return;
        }

        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gunStack);
        if (socketCfg == null) {
            return;
        }

        String activeSkinId = readActiveSkinId(gunStack);
        CharmSocketConfig.ResolvedSocket sock = socketCfg.resolveForSkin(activeSkinId);

        Matrix4f socketMat = new Matrix4f();
        if (!gunPolyModel.getSocketPoseProvider().copyCapturedPose(sock.bone(), socketMat)) {
            // Self-heal registration so the next frame captures the bone even if caller skipped init hook
            registerSocketsForGun(gunPolyModel, socketCfg);
            return;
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

            PoseStack charmPose = new PoseStack();
            applySocketTransform(charmPose, socketMat, sock, def.scale());

            Minecraft mc = Minecraft.getInstance();
            long nowNs = System.nanoTime();
            LivingEntity matchedEntity = resolveEntityForContext(mc, ctx, gunStack, socketMat);
            StateKey stateKey = buildStateKey(matchedEntity, ctx, gunStack, charmId);

            asset.bedrockModel.cleanAnimationTransform();
            applyStaticBoneScales(asset);

            StateEntry stateEntry = getOrCreateStateEntry(stateKey, asset, nowNs);
            updateFireDetection(mc, matchedEntity, ctx, stateEntry, nowNs);
            evaluateAnimations(asset, stateEntry, nowNs);
            stepAndApplySpringChain(mc, ctx, charmPose.last().pose(), asset, stateEntry, nowNs);

            boolean useVBO = !com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();
            boolean hasPoly = asset.polyMeshModel.hasAnyPolyMeshes();
            if (hasPoly) {
                asset.polyMeshModel.renderCutoutOnly(charmPose, buffers, baseTex, light, overlay, useVBO);
                if (!asset.polyMeshModel.wasCutoutDirectVbo()) {
                    endBatch(buffers, RenderType.entityCutoutNoCull(baseTex));
                    if (asset.polyMeshModel.hasSmoothMeshes()) {
                        endBatch(buffers, SmoothMeshRenderTypes.cutout(baseTex));
                    }
                }
                if (asset.polyMeshModel.hasTranslucentMeshes()) {
                    asset.polyMeshModel.renderTranslucentOnly(charmPose, buffers, baseTex, light, overlay, useVBO);
                    boolean transDirectVbo = useVBO && !asset.polyMeshModel.forceImmediate
                            && (!asset.polyMeshModel.hasSmoothMeshes()
                            || com.tacz.guns.compat.oculus.OculusCompat.isUsingRenderPack());
                    if (!transDirectVbo) {
                        endBatch(buffers, RenderType.entityTranslucentCull(baseTex));
                        if (asset.polyMeshModel.hasSmoothMeshes()) {
                            endBatch(buffers, SmoothMeshRenderTypes.translucent(baseTex));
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
                    RenderType emRt = MeshyRenderTypes.emissive(emissiveTex);
                    if (hasPoly) {
                        asset.polyMeshModel.renderAllPolyMeshesConsumer(
                                charmPose,
                                buffers.getBuffer(emRt),
                                FULL_BRIGHT,
                                OverlayTexture.NO_OVERLAY,
                                1f, 1f, 1f, 1f
                        );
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
                    endBatch(buffers, emRt);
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

    private static void endBatch(MultiBufferSource.BufferSource buffers, RenderType rt) {
        if (!com.example.taczmeshloader.render.MeshyBuffers.endOculusBatch(buffers)) {
            buffers.endBatch(rt);
        }
    }

    private static void applySocketTransform(
            PoseStack charmPose,
            Matrix4f socketMat,
            CharmSocketConfig.ResolvedSocket sock,
            float defScale
    ) {
        PoseStack.Pose entry = charmPose.last();
        entry.pose().set(socketMat);
        Matrix3f normalMat = new Matrix3f(socketMat);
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

    private static void evaluateAnimations(CharmAsset asset, StateEntry entry, long nowNs) {
        if (asset.animations.isEmpty()) return;

        String idleName = asset.def.idleAnimation();
        if (idleName != null) {
            ObjectAnimation idle = asset.animations.get(idleName);
            if (idle != null) {
                float endS = idle.getMaxEndTimeS();
                float timeS = endS > 1e-4f
                        ? ((nowNs - entry.createdNs) * 1e-9f) % endS
                        : 0f;
                idle.update(false, timeS * 1_000_000_000f);
            }
        }

        String fireName = asset.def.fireAnimation();
        if (fireName != null && entry.lastFireTriggerNs > 0L) {
            ObjectAnimation fire = asset.animations.get(fireName);
            if (fire != null) {
                float elapsedS = (nowNs - entry.lastFireTriggerNs) * 1e-9f;
                float endS = fire.getMaxEndTimeS();
                if (elapsedS >= 0f && elapsedS <= endS) {
                    fire.update(true, elapsedS * 1_000_000_000f);
                } else {
                    entry.lastFireTriggerNs = 0L;
                }
            }
        }
    }

    private static void updateFireDetection(
            Minecraft mc,
            @Nullable LivingEntity entity,
            ItemDisplayContext ctx,
            StateEntry entry,
            long nowNs
    ) {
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
                }
            } catch (Throwable ignored) {
            }
        } else if (entity != null) {
            try {
                long cd = IGunOperator.fromLivingEntity(entity).getSynShootCoolDown();
                if (entry.initialized && cd > 0L && cd > entry.prevSynShootCd) {
                    entry.lastFireTriggerNs = nowNs;
                }
                entry.prevSynShootCd = cd;
            } catch (Throwable ignored) {
            }
        }
    }

    private static void stepAndApplySpringChain(
            Minecraft mc,
            ItemDisplayContext ctx,
            Matrix4f charmSocketPoseMat,
            CharmAsset asset,
            StateEntry entry,
            long nowNs
    ) {
        if (asset.springConfig == null || entry.springState == null) {
            entry.lastRenderNs = nowNs;
            entry.initialized = true;
            return;
        }

        boolean forceReset = !entry.initialized;
        float dtSec = entry.initialized
                ? Math.min(0.05f, Math.max(0.0001f, (nowNs - entry.lastRenderNs) * 1e-9f))
                : 0.016f;
        entry.lastRenderNs = nowNs;
        entry.initialized = true;

        Matrix4f springMat = new Matrix4f(charmSocketPoseMat);
        if (ctx.firstPerson() && mc.gameRenderer != null) {
            Camera cam = mc.gameRenderer.getMainCamera();
            Matrix4f camRot = new Matrix4f().rotation(cam.rotation());
            camRot.mul(springMat, springMat);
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
        // Align socket frame from TaCZ root rotZ(PI) (+Y down) into Blockbench Y-up (-Y down)
        springMat.rotateZ((float) Math.PI);

        entry.springState.step(dtSec, springMat, forceReset);

        Quaternionf tmpQ = new Quaternionf();
        for (int i = 0; i < asset.chainParts.size(); i++) {
            BedrockPart part = asset.chainParts.get(i);
            if (part == null) continue;
            entry.springState.getBoneLocalDeltaRotation(i, tmpQ);
            // Conjugate rotation back across rotZ(PI): (qx, qy, qz, qw) -> (-qx, -qy, qz, qw)
            tmpQ.set(-tmpQ.x, -tmpQ.y, tmpQ.z, tmpQ.w);
            part.additionalQuaternion.mul(tmpQ);
        }
    }

    private static StateEntry getOrCreateStateEntry(StateKey key, CharmAsset asset, long nowNs) {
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
            StateEntry entry = STATE_CACHE.get(key);
            if (entry == null || entry.boundConfig != asset.springConfig) {
                SpringBoneChainSolver.ChainState chain = asset.springConfig != null
                        ? new SpringBoneChainSolver.ChainState(asset.springConfig)
                        : null;
                entry = new StateEntry(asset.springConfig, chain, nowNs);
                STATE_CACHE.put(key, entry);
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
        for (LivingEntity e : candidates) {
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

    private static StateKey buildStateKey(
            @Nullable LivingEntity matchedEntity,
            ItemDisplayContext ctx,
            ItemStack gunStack,
            ResourceLocation charmId
    ) {
        int entityId;
        if (matchedEntity != null) {
            entityId = matchedEntity.getId();
        } else if (ctx == ItemDisplayContext.GUI) {
            entityId = -1;
        } else {
            entityId = System.identityHashCode(gunStack);
        }
        return new StateKey(entityId, ctx, gunStack.getItem().hashCode(), charmId);
    }

    private static String readActiveSkinId(ItemStack gunStack) {
        try {
            String key = GunSkinCatalog.nbtKeyOfGun(gunStack);
            if (gunStack.getTag() != null && gunStack.getTag().contains(key)) {
                return gunStack.getTag().getString(key);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @Nullable
    private static CharmAsset getOrLoadAsset(CharmDefinition def) {
        Optional<CharmAsset> cached = ASSET_CACHE.get(def.id());
        if (cached != null) return cached.orElse(null);

        CharmAsset loaded = loadAsset(def);
        ASSET_CACHE.put(def.id(), Optional.ofNullable(loaded));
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
            JsonElement rootEl = JsonParser.parseString(CharmDefinition.stripJsonComments(rawGeoText));
            if (!rootEl.isJsonObject()) return null;
            JsonObject rawGeo = rootEl.getAsJsonObject();

            BedrockModelPOJO pojo = ClientAssetsManager.GSON.fromJson(rawGeo, BedrockModelPOJO.class);
            if (pojo == null) return null;
            BedrockVersion version = BedrockVersion.isNewVersion(pojo) ? BedrockVersion.NEW : BedrockVersion.LEGACY;
            CharmBedrockModel bedModel = new CharmBedrockModel(pojo, version);

            IPolyMeshBone adaptedRoot = createAdaptedRoot(bedModel);
            PolyMeshModel polyModel = new PolyMeshModel(adaptedRoot, rawGeo);
            com.example.taczmeshloader.render.ShaderStateTracker.register(polyModel);
            Map<String, float[]> staticScales = new HashMap<>(polyModel.getStaticScales());

            Set<String> allBones = new LinkedHashSet<>();
            for (BedrockPart rootPart : bedModel.getShouldRender()) {
                collectBoneNames(rootPart, allBones);
            }

            Map<String, ObjectAnimation> animMap = loadAnimations(def.animation(), bedModel);

            SpringBoneChainSolver.ChainConfig springCfg = null;
            List<BedrockPart> chainParts = Collections.emptyList();
            if (def.springChain() != null && !def.springChain().bones().isEmpty()) {
                springCfg = buildSpringConfig(def.springChain(), rawGeo);
                List<BedrockPart> resolvedParts = new ArrayList<>(def.springChain().bones().size());
                for (String b : def.springChain().bones()) {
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
                    springCfg,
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
            JsonObject rawGeo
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

        return SpringBoneChainSolver.ChainConfig.builder()
                .bones(bones)
                .segmentLengths(segLengths)
                .restDirections(restDirs)
                .gravity(spec.gravity())
                .stiffness(spec.stiffness())
                .damping(spec.damping())
                .coneLimitDeg(spec.coneLimitDeg())
                .parentVelocityScale(spec.parentVelocityScale())
                .resetDistance(spec.resetDistance())
                .build();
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
        Optional<ResourceLocation> cached = TEXTURE_CACHE.get(texLoc);
        if (cached != null) return cached.orElse(null);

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
        TEXTURE_CACHE.put(texLoc, Optional.ofNullable(resolved));
        return resolved;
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
        @Override public org.joml.Quaternionf getAdditionalQuaternion() { return part.additionalQuaternion; }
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

    private static boolean hasBedrockCubes(@Nullable List<BedrockPart> parts) {
        if (parts == null) return false;
        for (BedrockPart p : parts) {
            if (p.cubes != null && !p.cubes.isEmpty()) return true;
            if (p.children != null && hasBedrockCubes(p.children)) return true;
        }
        return false;
    }

    private record CharmAsset(
            CharmDefinition def,
            CharmBedrockModel bedrockModel,
            PolyMeshModel polyMeshModel,
            boolean hasCubes,
            Set<String> allBoneNames,
            Map<String, float[]> staticScales,
            Map<String, ObjectAnimation> animations,
            @Nullable SpringBoneChainSolver.ChainConfig springConfig,
            List<BedrockPart> chainParts
    ) {
        void close() {
            try {
                polyMeshModel.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private record StateKey(
            int entityKey,
            ItemDisplayContext displayContext,
            int gunItemHash,
            ResourceLocation charmId
    ) {}

    private static final class StateEntry {
        final @Nullable SpringBoneChainSolver.ChainConfig boundConfig;
        final @Nullable SpringBoneChainSolver.ChainState springState;
        final long createdNs;
        long lastRenderNs;
        long lastFireTriggerNs = 0L;
        long prevClientShootTs = 0L;
        long prevSynShootCd = 0L;
        boolean initialized = false;

        StateEntry(
                @Nullable SpringBoneChainSolver.ChainConfig boundConfig,
                @Nullable SpringBoneChainSolver.ChainState springState,
                long nowNs
        ) {
            this.boundConfig = boundConfig;
            this.springState = springState;
            this.createdNs = nowNs;
            this.lastRenderNs = nowNs;
        }
    }
}
