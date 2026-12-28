package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.scorpion.ScorpionState;

import java.util.Map;
import java.util.function.UnaryOperator;

/** Side selection shared by idle and fire overlays; shared camera/torso bones stay live during independent reload. */
public final class NativeSidePose {
    private NativeSidePose() {}

    public static boolean blocked(ScorpionState.Target target, ScorpionState.Side side) {
        return target == ScorpionState.Target.BOTH
                || target == ScorpionState.Target.LEFT && side == ScorpionState.Side.LEFT
                || target == ScorpionState.Target.RIGHT && side == ScorpionState.Side.RIGHT;
    }

    public static boolean isSideBone(String bone, ScorpionState.Side side) {
        return side == ScorpionState.Side.LEFT
                ? bone.contains("Left") || bone.endsWith("_L")
                : bone.contains("Right") || bone.endsWith("_R");
    }

    public static boolean isSharedBone(String bone) {
        return !isSideBone(bone, ScorpionState.Side.LEFT) && !isSideBone(bone, ScorpionState.Side.RIGHT);
    }

    public static <T> void overlay(Map<String, T> target, Map<String, T> sample,
                                   ScorpionState.Side side, boolean shared, UnaryOperator<T> copy) {
        for (var e : sample.entrySet()) {
            String bone = e.getKey();
            boolean selected = isSideBone(bone, side);
            if (selected || shared && (bone.contains("Spine") || bone.equals("b_Hips"))) {
                target.put(bone, copy.apply(e.getValue()));
            }
        }
    }

    public static <T> void overlayShared(Map<String, T> target, Map<String, T> sample, UnaryOperator<T> copy) {
        for (var e : sample.entrySet()) {
            if (isSharedBone(e.getKey())) {
                target.put(e.getKey(), copy.apply(e.getValue()));
            }
        }
    }
}
