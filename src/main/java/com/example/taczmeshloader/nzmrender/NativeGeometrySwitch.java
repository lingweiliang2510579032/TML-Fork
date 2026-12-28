package com.example.taczmeshloader.nzmrender;

import java.util.Objects;
import java.util.UUID;

/** Latches shell replacement inside the native switch action, including interrupted/reversed switches. */
public final class NativeGeometrySwitch {
    private UUID instance, token;
    private String skin, mode;
    private long epoch;
    private NativeModeGeometry last, before, constrainedBefore, constrainedTarget;
    private boolean committed;

    public NativeModeGeometry select(UUID instance, UUID token, String skin, String mode, long epoch,
            NativeModeGeometry target, NativePresentation.GeometrySwitch spec,
            boolean switching, float seconds, float duration) {
        if (!Objects.equals(this.instance, instance) || !Objects.equals(this.token, token)
                || !Objects.equals(this.skin, skin)) {
            this.instance = instance; this.token = token; this.skin = skin;
            last = null; before = null;
        }
        if (before == null || this.epoch != epoch || !Objects.equals(this.mode, mode)) {
            this.epoch = epoch; this.mode = mode; committed = false;
            before = last == null ? (spec == null ? target : spec.source()) : last;
            constrainedBefore = spec == null ? before : before.constrainedBy(spec.constraints());
            constrainedTarget = spec == null ? target : target.constrainedBy(spec.constraints());
        }
        // Confirmed fire, reload, expired windows and absent configuration immediately use the target.
        if (!switching || spec == null || duration <= 0) {
            committed = true; last = target; return target;
        }
        if (seconds >= duration * spec.commitFraction()) committed = true;
        last = committed ? target : before;
        return committed ? constrainedTarget : constrainedBefore;
    }
}
