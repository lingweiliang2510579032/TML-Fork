package com.example.taczmeshloader.render;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Explicit raw-uniform UE random stream contract, one mutable stream per emitter instance. */
public final class FxVelocitySeeded {
    final float[] min,max;
    final float radialMin,radialMax;
    final int seed;
    public final boolean worldSpace, resetOnLoop, requiresLoopNotification;
    final boolean reverse;
    private FxVelocitySeeded(JsonObject json) {
        FxSpawnContract.keys(json,"seed","min","max","radial_min","radial_max","distribution","radial_distribution",
                "axis_draw_order","world_space","apply_owner_scale","get_seed_from_instance","reset_on_loop","requires_loop_notification");
        if(!json.has("seed") || !json.get("seed").isJsonPrimitive() || !json.get("seed").getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("seed must be an actual signed integer");
        try { seed=json.get("seed").getAsBigDecimal().intValueExact(); } catch(ArithmeticException ex){throw new IllegalArgumentException("Invalid signed seed",ex);}
        min=FxSpawnContract.vector(json,"min");max=FxSpawnContract.vector(json,"max");
        radialMin=FxSpawnContract.number(json,"radial_min");radialMax=FxSpawnContract.number(json,"radial_max");
        if(!"raw_uniform".equals(FxSpawnContract.string(json,"distribution")) || !"uniform".equals(FxSpawnContract.string(json,"radial_distribution")))
            throw new IllegalArgumentException("Only explicit raw vector uniform and radial uniform seeded distributions are supported");
        String order=FxSpawnContract.string(json,"axis_draw_order");reverse="zyx".equals(order);
        if(!reverse && !"xyz".equals(order))throw new IllegalArgumentException("axis_draw_order must be xyz or zyx");
        worldSpace=FxSpawnContract.bool(json,"world_space");
        resetOnLoop=FxSpawnContract.bool(json,"reset_on_loop");requiresLoopNotification=FxSpawnContract.bool(json,"requires_loop_notification");
        if(FxSpawnContract.bool(json,"apply_owner_scale") || FxSpawnContract.bool(json,"get_seed_from_instance"))
            throw new IllegalArgumentException("Seeded owner scale and instance seed override are unsupported");
    }
    public static FxVelocitySeeded parse(JsonObject json){return new FxVelocitySeeded(json);}
    public static final class State {
        private final FxVelocitySeeded definition;
        private int state;
        private double instance=Double.NaN;
        private float lastEmitterAge;
        private final Matrix4f inverse=new Matrix4f();
        private final Vector3f radial=new Vector3f();
        public State(FxVelocitySeeded definition){this.definition=definition;state=definition.seed;}
        public float fraction(){state=state*196314165+907633515;return Float.intBitsToFloat(0x3f800000|(state&0x007fffff))-1f;}
        public void beginBirth(double instanceStart,float emitterAge){
            if(Double.doubleToLongBits(instance)!=Double.doubleToLongBits(instanceStart)
                    || (definition.requiresLoopNotification && definition.resetOnLoop && emitterAge<lastEmitterAge))state=definition.seed;
            instance=instanceStart;lastEmitterAge=emitterAge;
        }
        public void sample(boolean local, Matrix4f motionBasis, Matrix4f worldBasis, Matrix4f pose,
                           Vector3f simulationOffset, Vector3f out){
            for(int i=0;i<3;i++){int axis=definition.reverse?2-i:i;float r=fraction();out.setComponent(axis,definition.min[axis]+(definition.max[axis]-definition.min[axis])*r);}
            float r=fraction(),radialAmount=definition.radialMax+(definition.radialMin-definition.radialMax)*r;
            if(definition.worldSpace){worldBasis.transformDirection(out);if(local)inverse.set(pose).invert().transformDirection(out);}
            else{motionBasis.transformDirection(out);if(!local)pose.transformDirection(out);}
            if(radialAmount!=0f && simulationOffset!=null){
                Matrix4f reference=local?motionBasis:worldBasis;
                inverse.set(reference).invert().transformDirection(simulationOffset,radial);
                if(radial.lengthSquared()>1e-8f)radial.normalize();else radial.zero();
                reference.transformDirection(radial);out.fma(radialAmount,radial);
            }
        }
    }
}
