package com.example.taczmeshloader.core;

import com.example.taczmeshloader.animation.SocketPoseProvider;
import com.example.taczmeshloader.api.IPolyMeshBone;
import com.example.taczmeshloader.render.GunSurfacePlan;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

import javax.annotation.Nullable;
import java.util.*;

/**
 * Valve-Source style single-pass skeleton pose evaluator & cache for {@link PolyMeshModel}.
 *
 * <p>Assigns compact topological (parent-first DFS) integer IDs to every bone once at load time,
 * preallocates flat {@code Matrix4f[]}, {@code Matrix3f[]}, and {@code boolean[]} buffers, and
 * evaluates the entire visible + FX-anchor hierarchy in ONE pass without {@code PoseStack.pushPose()}
 * or per-frame collection allocations.</p>
 *
 * <p>Subsequent render sub-passes on the same gun render (Translucent, BoneTexture, Starflow,
 * Emissive, GunLineFx, GunSurfacePass, Dissolve) reuse the already-evaluated matrices in
 * microseconds after verifying the base {@link PoseStack} matrix, visibility/exclusion flags,
 * and per-bone transform fingerprint.</p>
 */
public final class PolyMeshPoseCache {

    @FunctionalInterface
    public interface FxTraceCallback {
        void trace(int boneId, String boneName, String phase);
    }

    private final int boneCount;
    private final IPolyMeshBone[] bones;
    private final String[] names;
    private final int[] parentIds;
    private final int[] subtreeEnd;
    private final PolyMesh[][] boneMeshes;
    private final Map<String, Integer> nameToId;
    private final Map<String, int[]> allIdsByName;

    // Static per-bone properties
    @Nullable
    private final GunSurfacePlan gunSurfacePlan;
    private final boolean[] inMeshAncestor;
    private final boolean[] isTranslucent;
    private final boolean[] isIlluminated;
    private final boolean[] isStarflow;
    private final boolean[] isInspectHide;
    private final boolean[] hasStaticTexOverride;
    private final boolean[] hasDynamicTexOverride;
    private final boolean[] claimedBySurfacePlan;

    // Dynamic topology / exclusion masks (updated only on rare config changes)
    private final boolean[] isOcular;
    private final boolean[] isOcularRing;
    private final boolean[] isDivision;
    private final boolean[] rigExcluded;
    private final boolean[] skinHidden;
    private final boolean[] inFxCapturePath;
    private final boolean[] isCaptureTarget;
    private final int[] fxTraceBits;

    // Compact iteration lists for draw passes (only mesh-bearing bones)
    private final int[] meshBoneIds;
    private final int[] cutoutBoneIds;
    private final int[] translucentBoneIds;
    private final int[] texOverrideBoneIds;
    private int[] activeTexOverrideBoneIds;
    private Set<String> lastDynamicTexBones = Collections.emptySet();
    private final int[] starflowBoneIds;
    private final int[] surfaceBaseBoneIds;
    private final int[] relevantBoneIds;

    // Preallocated flat pose output buffers (Zero-GC per frame)
    private final Matrix4f[] worldPose;
    private final Matrix3f[] worldNormal;
    private final boolean[] visibleForMesh;

    // Single-entry PoseStack reused across bones without pushPose/popPose
    private final PoseStack scratchStack = new PoseStack();
    private final PoseStack.Pose scratchTop = scratchStack.last();
    private final Quaternionf scratchQuat = new Quaternionf();

    // Validity & fingerprint guards
    private final float[] fpFloats;
    private final boolean[] fpVisible;
    private final Matrix4f cachedBasePose = new Matrix4f();
    private final Matrix3f cachedBaseNormal = new Matrix3f();
    private boolean poseValid = false;
    private boolean evaluatedInCurrentPass = false;
    private boolean cachedOcularHidden = false;
    private boolean cachedOcularRingHidden = false;
    private int rigExcludeGen = 0;
    private int cachedRigExcludeGen = -1;
    private long fxPathGen = 0L;
    private long cachedFxPathGen = -1L;
    private boolean hasFxPathActive = false;

    // Preallocated scratch traversal masks (Zero-GC per frame)
    private final boolean[] tmpActiveTransform;
    private final boolean[] tmpCaptureOnly;

    // Diagnostics counters (for benchmarks/profiling)
    private long setupCount = 0L;
    private long reuseHitCount = 0L;

    public PolyMeshPoseCache(
            IPolyMeshBone root,
            Map<String, List<PolyMesh>> meshMap,
            Set<String> translucentBones,
            Set<String> illuminatedBones,
            Set<String> meshAncestorBones,
            Set<String> starflowBones,
            Set<String> inspectHideBones,
            Map<String, String> boneTextures,
            Map<String, Map<String, String>> boneTextureSkins,
            @Nullable GunSurfacePlan gunSurfacePlan
    ) {
        this.gunSurfacePlan = gunSurfacePlan;
        List<IPolyMeshBone> flatBones = new ArrayList<>();
        List<Integer> flatParents = new ArrayList<>();
        List<Integer> flatSubtreeEnd = new ArrayList<>();
        collectPreorder(root, -1, flatBones, flatParents, flatSubtreeEnd);

        this.boneCount = flatBones.size();
        this.bones = flatBones.toArray(new IPolyMeshBone[0]);
        this.names = new String[boneCount];
        this.parentIds = new int[boneCount];
        this.subtreeEnd = new int[boneCount];
        this.boneMeshes = new PolyMesh[boneCount][];
        this.nameToId = new HashMap<>(boneCount * 2);
        Map<String, List<Integer>> byName = new HashMap<>(boneCount * 2);

        this.inMeshAncestor = new boolean[boneCount];
        this.isTranslucent = new boolean[boneCount];
        this.isIlluminated = new boolean[boneCount];
        this.isStarflow = new boolean[boneCount];
        this.isInspectHide = new boolean[boneCount];
        this.hasStaticTexOverride = new boolean[boneCount];
        this.hasDynamicTexOverride = new boolean[boneCount];
        this.claimedBySurfacePlan = new boolean[boneCount];

        this.isOcular = new boolean[boneCount];
        this.isOcularRing = new boolean[boneCount];
        this.isDivision = new boolean[boneCount];
        this.rigExcluded = new boolean[boneCount];
        this.skinHidden = new boolean[boneCount];
        this.inFxCapturePath = new boolean[boneCount];
        this.isCaptureTarget = new boolean[boneCount];
        this.fxTraceBits = new int[boneCount];

        this.worldPose = new Matrix4f[boneCount];
        this.worldNormal = new Matrix3f[boneCount];
        this.visibleForMesh = new boolean[boneCount];
        this.fpFloats = new float[boneCount * 16];
        this.fpVisible = new boolean[boneCount];
        this.tmpActiveTransform = new boolean[boneCount];
        this.tmpCaptureOnly = new boolean[boneCount];

        Set<String> surfacePlanBones = Collections.emptySet();
        if (gunSurfacePlan != null && !gunSurfacePlan.materials.isEmpty()) {
            surfacePlanBones = new HashSet<>();
            for (GunSurfacePlan.Material m : gunSurfacePlan.materials) {
                if (m.bones != null) surfacePlanBones.addAll(m.bones);
            }
        }

        List<Integer> meshList = new ArrayList<>();
        List<Integer> cutoutList = new ArrayList<>();
        List<Integer> translucentList = new ArrayList<>();
        List<Integer> texOverrideList = new ArrayList<>();
        List<Integer> starflowList = new ArrayList<>();
        List<Integer> surfaceBaseList = new ArrayList<>();
        List<Integer> relevantList = new ArrayList<>();

        for (int i = 0; i < boneCount; i++) {
            IPolyMeshBone bone = this.bones[i];
            String name = bone.getName();
            if (name == null) name = "";
            this.names[i] = name;
            this.parentIds[i] = flatParents.get(i);
            this.subtreeEnd[i] = flatSubtreeEnd.get(i);
            this.worldPose[i] = new Matrix4f();
            this.worldNormal[i] = new Matrix3f();

            this.nameToId.putIfAbsent(name, i);
            byName.computeIfAbsent(name, k -> new ArrayList<>(1)).add(i);

            boolean ancestor = meshAncestorBones.contains(name);
            this.inMeshAncestor[i] = ancestor;
            if (ancestor) relevantList.add(i);

            boolean trans = translucentBones.contains(name);
            this.isTranslucent[i] = trans;
            this.isIlluminated[i] = bone.isIlluminated() || illuminatedBones.contains(name);
            boolean sf = starflowBones.contains(name);
            this.isStarflow[i] = sf;
            this.isInspectHide[i] = inspectHideBones.contains(name);

            boolean staticTex = boneTextures.containsKey(name) || boneTextureSkins.containsKey(name);
            this.hasStaticTexOverride[i] = staticTex;
            boolean surfClaim = surfacePlanBones.contains(name);
            this.claimedBySurfacePlan[i] = surfClaim;

            List<PolyMesh> meshes = meshMap.get(name);
            if (meshes != null && !meshes.isEmpty()) {
                this.boneMeshes[i] = meshes.toArray(new PolyMesh[0]);
                meshList.add(i);
                if (trans) translucentList.add(i);
                else cutoutList.add(i);
                if (staticTex || surfClaim) texOverrideList.add(i);
                if (sf) starflowList.add(i);
                if (!trans && !staticTex) surfaceBaseList.add(i);
            }
        }

        Map<String, int[]> packedByName = new HashMap<>(byName.size() * 2);
        for (Map.Entry<String, List<Integer>> e : byName.entrySet()) {
            packedByName.put(e.getKey(), toIntArray(e.getValue()));
        }
        this.allIdsByName = packedByName;

        this.meshBoneIds = toIntArray(meshList);
        this.cutoutBoneIds = toIntArray(cutoutList);
        this.translucentBoneIds = toIntArray(translucentList);
        this.texOverrideBoneIds = toIntArray(texOverrideList);
        this.activeTexOverrideBoneIds = this.texOverrideBoneIds;
        this.starflowBoneIds = toIntArray(starflowList);
        this.surfaceBaseBoneIds = toIntArray(surfaceBaseList);
        this.relevantBoneIds = toIntArray(relevantList);
    }

    private static void collectPreorder(
            IPolyMeshBone bone,
            int parentIdx,
            List<IPolyMeshBone> outBones,
            List<Integer> outParents,
            List<Integer> outSubtreeEnd
    ) {
        int myIdx = outBones.size();
        outBones.add(bone);
        outParents.add(parentIdx);
        outSubtreeEnd.add(0);
        for (IPolyMeshBone child : bone.getChildren()) {
            collectPreorder(child, myIdx, outBones, outParents, outSubtreeEnd);
        }
        outSubtreeEnd.set(myIdx, outBones.size());
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = list.get(i);
        return arr;
    }

    // =========================================================================
    // Topology & state mask updates (load-time / rare changes)
    // =========================================================================

    public void beginPosePass() {
        this.poseValid = false;
        this.evaluatedInCurrentPass = false;
    }

    public void invalidatePoseCache() {
        this.poseValid = false;
        this.evaluatedInCurrentPass = false;
    }

    public void updateScopeMasks(Set<String> ocular, Set<String> ocularRing, Set<String> division) {
        for (int i = 0; i < boneCount; i++) {
            String n = names[i];
            isOcular[i] = ocular.contains(n);
            isOcularRing[i] = ocularRing.contains(n);
            isDivision[i] = division.contains(n);
        }
        rigExcludeGen++;
        poseValid = false;
        evaluatedInCurrentPass = false;
    }

    public void updateRigExcluded(Set<String> excludedBones) {
        if (excludedBones.isEmpty()) {
            Arrays.fill(rigExcluded, false);
        } else {
            for (int i = 0; i < boneCount; i++) {
                rigExcluded[i] = excludedBones.contains(names[i]);
            }
        }
        rigExcludeGen++;
        poseValid = false;
        evaluatedInCurrentPass = false;
    }

    public void updateSkinHidden(Set<String> skinHiddenBones) {
        if (skinHiddenBones.isEmpty()) {
            Arrays.fill(skinHidden, false);
        } else {
            for (int i = 0; i < boneCount; i++) {
                skinHidden[i] = skinHiddenBones.contains(names[i]);
            }
        }
    }

    /**
     * Updates dynamic per-skin bone texture overrides (for bones that have no static base texture
     * in geo JSON, such as cross-pack addon {@code bone_textures}). Fast no-op when unchanged.
     */
    public void setDynamicTexOverrideBones(@Nullable Set<String> dynamicBones) {
        Set<String> target = (dynamicBones == null || dynamicBones.isEmpty())
                ? Collections.emptySet()
                : dynamicBones;
        if (target.equals(lastDynamicTexBones)) {
            return;
        }
        lastDynamicTexBones = target.isEmpty() ? Collections.emptySet() : Set.copyOf(target);
        if (target.isEmpty()) {
            Arrays.fill(hasDynamicTexOverride, false);
            activeTexOverrideBoneIds = texOverrideBoneIds;
            return;
        }
        List<Integer> list = new ArrayList<>(texOverrideBoneIds.length + target.size());
        for (int i = 0; i < boneCount; i++) {
            boolean dyn = target.contains(names[i]);
            hasDynamicTexOverride[i] = dyn;
            if (boneMeshes[i] != null && (hasStaticTexOverride[i] || dyn || claimedBySurfacePlan[i])) {
                list.add(i);
            }
        }
        activeTexOverrideBoneIds = toIntArray(list);
    }

    public void updateFxCapturePath(Set<String> fxPath, @Nullable SocketPoseProvider provider) {
        if (fxPath.isEmpty()) {
            Arrays.fill(inFxCapturePath, false);
            Arrays.fill(isCaptureTarget, false);
            hasFxPathActive = false;
        } else {
            for (int i = 0; i < boneCount; i++) {
                String n = names[i];
                inFxCapturePath[i] = fxPath.contains(n);
                isCaptureTarget[i] = provider != null && provider.isCaptureBone(n);
            }
            hasFxPathActive = true;
        }
        fxPathGen++;
        poseValid = false;
        evaluatedInCurrentPass = false;
    }

    // =========================================================================
    // Valve SetupBones Single-Pass Evaluation & Fingerprint Guard
    // =========================================================================

    /**
     * Ensures {@code worldPose}, {@code worldNormal}, and {@code visibleForMesh} are up to date
     * for {@code ps.last()}. Returns {@code true} if bones were evaluated (cache miss),
     * or {@code false} if the cached pose was reused (cache hit).
     */
    public boolean ensureSetup(
            PoseStack ps,
            @Nullable SocketPoseProvider sockets,
            boolean ocularBonesHidden,
            boolean ocularRingBonesHidden,
            @Nullable FxTraceCallback tracer
    ) {
        PoseStack.Pose base = ps.last();
        Matrix4f baseMat = base.pose();
        Matrix3f baseNorm = base.normal();

        if (poseValid
                && cachedOcularHidden == ocularBonesHidden
                && cachedOcularRingHidden == ocularRingBonesHidden
                && cachedRigExcludeGen == rigExcludeGen
                && cachedFxPathGen == fxPathGen
                && matrix4Equals(cachedBasePose, baseMat)
                && matrix3Equals(cachedBaseNormal, baseNorm)
                && (evaluatedInCurrentPass || matchesFingerprint())) {
            if (sockets != null && hasFxPathActive) {
                for (int i = 0; i < boneCount; i++) {
                    if (isCaptureTarget[i] && tmpActiveTransform[i]) {
                        sockets.captureBone(names[i], worldPose[i]);
                    }
                }
            }
            reuseHitCount++;
            return false;
        }

        setupBones(ps, sockets, ocularBonesHidden, ocularRingBonesHidden, tracer);
        return true;
    }

    /**
     * Evaluates the entire visible + FX-capture bone hierarchy in one topological pass.
     * Zero heap allocations from PoseStack or collections.
     */
    public void setupBones(
            PoseStack ps,
            @Nullable SocketPoseProvider sockets,
            boolean ocularBonesHidden,
            boolean ocularRingBonesHidden,
            @Nullable FxTraceCallback tracer
    ) {
        setupCount++;
        PoseStack.Pose base = ps.last();
        Matrix4f baseMat = base.pose();
        Matrix3f baseNorm = base.normal();

        cachedBasePose.set(baseMat);
        cachedBaseNormal.set(baseNorm);
        cachedOcularHidden = ocularBonesHidden;
        cachedOcularRingHidden = ocularRingBonesHidden;
        cachedRigExcludeGen = rigExcludeGen;
        cachedFxPathGen = fxPathGen;

        Arrays.fill(visibleForMesh, false);
        setupBonesInternal(baseMat, baseNorm, sockets, ocularBonesHidden, ocularRingBonesHidden, tracer);
    }

    private void setupBonesInternal(
            Matrix4f baseMat,
            Matrix3f baseNorm,
            @Nullable SocketPoseProvider sockets,
            boolean ocularBonesHidden,
            boolean ocularRingBonesHidden,
            @Nullable FxTraceCallback tracer
    ) {
        boolean[] activeTransform = tmpActiveTransform;
        boolean[] captureOnly = tmpCaptureOnly;
        Arrays.fill(activeTransform, false);
        Arrays.fill(captureOnly, false);

        boolean hasFxPath = hasFxPathActive;
        for (int i = 0; i < boneCount; ) {
            int p = parentIds[i];
            boolean parentCaptureOnly = p >= 0 && captureOnly[p];
            boolean parentActive = p < 0 || activeTransform[p];
            if (!parentActive) {
                i = subtreeEnd[i];
                continue;
            }

            IPolyMeshBone bone = bones[i];
            boolean vis = bone.isVisible();
            float px = bone.getPivotX();
            float py = bone.getPivotY();
            float pz = bone.getPivotZ();
            float rx = bone.getRotX();
            float ry = bone.getRotY();
            float rz = bone.getRotZ();
            float sx = bone.getScaleX();
            float sy = bone.getScaleY();
            float sz = bone.getScaleZ();
            float ox = bone.getOffsetX();
            float oy = bone.getOffsetY();
            float oz = bone.getOffsetZ();
            Quaternionfc addQ = bone.getAdditionalQuaternion();
            float qx = addQ == null ? 0f : addQ.x();
            float qy = addQ == null ? 0f : addQ.y();
            float qz = addQ == null ? 0f : addQ.z();
            float qw = addQ == null ? 1f : addQ.w();

            fpVisible[i] = vis;
            int off = i << 4;
            fpFloats[off] = px;
            fpFloats[off + 1] = py;
            fpFloats[off + 2] = pz;
            fpFloats[off + 3] = rx;
            fpFloats[off + 4] = ry;
            fpFloats[off + 5] = rz;
            fpFloats[off + 6] = sx;
            fpFloats[off + 7] = sy;
            fpFloats[off + 8] = sz;
            fpFloats[off + 9] = ox;
            fpFloats[off + 10] = oy;
            fpFloats[off + 11] = oz;
            fpFloats[off + 12] = qx;
            fpFloats[off + 13] = qy;
            fpFloats[off + 14] = qz;
            fpFloats[off + 15] = qw;

            boolean onFxPath = hasFxPath && inFxCapturePath[i];

            if (parentCaptureOnly) {
                if (!onFxPath || isScaleZero(sx, sy, sz)) {
                    i = subtreeEnd[i];
                    continue;
                }
            } else {
                if (tracer != null && onFxPath) {
                    tracer.trace(i, names[i], vis ? "进入" : "不可见");
                }
                if (!vis) {
                    if (!onFxPath || isScaleZero(sx, sy, sz)) {
                        i = subtreeEnd[i];
                        continue;
                    }
                    if (tracer != null) {
                        tracer.trace(i, names[i], "不可见但仅捕获");
                    }
                } else {
                    if (isScaleZero(sx, sy, sz)) {
                        i = subtreeEnd[i];
                        continue;
                    }
                    if (!inMeshAncestor[i] && !onFxPath) {
                        if (tracer != null && onFxPath) {
                            tracer.trace(i, names[i], "因不在网格/锚点路径被剪");
                        }
                        i = subtreeEnd[i];
                        continue;
                    }
                    if ((ocularBonesHidden && isOcular[i])
                            || (ocularRingBonesHidden && isOcularRing[i])
                            || isDivision[i]) {
                        i = subtreeEnd[i];
                        continue;
                    }
                    if (rigExcluded[i]) {
                        if (tracer != null && onFxPath) {
                            tracer.trace(i, names[i], "因 rig 排除被剪");
                        }
                        i = subtreeEnd[i];
                        continue;
                    }
                }
            }

            Matrix4f parentMat = p < 0 ? baseMat : worldPose[p];
            Matrix3f parentNorm = p < 0 ? baseNorm : worldNormal[p];
            scratchTop.pose().set(parentMat);
            scratchTop.normal().set(parentNorm);

            float preScaleSq = maxAxisLengthSq(scratchTop.pose());
            bone.applyTransformZeroAlloc(scratchStack, scratchQuat);
            if (isMatrixScaleZero(scratchTop.pose(), preScaleSq)) {
                i = subtreeEnd[i];
                continue;
            }

            worldPose[i].set(scratchTop.pose());
            worldNormal[i].set(scratchTop.normal());
            activeTransform[i] = true;

            boolean isCaptureOnlyNode = parentCaptureOnly || !vis;
            captureOnly[i] = isCaptureOnlyNode;
            visibleForMesh[i] = !isCaptureOnlyNode;

            if (isCaptureTarget[i] && sockets != null) {
                sockets.captureBone(names[i], worldPose[i]);
            }

            i++;
        }

        // Also snapshot remaining relevant bones' fingerprints that weren't visited if pruned
        // (Actually pruned parents already have their fingerprint recorded before pruning!
        // Any unvisited child cannot affect output unless its pruned parent's state changes,
        // which WILL fail matchesFingerprint() on the parent!)
        poseValid = true;
        evaluatedInCurrentPass = true;
    }

    private boolean matchesFingerprint() {
        if (!hasFxPathActive) {
            int[] rel = relevantBoneIds;
            for (int k = 0; k < rel.length; k++) {
                int i = rel[k];
                int p = parentIds[i];
                if (p >= 0 && !tmpActiveTransform[p]) continue;
                if (!boneMatchesFingerprint(i)) return false;
            }
            return true;
        }
        for (int i = 0; i < boneCount; i++) {
            if (!inMeshAncestor[i] && !inFxCapturePath[i]) continue;
            int p = parentIds[i];
            if (p >= 0 && !tmpActiveTransform[p]) continue;
            if (!boneMatchesFingerprint(i)) return false;
        }
        return true;
    }

    private boolean boneMatchesFingerprint(int i) {
        IPolyMeshBone b = bones[i];
        int off = i << 4;
        if (b.isVisible() != fpVisible[i]
                || b.getPivotX() != fpFloats[off]
                || b.getPivotY() != fpFloats[off + 1]
                || b.getPivotZ() != fpFloats[off + 2]
                || b.getRotX() != fpFloats[off + 3]
                || b.getRotY() != fpFloats[off + 4]
                || b.getRotZ() != fpFloats[off + 5]
                || b.getScaleX() != fpFloats[off + 6]
                || b.getScaleY() != fpFloats[off + 7]
                || b.getScaleZ() != fpFloats[off + 8]
                || b.getOffsetX() != fpFloats[off + 9]
                || b.getOffsetY() != fpFloats[off + 10]
                || b.getOffsetZ() != fpFloats[off + 11]) {
            return false;
        }
        Quaternionfc q = b.getAdditionalQuaternion();
        if (q == null) {
            return fpFloats[off + 12] == 0f && fpFloats[off + 13] == 0f
                    && fpFloats[off + 14] == 0f && fpFloats[off + 15] == 1f;
        }
        return q.x() == fpFloats[off + 12] && q.y() == fpFloats[off + 13]
                && q.z() == fpFloats[off + 14] && q.w() == fpFloats[off + 15];
    }

    private static boolean isScaleZero(float sx, float sy, float sz) {
        return Math.abs(sx) <= 1e-4f || Math.abs(sy) <= 1e-4f || Math.abs(sz) <= 1e-4f;
    }

    private static float maxAxisLengthSq(Matrix4f m) {
        float c0 = m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02();
        float c1 = m.m10() * m.m10() + m.m11() * m.m11() + m.m12() * m.m12();
        float c2 = m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22();
        return Math.max(c0, Math.max(c1, c2));
    }

    private static boolean isMatrixScaleZero(Matrix4f m, float preScaleSq) {
        float threshold = (Float.isFinite(preScaleSq) && preScaleSq > 1e-12f)
                ? preScaleSq * 1e-8f
                : 1e-8f;
        float c0 = m.m00() * m.m00() + m.m01() * m.m01() + m.m02() * m.m02();
        if (c0 <= threshold) return true;
        float c1 = m.m10() * m.m10() + m.m11() * m.m11() + m.m12() * m.m12();
        if (c1 <= threshold) return true;
        float c2 = m.m20() * m.m20() + m.m21() * m.m21() + m.m22() * m.m22();
        return c2 <= threshold;
    }

    private static boolean matrix4Equals(Matrix4f a, Matrix4f b) {
        return a.m00() == b.m00() && a.m01() == b.m01() && a.m02() == b.m02() && a.m03() == b.m03()
                && a.m10() == b.m10() && a.m11() == b.m11() && a.m12() == b.m12() && a.m13() == b.m13()
                && a.m20() == b.m20() && a.m21() == b.m21() && a.m22() == b.m22() && a.m23() == b.m23()
                && a.m30() == b.m30() && a.m31() == b.m31() && a.m32() == b.m32() && a.m33() == b.m33();
    }

    private static boolean matrix3Equals(Matrix3f a, Matrix3f b) {
        return a.m00() == b.m00() && a.m01() == b.m01() && a.m02() == b.m02()
                && a.m10() == b.m10() && a.m11() == b.m11() && a.m12() == b.m12()
                && a.m20() == b.m20() && a.m21() == b.m21() && a.m22() == b.m22();
    }

    // =========================================================================
    // Flat accessors
    // =========================================================================

    public int boneCount() { return boneCount; }
    public IPolyMeshBone bone(int id) { return bones[id]; }
    public String name(int id) { return names[id]; }
    @Nullable public PolyMesh[] meshes(int id) { return boneMeshes[id]; }
    public Matrix4f worldPose(int id) { return worldPose[id]; }
    public Matrix3f worldNormal(int id) { return worldNormal[id]; }
    public boolean isVisibleForMesh(int id) { return visibleForMesh[id]; }
    public boolean isIlluminated(int id) { return isIlluminated[id]; }
    public boolean isSkinHidden(int id) { return skinHidden[id]; }
    public boolean isInspectHide(int id) { return isInspectHide[id]; }
    public boolean isTranslucent(int id) { return isTranslucent[id]; }
    public boolean isStarflow(int id) { return isStarflow[id]; }
    public boolean hasStaticTexOverride(int id) { return hasStaticTexOverride[id] || hasDynamicTexOverride[id]; }
    public boolean claimedBySurfacePlan(int id) { return claimedBySurfacePlan[id]; }
    public boolean hasTextureOverride(int id) {
        return hasStaticTexOverride[id]
                || hasDynamicTexOverride[id]
                || (gunSurfacePlan != null && gunSurfacePlan.active && claimedBySurfacePlan[id]);
    }
    public boolean hasFxPath() { return hasFxPathActive; }

    public int[] meshBoneIds() { return meshBoneIds; }
    public int[] cutoutBoneIds() { return cutoutBoneIds; }
    public int[] translucentBoneIds() { return translucentBoneIds; }
    public int[] texOverrideBoneIds() { return activeTexOverrideBoneIds; }
    public int[] starflowBoneIds() { return starflowBoneIds; }
    public int[] surfaceBaseBoneIds() { return surfaceBaseBoneIds; }
    public int[] relevantBoneIds() { return relevantBoneIds; }

    public int boneId(String name) {
        Integer id = nameToId.get(name);
        return id == null ? -1 : id;
    }

    @Nullable
    public int[] boneIds(String name) {
        return allIdsByName.get(name);
    }

    public int fxTraceBits(int id) { return fxTraceBits[id]; }
    public void markFxTraceBit(int id, int bit) { fxTraceBits[id] |= bit; }

    public long getSetupCount() { return setupCount; }
    public long getReuseHitCount() { return reuseHitCount; }
}
