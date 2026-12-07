package com.example.taczmeshloader.scorpion;

/** Per-equip anti-replay gate; caller additionally binds the item identity, selected slot and equip nonce. */
public final class ScorpionRequestGate {
    private long lastSequence = -1;
    public boolean accept(long sequence, long relativeTimestamp, long baseTimestamp, long now) {
        if (sequence < 0 || sequence <= lastSequence || relativeTimestamp < 0 || baseTimestamp < 0) return false;
        long relativeNow = now - baseTimestamp;
        if (relativeTimestamp > relativeNow + 300 || relativeTimestamp < relativeNow - 1000) return false;
        lastSequence = sequence;
        return true;
    }
    public long lastSequence() { return lastSequence; }
}
