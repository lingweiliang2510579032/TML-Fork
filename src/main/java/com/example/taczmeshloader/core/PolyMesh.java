package com.example.taczmeshloader.core;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
public class PolyMesh implements com.example.taczmeshloader.render.dissolve.RestPivotHolder {
    private final float[] tml$restPivot;
    @Override public float[] tml$getRestPivot() { return this.tml$restPivot; }

    // =========================================================
    // ▼ 描画設定トグル ▼
    // =========================================================
    private static final boolean FLIP_MODEL_X    = false;
    private static final boolean FLIP_MODEL_Y    = true;
    private static final boolean FLIP_UV_V       = true;
    private static final boolean FORCE_FLAT_SHADING = true;
    private static final boolean INVERT_FLAT_NORMAL = false;
    // =========================================================

    // ---- ライトレベルごとのVBOキャッシュ（最大8個） ----
    private final Map<Integer, VertexBuffer> vboCache = new LinkedHashMap<Integer, VertexBuffer>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, VertexBuffer> eldest) {
            if (size() > 8) {
                if (eldest.getValue() != null) eldest.getValue().close();
                // 破棄したことを PolyMeshModel に知らせる（知らせないと、PolyMeshModel は
                // このライト値を「アップロード済み」と思い込んだまま VBO 描画を選び、
                // drawVBO() が空振りしてメッシュが消える）
                if (evictionListener != null) evictionListener.accept(eldest.getKey());
                return true;
            }
            return false;
        }
    };

    /** LRU により VBO が破棄されたときに、そのライト値を受け取るリスナー（PolyMeshModel が登録） */
    private java.util.function.IntConsumer evictionListener = null;

    public void setEvictionListener(java.util.function.IntConsumer listener) {
        this.evictionListener = listener;
    }

    // ---- フォールバック用ベイク済み配列 ----
    protected final float[] bakedX, bakedY, bakedZ;
    protected final float[] bakedNX, bakedNY, bakedNZ;
    protected final float[] bakedU, bakedV;
    protected final int vertexCount;
    @javax.annotation.Nullable protected WeightedSkin.PoseSnapshot capturedPose;

    public void capturePose() {}
    public void releaseCapturedPose() { capturedPose = null; }

    public record BakedGeometry(float[] x, float[] y, float[] z,
                                 float[] nx, float[] ny, float[] nz,
                                 float[] u, float[] v,
                                 int vertexCount, float[] restPivot) {}

    private record CachedBake(int tw, int th, int px, int py, int pz, BakedGeometry baked) {
        boolean matches(int w, int h, int x, int y, int z) {
            return tw == w && th == h && px == x && py == y && pz == z;
        }
    }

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
                CachedBake e = list.get(i);
                if (e.matches(tw, th, x, y, z)) return e.baked;
            }
        }
        return null;
    }

    public static BakedGeometry bakeGeometry(JsonObject meshObj, float texWidth, float texHeight,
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
        float[][] positions = parse2DArrayStatic(meshObj.getAsJsonArray("positions"), 3);
        float[][] normals   = FORCE_FLAT_SHADING ? null : parse2DArrayStatic(meshObj.getAsJsonArray("normals"), 3);
        float[][] uvs       = parse2DArrayStatic(meshObj.getAsJsonArray("uvs"), 2);
        int[][][] polys     = parse3DArrayStatic(meshObj.getAsJsonArray("polys"));

        int totalVerts = 0;
        for (int[][] poly : polys) {
            if (poly.length >= 3) totalVerts += (poly.length - 2) * 3;
        }
        float[] bakedX  = new float[totalVerts];
        float[] bakedY  = new float[totalVerts];
        float[] bakedZ  = new float[totalVerts];
        float[] bakedNX = new float[totalVerts];
        float[] bakedNY = new float[totalVerts];
        float[] bakedNZ = new float[totalVerts];
        float[] bakedU  = new float[totalVerts];
        float[] bakedV  = new float[totalVerts];

        boolean flipFlat = false;
        if (FORCE_FLAT_SHADING) {
            double cx = 0, cy = 0, cz = 0;
            int cnt = 0;
            for (int[][] poly : polys) {
                if (poly.length < 3) continue;
                for (int[] vi : poly) {
                    float[] pp = positions[vi[0]];
                    cx += pp[0]; cy += pp[1]; cz += pp[2]; cnt++;
                }
            }
            if (cnt > 0) {
                cx /= cnt; cy /= cnt; cz /= cnt;
                int outward = 0, inward = 0;
                for (int[][] poly : polys) {
                    if (poly.length < 3) continue;
                    float[] a = positions[poly[0][0]], b = positions[poly[1][0]], c = positions[poly[2][0]];
                    float ux = b[0]-a[0], uy = b[1]-a[1], uz = b[2]-a[2];
                    float vx = c[0]-a[0], vy = c[1]-a[1], vz = c[2]-a[2];
                    double nx = INVERT_FLAT_NORMAL ? vy*uz-vz*uy : uy*vz-uz*vy;
                    double ny = INVERT_FLAT_NORMAL ? vz*ux-vx*uz : uz*vx-ux*vz;
                    double nz = INVERT_FLAT_NORMAL ? vx*uy-vy*ux : ux*vy-uy*vx;
                    double fx = 0, fy = 0, fz = 0;
                    for (int[] vi : poly) {
                        float[] pp = positions[vi[0]];
                        fx += pp[0]; fy += pp[1]; fz += pp[2];
                    }
                    fx /= poly.length; fy /= poly.length; fz /= poly.length;
                    double d = nx * (fx - cx) + ny * (fy - cy) + nz * (fz - cz);
                    if (d > 0) outward++;
                    else if (d < 0) inward++;
                }
                flipFlat = outward > inward * 1.5;
            }
        }

        int vIdx = 0;
        for (int[][] poly : polys) {
            if (poly.length < 3) continue;
            float faceNx = 0, faceNy = 0, faceNz = 0;
            if (FORCE_FLAT_SHADING) {
                float[] v0 = positions[poly[0][0]], v1 = positions[poly[1][0]], v2 = positions[poly[2][0]];
                float ux = v1[0]-v0[0], uy = v1[1]-v0[1], uz = v1[2]-v0[2];
                float vx = v2[0]-v0[0], vy = v2[1]-v0[1], vz = v2[2]-v0[2];
                faceNx = INVERT_FLAT_NORMAL ? vy*uz-vz*uy : uy*vz-uz*vy;
                faceNy = INVERT_FLAT_NORMAL ? vz*ux-vx*uz : uz*vx-ux*vz;
                faceNz = INVERT_FLAT_NORMAL ? vx*uy-vy*ux : ux*vy-uy*vx;
                float len = (float)Math.sqrt(faceNx*faceNx + faceNy*faceNy + faceNz*faceNz);
                if (len > 1e-6f) { faceNx/=len; faceNy/=len; faceNz/=len; }
                if (flipFlat) { faceNx = -faceNx; faceNy = -faceNy; faceNz = -faceNz; }
            }
            for (int k = 1; k < poly.length - 1; k++) {
                for (int c = 0; c < 3; c++) {
                    int srcIdx = (c == 0) ? 0 : (c == 1 ? k : k + 1);
                    int[] vi = poly[srcIdx];
                    float[] pos = positions[vi[0]]; float[] uv = uvs[vi[2]];
                    bakedX[vIdx] = (FLIP_MODEL_X ? -(pos[0]-pivotX) : (pos[0]-pivotX)) / 16.0f;
                    bakedY[vIdx] = (FLIP_MODEL_Y ? -(pos[1]-pivotY) : (pos[1]-pivotY)) / 16.0f;
                    bakedZ[vIdx] = (pos[2]-pivotZ) / 16.0f;
                    if (FORCE_FLAT_SHADING) {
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
        return new BakedGeometry(bakedX, bakedY, bakedZ, bakedNX, bakedNY, bakedNZ, bakedU, bakedV, totalVerts,
                new float[]{pivotX, pivotY, pivotZ});
    }

    public PolyMesh(JsonObject meshObj, float texWidth, float texHeight, float[] absPivot) {
        this.tml$restPivot = (absPivot != null && absPivot.length >= 3) ? new float[]{absPivot[0], absPivot[1], absPivot[2]} : new float[]{0f, 0f, 0f};
        float pivotX = absPivot[0], pivotY = absPivot[1], pivotZ = absPivot[2];
        BakedGeometry baked = lookupBakedGeometry(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ);
        if (baked == null) {
            baked = bakeGeometry(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ);
            registerPrebakedGeometry(meshObj, texWidth, texHeight, pivotX, pivotY, pivotZ, baked);
        }
        this.vertexCount = baked.vertexCount;
        this.bakedX  = baked.x;  this.bakedY  = baked.y;  this.bakedZ  = baked.z;
        this.bakedNX = baked.nx; this.bakedNY = baked.ny; this.bakedNZ = baked.nz;
        this.bakedU  = baked.u;  this.bakedV  = baked.v;
    }

    // =========================================================================
    // VBO 管理
    // =========================================================================

    public void ensureUploaded(int packedLight) {
        if (vertexCount == 0 || vboCache.containsKey(packedLight)) return;

        VertexBuffer vertexBuffer = new VertexBuffer(VertexBuffer.Usage.STATIC);

        BufferBuilder builder = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.NEW_ENTITY);

        for (int i = 0; i < vertexCount; i++) {
            builder.addVertex(bakedX[i], bakedY[i], bakedZ[i])
                    .setColor(1f, 1f, 1f, 1f)
                    .setUv(bakedU[i], bakedV[i])
                    .setOverlay(OverlayTexture.NO_OVERLAY)
                    .setLight(packedLight) // 要求されたライトレベルを焼き付ける
                    .setNormal(-bakedNX[i], -bakedNY[i], -bakedNZ[i]); // 通常描画と同じく反転して外向きにする
        }

        vertexBuffer.bind();
        vertexBuffer.upload(builder.buildOrThrow());
        VertexBuffer.unbind();

        vboCache.put(packedLight, vertexBuffer);
    }

    public void drawVBO(Matrix4f posePose, int packedLight) {
        VertexBuffer vbo = vboCache.get(packedLight);
        if (vbo == null) return;
        com.example.taczmeshloader.render.RenderStats.vboDraws[com.example.taczmeshloader.render.RenderStats.pass()]++;

        // MC 1.21.1: drawWithShader の第1引数は ModelView行列（ビュー変換込み）が必要。
        // poseStack.last().pose() はモデル変換のみのため、
        // RenderSystem.getModelViewMatrix()（カメラビュー行列）と合成してから渡す。
        Matrix4f modelView = new Matrix4f(RenderSystem.getModelViewMatrix()).mul(posePose);

        vbo.bind();
        vbo.drawWithShader(modelView, RenderSystem.getProjectionMatrix(), RenderSystem.getShader());
        VertexBuffer.unbind();
    }

    public boolean isVboReady(int packedLight) { return vboCache.containsKey(packedLight); }
    public int getVertexCount() { return vertexCount; }

    /**
     * シェーダー状態変化時に VBO キャッシュを全破棄する。
     *
     * Oculus がシェーダーパックを切り替えると、シャドウパスの有無や
     * 法線行列の扱いが変わる。古い VBO には以前の状態で焼き込んだ
     * ライト値・法線が残っているため、そのまま使うと影が反転する。
     * キャッシュを破棄して次フレームで再アップロードさせることで解決する。
     */
    public void invalidateVboCache() {
        for (VertexBuffer vbo : vboCache.values()) {
            if (vbo != null) vbo.close();
        }
        vboCache.clear();        com.example.taczmeshloader.compat.ar.ARCompat.invalidate(arHandle);
    }

    public void close() {
        for (VertexBuffer vbo : vboCache.values()) {
            if (vbo != null) { vbo.close(); }
        }
        vboCache.clear();        com.example.taczmeshloader.compat.ar.ARCompat.invalidate(arHandle);
        arHandle = null;
    }

    // =========================================================================
    // フォールバック: VertexConsumer パス
    // =========================================================================

    // =========================================================================
    // 【AR 対応】Accelerated Rendering 経由の描画（Forge 1.20.1 版からの移植）
    // =========================================================================

    /** AR 用の描画ハンドル（AR が入っていて、実際に使われたときに初めて作る） */
    private Object arHandle = null;

    /**
     * 描画先が AR に加速されたバッファなら、このメッシュを AR 経由で描く。
     * AR はメッシュの形を GPU 側に保存しておき、毎フレームは位置・明るさだけを渡すため、
     * 通常描画の流れのまま VBO に近い軽さになる。
     *
     * @return AR で描けたら true。false のときは呼び出し側が通常描画（compileConsumer）で描く
     */
    static float clamp01(float v) {
        if (Float.isNaN(v)) return 1.0f;
        if (v <= 0.0f) return 0.0f;
        if (v >= 1.0f) return 1.0f;
        return v;
    }

    static int packArgb(float alpha, float red, float green, float blue) {
        int ia = Math.round(clamp01(alpha) * 255.0f);
        int ir = Math.round(clamp01(red) * 255.0f);
        int ig = Math.round(clamp01(green) * 255.0f);
        int ib = Math.round(clamp01(blue) * 255.0f);
        return (ia << 24) | (ir << 16) | (ig << 8) | ib;
    }

    public boolean renderAccelerated(PoseStack.Pose pose, VertexConsumer consumer,
                                     int lightmap, int overlay,
                                     float red, float green, float blue, float alpha) {
        if (vertexCount == 0) return false;
        // TacZ が AR を一時停止している間（スコープのステンシル処理など）は使わない
        if (!com.tacz.guns.compat.ar.ARCompat.shouldAccelerate()) return false;
        if (!com.example.taczmeshloader.compat.ar.ARCompat.isAccelerated(consumer)) return false;
        if (arHandle == null) {
            arHandle = com.example.taczmeshloader.compat.ar.ARCompat.createRenderer(this);
            if (arHandle == null) return false;
        }
        final int color = packArgb(alpha, red, green, blue);
        boolean drawn = com.example.taczmeshloader.compat.ar.ARCompat.render(
                arHandle, consumer, pose.pose(), pose.normal(), lightmap, overlay, color);
        if (drawn) com.example.taczmeshloader.render.RenderStats.arMeshDraws[com.example.taczmeshloader.render.RenderStats.pass()]++;
        return drawn;
    }

    /**
     * 【AR 用】AR に保存してもらうメッシュの形を書き込む（ローカル座標のまま・1 回だけ呼ばれる）。
     *
     * <p>ここだけは高速版（1 回の呼び出しで全データを渡す方式）を使わず、1 項目ずつ渡す
     * 昔ながらの方式で書く。AR のメッシュ収集処理は、高速版の方式で書かれると最後の
     * 「まとめ」処理で空の頂点が 1 つ余分に追加されてしまい、頂点の数がずれるため。</p>
     */
    public void compileForAcceleratedMesh(VertexConsumer consumer, int overlay) {
        // Expand TRIANGLES -> degenerate QUADS (0,1,2,2) to match AR/entity QUADS consumer contract.
        for (int t = 0; t + 2 < vertexCount; t += 3) {
            for (int c = 0; c < 4; c++) {
                int i = t + (c < 3 ? c : 2);
                consumer.addVertex(bakedX[i], bakedY[i], bakedZ[i])
                        .setColor(1.0f, 1.0f, 1.0f, 1.0f)
                        .setUv(bakedU[i], bakedV[i])
                        .setOverlay(overlay)
                        .setLight(0)
                        .setNormal(-bakedNX[i], -bakedNY[i], -bakedNZ[i]);
            }
        }
    }

    public void compileConsumer(PoseStack.Pose pose, VertexConsumer consumer,
                                int lightmap, int overlay,
                                float red, float green, float blue, float alpha) {
        if (vertexCount == 0) return;
        loadMatrices(pose);
        final float[] p = packed();
        com.example.taczmeshloader.render.RenderStats.cpuVertices[com.example.taczmeshloader.render.RenderStats.pass()] += (vertexCount / 3) * 4;
        final int color = packArgb(alpha, red, green, blue);
        for (int t = 0; t + 2 < vertexCount; t += 3) {
            emitFast(consumer, p, t, lightmap, overlay, color);
            emitFast(consumer, p, t + 1, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
        }
    }

    public void compileConsumerDoubleSided(PoseStack.Pose pose, VertexConsumer consumer,
                                           int lightmap, int overlay,
                                           float red, float green, float blue, float alpha) {
        if (vertexCount == 0) return;
        loadMatrices(pose);
        final float[] p = packed();
        com.example.taczmeshloader.render.RenderStats.cpuVertices[com.example.taczmeshloader.render.RenderStats.pass()] += (vertexCount / 3) * 4;
        final int color = packArgb(alpha, red, green, blue);
        for (int t = 0; t + 2 < vertexCount; t += 3) {
            emitFast(consumer, p, t, lightmap, overlay, color);
            emitFast(consumer, p, t + 1, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
            emitFast(consumer, p, t + 2, lightmap, overlay, color);
            emitFast(consumer, p, t + 1, lightmap, overlay, color);
            emitFast(consumer, p, t, lightmap, overlay, color);
        }
    }

    // =========================================================================
    // 【高速化】通常描画（VertexConsumer）パス用の補助処理
    // =========================================================================

    /** 頂点 1 つ分の数値の数: 位置 3 + UV 2 + 法線 3 */
    private static final int STRIDE = 8;

    /**
     * 位置・UV・法線を 1 本の配列に並べ直したもの（メモリ上で連続するので読み出しが速い）。
     * 法線は通常描画で使う向き（反転済み）で入れてある。初回の描画時に 1 回だけ作る。
     */
    private float[] packed = null;

    protected float[] packed() {
        float[] p = packed;
        if (p == null) {
            p = new float[vertexCount * STRIDE];
            for (int i = 0, o = 0; i < vertexCount; i++, o += STRIDE) {
                p[o]     = bakedX[i];   p[o + 1] = bakedY[i];   p[o + 2] = bakedZ[i];
                p[o + 3] = bakedU[i];   p[o + 4] = bakedV[i];
                p[o + 5] = -bakedNX[i]; p[o + 6] = -bakedNY[i]; p[o + 7] = -bakedNZ[i];
            }
            packed = p;
        }
        return p;
    }

    /** 現在の描画位置の行列（位置用 12 個 + 法線用 9 個）。描画スレッド専用なので使い回す。 */
    private final float[] mat = new float[21];

    protected void loadMatrices(PoseStack.Pose pose) {
        final Matrix4f m = pose.pose();
        final Matrix3f n = pose.normal();
        final float[] t = mat;
        t[0]  = m.m00(); t[1]  = m.m01(); t[2]  = m.m02();
        t[3]  = m.m10(); t[4]  = m.m11(); t[5]  = m.m12();
        t[6]  = m.m20(); t[7]  = m.m21(); t[8]  = m.m22();
        t[9]  = m.m30(); t[10] = m.m31(); t[11] = m.m32();
        t[12] = n.m00(); t[13] = n.m01(); t[14] = n.m02();
        t[15] = n.m10(); t[16] = n.m11(); t[17] = n.m12();
        t[18] = n.m20(); t[19] = n.m21(); t[20] = n.m22();
    }

    /**
     * 頂点 1 つを書き込む。位置と法線の変換を自前で計算し、全データを 1 回の呼び出しで渡す。
     * （バニラの BufferBuilder はこの呼び出し方に専用の高速処理を持っている。
     *  Iris/Oculus 使用中も通常の描画と同じく、シェーダー用の追加データが自動で付け足される）
     */
    protected void emitFast(VertexConsumer c, float[] p, int i, int light, int overlay, int color) {
        final float[] t = mat;
        final int o = i * STRIDE;
        final float x = p[o], y = p[o + 1], z = p[o + 2];
        final float nx = p[o + 5], ny = p[o + 6], nz = p[o + 7];
        float tnx = t[12] * nx + t[15] * ny + t[18] * nz;
        float tny = t[13] * nx + t[16] * ny + t[19] * nz;
        float tnz = t[14] * nx + t[17] * ny + t[20] * nz;
        // 1.21.1 のバニラ（setNormal）と同じく、拡大縮小で長さが変わった法線は長さ 1 に戻す
        float len2 = tnx * tnx + tny * tny + tnz * tnz;
        if (len2 > 1.0e-12f && Math.abs(len2 - 1.0f) > 1.0e-5f) {
            float inv = (float) (1.0 / Math.sqrt(len2));
            tnx *= inv; tny *= inv; tnz *= inv;
        }
        c.addVertex(t[0] * x + t[3] * y + t[6] * z + t[9],
                    t[1] * x + t[4] * y + t[7] * z + t[10],
                    t[2] * x + t[5] * y + t[8] * z + t[11],
                    color, p[o + 3], p[o + 4], overlay, light, tnx, tny, tnz);
    }

    public void compile(PoseStack.Pose pose, VertexConsumer consumer,
                        int lightmap, int overlay, float red, float green, float blue, float alpha) {
        compileConsumer(pose, consumer, lightmap, overlay, red, green, blue, alpha);
    }

    /**
     * 頂点を行列で変換した位置（ピクセル単位 = ブロック単位 × 16）で、範囲 bounds を広げる（TSO 互換で使用）。
     *
     * @param bounds {minX, minY, minZ, maxX, maxY, maxZ}
     */
    public void expandBounds(Matrix4f matrix, float[] bounds) {
        org.joml.Vector3f p = new org.joml.Vector3f();
        for (int i = 0; i < vertexCount; i++) {
            matrix.transformPosition(bakedX[i], bakedY[i], bakedZ[i], p);
            float x = p.x * 16.0f, y = p.y * 16.0f, z = p.z * 16.0f;
            if (x < bounds[0]) bounds[0] = x;
            if (y < bounds[1]) bounds[1] = y;
            if (z < bounds[2]) bounds[2] = z;
            if (x > bounds[3]) bounds[3] = x;
            if (y > bounds[4]) bounds[4] = y;
            if (z > bounds[5]) bounds[5] = z;
        }
    }

    // =========================================================================
    // パースユーティリティ
    // =========================================================================

    private static float[][] parse2DArrayStatic(JsonArray array, int dim) {
        if (array == null) return new float[0][0];
        float[][] result = new float[array.size()][dim];
        for (int i = 0; i < array.size(); i++) {
            JsonArray sub = array.get(i).getAsJsonArray();
            for (int j = 0; j < Math.min(dim, sub.size()); j++) result[i][j] = sub.get(j).getAsFloat();
        }
        return result;
    }

    private static int[][][] parse3DArrayStatic(JsonArray array) {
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
