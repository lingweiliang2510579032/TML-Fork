package com.example.taczmeshloader.nzmfx;

import java.util.Objects;
import java.util.UUID;

/** Side-isolated confirmation cursor. Does not listen to or publish generic gun-fire events. */
public final class ScorpionFxSerials {
    public static final int LEFT = 1;
    public static final int RIGHT = 2;
    private UUID instance, token;
    private int slot;
    private long left, right, coalesced;

    /** First binding, identity changes and serial rollback establish a baseline without replay. */
    public int observe(UUID instanceId, UUID equipToken, int selectedSlot, long leftSerial, long rightSerial) {
        if (instanceId == null || equipToken == null || leftSerial < 0 || rightSerial < 0) {
            reset();
            return 0;
        }
        if (!Objects.equals(instance, instanceId) || !Objects.equals(token, equipToken)
                || slot != selectedSlot || leftSerial < left || rightSerial < right) {
            instance = instanceId; token = equipToken; slot = selectedSlot;
            left = leftSerial; right = rightSerial;
            return 0;
        }
        int mask = 0;
        if (leftSerial > left) {
            mask |= LEFT;
            coalesced += leftSerial - left - 1;
        }
        if (rightSerial > right) {
            mask |= RIGHT;
            coalesced += rightSerial - right - 1;
        }
        left = leftSerial; right = rightSerial;
        return mask;
    }

    /** Older per-shot timestamps do not exist in a snapshot; do not synthesize catch-up volleys. */
    public long coalescedShots() { return coalesced; }

    public void reset() {
        instance = token = null;
        slot = -1;
        left = right = coalesced = 0;
    }
}
