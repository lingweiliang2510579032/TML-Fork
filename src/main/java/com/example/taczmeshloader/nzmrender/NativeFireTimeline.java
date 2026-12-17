package com.example.taczmeshloader.nzmrender;

/** Visual First/Loop/End phases. Only a new authoritative shot can start a burst. */
public final class NativeFireTimeline {
    public record Frame(String suffix, float seconds, long startedAtMs) {}
    private long serial = -1, lastShot = -1, burstStart = -1, releaseAt = -1;

    public Frame sample(long shots, long shotAt, long now, long intervalMs, boolean automatic,
                        boolean local, boolean held, boolean hasAmmo, float first, float loop, float end) {
        long grace = Math.max(150, intervalMs * 3);
        if (shots < serial || shotAt < 0) clear();
        if (shots != serial) {
            if (shots > 0 && shotAt >= 0 && now >= shotAt && now - shotAt <= grace) {
                if (!automatic || burstStart < 0 || releaseAt >= 0 || shotAt - lastShot > grace) {
                    burstStart = shotAt;
                    releaseAt = -1;
                }
            }
            serial = shots;
            lastShot = shotAt;
        }
        if (burstStart < 0 || now < burstStart) return null;
        long firstEnd = burstStart + Math.round(first * 1000);
        if (now < firstEnd) return new Frame("", (now - burstStart) / 1000f, burstStart);
        boolean continuing = automatic && hasAmmo && now - lastShot <= grace && (!local || held);
        if (continuing && loop > 0) {
            releaseAt = -1;
            long cycle = (long) Math.floor((now - firstEnd) / (loop * 1000));
            long started = firstEnd + Math.round(cycle * loop * 1000);
            return new Frame("_loop", Math.max(0, now - started) / 1000f, started);
        }
        if (releaseAt < 0) {
            // Per-shot playback recovers at the source boundary even when a frame was skipped.
            long stopped = !automatic ? firstEnd : (!local || held) ? Math.min(now, lastShot + grace) : now;
            releaseAt = Math.max(firstEnd, stopped);
        }
        float t = (now - releaseAt) / 1000f;
        if (t >= 0 && t < end) return new Frame("_end", t, releaseAt);
        burstStart = -1;
        return null;
    }

    /** Consume confirmed shots hidden by reload, so cancellation cannot replay them. */
    public void suppress(long shots, long shotAt) {
        serial = shots; lastShot = shotAt; burstStart = releaseAt = -1;
    }

    public void clear() { serial = lastShot = burstStart = releaseAt = -1; }
}
