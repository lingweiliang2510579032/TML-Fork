package com.example.taczmeshloader.nzmrender;

import java.util.Objects;
import java.util.UUID;

/** Keeps wrist calibration continuous while the source rig performs a mode switch. */
public final class NativeHandSwitch {
    private UUID instance, token;
    private String skin, mode;
    private long epoch;
    private boolean known, finished;
    private float before, last, progress;

    public float select(UUID instance, UUID token, String skin, String mode, long epoch,
                        boolean switching, float seconds, float duration) {
        if (!Float.isFinite(seconds) || !Float.isFinite(duration))
            throw new IllegalArgumentException("Non-finite NZM hand switch time");
        float target = "SHOTGUN".equals(mode) ? 1 : 0;
        if (!Objects.equals(this.instance, instance) || !Objects.equals(this.token, token)
                || !Objects.equals(this.skin, skin)) {
            this.instance = instance; this.token = token; this.skin = skin;
            known = false;
        }
        if (!known || this.epoch != epoch || !Objects.equals(this.mode, mode)) {
            before = known ? last : switching ? 1 - target : target;
            this.epoch = epoch; this.mode = mode;
            known = true; finished = false; progress = 0;
        }
        // Fire/reload interruption selects a target-mode pose, so use its matching mount.
        if (!switching || duration <= 0) finished = true;
        if (finished) return last = target;
        progress = Math.max(progress, Math.max(0, Math.min(1, seconds / duration)));
        float ease = progress * progress * (3 - 2 * progress);
        last = before + (target - before) * ease;
        if (progress == 1) finished = true;
        return last;
    }
}
