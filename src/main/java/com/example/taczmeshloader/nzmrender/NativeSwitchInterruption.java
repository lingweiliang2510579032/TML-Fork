package com.example.taczmeshloader.nzmrender;

import com.example.taczmeshloader.scorpion.ScorpionState;
import java.util.UUID;

/** Accepted shot counters are ordered against the server's baseline for this exact switch. */
public final class NativeSwitchInterruption {
    public boolean observe(UUID instanceId, UUID equipToken, ScorpionState.Snapshot current) {
        return current.modeChangedRevision() > 0
                && (current.leftShots() > current.modeLeftShots()
                || current.rightShots() > current.modeRightShots());
    }
}
