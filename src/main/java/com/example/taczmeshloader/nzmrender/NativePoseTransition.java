package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.scorpion.ScorpionState;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Smoothly bridges interrupted switches (100 ms) and single-side reload entries/interrupts (70 ms),
 * scoping single-side reload bridges strictly to the reloading side so the other side keeps live fire recoil.
 */
public final class NativePoseTransition {
    private static final float SWITCH_BRIDGE_MS = 100f;
    private static final float RELOAD_BRIDGE_MS = 70f;
    private static final float INSPECT_EXIT_BRIDGE_MS = 220f;
    private static final float PUT_AWAY_BRIDGE_MS = 90f;
    private static final float WALK_BRIDGE_MS = 130f;
    private static final float SPRINT_BRIDGE_MS = 180f;

    public record Frame(Map<String, Map<String, NativeSkeletalMesh.BonePose>> poses, float handWeight) {}

    private UUID instance, token;
    private String skin, mode, action;
    private long epoch, startedAt;
    private boolean wasSwitching;
    private float progress;
    private float activeDurationMs = SWITCH_BRIDGE_MS;
    private ScorpionState.Side scopedSide;
    private Frame last, from;
    private final Frame outScratch = new Frame(new HashMap<>(), 0f);
    private final Quaternionf slerpScratch = new Quaternionf();

    public Frame select(UUID instance, UUID token, String skin, String mode, long epoch,
                        String action, boolean switching, boolean interrupted, long now, Frame target) {
        if (!Float.isFinite(target.handWeight()) || target.handWeight() < 0 || target.handWeight() > 1) {
            throw new IllegalArgumentException("Invalid NZM pose transition hand weight");
        }
        if (!Objects.equals(this.instance, instance) || !Objects.equals(this.token, token)
                || !Objects.equals(this.skin, skin)) {
            last = from = null;
            wasSwitching = false;
            scopedSide = null;
        }
        boolean reversed = wasSwitching && (this.epoch != epoch || !Objects.equals(this.mode, mode));
        boolean cut = wasSwitching && !switching && interrupted;
        boolean inspectExit = "inspect".equals(this.action) && !"inspect".equals(action);
        boolean redirected = from != null && !Objects.equals(this.action, action);
        boolean weightJump = last != null && !Objects.equals(this.action, action)
                && Math.abs(last.handWeight() - target.handWeight()) > 0.02f;

        boolean putAwayEntry = "put_away".equals(action) && !"put_away".equals(this.action)
                && this.action != null && !"idle".equals(this.action);
        boolean locomotionChange = last != null && this.action != null && !Objects.equals(this.action, action)
                && ("walk".equals(this.action) || "walk".equals(action)
                || "sprint".equals(this.action) || "sprint".equals(action));
        ScorpionState.Side singleSideChange = detectSingleSideReloadChange(this.action, action);
        if (last != null && (reversed || cut || putAwayEntry || inspectExit || redirected || singleSideChange != null || weightJump || locomotionChange)) {
            from = copyFrame(last, from);
            startedAt = now;
            progress = 0f;
            if (putAwayEntry) {
                activeDurationMs = PUT_AWAY_BRIDGE_MS;
                scopedSide = null;
            } else if (reversed || cut) {
                activeDurationMs = SWITCH_BRIDGE_MS;
                scopedSide = null;
            } else if (inspectExit) {
                activeDurationMs = INSPECT_EXIT_BRIDGE_MS;
                scopedSide = null;
            } else if (singleSideChange != null) {
                activeDurationMs = RELOAD_BRIDGE_MS;
                scopedSide = singleSideChange;
            } else if ("sprint".equals(this.action) || "sprint".equals(action)) {
                activeDurationMs = SPRINT_BRIDGE_MS;
                scopedSide = null;
            } else if ("walk".equals(this.action) || "walk".equals(action)) {
                activeDurationMs = WALK_BRIDGE_MS;
                scopedSide = null;
            } else {
                activeDurationMs = SWITCH_BRIDGE_MS;
                scopedSide = null;
            }
        }
        this.instance = instance;
        this.token = token;
        this.skin = skin;
        this.mode = mode;
        this.epoch = epoch;
        this.action = action;
        wasSwitching = switching;

        if (from == null) {
            last = copyFrame(target, last);
            return last;
        }
        float duration = Math.max(1f, activeDurationMs);
        progress = Math.max(progress, Math.max(0f, Math.min(1f, (now - startedAt) / duration)));
        if (progress >= 1f) {
            from = null;
            scopedSide = null;
            last = copyFrame(target, last);
            return last;
        }
        float weight = progress * progress * (3f - 2f * progress);
        Map<String, Map<String, NativeSkeletalMesh.BonePose>> outMap = outScratch.poses();
        for (var entry : target.poses().entrySet()) {
            String rig = entry.getKey();
            Map<String, NativeSkeletalMesh.BonePose> toRig = entry.getValue();
            Map<String, NativeSkeletalMesh.BonePose> fromRig = from.poses().get(rig);
            Map<String, NativeSkeletalMesh.BonePose> dstRig = outMap.computeIfAbsent(rig, k -> new HashMap<>());
            if (fromRig == null || !fromRig.keySet().equals(toRig.keySet())) {
                copyRigInto(toRig, dstRig);
                continue;
            }
            if (scopedSide != null) {
                boolean skipRig = (scopedSide == ScorpionState.Side.LEFT && "right_weapon".equals(rig))
                        || (scopedSide == ScorpionState.Side.RIGHT && "left_weapon".equals(rig));
                if (skipRig) {
                    copyRigInto(toRig, dstRig);
                    continue;
                }
            }
            blendInto(fromRig, toRig, weight, "arms".equals(rig) ? scopedSide : null, dstRig, slerpScratch);
        }
        float blendedHand = scopedSide != null
                ? target.handWeight()
                : from.handWeight() + (target.handWeight() - from.handWeight()) * weight;
        Frame blended = new Frame(outMap, blendedHand);
        last = copyFrame(blended, last);
        return last;
    }

    private static ScorpionState.Side detectSingleSideReloadChange(String prev, String next) {
        if (prev == null || Objects.equals(prev, next)) return null;
        boolean prevLeft = "reload_LEFT".equals(prev);
        boolean nextLeft = "reload_LEFT".equals(next);
        boolean prevRight = "reload_RIGHT".equals(prev);
        boolean nextRight = "reload_RIGHT".equals(next);
        if (prevLeft ^ nextLeft) return ScorpionState.Side.LEFT;
        if (prevRight ^ nextRight) return ScorpionState.Side.RIGHT;
        return null;
    }

    private static Frame copyFrame(Frame src, Frame reuse) {
        Map<String, Map<String, NativeSkeletalMesh.BonePose>> map = reuse != null ? reuse.poses() : new HashMap<>();
        for (var entry : src.poses().entrySet()) {
            Map<String, NativeSkeletalMesh.BonePose> dstRig = map.computeIfAbsent(entry.getKey(), k -> new HashMap<>());
            copyRigInto(entry.getValue(), dstRig);
        }
        return new Frame(map, src.handWeight());
    }

    private static void copyRigInto(Map<String, NativeSkeletalMesh.BonePose> src,
                                    Map<String, NativeSkeletalMesh.BonePose> dst) {
        if (dst.size() != src.size() || !dst.keySet().equals(src.keySet())) {
            dst.clear();
        }
        for (var e : src.entrySet()) {
            NativeSkeletalMesh.BonePose s = e.getValue();
            NativeSkeletalMesh.BonePose existing = dst.get(e.getKey());
            if (existing == null) {
                dst.put(e.getKey(), new NativeSkeletalMesh.BonePose(
                        new Vector3f(s.position()), new Quaternionf(s.rotation()), new Vector3f(s.scale())));
            } else {
                existing.position().set(s.position());
                existing.rotation().set(s.rotation());
                existing.scale().set(s.scale());
            }
        }
    }

    private static void blendInto(Map<String, NativeSkeletalMesh.BonePose> from,
                                  Map<String, NativeSkeletalMesh.BonePose> to,
                                  float weight,
                                  ScorpionState.Side sideMask,
                                  Map<String, NativeSkeletalMesh.BonePose> dst,
                                  Quaternionf scratch) {
        if (dst.size() != to.size() || !dst.keySet().equals(to.keySet())) {
            dst.clear();
        }
        for (var e : to.entrySet()) {
            String name = e.getKey();
            NativeSkeletalMesh.BonePose b = e.getValue();
            NativeSkeletalMesh.BonePose a = from.get(name);
            boolean applyBlend = a != null && weight < 1f
                    && (sideMask == null || NativeSidePose.isSideBone(name, sideMask));
            NativeSkeletalMesh.BonePose out = dst.get(name);
            if (out == null) {
                out = new NativeSkeletalMesh.BonePose(new Vector3f(), new Quaternionf(), new Vector3f(1f));
                dst.put(name, out);
            }
            if (!applyBlend) {
                out.position().set(b.position());
                out.rotation().set(b.rotation());
                out.scale().set(b.scale());
            } else if (weight <= 0f) {
                out.position().set(a.position());
                out.rotation().set(a.rotation());
                out.scale().set(a.scale());
            } else {
                out.position().set(a.position()).lerp(b.position(), weight);
                out.rotation().set(a.rotation()).normalize()
                        .slerp(scratch.set(b.rotation()).normalize(), weight).normalize();
                out.scale().set(a.scale()).lerp(b.scale(), weight);
            }
        }
    }

    static Map<String, NativeSkeletalMesh.BonePose> blend(Map<String, NativeSkeletalMesh.BonePose> from,
                                                          Map<String, NativeSkeletalMesh.BonePose> to, float weight) {
        if (!Float.isFinite(weight)) throw new IllegalArgumentException("Non-finite NZM transition blend");
        if (!from.keySet().equals(to.keySet())) throw new IllegalArgumentException("NZM transition skeleton mismatch");
        Map<String, NativeSkeletalMesh.BonePose> result = new HashMap<>();
        blendInto(from, to, weight, null, result, new Quaternionf());
        return result;
    }
}
