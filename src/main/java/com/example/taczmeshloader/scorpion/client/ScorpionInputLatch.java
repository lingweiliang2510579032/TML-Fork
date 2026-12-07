package com.example.taczmeshloader.scorpion.client;

/** Retains a mouse press that begins and ends between client ticks. */
public final class ScorpionInputLatch {
    private int pending;

    public void press(int mask) { pending |= mask & 3; }

    public int sample(int physical) {
        int down = (physical | pending) & 3;
        pending = 0;
        return down;
    }

    public void clear() { pending = 0; }
}
