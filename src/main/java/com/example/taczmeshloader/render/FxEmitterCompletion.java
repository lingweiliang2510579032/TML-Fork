package com.example.taczmeshloader.render;
/** Native finite-loop completion is a query, never a particle kill operation. */
public final class FxEmitterCompletion {
    private FxEmitterCompletion() {}
    public static boolean complete(int loops,double elapsed,double duration,int activeParticles) {
        return loops>0 && Double.isFinite(elapsed) && Double.isFinite(duration) && duration>=0
            && elapsed>=duration*loops && activeParticles==0;
    }
    public static boolean remove(boolean killOnCompleted,int loops,double elapsed,double duration,int activeParticles) {
        return killOnCompleted&&complete(loops,elapsed,duration,activeParticles);
    }
}
