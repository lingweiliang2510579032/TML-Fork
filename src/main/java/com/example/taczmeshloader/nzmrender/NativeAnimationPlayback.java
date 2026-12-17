package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.scorpion.ScorpionState;

import java.util.Map;

/** Final per-rig playback and the source notification parameters derived from it. */
record NativeAnimationPlayback(NativePresentation.Action action, float seconds, boolean loop,
                               long startedAtMs, float msPerSourceSecond) {
    @FunctionalInterface
    interface NotificationSink {
        void animation(ScorpionState.Side side, String sourceClip, float sourceSeconds,
                       long segmentStartMs, long nowMs);
    }

    static void reportFinal(Map<String, NativeAnimationPlayback> playing, long now, NotificationSink sink) {
        for (String rig : NativePresentation.RIGS) {
            NativeAnimationPlayback playback = playing.get(rig);
            var cursor = playback.action().cursor(rig, playback.seconds(), playback.loop());
            if (cursor == null || cursor.clip().sourceClip().isEmpty()) continue;
            ScorpionState.Side side = rig.equals("arms") ? null : rig.equals("left_weapon") ? ScorpionState.Side.LEFT : ScorpionState.Side.RIGHT;
            long segmentStart = playback.startedAtMs() + Math.round(cursor.startedAtOffsetSeconds() * playback.msPerSourceSecond());
            sink.animation(side, cursor.clip().sourceClip(), cursor.seconds(), segmentStart, now);
        }
    }
}
