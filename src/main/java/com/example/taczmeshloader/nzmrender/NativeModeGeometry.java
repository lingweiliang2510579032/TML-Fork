package com.example.taczmeshloader.nzmrender;

import java.util.HashMap;
import java.util.Map;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** One frame uses these same posed parts for drawing, hand placement and source FX anchors. */
public final class NativeModeGeometry {
    private final Map<String, NativePresentation.Part> parts;
    private final Map<String, Map<String, NativeSkeletalMesh.BonePose>> held;

    NativeModeGeometry(Map<String, NativePresentation.Part> parts,
                       Map<String, Map<String, NativeSkeletalMesh.BonePose>> held) {
        this.parts = Map.copyOf(parts);
        Map<String, Map<String, NativeSkeletalMesh.BonePose>> owned = new HashMap<>();
        held.forEach((rig, poses) -> {
            Map<String, NativeSkeletalMesh.BonePose> copy = new HashMap<>();
            poses.forEach((name, pose) -> copy.put(name, new NativeSkeletalMesh.BonePose(
                    new Vector3f(pose.position()), new Quaternionf(pose.rotation()), new Vector3f(pose.scale()))));
            owned.put(rig, Map.copyOf(copy));
        });
        this.held = Map.copyOf(owned);
    }

    public NativePresentation.Part part(String rig) { return parts.get(rig); }

    NativeModeGeometry constrainedBy(NativeModeGeometry reference) {
        Map<String, Map<String, NativeSkeletalMesh.BonePose>> merged = new HashMap<>(held);
        reference.held.forEach((rig, overrides) -> {
            Map<String, NativeSkeletalMesh.BonePose> values = new HashMap<>(merged.getOrDefault(rig, Map.of()));
            overrides.forEach((bone, pose) -> {
                if (!part(rig).mesh().hasBone(bone))
                    throw new IllegalArgumentException("Missing NZM switch constraint bone: " + bone);
                values.put(bone, pose);
            });
            merged.put(rig, values);
        });
        return new NativeModeGeometry(parts, merged);
    }

    private Map<String, NativeSkeletalMesh.BonePose> constrained(String rig,
            Map<String, NativeSkeletalMesh.BonePose> source) {
        Map<String, NativeSkeletalMesh.BonePose> overrides = held.get(rig);
        if (overrides == null || overrides.isEmpty()) return source;
        Map<String, NativeSkeletalMesh.BonePose> result = new HashMap<>(source);
        result.putAll(overrides);
        return result;
    }

    Map<String, NativeSkeletalMesh.BonePose> resolvedPose(String rig,
            Map<String, NativeSkeletalMesh.BonePose> source,
            Map<String, NativeSkeletalMesh.BonePose> idle, float settle) {
        NativeSkeletalMesh mesh = part(rig).mesh();
        Map<String, NativeSkeletalMesh.BonePose> from = mesh.completePose(constrained(rig, source));
        if (settle <= 0) return from;
        Map<String, NativeSkeletalMesh.BonePose> to = mesh.completePose(constrained(rig, idle));
        return NativePoseTransition.blend(from, to, settle);
    }

    public void pose(String rig, Map<String, NativeSkeletalMesh.BonePose> source,
                     Map<String, NativeSkeletalMesh.BonePose> idle, float settle) {
        NativeSkeletalMesh mesh = part(rig).mesh();
        Map<String, NativeSkeletalMesh.BonePose> from = constrained(rig, source);
        if (settle > 0) mesh.poseBlended(from, constrained(rig, idle), settle);
        else mesh.pose(from);
    }

    public void poseDeferred(String rig, Map<String, NativeSkeletalMesh.BonePose> source,
                             Map<String, NativeSkeletalMesh.BonePose> idle, float settle) {
        NativeSkeletalMesh mesh = part(rig).mesh();
        Map<String, NativeSkeletalMesh.BonePose> from = constrained(rig, source);
        if (settle > 0) mesh.poseBlendedDeferred(from, constrained(rig, idle), settle);
        else mesh.poseDeferred(from);
    }

    public void poseShadow(String rig, Map<String, NativeSkeletalMesh.BonePose> source,
                           Map<String, NativeSkeletalMesh.BonePose> idle, float settle, NativeShadowFrame frame) {
        Map<String, NativeSkeletalMesh.BonePose> from=constrained(rig,source);
        frame.pose(rig,from,settle>0?constrained(rig,idle):Map.of(),settle);
    }

}
