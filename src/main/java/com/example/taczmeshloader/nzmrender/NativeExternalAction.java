package com.example.taczmeshloader.nzmrender;

import java.util.Objects;
import java.util.UUID;

/** Stable source action clock shared by first-person and F5 presentation of the local equip. */
final class NativeExternalAction {
    private Object runner;
    private String currentAction;
    private UUID token;
    private float previous;
    private float seconds;
    private long startedAtMs;

    private UUID modeToken;
    private long lastModeRevision = Long.MIN_VALUE;
    private long lastModeChangedAtMs;
    private Object suppressedInspectRunner;
    private float suppressedInspectProgress;

    boolean observeMode(UUID equipToken, long modeRevision, long modeChangedAtMs) {
        if (!Objects.equals(modeToken, equipToken)) {
            modeToken = equipToken;
            lastModeRevision = modeRevision;
            lastModeChangedAtMs = modeChangedAtMs;
            suppressedInspectRunner = null;
            suppressedInspectProgress = 0f;
            return false;
        }
        lastModeChangedAtMs = Math.max(lastModeChangedAtMs, modeChangedAtMs);
        if (modeRevision != lastModeRevision) {
            lastModeRevision = modeRevision;
            if (runner != null && "inspect".equals(currentAction)) {
                suppressedInspectRunner = runner;
                suppressedInspectProgress = previous;
                clearActive();
                return true;
            }
            return true;
        }
        return false;
    }

    void suppressInspectRunner(Object candidateRunner, float progress) {
        if (candidateRunner == null) return;
        suppressedInspectRunner = candidateRunner;
        suppressedInspectProgress = Float.isFinite(progress) && progress >= 0f ? progress : 0f;
        if (runner == candidateRunner && "inspect".equals(currentAction)) {
            clearActive();
        }
    }

    String observe(Object runner, String name, float progress, UUID equipToken, long now) {
        return observe(runner, name, progress, equipToken, lastModeChangedAtMs, now);
    }

    String observe(Object runner, String name, float progress, UUID equipToken, long modeChangedAtMs, long now) {
        String action = name == null ? null : name.contains("inspect") ? "inspect"
                : name.contains("put_away") ? "put_away" : name.contains("draw") ? "draw" : null;
        if (action == null || runner == null || !Float.isFinite(progress)) return null;
        if (progress < 0f) {
            if ("put_away".equals(action)) {
                // TaCZ put_away sets progress to (maxEnd - put_away_time); when put_away_time exceeds the host clip
                // length, progress starts negative and advances smoothly toward maxEnd.
                progress = 0f;
            } else {
                return null;
            }
        }

        if ("inspect".equals(action)) {
            if (runner == suppressedInspectRunner) {
                if (progress + 0.05f >= suppressedInspectProgress) {
                    suppressedInspectProgress = progress;
                    if (this.runner == runner) clearActive();
                    return null;
                }
                // Same runner restarted from 0 on a fresh H press
                suppressedInspectRunner = null;
                suppressedInspectProgress = 0f;
            }
            long impliedStartMs = (this.runner == runner && Objects.equals(token, equipToken) && progress + 0.05f >= previous)
                    ? this.startedAtMs
                    : (now - Math.round(progress * 1000f));
            if (modeChangedAtMs > 0L && Objects.equals(modeToken, equipToken) && impliedStartMs < modeChangedAtMs - 60L) {
                suppressedInspectRunner = runner;
                suppressedInspectProgress = progress;
                if (this.runner == runner) clearActive();
                return null;
            }
            // Genuine new inspect runner started after mode switch
            suppressedInspectRunner = null;
            suppressedInspectProgress = 0f;
        }

        if (this.runner != runner || !Objects.equals(token, equipToken) || progress + 0.05f < previous) {
            startedAtMs = now - Math.round(progress * 1000);
            this.runner = runner;
            token = equipToken;
        }
        currentAction = action;
        previous = seconds = progress;
        return action;
    }

    float seconds() { return seconds; }
    long startedAtMs() { return startedAtMs; }

    void clearActive() {
        runner = null;
        currentAction = null;
        previous = seconds = 0;
        startedAtMs = 0;
    }

    void clear() {
        clearActive();
        token = null;
        modeToken = null;
        lastModeRevision = Long.MIN_VALUE;
        lastModeChangedAtMs = 0L;
        suppressedInspectRunner = null;
        suppressedInspectProgress = 0f;
    }
}
