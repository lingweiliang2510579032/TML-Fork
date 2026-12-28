package com.example.taczmeshloader.render;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.function.DoubleSupplier;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Same-system actual live-particle selection; missing/empty source preserves destination birth location. */
public final class FxLocationEmitter {
    public final String sourceEmitter;
    public final boolean inheritVelocity,inheritRotation,sequential;
    public final float velocityScale,rotationScale;
    private FxLocationEmitter(JsonObject json){
        FxSpawnContract.keys(json,"source_emitter","selection","inherit_velocity","inherit_velocity_scale","inherit_rotation","inherit_rotation_scale");
        sourceEmitter=FxSpawnContract.string(json,"source_emitter");
        if(sourceEmitter.isEmpty())throw new IllegalArgumentException("LocationEmitter source_emitter must not be empty");
        String mode=FxSpawnContract.string(json,"selection");sequential="sequential".equals(mode);
        if(!sequential && !"random".equals(mode))throw new IllegalArgumentException("Unknown LocationEmitter selection");
        inheritVelocity=FxSpawnContract.bool(json,"inherit_velocity");inheritRotation=FxSpawnContract.bool(json,"inherit_rotation");
        velocityScale=FxSpawnContract.number(json,"inherit_velocity_scale");rotationScale=FxSpawnContract.number(json,"inherit_rotation_scale");
    }
    public static FxLocationEmitter parse(JsonObject json){return new FxLocationEmitter(json);}
    /** Actual initial-velocity + sampled-acceleration source used by shell emitter instances. */
    public static void snapshotMotion(Vector3f initialVelocity, FxAcceleration.State acceleration, float age,
                                      Matrix4f pose, Vector3f outOffset, Vector3f outVelocity) {
        outOffset.set(initialVelocity).mul(age); outVelocity.set(initialVelocity);
        if (acceleration != null) {
            acceleration.advance(age,pose);
            outOffset.add(acceleration.displacement);outVelocity.add(acceleration.velocity);
        }
    }
    public interface Particle {
        String systemId();String emitterName();String activationKind();double activationStart();double born();float lifetime();
    }
    public static final class State {
        private final FxLocationEmitter definition;
        private int lastSelected;
        private double activation=Double.NaN;
        public State(FxLocationEmitter definition){this.definition=definition;}
        public <T extends Particle> T select(List<T> particles,String system,String kind,double activationStart,double birth,DoubleSupplier random){
            if(Double.doubleToLongBits(activation)!=Double.doubleToLongBits(activationStart)){lastSelected=0;activation=activationStart;}
            int count=0;
            for(int i=0;i<particles.size();i++)if(eligible(particles.get(i),system,kind,activationStart,birth))count++;
            if(count==0)return null;
            int index;
            if(definition.sequential){index=++lastSelected;if(index>=count){index=0;lastSelected=0;}}
            else index=Math.max(0,Math.min(count-1,(int)(random.getAsDouble()*count)));
            for(int i=0;i<particles.size();i++){T particle=particles.get(i);if(eligible(particle,system,kind,activationStart,birth) && index--==0)return particle;}
            return null;
        }
        private boolean eligible(Particle p,String system,String kind,double activationStart,double birth){
            return system.equals(p.systemId()) && definition.sourceEmitter.equals(p.emitterName()) && kind.equals(p.activationKind())
                    && Double.doubleToLongBits(activationStart)==Double.doubleToLongBits(p.activationStart())
                    && birth>=p.born() && birth-p.born()<p.lifetime();
        }
    }
}
