package com.example.taczmeshloader.tacz;

import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.render.ExternalGunItemVboRenderer;
import com.example.taczmeshloader.render.MeshyBatchFlushHandler;
import com.example.taczmeshloader.render.ShaderStateTracker;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.BedrockAmmoModel;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import com.tacz.guns.client.resource.pojo.model.BedrockModelPOJO;
import com.tacz.guns.client.resource.pojo.model.BedrockVersion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

/**
 * TacZ の {@link BedrockAmmoModel} に poly_mesh レイヤーを追加したサブクラス。
 *
 * <p>ammo (アイテム表示)、ammo_entity (弾丸エンティティ)、shell (薬莢) の
 * 3種類の {@link BedrockAmmoModel} をすべてこのクラスで代替する。
 * poly_mesh の geo.json がない場合は親クラスと全く同じ動作をする。</p>
 *
 * <h3>使用方法</h3>
 * {@link } が {@code checkTextureAndModel}、
 * {@code checkAmmoEntity}、{@code checkShell} の各末尾に介入し、
 * このクラスのインスタンスに差し替える。
 */
@OnlyIn(Dist.CLIENT)
public class TaczPolyMeshAmmoModel extends BedrockAmmoModel {

    private PolyMeshModel polyMeshModel;
    private ResourceLocation texture;
    private List<IPolyMeshBone> cachedRootChildren = null;

    private static final org.apache.logging.log4j.Logger MESH_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoader");
    private static final MethodHandle SUPER_RENDER_10 = findSuperRender10();
    private static final ThreadLocal<Boolean> IN_SUPER_9 = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static MethodHandle findSuperRender10() {
        try {
            return MethodHandles.lookup().findSpecial(
                    BedrockAmmoModel.class,
                    "render",
                    MethodType.methodType(void.class,
                            PoseStack.class, ItemDisplayContext.class, RenderType.class,
                            int.class, int.class, float.class, float.class, float.class, float.class,
                            MultiBufferSource.class),
                    TaczPolyMeshAmmoModel.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public TaczPolyMeshAmmoModel(BedrockModelPOJO pojo, BedrockVersion version) {
        super(pojo, version);
    }

    // =========================================================================
    // render() オーバーライド
    // =========================================================================

    @Override
    public void render(PoseStack poseStack, ItemDisplayContext transformType,
                       RenderType renderType, int light, int overlay,
                       float red, float green, float blue, float alpha) {
        if (ExternalGunItemVboRenderer.shouldCullWorldDisplay(poseStack, transformType, 1.25f)) return;
        if (SUPER_RENDER_10 != null || Boolean.TRUE.equals(IN_SUPER_9.get())) {
            super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha);
            return;
        }
        render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha,
                Minecraft.getInstance().renderBuffers().bufferSource());
    }

    /**
     * Multi-version render dispatch supporting both TaCZ 1.1.x (9-arg super) and TaCZ 1.2.0+ (10-arg super).
     */
    @Override
    public void render(PoseStack poseStack, ItemDisplayContext transformType,
                       RenderType renderType, int light, int overlay,
                       float red, float green, float blue, float alpha,
                       MultiBufferSource bufferSource) {
        if (ExternalGunItemVboRenderer.shouldCullWorldDisplay(poseStack, transformType, 1.25f)) return;
        final boolean shouldRestoreAcceleration = polyMeshModel != null
                && com.tacz.guns.compat.ar.ARCompat.shouldAccelerate();
        if (shouldRestoreAcceleration) {
            com.tacz.guns.compat.ar.ARCompat.disableAcceleration();
        }
        try {
            if (SUPER_RENDER_10 != null) {
                try {
                    SUPER_RENDER_10.invokeExact(this, poseStack, transformType, renderType,
                            light, overlay, red, green, blue, alpha, bufferSource);
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                }
            } else {
                IN_SUPER_9.set(Boolean.TRUE);
                try {
                    super.render(poseStack, transformType, renderType, light, overlay, red, green, blue, alpha);
                } finally {
                    IN_SUPER_9.set(Boolean.FALSE);
                }
            }

            // poly_mesh レイヤーを追加描画（TacZ と同じ描画先バッファを使う）
            renderPolyMeshLayer(poseStack, transformType, light, overlay, bufferSource);
        } finally {
            if (shouldRestoreAcceleration) {
                com.tacz.guns.compat.ar.ARCompat.resetAcceleration();
            }
        }
    }

    private void renderPolyMeshLayer(PoseStack poseStack, ItemDisplayContext transformType, int light, int overlay,
                                     MultiBufferSource bufferSource) {
        if (polyMeshModel == null || texture == null) return;

        Minecraft mc = Minecraft.getInstance();
        // 一人称（自分の手元）・地面ドロップ・展示枠/作業台プレビューでは VBO を使用する。
        // 三人称（他プレイヤー含む大量描画）は VertexConsumer 一括 flush の方が効率的。
        //
        // GUI・HEAD などのアイコン/2D表示コンテキストでは、VBO 直接描画が
        // GUI のフレームバッファーに正しく書き込めずアイコンが透明になるため VBO を使わない。
        final boolean isIconContext = transformType == ItemDisplayContext.GUI
                || transformType == ItemDisplayContext.HEAD
                || transformType == ItemDisplayContext.FIXED
                || transformType == ItemDisplayContext.NONE;
        final boolean useVBO = !isIconContext;

        // インベントリのプレイヤープレビューなど、GUI 画面が開いている状態で
        // lightTexture の有効/無効化を毎フレーム行うと重い処理になり、メニューを
        // 開いている間 FPS が大幅に低下することが分かっているため、画面が開いている
        // 間はこの操作をスキップする（VBO 自体は無効化しない）。
        final boolean isGuiLike = isIconContext || com.example.taczmeshloader.render.ScreenRenderTracker.isRenderingScreen();

        if (!isGuiLike) {
            mc.gameRenderer.lightTexture().turnOnLightLayer();
        }

        polyMeshModel.renderCutoutOnly(poseStack, bufferSource, texture, light, overlay, useVBO);
        com.example.taczmeshloader.render.MeshyBuffers.flushCutout(bufferSource, texture);

        if (polyMeshModel.hasTranslucentMeshes()
                && !ExternalGunItemVboRenderer.shouldSkipSecondaryDetail(poseStack, transformType)) {
            polyMeshModel.renderTranslucentOnly(poseStack, bufferSource, texture, light, overlay, useVBO);
            com.example.taczmeshloader.render.MeshyBuffers.flushTranslucent(bufferSource, texture);
        }

        if (!isGuiLike) {
            mc.gameRenderer.lightTexture().turnOffLightLayer();
        }
    }

    // =========================================================================
    // loadPolyMesh
    // =========================================================================

    /**
     * geo.json を読み込んで poly_mesh ボーンを登録する。
     *
     * @param modelLocation geo.json の ResourceLocation
     * @param textureLocation このモデルで使用するテクスチャ
     */
    public void loadPolyMesh(ResourceLocation modelLocation, ResourceLocation textureLocation) {
        try {
            if (this.polyMeshModel != null) {
                this.polyMeshModel.close();
            }

            JsonObject rawJson = GeoMeshProbe.readGeoJsonCached(
                    Minecraft.getInstance().getResourceManager(), modelLocation);

            IPolyMeshBone adaptedRoot = new IPolyMeshBone() {
                @Override public String getName()    { return "meshy_dummy_root"; }
                @Override public float getPivotX()   { return 0; }
                @Override public float getPivotY()   { return 0; }
                @Override public float getPivotZ()   { return 0; }
                @Override public float getRotX()     { return 0; }
                @Override public float getRotY()     { return 0; }
                @Override public float getRotZ()     { return 0; }
                @Override public boolean isVisible() { return true; }
                @Override public void applyTransform(PoseStack ps) {}
                @Override
                public List<? extends IPolyMeshBone> getChildren() {
                    if (cachedRootChildren != null) return cachedRootChildren;
                    List<BedrockPart> parts = getShouldRender();
                    List<IPolyMeshBone> list = new ArrayList<>(parts.size());
                    for (int i = 0; i < parts.size(); i++) {
                        list.add(new TaczPartAdapter(parts.get(i)));
                    }
                    cachedRootChildren = list;
                    return cachedRootChildren;
                }
            };

            this.polyMeshModel = new PolyMeshModel(adaptedRoot, rawJson);
            this.texture = textureLocation;
            this.cachedRootChildren = null;

            ShaderStateTracker.register(this.polyMeshModel);

            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                MESH_LOG.info("[MeshyLoader] Loaded ammo poly_mesh from: {}", modelLocation);
            }
        } catch (Exception e) {
            MESH_LOG.error("[MeshyLoader] Failed to load ammo poly_mesh: {}", modelLocation, e);
        }
    }

    public boolean hasPolyMesh() {
        return polyMeshModel != null;
    }

    // =========================================================================
    // TaczPartAdapter
    // =========================================================================

    private static class TaczPartAdapter implements IPolyMeshBone {
        private final BedrockPart part;
        private List<IPolyMeshBone> cachedChildren;

        TaczPartAdapter(BedrockPart part) { this.part = part; }

        @Override public String getName()        { return part.name == null ? "" : part.name; }
        @Override public float getPivotX()       { return part.x; }
        @Override public float getPivotY()       { return part.y; }
        @Override public float getPivotZ()       { return part.z; }
        @Override public float getRotX()         { return part.xRot; }
        @Override public float getRotY()         { return part.yRot; }
        @Override public float getRotZ()         { return part.zRot; }
        @Override public float getScaleX()       { return part.xScale; }
        @Override public float getScaleY()       { return part.yScale; }
        @Override public float getScaleZ()       { return part.zScale; }
        @Override public float getOffsetX()      { return part.offsetX; }
        @Override public float getOffsetY()      { return part.offsetY; }
        @Override public float getOffsetZ()      { return part.offsetZ; }
        @Override public org.joml.Quaternionf getAdditionalQuaternion() { return part.additionalQuaternion; }
        @Override public boolean isVisible()     { return part.visible; }
        @Override public boolean isIlluminated() { return part.illuminated; }

        @Override
        public List<? extends IPolyMeshBone> getChildren() {
            if (cachedChildren != null) return cachedChildren;
            cachedChildren = new ArrayList<>();
            if (part.children != null) {
                for (BedrockPart c : part.children) {
                    cachedChildren.add(new TaczPartAdapter(c));
                }
            }
            return cachedChildren;
        }

        @Override public void applyTransform(PoseStack ps) { part.translateAndRotateAndScale(ps); }
    }
}