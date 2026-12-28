package com.example.taczmeshloader.rig;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.tacz.GunConfig;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

import javax.annotation.Nullable;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * rig 原生姿态驱动的 poly 渲染，支持多轨层叠混合与平滑交叉淡入淡出（crossfade）。
 *
 * 渲染树由“每根 poly 骨直接挂根”的适配器组成，不再依赖 Bedrock
 * 父链逐件换算。每帧从 rig data 数据取 q_rel + 世界位移 + 可选缩放，直接
 * 旋转/平移/缩放该骨自己的网格。
 *
 * <p>哪些骨默认隐藏、在哪个动作的哪段进度窗口隐藏/显示，全部由
 * geo extras 的 rig.parts 提供（每枪一份，代码零骨名零窗口硬编码）。</p>
 */
public class RigPoseModel {

    public static final float DEFAULT_CROSSFADE_SEC = 0.12f;

    public enum BlendMode {
        OVERRIDE,
        ADDITIVE
    }

    /**
     * Reusable descriptor for a single active animation layer passed to {@link #updateTracks}.
     */
    public static final class TrackLayer {
        public int trackIndex;
        public String actionName;
        public float progressSec;
        public float weight = 1f;
        public BlendMode blendMode = BlendMode.OVERRIDE;

        public TrackLayer() {}

        public TrackLayer(int trackIndex, String actionName, float progressSec, float weight, BlendMode blendMode) {
            set(trackIndex, actionName, progressSec, weight, blendMode);
        }

        public TrackLayer set(int trackIndex, String actionName, float progressSec, float weight, BlendMode blendMode) {
            this.trackIndex = trackIndex;
            this.actionName = actionName;
            this.progressSec = progressSec;
            this.weight = weight;
            this.blendMode = blendMode != null ? blendMode : BlendMode.OVERRIDE;
            return this;
        }
    }

    public static class BoneState {
        String name;
        int index;
        float px, py, pz;
        float baseX, baseY, baseZ;
        Quaternionf quat = new Quaternionf();
        float sx = 1f, sy = 1f, sz = 1f;
        float baseSx = 1f, baseSy = 1f, baseSz = 1f;
        boolean visible = true;
        boolean defaultHidden;

        // Current relative displacement from base
        float curDx, curDy, curDz;

        // Per-frame blended target (before crossfade)
        float tgtDx, tgtDy, tgtDz;
        final Quaternionf tgtQuat = new Quaternionf();
        float tgtSx = 1f, tgtSy = 1f, tgtSz = 1f;

        // Crossfade outgoing snapshot
        float snapDx, snapDy, snapDz;
        final Quaternionf snapQuat = new Quaternionf();
        float snapSx = 1f, snapSy = 1f, snapSz = 1f;

        // Cached 3x3 skinning matrix (rotation * scale) for RigSkinnedModel
        float r00 = 1f, r01, r02, r10, r11 = 1f, r12, r20, r21, r22 = 1f;

        public String getName() { return name; }
        public int getIndex() { return index; }
        public float getPosX() { return px; }
        public float getPosY() { return py; }
        public float getPosZ() { return pz; }
        public Quaternionf getQuat() { return quat; }
        public float getScaleX() { return sx; }
        public float getScaleY() { return sy; }
        public float getScaleZ() { return sz; }
        public boolean isVisible() { return visible; }

        void resetToRest() {
            curDx = curDy = curDz = 0f;
            px = baseX;
            py = baseY;
            pz = baseZ;
            quat.identity();
            sx = baseSx;
            sy = baseSy;
            sz = baseSz;
            visible = !defaultHidden;
        }

        void resetTargetToRest() {
            tgtDx = tgtDy = tgtDz = 0f;
            tgtQuat.identity();
            tgtSx = baseSx;
            tgtSy = baseSy;
            tgtSz = baseSz;
        }

        void snapshotCurrent() {
            snapDx = curDx;
            snapDy = curDy;
            snapDz = curDz;
            snapQuat.set(quat);
            snapSx = sx;
            snapSy = sy;
            snapSz = sz;
        }

        void applyTargetDirect() {
            curDx = tgtDx;
            curDy = tgtDy;
            curDz = tgtDz;
            quat.set(tgtQuat);
            sx = tgtSx;
            sy = tgtSy;
            sz = tgtSz;
            syncWorldPos();
        }

        void applyCrossfade(float alpha) {
            curDx = snapDx + (tgtDx - snapDx) * alpha;
            curDy = snapDy + (tgtDy - snapDy) * alpha;
            curDz = snapDz + (tgtDz - snapDz) * alpha;
            quat.set(snapQuat).slerp(tgtQuat, alpha);
            RigPoseEvaluator.normalizeSafe(quat);
            sx = snapSx + (tgtSx - snapSx) * alpha;
            sy = snapSy + (tgtSy - snapSy) * alpha;
            sz = snapSz + (tgtSz - snapSz) * alpha;
            syncWorldPos();
        }

        void syncWorldPos() {
            px = baseX + curDx;
            py = baseY + curDy;
            pz = baseZ + curDz;
        }

        void updateSkinMatrix() {
            float x = quat.x, y = quat.y, z = quat.z, w = quat.w;
            float xx = x * x, yy = y * y, zz = z * z;
            float xy = x * y, xz = x * z, yz = y * z;
            float wx = w * x, wy = w * y, wz = w * z;
            r00 = (1f - 2f * (yy + zz)) * sx;
            r01 = (2f * (xy - wz)) * sy;
            r02 = (2f * (xz + wy)) * sz;
            r10 = (2f * (xy + wz)) * sx;
            r11 = (1f - 2f * (xx + zz)) * sy;
            r12 = (2f * (yz - wx)) * sz;
            r20 = (2f * (xz - wy)) * sx;
            r21 = (2f * (yz + wx)) * sy;
            r22 = (1f - 2f * (xx + yy)) * sz;
        }
    }

    static final class RigTrack {
        float[] times;
        float[] px, py, pz;
        float[] qx, qy, qz, qw;
        @Nullable float[] sx, sy, sz;
    }

    static final class RigAction {
        String name;
        float[] times;
        final Map<String, RigTrack> tracksByName = new LinkedHashMap<>();
        RigTrack[] tracksByBone = new RigTrack[0];

        void bindBones(Map<String, Integer> boneIndexByName, int boneCount) {
            tracksByBone = new RigTrack[boneCount];
            for (Map.Entry<String, RigTrack> entry : tracksByName.entrySet()) {
                Integer idx = boneIndexByName.get(entry.getKey());
                if (idx != null && idx >= 0 && idx < boneCount) {
                    tracksByBone[idx] = entry.getValue();
                }
            }
        }
    }

    /**
     * Shared zero-GC rig track parser, multi-track blender, and cross-fade evaluator
     * used by both {@link RigPoseModel} and {@link RigSkinnedModel}.
     */
    static final class RigPoseEvaluator {
        final List<BoneState> boneList = new ArrayList<>();
        BoneState[] bones = new BoneState[0];
        final Map<String, BoneState> boneByName = new HashMap<>();
        final Map<String, Integer> boneIndexByName = new HashMap<>();
        final Map<String, RigAction> actions = new HashMap<>();

        float crossfadeSec = DEFAULT_CROSSFADE_SEC;
        private float fadeDuration = 0f;
        private float fadeElapsed = 0f;
        private boolean fading = false;
        private boolean poseInitialized = false;
        private String lastSignature = "";
        private long lastUpdateNs = 0L;

        // Reusable zero-GC scratch state
        private final StringBuilder sigBuilder = new StringBuilder(64);
        private final List<TrackLayer> singleLayerScratch = new ArrayList<>(1);
        private final TrackLayer singleLayer = new TrackLayer();
        private final float[] tmpPos = new float[3];
        private final float[] tmpScale = new float[3];
        private final Quaternionf tmpQuat = new Quaternionf();
        private final Quaternionf scratchQ0 = new Quaternionf();
        private final Quaternionf scratchQ1 = new Quaternionf();
        private final Quaternionf scratchDelta = new Quaternionf();
        private final Quaternionf scratchIdentity = new Quaternionf();

        BoneState addOrGetBone(String name) {
            BoneState existing = boneByName.get(name);
            if (existing != null) return existing;
            BoneState b = new BoneState();
            b.name = name;
            b.index = boneList.size();
            boneList.add(b);
            boneByName.put(name, b);
            boneIndexByName.put(name, b.index);
            return b;
        }

        void finalizeBones() {
            bones = boneList.toArray(new BoneState[0]);
            for (RigAction action : actions.values()) {
                action.bindBones(boneIndexByName, bones.length);
            }
        }

        void parseActions(@Nullable JsonObject actionsJson, boolean registerMissingBones) {
            if (actionsJson == null) return;
            for (String actionName : actionsJson.keySet()) {
                JsonElement actionEl = actionsJson.get(actionName);
                if (actionEl == null || !actionEl.isJsonObject()) continue;
                JsonObject actionObj = actionEl.getAsJsonObject();
                RigAction action = new RigAction();
                action.name = actionName;
                action.times = toFloats(actionObj.getAsJsonArray("times"));
                JsonObject tracksObj = actionObj.getAsJsonObject("tracks");
                if (tracksObj != null) {
                    for (String boneName : tracksObj.keySet()) {
                        JsonElement trackEl = tracksObj.get(boneName);
                        if (trackEl == null || !trackEl.isJsonObject()) continue;
                        JsonObject trackObj = trackEl.getAsJsonObject();
                        BoneState state = boneByName.get(boneName);
                        if (state == null && registerMissingBones) {
                            state = addOrGetBone(boneName);
                        }
                        if (state != null && trackObj.has("pivot") && trackObj.get("pivot").isJsonArray()) {
                            JsonArray pivot = trackObj.getAsJsonArray("pivot");
                            if (pivot.size() >= 3) {
                                state.baseX = state.px = pivot.get(0).getAsFloat();
                                state.baseY = state.py = pivot.get(1).getAsFloat();
                                state.baseZ = state.pz = pivot.get(2).getAsFloat();
                            }
                        }
                        RigTrack track = new RigTrack();
                        track.times = action.times;
                        JsonArray posArr = trackObj.getAsJsonArray("pos");
                        JsonArray quatArr = trackObj.getAsJsonArray("quat");
                        JsonArray scaleArr = trackObj.getAsJsonArray("scale");
                        track.px = splitAxis(posArr, 0, 0f);
                        track.py = splitAxis(posArr, 1, 0f);
                        track.pz = splitAxis(posArr, 2, 0f);
                        track.qw = splitAxis(quatArr, 0, 1f);
                        track.qx = splitAxis(quatArr, 1, 0f);
                        track.qy = splitAxis(quatArr, 2, 0f);
                        track.qz = splitAxis(quatArr, 3, 0f);
                        if (scaleArr != null && !scaleArr.isEmpty()) {
                            float[] sx = splitAxis(scaleArr, 0, 1f);
                            float[] sy = splitAxis(scaleArr, 1, 1f);
                            float[] sz = splitAxis(scaleArr, 2, 1f);
                            if (hasNonUnitScale(sx, sy, sz)) {
                                track.sx = sx;
                                track.sy = sy;
                                track.sz = sz;
                            }
                        }
                        action.tracksByName.put(boneName, track);
                    }
                }
                actions.put(actionName, action);
            }
            finalizeBones();
        }

        void setIdentity() {
            for (int i = 0; i < bones.length; i++) {
                bones[i].resetToRest();
            }
            fading = false;
            fadeElapsed = 0f;
            fadeDuration = 0f;
            lastSignature = "";
            poseInitialized = true;
        }

        void resetUninitializedRest() {
            setIdentity();
            poseInitialized = false;
        }

        float computeAutoDtSec() {
            long now = System.nanoTime();
            float dt = lastUpdateNs == 0L ? 0f : Math.max(0f, Math.min(0.1f, (now - lastUpdateNs) / 1_000_000_000f));
            lastUpdateNs = now;
            return dt;
        }

        void updateSingle(@Nullable String actionName, float progressSec, float dtSec, boolean forceCrossfade) {
            singleLayerScratch.clear();
            if (actionName != null && !actionName.isEmpty()) {
                singleLayer.set(0, actionName, progressSec, 1f, BlendMode.OVERRIDE);
                singleLayerScratch.add(singleLayer);
            }
            updateTracks(singleLayerScratch, dtSec, forceCrossfade);
        }

        void updateTracks(@Nullable List<TrackLayer> layers, float dtSec, boolean forceCrossfade) {
            if (bones.length == 0) return;

            sigBuilder.setLength(0);
            if (layers != null) {
                for (int i = 0; i < layers.size(); i++) {
                    TrackLayer layer = layers.get(i);
                    if (layer == null || layer.actionName == null || layer.weight <= 1e-6f) continue;
                    if (!actions.containsKey(layer.actionName)) continue;
                    sigBuilder.append(layer.trackIndex)
                            .append(':')
                            .append(layer.actionName)
                            .append(':')
                            .append(layer.blendMode.ordinal())
                            .append(';');
                }
            }

            boolean sigChanged = !equalsCharSeq(sigBuilder, lastSignature);
            if (sigChanged) {
                lastSignature = sigBuilder.toString();
            }

            for (int i = 0; i < bones.length; i++) {
                bones[i].resetTargetToRest();
            }

            if (layers != null) {
                for (int l = 0; l < layers.size(); l++) {
                    TrackLayer layer = layers.get(l);
                    if (layer == null || layer.actionName == null) continue;
                    float w = Float.isFinite(layer.weight) ? Math.max(0f, Math.min(1f, layer.weight)) : 0f;
                    if (w <= 1e-6f) continue;
                    RigAction action = actions.get(layer.actionName);
                    if (action == null) continue;

                    RigTrack[] trackArray = action.tracksByBone;
                    boolean isAdditive = layer.blendMode == BlendMode.ADDITIVE;
                    for (int b = 0; b < bones.length; b++) {
                        RigTrack track = b < trackArray.length ? trackArray[b] : null;
                        if (track == null) continue;
                        evaluateTrack(track, layer.progressSec, tmpPos, tmpQuat, tmpScale);
                        BoneState bone = bones[b];
                        if (isAdditive) {
                            bone.tgtDx += tmpPos[0] * w;
                            bone.tgtDy += tmpPos[1] * w;
                            bone.tgtDz += tmpPos[2] * w;
                            if (w >= 1f - 1e-6f) {
                                bone.tgtQuat.mul(tmpQuat);
                            } else {
                                scratchDelta.set(scratchIdentity).slerp(tmpQuat, w);
                                normalizeSafe(scratchDelta);
                                bone.tgtQuat.mul(scratchDelta);
                            }
                            normalizeSafe(bone.tgtQuat);
                            bone.tgtSx *= 1f + (tmpScale[0] - 1f) * w;
                            bone.tgtSy *= 1f + (tmpScale[1] - 1f) * w;
                            bone.tgtSz *= 1f + (tmpScale[2] - 1f) * w;
                        } else {
                            if (w >= 1f - 1e-6f) {
                                bone.tgtDx = tmpPos[0];
                                bone.tgtDy = tmpPos[1];
                                bone.tgtDz = tmpPos[2];
                                bone.tgtQuat.set(tmpQuat);
                                bone.tgtSx = tmpScale[0];
                                bone.tgtSy = tmpScale[1];
                                bone.tgtSz = tmpScale[2];
                            } else {
                                bone.tgtDx += (tmpPos[0] - bone.tgtDx) * w;
                                bone.tgtDy += (tmpPos[1] - bone.tgtDy) * w;
                                bone.tgtDz += (tmpPos[2] - bone.tgtDz) * w;
                                bone.tgtQuat.slerp(tmpQuat, w);
                                normalizeSafe(bone.tgtQuat);
                                bone.tgtSx += (tmpScale[0] - bone.tgtSx) * w;
                                bone.tgtSy += (tmpScale[1] - bone.tgtSy) * w;
                                bone.tgtSz += (tmpScale[2] - bone.tgtSz) * w;
                            }
                        }
                    }
                }
            }

            if (!poseInitialized) {
                for (int i = 0; i < bones.length; i++) {
                    bones[i].applyTargetDirect();
                }
                poseInitialized = true;
                fading = false;
                return;
            }

            if ((sigChanged || forceCrossfade) && crossfadeSec > 1e-5f) {
                for (int i = 0; i < bones.length; i++) {
                    bones[i].snapshotCurrent();
                }
                fadeDuration = crossfadeSec;
                fadeElapsed = 0f;
                fading = true;
            }

            if (fading) {
                float safeDt = Float.isFinite(dtSec) && dtSec > 0f ? dtSec : 0f;
                fadeElapsed += safeDt;
                float alpha = fadeDuration <= 1e-6f ? 1f : Math.min(1f, fadeElapsed / fadeDuration);
                for (int i = 0; i < bones.length; i++) {
                    bones[i].applyCrossfade(alpha);
                }
                if (alpha >= 1f - 1e-6f) {
                    fading = false;
                }
            } else {
                for (int i = 0; i < bones.length; i++) {
                    bones[i].applyTargetDirect();
                }
            }
        }

        boolean isCrossfading() {
            return fading;
        }

        private void evaluateTrack(RigTrack track, float sec, float[] outPos, Quaternionf outQuat, float[] outScale) {
            float[] times = track.times;
            if (times == null || times.length == 0) {
                outPos[0] = outPos[1] = outPos[2] = 0f;
                outQuat.identity();
                outScale[0] = outScale[1] = outScale[2] = 1f;
                return;
            }
            int n = times.length;
            if (n == 1 || sec <= times[0]) {
                sampleFrame(track, 0, outPos, outQuat, outScale);
                return;
            }
            if (sec >= times[n - 1]) {
                sampleFrame(track, n - 1, outPos, outQuat, outScale);
                return;
            }
            int lo = 0;
            int hi = n - 1;
            while (lo + 1 < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] <= sec) lo = mid;
                else hi = mid;
            }
            float t0 = times[lo];
            float t1 = times[hi];
            float a = t1 <= t0 ? 0f : Math.max(0f, Math.min(1f, (sec - t0) / (t1 - t0)));

            outPos[0] = sampleLerp(track.px, lo, hi, a, 0f);
            outPos[1] = sampleLerp(track.py, lo, hi, a, 0f);
            outPos[2] = sampleLerp(track.pz, lo, hi, a, 0f);

            scratchQ0.set(
                    sampleAt(track.qx, lo, 0f),
                    sampleAt(track.qy, lo, 0f),
                    sampleAt(track.qz, lo, 0f),
                    sampleAt(track.qw, lo, 1f));
            scratchQ1.set(
                    sampleAt(track.qx, hi, 0f),
                    sampleAt(track.qy, hi, 0f),
                    sampleAt(track.qz, hi, 0f),
                    sampleAt(track.qw, hi, 1f));
            normalizeSafe(scratchQ0);
            normalizeSafe(scratchQ1);
            scratchQ0.slerp(scratchQ1, a, outQuat);
            normalizeSafe(outQuat);

            if (track.sx != null && track.sy != null && track.sz != null) {
                outScale[0] = sampleLerp(track.sx, lo, hi, a, 1f);
                outScale[1] = sampleLerp(track.sy, lo, hi, a, 1f);
                outScale[2] = sampleLerp(track.sz, lo, hi, a, 1f);
            } else {
                outScale[0] = outScale[1] = outScale[2] = 1f;
            }
        }

        private void sampleFrame(RigTrack track, int idx, float[] outPos, Quaternionf outQuat, float[] outScale) {
            outPos[0] = sampleAt(track.px, idx, 0f);
            outPos[1] = sampleAt(track.py, idx, 0f);
            outPos[2] = sampleAt(track.pz, idx, 0f);
            outQuat.set(
                    sampleAt(track.qx, idx, 0f),
                    sampleAt(track.qy, idx, 0f),
                    sampleAt(track.qz, idx, 0f),
                    sampleAt(track.qw, idx, 1f));
            normalizeSafe(outQuat);
            if (track.sx != null && track.sy != null && track.sz != null) {
                outScale[0] = sampleAt(track.sx, idx, 1f);
                outScale[1] = sampleAt(track.sy, idx, 1f);
                outScale[2] = sampleAt(track.sz, idx, 1f);
            } else {
                outScale[0] = outScale[1] = outScale[2] = 1f;
            }
        }

        private static float sampleAt(@Nullable float[] arr, int idx, float fallback) {
            if (arr == null || arr.length == 0) return fallback;
            return arr[Math.max(0, Math.min(idx, arr.length - 1))];
        }

        private static float sampleLerp(@Nullable float[] arr, int lo, int hi, float a, float fallback) {
            if (arr == null || arr.length == 0) return fallback;
            float v0 = arr[Math.max(0, Math.min(lo, arr.length - 1))];
            float v1 = arr[Math.max(0, Math.min(hi, arr.length - 1))];
            return v0 + (v1 - v0) * a;
        }

        static void normalizeSafe(Quaternionf q) {
            float lenSq = q.lengthSquared();
            if (!Float.isFinite(lenSq) || lenSq < 1e-12f) {
                q.identity();
            } else {
                q.normalize();
            }
        }

        private static boolean equalsCharSeq(CharSequence a, String b) {
            if (a.length() != b.length()) return false;
            for (int i = 0; i < a.length(); i++) {
                if (a.charAt(i) != b.charAt(i)) return false;
            }
            return true;
        }

        private static float[] toFloats(@Nullable JsonArray arr) {
            if (arr == null) return new float[0];
            float[] out = new float[arr.size()];
            for (int i = 0; i < arr.size(); i++) out[i] = arr.get(i).getAsFloat();
            return out;
        }

        private static float[] splitAxis(@Nullable JsonArray arr, int axis, float fallback) {
            if (arr == null || arr.isEmpty()) return new float[0];
            float[] out = new float[arr.size()];
            for (int i = 0; i < out.length; i++) {
                JsonElement el = arr.get(i);
                if (el != null && el.isJsonArray()) {
                    JsonArray row = el.getAsJsonArray();
                    out[i] = axis < row.size() ? row.get(axis).getAsFloat() : fallback;
                } else {
                    out[i] = fallback;
                }
            }
            return out;
        }

        private static boolean hasNonUnitScale(float[] sx, float[] sy, float[] sz) {
            for (int i = 0; i < sx.length; i++) {
                if (Math.abs(sx[i] - 1f) > 1e-5f || Math.abs(sy[i] - 1f) > 1e-5f || Math.abs(sz[i] - 1f) > 1e-5f) {
                    return true;
                }
            }
            return false;
        }
    }

    private final RigPoseEvaluator evaluator = new RigPoseEvaluator();
    private IPolyMeshBone root;
    private PolyMeshModel polyModel;

    private List<GunConfig.PartVisibility> parts = new ArrayList<>();
    private final Map<String, GunConfig.PartVisibility> partByBone = new HashMap<>();

    /** 由加载方传入该枪的 rig 部件规则（可空/可空列表 = 无额外显隐控制）。 */
    public void setParts(List<GunConfig.PartVisibility> parts) {
        this.parts = parts != null ? parts : new ArrayList<>();
        partByBone.clear();
        for (GunConfig.PartVisibility p : this.parts) {
            partByBone.put(p.bone, p);
        }
        applyPartDefaults();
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

    private void applyPartDefaults() {
        for (BoneState state : evaluator.boneList) {
            GunConfig.PartVisibility p = partByBone.get(state.name);
            state.defaultHidden = p != null && p.defaultHidden;
        }
    }

    public void load(ResourceLocation geoLocation, ResourceLocation rigLocation) throws Exception {
        Minecraft mc = Minecraft.getInstance();

        JsonObject rigJson;
        try (var reader = new InputStreamReader(
                mc.getResourceManager().getResource(rigLocation).orElseThrow().open(),
                StandardCharsets.UTF_8)) {
            rigJson = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonObject geoJson;
        try (var reader = new InputStreamReader(
                mc.getResourceManager().getResource(geoLocation).orElseThrow().open(),
                StandardCharsets.UTF_8)) {
            geoJson = JsonParser.parseReader(reader).getAsJsonObject();
        }

        loadFromJson(geoJson, rigJson);
    }

    /**
     * Loads pose tracks and geometry from pre-parsed JSON objects (useful for tests & reuse).
     */
    public void loadFromJson(JsonObject geoJson, JsonObject rigJson) {
        evaluator.actions.clear();
        evaluator.boneList.clear();
        evaluator.boneByName.clear();
        evaluator.boneIndexByName.clear();

        JsonObject actionsJson = rigJson != null ? rigJson.getAsJsonObject("actions") : null;
        evaluator.parseActions(actionsJson, true);
        applyPartDefaults();

        List<IPolyMeshBone> children = new ArrayList<>(evaluator.boneList.size());
        for (BoneState state : evaluator.boneList) {
            children.add(new PoseBoneAdapter(state));
        }
        root = new RootBone(children);
        polyModel = new PolyMeshModel(root, geoJson);

        // Apply optional static geo scales as default base scales if present.
        Map<String, float[]> staticScales = polyModel.getStaticScales();
        if (!staticScales.isEmpty()) {
            for (BoneState state : evaluator.boneList) {
                float[] s = staticScales.get(state.name);
                if (s != null && s.length >= 3) {
                    state.baseSx = state.sx = s[0];
                    state.baseSy = state.sy = s[1];
                    state.baseSz = state.sz = s[2];
                }
            }
        }
        evaluator.resetUninitializedRest();
    }

    public void setIdentity() {
        evaluator.setIdentity();
    }

    public void update(@Nullable String animName, float progressSec) {
        update(animName, progressSec, evaluator.computeAutoDtSec());
    }

    public void update(@Nullable String animName, float progressSec, float dtSec) {
        evaluator.updateSingle(animName, progressSec, dtSec, false);
        for (int i = 0; i < evaluator.bones.length; i++) {
            evaluator.bones[i].visible = !evaluator.bones[i].defaultHidden;
        }
        if (animName != null) {
            applyPartVisibility(animName, progressSec);
        }
    }

    public void updateTracks(@Nullable List<TrackLayer> layers) {
        updateTracks(layers, evaluator.computeAutoDtSec(), false);
    }

    public void updateTracks(@Nullable List<TrackLayer> layers, float dtSec, boolean forceCrossfade) {
        evaluator.updateTracks(layers, dtSec, forceCrossfade);
        for (int i = 0; i < evaluator.bones.length; i++) {
            evaluator.bones[i].visible = !evaluator.bones[i].defaultHidden;
        }
        applyPartVisibilityMulti(layers);
    }

    private void applyPartVisibility(String animName, float progressSec) {
        if (parts.isEmpty()) return;
        for (GunConfig.PartVisibility p : parts) {
            BoneState state = evaluator.boneByName.get(p.bone);
            if (state == null) continue;
            boolean hiddenByWindow = false;
            for (GunConfig.Window w : p.hideWindows) {
                if (w.action.equals(animName) && progressSec >= w.from && progressSec < w.to) {
                    hiddenByWindow = true;
                    break;
                }
            }
            if (hiddenByWindow) {
                state.visible = false;
                continue;
            }
            boolean shownByWindow = false;
            for (GunConfig.Window w : p.showWindows) {
                if (w.action.equals(animName) && progressSec >= w.from && progressSec < w.to) {
                    shownByWindow = true;
                    break;
                }
            }
            if (shownByWindow) {
                state.visible = true;
            } else if (p.defaultHidden) {
                state.visible = false;
            }
        }
    }

    private void applyPartVisibilityMulti(@Nullable List<TrackLayer> layers) {
        if (parts.isEmpty() || layers == null || layers.isEmpty()) return;
        for (GunConfig.PartVisibility p : parts) {
            BoneState state = evaluator.boneByName.get(p.bone);
            if (state == null) continue;
            boolean hiddenByWindow = false;
            boolean shownByWindow = false;
            for (int i = 0; i < layers.size(); i++) {
                TrackLayer layer = layers.get(i);
                if (layer == null || layer.actionName == null || layer.weight <= 1e-6f) continue;
                for (GunConfig.Window w : p.hideWindows) {
                    if (w.action.equals(layer.actionName) && layer.progressSec >= w.from && layer.progressSec < w.to) {
                        hiddenByWindow = true;
                        break;
                    }
                }
                if (hiddenByWindow) break;
                for (GunConfig.Window w : p.showWindows) {
                    if (w.action.equals(layer.actionName) && layer.progressSec >= w.from && layer.progressSec < w.to) {
                        shownByWindow = true;
                    }
                }
            }
            if (hiddenByWindow) {
                state.visible = false;
            } else if (shownByWindow) {
                state.visible = true;
            } else if (p.defaultHidden) {
                state.visible = false;
            }
        }
    }

    @Nullable
    public BoneState getBoneState(String name) {
        return evaluator.boneByName.get(name);
    }

    public List<BoneState> getBoneStates() {
        return Collections.unmodifiableList(evaluator.boneList);
    }

    public boolean hasModel() {
        return polyModel != null;
    }

    @Nullable
    public PolyMeshModel getPolyModel() {
        return polyModel;
    }

    @Nullable
    public SocketPoseProvider getSocketPoseProvider() {
        return polyModel != null ? polyModel.getSocketPoseProvider() : null;
    }

    public void render(PoseStack poseStack, MultiBufferSource buffer, ResourceLocation texture,
                       int light, int overlay, boolean useVBO) {
        if (polyModel == null) return;
        polyModel.renderCutoutOnly(poseStack, buffer, texture, light, overlay, useVBO);
    }

    private static class RootBone implements IPolyMeshBone {
        private final List<IPolyMeshBone> children;

        RootBone(List<IPolyMeshBone> children) {
            this.children = children;
        }

        @Override public String getName() { return "rig_root"; }
        @Override public float getPivotX() { return 0; }
        @Override public float getPivotY() { return 0; }
        @Override public float getPivotZ() { return 0; }
        @Override public float getRotX() { return 0; }
        @Override public float getRotY() { return 0; }
        @Override public float getRotZ() { return 0; }
        @Override public boolean isVisible() { return true; }
        @Override public void applyTransform(PoseStack poseStack) { }
        @Override public List<? extends IPolyMeshBone> getChildren() { return children; }
    }

    private static class PoseBoneAdapter implements IPolyMeshBone {
        private final BoneState state;

        PoseBoneAdapter(BoneState state) {
            this.state = state;
        }

        @Override public String getName() { return state.name; }
        @Override public float getPivotX() { return 0f; }
        @Override public float getPivotY() { return 0f; }
        @Override public float getPivotZ() { return 0f; }
        @Override public float getRotX() { return 0f; }
        @Override public float getRotY() { return 0f; }
        @Override public float getRotZ() { return 0f; }
        @Override public float getOffsetX() { return state.px; }
        @Override public float getOffsetY() { return state.py; }
        @Override public float getOffsetZ() { return state.pz; }
        @Override public Quaternionf getAdditionalQuaternion() { return state.quat; }
        @Override public float getScaleX() { return state.sx; }
        @Override public float getScaleY() { return state.sy; }
        @Override public float getScaleZ() { return state.sz; }
        @Override public boolean isVisible() { return state.visible; }
        @Override public void applyTransform(PoseStack ps) {
            ps.translate(state.px, state.py, state.pz);
            ps.mulPose(state.quat);
            if (state.sx != 1f || state.sy != 1f || state.sz != 1f) {
                ps.scale(state.sx, state.sy, state.sz);
            }
        }
        @Override public void applyTransformZeroAlloc(PoseStack ps, Quaternionf scratchQuat) {
            ps.translate(state.px, state.py, state.pz);
            ps.mulPose(state.quat);
            if (state.sx != 1f || state.sy != 1f || state.sz != 1f) {
                ps.scale(state.sx, state.sy, state.sz);
            }
        }
        @Override public List<? extends IPolyMeshBone> getChildren() {
            return Collections.emptyList();
        }
    }
}
