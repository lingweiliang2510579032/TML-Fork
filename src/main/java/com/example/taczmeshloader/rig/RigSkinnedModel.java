package com.example.taczmeshloader.rig;

import com.example.taczmeshloader.render.SmoothMeshRenderTypes;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * rig 真蒙皮渲染：网格顶点来自 tacz.blend 原对象，权重来自原顶点组，
 * 每帧按 rig 骨架逐骨做线性混合蒙皮（O(1) 骨索引查找、权重归一化校验、
 * 多轨混合与 crossfade，以及纯 TRIANGLES 提交）。
 */
public class RigSkinnedModel {

    private final RigPoseModel.RigPoseEvaluator evaluator = new RigPoseModel.RigPoseEvaluator();
    @Nullable private List<String> cachedBoneNames;

    public List<String> getBoneNames() {
        List<String> cached = cachedBoneNames;
        if (cached == null) {
            java.util.ArrayList<String> list = new java.util.ArrayList<>(evaluator.boneList.size());
            for (RigPoseModel.BoneState st : evaluator.boneList) {
                if (st != null && st.name != null && !st.name.isEmpty()) {
                    list.add(st.name);
                }
            }
            cached = java.util.Collections.unmodifiableList(list);
            cachedBoneNames = cached;
        }
        return cached;
    }

    private float[] restX = new float[0], restY = new float[0], restZ = new float[0];
    @Nullable private float[] restNX, restNY, restNZ;
    private float[] uvU = new float[0], uvV = new float[0];
    private int[] influenceCount = new int[0];
    private int[][] influenceBone = new int[0][];
    private float[][] influenceWeight = new float[0][];
    private float[] skinX = new float[0], skinY = new float[0], skinZ = new float[0];
    @Nullable private float[] skinNX, skinNY, skinNZ;

    public void load(ResourceLocation meshLocation, ResourceLocation rigLocation) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        JsonObject mesh;
        try (var reader = new InputStreamReader(
                mc.getResourceManager().getResource(meshLocation).orElseThrow().open(),
                StandardCharsets.UTF_8)) {
            mesh = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonObject rig;
        try (var reader = new InputStreamReader(
                mc.getResourceManager().getResource(rigLocation).orElseThrow().open(),
                StandardCharsets.UTF_8)) {
            rig = JsonParser.parseReader(reader).getAsJsonObject();
        }
        loadFromJson(mesh, rig);
    }

    /**
     * Loads skinned mesh and rig actions from parsed JSON objects (also usable offline in tests).
     */
    public void loadFromJson(JsonObject mesh, @Nullable JsonObject rig) {
        evaluator.actions.clear();
        evaluator.boneList.clear();
        evaluator.boneByName.clear();
        evaluator.boneIndexByName.clear();

        JsonArray names = mesh != null ? mesh.getAsJsonArray("bones") : null;
        JsonArray origins = mesh != null ? mesh.getAsJsonArray("origins") : null;
        int boneCount = names != null ? names.size() : 0;
        for (int i = 0; i < boneCount; i++) {
            String boneName = names.get(i).getAsString();
            RigPoseModel.BoneState b = evaluator.addOrGetBone(boneName);
            if (origins != null && i < origins.size() && origins.get(i).isJsonArray()) {
                JsonArray o = origins.get(i).getAsJsonArray();
                if (o.size() >= 3) {
                    b.baseX = b.px = finiteOr(o.get(0).getAsFloat(), 0f);
                    b.baseY = b.py = finiteOr(o.get(1).getAsFloat(), 0f);
                    b.baseZ = b.pz = finiteOr(o.get(2).getAsFloat(), 0f);
                }
            }
        }
        evaluator.finalizeBones();

        JsonArray verts = mesh != null ? mesh.getAsJsonArray("verts") : null;
        int n = verts != null ? verts.size() : 0;
        restX = new float[n];
        restY = new float[n];
        restZ = new float[n];
        uvU = new float[n];
        uvV = new float[n];
        influenceCount = new int[n];
        influenceBone = new int[n][];
        influenceWeight = new float[n][];
        skinX = new float[n];
        skinY = new float[n];
        skinZ = new float[n];

        boolean hasVertexNormals = n > 0 && verts.get(0).isJsonObject() && verts.get(0).getAsJsonObject().has("n");
        if (hasVertexNormals) {
            restNX = new float[n];
            restNY = new float[n];
            restNZ = new float[n];
            skinNX = new float[n];
            skinNY = new float[n];
            skinNZ = new float[n];
        } else {
            restNX = restNY = restNZ = null;
            skinNX = skinNY = skinNZ = null;
        }

        int[] tmpBoneBuf = new int[Math.max(1, Math.min(boneCount, 16))];
        float[] tmpWeightBuf = new float[Math.max(1, Math.min(boneCount, 16))];

        for (int i = 0; i < n; i++) {
            JsonObject v = verts.get(i).getAsJsonObject();
            JsonArray p = v.getAsJsonArray("p");
            if (p != null && p.size() >= 3) {
                restX[i] = finiteOr(p.get(0).getAsFloat(), 0f);
                restY[i] = finiteOr(p.get(1).getAsFloat(), 0f);
                restZ[i] = finiteOr(p.get(2).getAsFloat(), 0f);
            }
            if (hasVertexNormals) {
                JsonArray na = v.getAsJsonArray("n");
                if (na != null && na.size() >= 3) {
                    float nx = finiteOr(na.get(0).getAsFloat(), 0f);
                    float ny = finiteOr(na.get(1).getAsFloat(), 1f);
                    float nz = finiteOr(na.get(2).getAsFloat(), 0f);
                    float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                    if (len > 1e-6f) {
                        restNX[i] = nx / len;
                        restNY[i] = ny / len;
                        restNZ[i] = nz / len;
                    } else {
                        restNX[i] = 0f;
                        restNY[i] = 1f;
                        restNZ[i] = 0f;
                    }
                } else {
                    restNX[i] = 0f;
                    restNY[i] = 1f;
                    restNZ[i] = 0f;
                }
            }
            JsonArray uv = v.getAsJsonArray("uv");
            if (uv != null && uv.size() >= 2) {
                uvU[i] = finiteOr(uv.get(0).getAsFloat(), 0f);
                uvV[i] = finiteOr(uv.get(1).getAsFloat(), 0f);
            }

            JsonArray wArr = v.getAsJsonArray("w");
            int rawCnt = wArr != null ? wArr.size() : 0;
            if (rawCnt > tmpBoneBuf.length) {
                tmpBoneBuf = new int[rawCnt];
                tmpWeightBuf = new float[rawCnt];
            }
            int validCnt = 0;
            float weightSum = 0f;
            for (int j = 0; j < rawCnt; j++) {
                JsonElement infEl = wArr.get(j);
                if (infEl == null || !infEl.isJsonArray()) continue;
                JsonArray inf = infEl.getAsJsonArray();
                if (inf.size() < 2) continue;

                int boneIdx = resolveBoneIndex(inf.get(0), boneCount);
                if (boneIdx < 0 || boneIdx >= boneCount) continue;

                float rawWeight = inf.get(1).getAsFloat();
                if (!Float.isFinite(rawWeight) || rawWeight <= 0f) continue;
                float clamped = Math.min(1f, rawWeight);

                tmpBoneBuf[validCnt] = boneIdx;
                tmpWeightBuf[validCnt] = clamped;
                weightSum += clamped;
                validCnt++;
            }

            if (validCnt > 0 && weightSum > 1e-6f) {
                influenceCount[i] = validCnt;
                influenceBone[i] = new int[validCnt];
                influenceWeight[i] = new float[validCnt];
                float invSum = 1f / weightSum;
                for (int j = 0; j < validCnt; j++) {
                    influenceBone[i][j] = tmpBoneBuf[j];
                    influenceWeight[i][j] = tmpWeightBuf[j] * invSum;
                }
            } else {
                influenceCount[i] = 0;
                influenceBone[i] = new int[0];
                influenceWeight[i] = new float[0];
            }
        }

        if (rig != null) {
            evaluator.parseActions(rig.getAsJsonObject("actions"), false);
        }
        evaluator.resetUninitializedRest();
        skin();
    }

    private int resolveBoneIndex(JsonElement elem, int boneCount) {
        if (elem == null || !elem.isJsonPrimitive()) return -1;
        var prim = elem.getAsJsonPrimitive();
        if (prim.isNumber()) {
            int idx = prim.getAsInt();
            return (idx >= 0 && idx < boneCount) ? idx : -1;
        }
        if (prim.isString()) {
            Integer idx = evaluator.boneIndexByName.get(prim.getAsString());
            return idx != null ? idx : -1;
        }
        return -1;
    }

    public void setCrossfadeSeconds(float crossfadeSec) {
        evaluator.crossfadeSec = Float.isFinite(crossfadeSec) ? Math.max(0f, crossfadeSec) : 0f;
    }

    public float getCrossfadeSeconds() {
        return evaluator.crossfadeSec;
    }

    public boolean isCrossfading() {
        return evaluator.isCrossfading();
    }

    public void setIdentity() {
        evaluator.setIdentity();
        skin();
    }

    public int getBoneCount() {
        return evaluator.bones.length;
    }

    public int getVertexCount() {
        return restX.length;
    }

    @Nullable
    public RigPoseModel.BoneState getBoneState(String name) {
        return evaluator.boneByName.get(name);
    }

    public boolean copyBoneTransform(String boneName, Matrix4f dest) {
        RigPoseModel.BoneState b = evaluator.boneByName.get(boneName);
        if (b == null || dest == null) return false;
        dest.identity()
                .translate(b.px, b.py, b.pz)
                .rotate(b.quat)
                .scale(b.sx, b.sy, b.sz);
        return true;
    }

    public void update(@Nullable String actionName, float progress) {
        update(actionName, progress, evaluator.computeAutoDtSec());
    }

    public void update(@Nullable String actionName, float progress, float dtSec) {
        evaluator.updateSingle(actionName, progress, dtSec, false);
        skin();
    }

    public void updateTracks(@Nullable List<RigPoseModel.TrackLayer> layers) {
        updateTracks(layers, evaluator.computeAutoDtSec(), false);
    }

    public void updateTracks(@Nullable List<RigPoseModel.TrackLayer> layers, float dtSec, boolean forceCrossfade) {
        evaluator.updateTracks(layers, dtSec, forceCrossfade);
        skin();
    }

    private void skin() {
        RigPoseModel.BoneState[] boneArray = evaluator.bones;
        for (int b = 0; b < boneArray.length; b++) {
            boneArray[b].updateSkinMatrix();
        }

        int vertCount = restX.length;
        boolean hasVertNormals = restNX != null && skinNX != null;
        for (int i = 0; i < vertCount; i++) {
            int infCnt = influenceCount[i];
            if (infCnt <= 0 || boneArray.length == 0) {
                skinX[i] = restX[i];
                skinY[i] = restY[i];
                skinZ[i] = restZ[i];
                if (hasVertNormals) {
                    skinNX[i] = restNX[i];
                    skinNY[i] = restNY[i];
                    skinNZ[i] = restNZ[i];
                }
                continue;
            }

            float sx = 0f, sy = 0f, sz = 0f;
            float snx = 0f, sny = 0f, snz = 0f;
            float wSum = 0f;
            int[] bonesForVert = influenceBone[i];
            float[] weightsForVert = influenceWeight[i];
            float rx0 = restX[i], ry0 = restY[i], rz0 = restZ[i];
            float rnx0 = hasVertNormals ? restNX[i] : 0f;
            float rny0 = hasVertNormals ? restNY[i] : 0f;
            float rnz0 = hasVertNormals ? restNZ[i] : 0f;

            for (int j = 0; j < infCnt; j++) {
                int bIdx = bonesForVert[j];
                if (bIdx < 0 || bIdx >= boneArray.length) continue;
                float w = weightsForVert[j];
                if (w <= 0f) continue;

                RigPoseModel.BoneState b = boneArray[bIdx];
                float dx = rx0 - b.baseX;
                float dy = ry0 - b.baseY;
                float dz = rz0 - b.baseZ;
                float tx = b.r00 * dx + b.r01 * dy + b.r02 * dz + b.px;
                float ty = b.r10 * dx + b.r11 * dy + b.r12 * dz + b.py;
                float tz = b.r20 * dx + b.r21 * dy + b.r22 * dz + b.pz;
                sx += w * tx;
                sy += w * ty;
                sz += w * tz;
                if (hasVertNormals) {
                    snx += w * (b.r00 * rnx0 + b.r01 * rny0 + b.r02 * rnz0);
                    sny += w * (b.r10 * rnx0 + b.r11 * rny0 + b.r12 * rnz0);
                    snz += w * (b.r20 * rnx0 + b.r21 * rny0 + b.r22 * rnz0);
                }
                wSum += w;
            }

            if (wSum <= 1e-6f) {
                skinX[i] = rx0;
                skinY[i] = ry0;
                skinZ[i] = rz0;
                if (hasVertNormals) {
                    skinNX[i] = rnx0;
                    skinNY[i] = rny0;
                    skinNZ[i] = rnz0;
                }
            } else {
                if (Math.abs(wSum - 1f) > 1e-4f) {
                    float inv = 1f / wSum;
                    sx *= inv;
                    sy *= inv;
                    sz *= inv;
                }
                skinX[i] = sx;
                skinY[i] = sy;
                skinZ[i] = sz;
                if (hasVertNormals) {
                    float nLen = (float) Math.sqrt(snx * snx + sny * sny + snz * snz);
                    if (nLen > 1e-6f) {
                        skinNX[i] = snx / nLen;
                        skinNY[i] = sny / nLen;
                        skinNZ[i] = snz / nLen;
                    } else {
                        skinNX[i] = 0f;
                        skinNY[i] = 1f;
                        skinNZ[i] = 0f;
                    }
                }
            }
        }
    }

    /**
     * Renders using a pure {@code TRIANGLES} cutout RenderType ({@link SmoothMeshRenderTypes#cutout}).
     */
    public void render(PoseStack ps, MultiBufferSource buffer, ResourceLocation texture, int light, int overlay) {
        render(ps, buffer, SmoothMeshRenderTypes.cutout(texture), light, overlay);
    }

    /**
     * Submits skinned triangles cleanly: 3 vertices per triangle for {@code TRIANGLES} modes
     * (never emits degenerate 4th-vertex quads under triangle modes), and pads to 4 vertices
     * only if the caller explicitly supplies a {@code QUADS} RenderType.
     */
    public void render(PoseStack ps, MultiBufferSource buffer, RenderType renderType, int light, int overlay) {
        if (ps == null || buffer == null || renderType == null || skinX.length < 3) return;
        VertexConsumer consumer = buffer.getBuffer(renderType);
        Matrix4f pose = ps.last().pose();
        Matrix3f normalPose = ps.last().normal();
        boolean quadMode = renderType.mode() == VertexFormat.Mode.QUADS;
        boolean hasVertNormals = skinNX != null;

        int triLimit = (skinX.length / 3) * 3;
        for (int i = 0; i < triLimit; i += 3) {
            if (hasVertNormals) {
                emit(consumer, pose, normalPose, i, light, overlay, skinNX[i], skinNY[i], skinNZ[i]);
                emit(consumer, pose, normalPose, i + 1, light, overlay, skinNX[i + 1], skinNY[i + 1], skinNZ[i + 1]);
                emit(consumer, pose, normalPose, i + 2, light, overlay, skinNX[i + 2], skinNY[i + 2], skinNZ[i + 2]);
                if (quadMode) {
                    emit(consumer, pose, normalPose, i + 2, light, overlay, skinNX[i + 2], skinNY[i + 2], skinNZ[i + 2]);
                }
            } else {
                float ax = skinX[i], ay = skinY[i], az = skinZ[i];
                float bx = skinX[i + 1], by = skinY[i + 1], bz = skinZ[i + 1];
                float cx = skinX[i + 2], cy = skinY[i + 2], cz = skinZ[i + 2];
                float ux = bx - ax, uy = by - ay, uz = bz - az;
                float vx = cx - ax, vy = cy - ay, vz = cz - az;
                float nx = uy * vz - uz * vy;
                float ny = uz * vx - ux * vz;
                float nz = ux * vy - uy * vx;
                float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (len > 1e-6f) {
                    nx /= len;
                    ny /= len;
                    nz /= len;
                } else {
                    nx = 0f;
                    ny = 1f;
                    nz = 0f;
                }
                emit(consumer, pose, normalPose, i, light, overlay, nx, ny, nz);
                emit(consumer, pose, normalPose, i + 1, light, overlay, nx, ny, nz);
                emit(consumer, pose, normalPose, i + 2, light, overlay, nx, ny, nz);
                if (quadMode) {
                    emit(consumer, pose, normalPose, i + 2, light, overlay, nx, ny, nz);
                }
            }
        }
    }

    private void emit(VertexConsumer consumer, Matrix4f pose, Matrix3f normalPose,
                      int i, int light, int overlay, float nx, float ny, float nz) {
        consumer.vertex(pose, skinX[i], skinY[i], skinZ[i])
                .color(1f, 1f, 1f, 1f)
                .uv(uvU[i], uvV[i])
                .overlayCoords(overlay)
                .uv2(light)
                .normal(normalPose, nx, ny, nz)
                .endVertex();
    }

    private static float finiteOr(float v, float fallback) {
        return Float.isFinite(v) ? v : fallback;
    }

    // Read-only coordinate helpers for verification & tests
    float getSkinnedX(int index) { return skinX[index]; }
    float getSkinnedY(int index) { return skinY[index]; }
    float getSkinnedZ(int index) { return skinZ[index]; }
}
