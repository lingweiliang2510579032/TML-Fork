package com.example.taczmeshloader.core;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * poly_mesh の 1 描画ユニット（ライトレベル・キャッシュ対応 VBO 版）。
 *
 * <h3>シェーダー切り替え時の影反転バグ修正</h3>
 * Oculus がシェーダーパックを ON/OFF すると、シャドウパスの有無や
 * 法線変換行列の期待値が変わるため、古いライトレベルで焼き込んだ
 * VBO がそのまま残ると影の表示が反転する。
 *
 * 修正: {@link #invalidateVboCache()} を用意し、シェーダー状態が変わった
 * フレームで全 VBO キャッシュを破棄する。呼び出しは {@link PolyMeshModel}
 * 経由で行われ、{@link com.example.taczmeshloader.render.ShaderStateTracker}
 * がフレーム開始時に差分を検知して通知する。
 */
public class PolyMesh {

    // =========================================================
    // ▼ 描画設定トグル ▼
    // =========================================================
    private static final boolean FLIP_MODEL_X    = false;
    private static final boolean FLIP_MODEL_Y    = true;
    private static final boolean FLIP_UV_V       = true;
    private static final boolean FORCE_FLAT_SHADING = true;
    private static final boolean INVERT_FLAT_NORMAL = false;
    // =========================================================

    // ---- Single geometry VBO per mesh (lightmap UV2 & tint Color passed per-draw via GL generic attribs) ----
    private VertexBuffer vbo = null;
    private int colorAttrIndex = -1;
    private int uv2AttrIndex = -1;
    private float lastStarR = 1f, lastStarG = 1f, lastStarB = 1f, lastStarA = 1f;
    private int lastStarLight = 15728880;
    private static BufferBuilder sharedUploadBuilder = null;

    private static BufferBuilder acquireUploadBuilder(int minBytes) {
        if (RenderSystem.isOnRenderThread()) {
            if (sharedUploadBuilder == null) {
                sharedUploadBuilder = new BufferBuilder(Math.max(4096, minBytes));
            }
            return sharedUploadBuilder;
        }
        return new BufferBuilder(Math.max(256, minBytes));
    }

    protected static void closeVboSafely(VertexBuffer vbo) {
        if (vbo == null) return;
        if (RenderSystem.isOnRenderThread()) {
            vbo.close();
        } else {
            RenderSystem.recordRenderCall(vbo::close);
        }
    }

    private static boolean isScreenOpen() {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc != null && mc.screen != null;
    }

    /** Retained for compatibility; single-VBO design never evicts per-light entries. */
    public void setEvictCallback(java.util.function.IntConsumer callback) {
    }

    // ---- フォールバック用ベイク済み配列 ----
    protected final float[] bakedX, bakedY, bakedZ;
    protected final float[] bakedNX, bakedNY, bakedNZ;
    protected final float[] bakedU, bakedV;
    private final int vertexCount;
    private final boolean smoothNormals;

    public record BakedGeometry(float[] x, float[] y, float[] z,
                                 float[] nx, float[] ny, float[] nz,
                                 float[] u, float[] v,
                                 int vertexCount, boolean smoothNormals) {}

    private record CachedBake(int texWBits, int texHBits, int pxBits, int pyBits, int pzBits, BakedGeometry baked) {
        boolean matches(int tw, int th, int px, int py, int pz) {
            return texWBits == tw && texHBits == th && pxBits == px && pyBits == py && pzBits == pz;
        }
    }

    /** Weak-key identity cache so parsed geo JsonObject DOM trees are GC'd cleanly after model construction. */
    private static final Cache<JsonObject, List<CachedBake>> BAKE_CACHE =
            CacheBuilder.newBuilder().weakKeys().build();

    public static void clearBakeCache() {
        BAKE_CACHE.invalidateAll();
    }

    public static boolean hasCachedBake(JsonObject meshObj) {
        return meshObj != null && BAKE_CACHE.getIfPresent(meshObj) != null;
    }

    public static void registerPrebakedGeometry(JsonObject meshObj, float texWidth, float texHeight,
                                                float px, float py, float pz, BakedGeometry baked) {
        if (meshObj == null || baked == null) return;
        int tw = Float.floatToRawIntBits(texWidth);
        int th = Float.floatToRawIntBits(texHeight);
        int x = Float.floatToRawIntBits(px);
        int y = Float.floatToRawIntBits(py);
        int z = Float.floatToRawIntBits(pz);
        List<CachedBake> list = BAKE_CACHE.getIfPresent(meshObj);
        if (list == null) {
            list = new ArrayList<>(1);
            List<CachedBake> prev = BAKE_CACHE.asMap().putIfAbsent(meshObj, list);
            if (prev != null) list = prev;
        }
        synchronized (list) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).matches(tw, th, x, y, z)) {
                    list.set(i, new CachedBake(tw, th, x, y, z, baked));
                    return;
                }
            }
            list.add(new CachedBake(tw, th, x, y, z, baked));
        }
    }

    @Nullable
    public static BakedGeometry lookupBakedGeometry(JsonObject meshObj, float texWidth, float texHeight,
                                                    float px, float py, float pz) {
        if (meshObj == null) return null;
        List<CachedBake> list = BAKE_CACHE.getIfPresent(meshObj);
        if (list == null) return null;
        int tw = Float.floatToRawIntBits(texWidth);
        int th = Float.floatToRawIntBits(texHeight);
        int x = Float.floatToRawIntBits(px);
        int y = Float.floatToRawIntBits(py);
        int z = Float.floatToRawIntBits(pz);
        synchronized (list) {
            for (int i = 0; i < list.size(); i++) {
                CachedBake entry = list.get(i);
                if (entry.matches(tw, th, x, y, z)) {
                    return entry.baked;
                }
            }
        }
        return null;
    }

    public static BakedGeometry bakeGeometry(JsonObject meshObj, float texWidth, float texHeight,
                                             float pivotX, float pivotY, float pivotZ) {
        return bake(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ);
    }

    public PolyMesh(BakedGeometry prebaked) {
        this.vertexCount = prebaked.vertexCount;
        this.smoothNormals = prebaked.smoothNormals;
        this.bakedX = prebaked.x;
        this.bakedY = prebaked.y;
        this.bakedZ = prebaked.z;
        this.bakedNX = prebaked.nx;
        this.bakedNY = prebaked.ny;
        this.bakedNZ = prebaked.nz;
        this.bakedU = prebaked.u;
        this.bakedV = prebaked.v;
    }

    public PolyMesh(JsonObject meshObj, float texWidth, float texHeight, float[] absPivot) {
        float pivotX = absPivot[0], pivotY = absPivot[1], pivotZ = absPivot[2];
        BakedGeometry baked = lookupBakedGeometry(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ);
        if (baked == null) {
            baked = bake(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ);
            registerPrebakedGeometry(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ, baked);
        }
        this.vertexCount = baked.vertexCount;
        this.smoothNormals = baked.smoothNormals;
        this.bakedX = baked.x;
        this.bakedY = baked.y;
        this.bakedZ = baked.z;
        this.bakedNX = baked.nx;
        this.bakedNY = baked.ny;
        this.bakedNZ = baked.nz;
        this.bakedU = baked.u;
        this.bakedV = baked.v;
    }

    private static BakedGeometry bake(JsonObject meshObj, float texWidth, float texHeight,
                                      float pivotX, float pivotY, float pivotZ) {
        if (meshObj == null) {
            throw new IllegalArgumentException("poly_mesh object is null");
        }
        if (meshObj.has("__tmesh_ref")) {
            throw new IllegalStateException("Unresolved .tmesh stub missing prebaked geometry (ref=" + meshObj.get("__tmesh_ref") + ")");
        }
        if (!meshObj.has("positions") || !meshObj.get("positions").isJsonArray()
                || !meshObj.has("uvs") || !meshObj.get("uvs").isJsonArray()
                || !meshObj.has("polys") || !meshObj.get("polys").isJsonArray()) {
            throw new IllegalArgumentException("poly_mesh missing required arrays (positions/uvs/polys)");
        }
        boolean normalizedUvs = meshObj.has("normalized_uvs") && meshObj.get("normalized_uvs").getAsBoolean();
        boolean smoothNormals = meshObj.has("smooth_normals") && meshObj.get("smooth_normals").getAsBoolean();
        float[][] positions = parse2DArray(meshObj.getAsJsonArray("positions"), 3);
        float[][] normals   = smoothNormals ? parse2DArray(meshObj.getAsJsonArray("normals"), 3)
                : (FORCE_FLAT_SHADING ? null : parse2DArray(meshObj.getAsJsonArray("normals"), 3));
        float[][] uvs       = parse2DArray(meshObj.getAsJsonArray("uvs"), 2);
        int[][][] polys     = parse3DArray(meshObj.getAsJsonArray("polys"));

        int totalVerts = 0;
        for (int[][] poly : polys) {
            if (smoothNormals && poly.length != 3) {
                throw new IllegalArgumentException("smooth_normals requires triangular polys");
            }
            if (poly.length >= 3) totalVerts += (poly.length - 2) * 3;
        }
        float[] bakedX  = new float[totalVerts], bakedY  = new float[totalVerts], bakedZ  = new float[totalVerts];
        float[] bakedNX = new float[totalVerts], bakedNY = new float[totalVerts], bakedNZ = new float[totalVerts];
        float[] bakedU  = new float[totalVerts], bakedV  = new float[totalVerts];

        int vIdx = 0;
        for (int[][] poly : polys) {
            if (poly.length < 3) continue;
            float faceNx = 0, faceNy = 0, faceNz = 0;
            if (!smoothNormals && FORCE_FLAT_SHADING) {
                float[] v0 = positions[poly[0][0]], v1 = positions[poly[1][0]], v2 = positions[poly[2][0]];
                float ux = v1[0]-v0[0], uy = v1[1]-v0[1], uz = v1[2]-v0[2];
                float vx = v2[0]-v0[0], vy = v2[1]-v0[1], vz = v2[2]-v0[2];
                faceNx = INVERT_FLAT_NORMAL ? vy*uz-vz*uy : uy*vz-uz*vy;
                faceNy = INVERT_FLAT_NORMAL ? vz*ux-vx*uz : uz*vx-ux*vz;
                faceNz = INVERT_FLAT_NORMAL ? vx*uy-vy*ux : ux*vy-uy*vx;
                float len = (float)Math.sqrt(faceNx*faceNx + faceNy*faceNy + faceNz*faceNz);
                if (len > 1e-6f) { faceNx/=len; faceNy/=len; faceNz/=len; }
            }
            // Emit exact TRIANGLES via fan triangulation (0, k, k+1), avoiding degenerate 4-vertex quad expansion.
            for (int k = 1; k < poly.length - 1; k++) {
                for (int c = 0; c < 3; c++) {
                    int srcIdx = (c == 0) ? 0 : (c == 1 ? k : k + 1);
                    int[] vi = poly[srcIdx];
                    float[] pos = positions[vi[0]]; float[] uv = uvs[vi[2]];
                    bakedX[vIdx] = (FLIP_MODEL_X ? -(pos[0]-pivotX) : (pos[0]-pivotX)) / 16.0f;
                    bakedY[vIdx] = (FLIP_MODEL_Y ? -(pos[1]-pivotY) : (pos[1]-pivotY)) / 16.0f;
                    bakedZ[vIdx] = (pos[2]-pivotZ) / 16.0f;
                    if (smoothNormals) {
                        if (vi[1] < 0 || vi[1] >= normals.length) {
                            throw new IllegalArgumentException("smooth_normals has an invalid normal index");
                        }
                        float[] n = normals[vi[1]];
                        float length = (float) Math.sqrt(n[0]*n[0] + n[1]*n[1] + n[2]*n[2]);
                        if (!Float.isFinite(length) || length < 1e-6f) {
                            throw new IllegalArgumentException("smooth_normals requires finite nonzero normals");
                        }
                        // Authored direction vectors, not a cross product in reflected geo coordinates.
                        bakedNX[vIdx] = (FLIP_MODEL_X ? -n[0] : n[0]) / length;
                        bakedNY[vIdx] = (FLIP_MODEL_Y ? -n[1] : n[1]) / length;
                        bakedNZ[vIdx] = n[2] / length;
                    } else if (FORCE_FLAT_SHADING) {
                        bakedNX[vIdx] = FLIP_MODEL_X ? -faceNx : faceNx;
                        bakedNY[vIdx] = FLIP_MODEL_Y ? -faceNy : faceNy;
                        bakedNZ[vIdx] = faceNz;
                    } else {
                        float[] n = normals[vi[1]];
                        bakedNX[vIdx] = FLIP_MODEL_X ? -n[0] : n[0]; bakedNY[vIdx] = FLIP_MODEL_Y ? -n[1] : n[1]; bakedNZ[vIdx] = n[2];
                    }
                    bakedU[vIdx] = normalizedUvs ? uv[0] : (uv[0]/texWidth);
                    float v = normalizedUvs ? uv[1] : (uv[1]/texHeight);
                    bakedV[vIdx] = FLIP_UV_V ? 1.0f - v : v;
                    vIdx++;
                }
            }
        }
        return new BakedGeometry(bakedX, bakedY, bakedZ, bakedNX, bakedNY, bakedNZ, bakedU, bakedV, totalVerts, smoothNormals);
    }

    // =========================================================================
    // VBO 管理
    // =========================================================================

    private static final org.apache.logging.log4j.Logger MESH_PERF_LOG =
            org.apache.logging.log4j.LogManager.getLogger("MeshyLoaderPerf");
    private static final boolean PERF_DEBUG = Boolean.getBoolean("tml.meshPerf");

    public void ensureUploaded(int packedLight) {
        if (vertexCount == 0 || vbo != null) return;

        long t0 = PERF_DEBUG ? System.nanoTime() : 0L;

        VertexBuffer vertexBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);
        BufferBuilder builder = acquireUploadBuilder(vertexCount * DefaultVertexFormat.NEW_ENTITY.getVertexSize());
        builder.begin(getDrawMode(), DefaultVertexFormat.NEW_ENTITY);

        // Under Iris/Oculus extended formats, TRIANGLES preserves vertex normals instead of overwriting via
        // computeFaceNormal() as QUADS did. Because FLIP_MODEL_Y is a det=-1 reflection, !smoothNormals baked
        // cross products have the opposite sign of the post-flip face normal; negate them when Iris extends the
        // buffer so lighting and computeTangentSmooth() match the pre-Wave-1 QUADS result exactly while keeping
        // Vanilla (shaders OFF) bit-identical.
        boolean irisExtended = com.example.taczmeshloader.render.OculusStateGuard.shouldUseExtendedVertexFormat();
        float normalSign = (!smoothNormals && irisExtended) ? -1f : 1f;

        for (int i = 0; i < vertexCount; i++) {
            builder.vertex(bakedX[i], bakedY[i], bakedZ[i])
                    .color(1f, 1f, 1f, 1f)
                    .uv(bakedU[i], bakedV[i])
                    .overlayCoords(OverlayTexture.NO_OVERLAY)
                    .uv2(0)
                    .normal(normalSign * bakedNX[i], normalSign * bakedNY[i], normalSign * bakedNZ[i])
                    .endVertex();
        }

        vertexBuffer.bind();
        vertexBuffer.upload(builder.end());

        // Resolve Color and UV2 attribute slots from runtime format (works with vanilla NEW_ENTITY and Iris ENTITY).
        VertexFormat fmt = vertexBuffer.getFormat();
        if (fmt == null) fmt = DefaultVertexFormat.NEW_ENTITY;
        List<VertexFormatElement> elements = fmt.getElements();
        int cIdx = -1;
        int uIdx = -1;
        for (int idx = 0; idx < elements.size(); idx++) {
            VertexFormatElement el = elements.get(idx);
            if (cIdx < 0 && el.equals(DefaultVertexFormat.ELEMENT_COLOR)) cIdx = idx;
            else if (uIdx < 0 && el.equals(DefaultVertexFormat.ELEMENT_UV2)) uIdx = idx;
        }
        this.colorAttrIndex = cIdx;
        this.uv2AttrIndex = uIdx;
        if (uIdx >= 0) GlStateManager._disableVertexAttribArray(uIdx);
        if (cIdx >= 0) GlStateManager._disableVertexAttribArray(cIdx);
        VertexBuffer.unbind();

        this.vbo = vertexBuffer;

        if (PERF_DEBUG && MESH_PERF_LOG.isDebugEnabled()) {
            double ms = (System.nanoTime() - t0) / 1_000_000.0;
            MESH_PERF_LOG.debug("[MeshyPerf] VBO upload: vertexCount={} uv2Attr={} colorAttr={} tookMs={} screenOpen={}",
                    vertexCount, uIdx, cIdx, String.format(java.util.Locale.ROOT, "%.3f", ms),
                    isScreenOpen());
        }
    }

    public static int unpackLightU(int packedLight) {
        return packedLight & 0xFFFF;
    }

    public static int unpackLightV(int packedLight) {
        return (packedLight >>> 16) & 0xFFFF;
    }

    public int getUploadedVboCount() {
        return vbo != null ? 1 : 0;
    }

    public void drawVBO(Matrix4f posePose, int packedLight) {
        drawVBO(posePose, packedLight, 1f, 1f, 1f, 1f);
    }

    public void drawVBO(Matrix4f posePose, int packedLight, float r, float g, float b, float a) {
        VertexBuffer vb = this.vbo;
        if (vb == null) return;

        vb.bind();
        int uIdx = this.uv2AttrIndex;
        int cIdx = this.colorAttrIndex;
        if (uIdx >= 0) {
            GL30.glVertexAttribI4i(uIdx, unpackLightU(packedLight), unpackLightV(packedLight), 0, 1);
        }
        if (cIdx >= 0) {
            GL20.glVertexAttrib4f(cIdx, clamp01(r), clamp01(g), clamp01(b), clamp01(a));
        }
        vb.drawWithShader(posePose, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        if (cIdx >= 0 && (r != 1f || g != 1f || b != 1f || a != 1f)) {
            GL20.glVertexAttrib4f(cIdx, 1f, 1f, 1f, 1f);
        }
        VertexBuffer.unbind();
    }

    /**
     * Render-thread batch VBO draw scope that uploads pass-wide uniforms/samplers and invokes
     * {@link ShaderInstance#apply()} ONCE per render pass instead of once per bone, updating only
     * {@code ModelViewMat} (plus Oculus {@code ExtendedShader}'s {@code ModelViewMatInverse} and
     * {@code NormalMat} when present) and generic vertex attributes inside the bone loop, then
     * invoking {@link ShaderInstance#clear()} ONCE on close.
     */
    public static final class BatchDrawSession implements AutoCloseable {
        private static final class ShaderUniformHandles {
            final int programId;
            @Nullable final Uniform modelView;
            @Nullable final Uniform modelViewInverse;
            @Nullable final Uniform normalMatrix;

            ShaderUniformHandles(ShaderInstance shader) {
                this.programId = shader.getId();
                this.modelView = shader.MODEL_VIEW_MATRIX;
                Uniform mvInv = shader.getUniform("ModelViewMatInverse");
                if (mvInv == null) {
                    mvInv = shader.getUniform("iris_ModelViewMatInverse");
                }
                this.modelViewInverse = mvInv;
                Uniform normMat = shader.getUniform("NormalMat");
                if (normMat == null) {
                    normMat = shader.getUniform("iris_NormalMat");
                }
                this.normalMatrix = normMat;
            }
        }

        private static final Map<ShaderInstance, ShaderUniformHandles> HANDLE_CACHE = new WeakHashMap<>();
        private static final BatchDrawSession PRIMARY = new BatchDrawSession();

        private boolean inUse = false;
        @Nullable private ShaderInstance shader;
        @Nullable private ShaderUniformHandles handles;
        private boolean applied = false;
        @Nullable private VertexBuffer boundVb = null;
        private int lastUv2Idx = -2;
        private int lastPackedLight = 0;
        private int lastColorIdx = -2;
        private float lastR = 1f, lastG = 1f, lastB = 1f, lastA = 1f;

        private final Matrix4f scratchMat4 = new Matrix4f();
        private final Matrix3f scratchMat3 = new Matrix3f();
        private final float[] scratchFloats16 = new float[16];
        private final float[] scratchFloats9 = new float[9];

        private BatchDrawSession() {}

        public static BatchDrawSession begin() {
            BatchDrawSession s = !PRIMARY.inUse ? PRIMARY : new BatchDrawSession();
            s.open(RenderSystem.getShader());
            return s;
        }

        private void open(@Nullable ShaderInstance activeShader) {
            this.inUse = true;
            this.shader = activeShader;
            this.handles = null;
            this.applied = false;
            this.boundVb = null;
            this.lastUv2Idx = -2;
            this.lastColorIdx = -2;
            this.lastR = 1f;
            this.lastG = 1f;
            this.lastB = 1f;
            this.lastA = 1f;
            if (activeShader != null) {
                ShaderUniformHandles cached = HANDLE_CACHE.get(activeShader);
                if (cached == null || cached.programId != activeShader.getId()) {
                    cached = new ShaderUniformHandles(activeShader);
                    HANDLE_CACHE.put(activeShader, cached);
                }
                this.handles = cached;
                applyShaderPassState(activeShader);
                this.applied = true;
            }
        }

        private void applyShaderPassState(ShaderInstance sh) {
            for (int i = 0; i < 12; i++) {
                sh.setSampler("Sampler" + i, RenderSystem.getShaderTexture(i));
            }
            if (sh.MODEL_VIEW_MATRIX != null) {
                sh.MODEL_VIEW_MATRIX.set(RenderSystem.getModelViewMatrix());
            }
            if (sh.PROJECTION_MATRIX != null) {
                sh.PROJECTION_MATRIX.set(RenderSystem.getProjectionMatrix());
            }
            if (sh.INVERSE_VIEW_ROTATION_MATRIX != null) {
                sh.INVERSE_VIEW_ROTATION_MATRIX.set(RenderSystem.getInverseViewRotationMatrix());
            }
            if (sh.COLOR_MODULATOR != null) {
                sh.COLOR_MODULATOR.set(RenderSystem.getShaderColor());
            }
            if (sh.GLINT_ALPHA != null) {
                sh.GLINT_ALPHA.set(RenderSystem.getShaderGlintAlpha());
            }
            if (sh.FOG_START != null) {
                sh.FOG_START.set(RenderSystem.getShaderFogStart());
            }
            if (sh.FOG_END != null) {
                sh.FOG_END.set(RenderSystem.getShaderFogEnd());
            }
            if (sh.FOG_COLOR != null) {
                sh.FOG_COLOR.set(RenderSystem.getShaderFogColor());
            }
            if (sh.FOG_SHAPE != null) {
                sh.FOG_SHAPE.set(RenderSystem.getShaderFogShape().getIndex());
            }
            if (sh.TEXTURE_MATRIX != null) {
                sh.TEXTURE_MATRIX.set(RenderSystem.getTextureMatrix());
            }
            if (sh.GAME_TIME != null) {
                sh.GAME_TIME.set(RenderSystem.getShaderGameTime());
            }
            if (sh.SCREEN_SIZE != null) {
                Window window = Minecraft.getInstance().getWindow();
                sh.SCREEN_SIZE.set((float) window.getWidth(), (float) window.getHeight());
            }
            if (sh.LINE_WIDTH != null) {
                sh.LINE_WIDTH.set(RenderSystem.getShaderLineWidth());
            }
            RenderSystem.setupShaderLights(sh);
            sh.apply();
        }

        private void resetTrackedAttribsAndUnbind() {
            if (lastColorIdx >= 0 && (lastR != 1f || lastG != 1f || lastB != 1f || lastA != 1f)) {
                GL20.glVertexAttrib4f(lastColorIdx, 1f, 1f, 1f, 1f);
            }
            lastUv2Idx = -2;
            lastColorIdx = -2;
            lastR = 1f;
            lastG = 1f;
            lastB = 1f;
            lastA = 1f;
            if (boundVb != null) {
                VertexBuffer.unbind();
                boundVb = null;
            }
        }

        public void draw(PolyMesh mesh, Matrix4f poseMat, int packedLight) {
            draw(mesh, poseMat, packedLight, 1f, 1f, 1f, 1f);
        }

        public void draw(PolyMesh mesh, Matrix4f poseMat, int packedLight, float r, float g, float b, float a) {
            ShaderInstance sh = this.shader;
            if (sh == null || mesh == null || mesh.vertexCount == 0) {
                return;
            }
            VertexBuffer vb;
            int uIdx;
            int cIdx;
            if (mesh instanceof WeightedPolyMesh weighted) {
                if (!weighted.isStreamVboInitialized() && boundVb != null) {
                    VertexBuffer.unbind();
                    boundVb = null;
                }
                VertexBuffer wvb = weighted.prepareForBatchDraw();
                if (wvb == null) {
                    if (!weighted.isPoseValid()) {
                        return;
                    }
                    resetTrackedAttribsAndUnbind();
                    if (applied) {
                        sh.clear();
                        applied = false;
                    }
                    mesh.drawVBO(poseMat, packedLight, r, g, b, a);
                    return;
                }
                if (!applied) {
                    applyShaderPassState(sh);
                    applied = true;
                }
                vb = wvb;
                uIdx = weighted.getStreamUv2AttrIndex();
                cIdx = weighted.getStreamColorAttrIndex();
            } else if (mesh.getClass() != PolyMesh.class) {
                // Other subclasses manage custom draw paths via drawVBO().
                resetTrackedAttribsAndUnbind();
                if (applied) {
                    sh.clear();
                    applied = false;
                }
                mesh.drawVBO(poseMat, packedLight, r, g, b, a);
                return;
            } else {
                if (mesh.vbo == null) {
                    if (boundVb != null) {
                        VertexBuffer.unbind();
                        boundVb = null;
                    }
                    mesh.ensureUploaded(0);
                    if (mesh.vbo == null) {
                        return;
                    }
                }
                if (!applied) {
                    applyShaderPassState(sh);
                    applied = true;
                }
                vb = mesh.vbo;
                uIdx = mesh.uv2AttrIndex;
                cIdx = mesh.colorAttrIndex;
            }

            if (boundVb != vb) {
                vb.bind();
                boundVb = vb;
            }

            if (uIdx >= 0 && (uIdx != lastUv2Idx || packedLight != lastPackedLight)) {
                GL30.glVertexAttribI4i(uIdx, unpackLightU(packedLight), unpackLightV(packedLight), 0, 1);
                lastUv2Idx = uIdx;
                lastPackedLight = packedLight;
            }
            if (cIdx >= 0 && (cIdx != lastColorIdx || r != lastR || g != lastG || b != lastB || a != lastA)) {
                GL20.glVertexAttrib4f(cIdx, clamp01(r), clamp01(g), clamp01(b), clamp01(a));
                lastColorIdx = cIdx;
                lastR = r;
                lastG = g;
                lastB = b;
                lastA = a;
            }

            ShaderUniformHandles h = this.handles;
            if (h != null) {
                if (h.modelView != null) {
                    h.modelView.set(poseMat);
                    h.modelView.upload();
                }
                boolean needInv = h.modelViewInverse != null;
                boolean needNorm = h.normalMatrix != null;
                if (needInv || needNorm) {
                    int props = poseMat.properties();
                    boolean isAffine = (props & Matrix4fc.PROPERTY_AFFINE) != 0
                            || (poseMat.m03() == 0f && poseMat.m13() == 0f && poseMat.m23() == 0f && poseMat.m33() == 1f);
                    boolean invertedPose = false;
                    if (needInv) {
                        if (isAffine) {
                            poseMat.invertAffine(scratchMat4);
                        } else {
                            poseMat.invert(scratchMat4);
                        }
                        invertedPose = true;
                        scratchMat4.get(scratchFloats16);
                        h.modelViewInverse.set(scratchFloats16);
                        h.modelViewInverse.upload();
                    }
                    if (needNorm) {
                        if (invertedPose && isAffine) {
                            // Upper 3x3 inverse-transpose matches the already-inverted affine matrix exactly.
                            scratchMat4.get3x3(scratchMat3).transpose();
                        } else if ((props & Matrix4fc.PROPERTY_ORTHONORMAL) != 0) {
                            poseMat.get3x3(scratchMat3);
                        } else {
                            scratchMat3.set(poseMat).invert().transpose();
                        }
                        scratchMat3.get(scratchFloats9);
                        h.normalMatrix.set(scratchFloats9);
                        h.normalMatrix.upload();
                    }
                }
            }
            vb.draw();
        }

        @Override
        public void close() {
            if (!inUse) return;
            try {
                resetTrackedAttribsAndUnbind();
                if (applied && shader != null) {
                    shader.clear();
                }
            } finally {
                applied = false;
                shader = null;
                handles = null;
                inUse = false;
            }
        }
    }

    public boolean isVboReady(int packedLight) { return vertexCount == 0 || vbo != null; }
    public int getVertexCount() { return vertexCount; }
    public boolean hasSmoothNormals() { return smoothNormals; }
    public VertexFormat.Mode getDrawMode() {
        return VertexFormat.Mode.TRIANGLES;
    }

    /**
     * Releases the uploaded geometry VBO on shader transitions so active format and normals match cleanly.
     */
    public void invalidateVboCache() {
        if (vbo != null) {
            closeVboSafely(vbo);
            vbo = null;
            colorAttrIndex = -1;
            uv2AttrIndex = -1;
            if (PERF_DEBUG && MESH_PERF_LOG.isDebugEnabled()) {
                MESH_PERF_LOG.debug("[MeshyPerf] VBO cache invalidated: screenOpen={}", isScreenOpen());
            }
        }
    }

    public void ensureStarflowUploaded(float r, float g, float b, float a, int packedLight) {
        if (vertexCount == 0) return;
        this.lastStarR = r;
        this.lastStarG = g;
        this.lastStarB = b;
        this.lastStarA = a;
        this.lastStarLight = packedLight;
        ensureUploaded(0);
    }

    public void drawStarflowVbo(Matrix4f pose) {
        drawVBO(pose, lastStarLight, lastStarR, lastStarG, lastStarB, lastStarA);
    }

    public void drawStarflowVbo(Matrix4f pose, float r, float g, float b, float a, int packedLight) {
        drawVBO(pose, packedLight, r, g, b, a);
    }

    public void invalidateStarflowVbo() {
        // Shared with the single geometry VBO; invalidated in invalidateVboCache().
    }

    public void close() {
        if (vbo != null) {
            closeVboSafely(vbo);
            vbo = null;
            colorAttrIndex = -1;
            uv2AttrIndex = -1;
        }
    }

    // =========================================================================
    // フォールバック: VertexConsumer パス
    // =========================================================================

    public void compileConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                                int lightmap, int overlay,
                                float red, float green, float blue, float alpha) {
        compileConsumer(pose, consumer, lightmap, overlay, red, green, blue, alpha, 0f, 0f);
    }

    /**
     * 同上，但顶点 UV 额外加一个偏移（{@code uvOffU}/{@code uvOffV}）。
     *
     * <p>星流（星空滚动）就用这个：偏移加在**顶点 UV** 上，于是 RenderType 可以固定不变、
     * 只建一次；早期版本把偏移塞进 RenderType 的 key，导致每滚动一步就新建一个 RenderType
     * （约几十个/秒），既拖帧又堆缓存。</p>
     */
    public void compileConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                                int lightmap, int overlay,
                                float red, float green, float blue, float alpha,
                                float uvOffU, float uvOffV) {
        emitConsumer(pose, consumer, lightmap, overlay, red, green, blue, alpha, uvOffU, uvOffV, false);
    }

    /** Only use with a TRIANGLES consumer. Other entry points retain their QUADS contract. */
    public void compileTrianglesConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                                         int lightmap, int overlay,
                                         float red, float green, float blue, float alpha) {
        if (!smoothNormals) throw new IllegalStateException("Triangle consumer requires smooth_normals");
        emitConsumer(pose, consumer, lightmap, overlay, red, green, blue, alpha, 0f, 0f, true);
    }

    static float clamp01(float v) {
        if (Float.isNaN(v)) return 1f;
        if (v <= 0f) return 0f;
        if (v >= 1f) return 1f;
        return v;
    }

    private void emitConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                              int lightmap, int overlay,
                              float red, float green, float blue, float alpha,
                              float uvOffU, float uvOffV, boolean triangles) {
        if (vertexCount == 0) return;
        float cr = clamp01(red), cg = clamp01(green), cb = clamp01(blue), ca = clamp01(alpha);
        Matrix4f pm = pose.pose();
        Matrix3f nm = pose.normal();
        boolean expandQuads = !triangles;
        int outputCount = expandQuads ? vertexCount / 3 * 4 : vertexCount;
        float normalSign = smoothNormals ? 1f : -1f;
        for (int output = 0; output < outputCount; output++) {
            int i = expandQuads ? output / 4 * 3 + Math.min(output % 4, 2) : output;
            consumer.vertex(pm, bakedX[i], bakedY[i], bakedZ[i])
                    .color(cr, cg, cb, ca)
                    .uv(bakedU[i] + uvOffU, bakedV[i] + uvOffV)
                    .overlayCoords(overlay)
                    .uv2(lightmap)
                    .normal(nm, normalSign*bakedNX[i], normalSign*bakedNY[i], normalSign*bakedNZ[i])
                    .endVertex();
        }
    }

    public void compile(PoseStack.Pose pose, VertexConsumer consumer,
                        int lightmap, int overlay, float red, float green, float blue, float alpha) {
        compileConsumer(pose, consumer, lightmap, overlay, red, green, blue, alpha);
    }

    // =========================================================================
    // パースユーティリティ
    // =========================================================================

    private static float[][] parse2DArray(JsonArray array, int dim) {
        if (array == null) return new float[0][0];
        float[][] result = new float[array.size()][dim];
        for (int i = 0; i < array.size(); i++) {
            JsonArray sub = array.get(i).getAsJsonArray();
            for (int j = 0; j < Math.min(dim, sub.size()); j++) result[i][j] = sub.get(j).getAsFloat();
        }
        return result;
    }

    private static int[][][] parse3DArray(JsonArray array) {
        if (array == null) return new int[0][0][0];
        int[][][] result = new int[array.size()][][];
        for (int i = 0; i < array.size(); i++) {
            JsonArray face = array.get(i).getAsJsonArray();
            result[i] = new int[face.size()][3];
            for (int j = 0; j < face.size(); j++) {
                JsonArray vd = face.get(j).getAsJsonArray();
                result[i][j][0] = vd.get(0).getAsInt();
                result[i][j][1] = vd.get(1).getAsInt();
                result[i][j][2] = vd.get(2).getAsInt();
            }
        }
        return result;
    }
}
