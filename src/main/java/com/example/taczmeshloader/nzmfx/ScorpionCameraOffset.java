package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonObject;
import org.joml.Vector3f;
import org.joml.Matrix4f;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Source-space Cascade camera payload; callers must supply camera and particle in the same space. */
final class ScorpionCameraOffset {
    private final JsonObject module;
    private final String method;
    private final boolean enabled,spawnOnly;
    private float base,offset;
    private long updatedAt;

    ScorpionCameraOffset(JsonObject source,boolean local,float componentMaxScale,float spawnTime,float random,long createdAt) {
        updatedAt=createdAt;
        module=source.deepCopy();
        enabled=!module.has("bEnabled")||module.get("bEnabled").getAsBoolean();
        spawnOnly=module.has("bSpawnTimeOnly")&&module.get("bSpawnTimeOnly").getAsBoolean();
        String selected=str(module,"UpdateMethod");method=selected.isEmpty()?"EPCOUM_DirectSet":selected;
        if(!method.equals("EPCOUM_DirectSet")&&!method.equals("EPCOUM_Additive")&&!method.equals("EPCOUM_Scalar"))
            throw new IllegalArgumentException("Unknown NZM camera offset update method: "+method);
        if(!Float.isFinite(componentMaxScale)||componentMaxScale<0)throw new IllegalArgumentException("Invalid NZM camera component scale");
        if(enabled){
            float value=sample(spawnTime,random)*(local?1:componentMaxScale);
            if(method.equals("EPCOUM_DirectSet"))base=offset=value;
            else if(method.equals("EPCOUM_Additive"))offset+=value;
            else offset*=value;
        }
    }

    float value(){return offset;}

    float renderedValue(long now,float relativeTime,float random) {
        // Existing particles update before new particles spawn in Cascade. A delayed
        // birth still keeps its Spawn payload on its first submitted frame.
        if(now>updatedAt){update(relativeTime,random);updatedAt=now;}
        return offset;
    }

    void update(float relativeTime,float random) {
        // ParticleEmitterInstances resets this payload before every module update.
        offset=base;
        if(!enabled||spawnOnly)return;
        float value=sample(relativeTime,random);
        if(method.equals("EPCOUM_Additive"))offset+=value;
        else if(method.equals("EPCOUM_Scalar"))offset*=value;
        else offset=value;
    }

    private float sample(float time,float random){
        return ScorpionDistribution.scalar(object(module,"CameraOffset"),time,random,1);
    }

    static Vector3f displacement(float offset,Vector3f directionToCamera) {
        Vector3f direction=new Vector3f(directionToCamera);
        float squared=direction.lengthSquared();
        // FVector::Normalize leaves a vector unchanged below SMALL_NUMBER.
        if(squared>1e-8f)direction.mul(1f/(float)Math.sqrt(squared));
        direction.mul(offset);
        if(squared<=offset*offset)direction.mul(1048576f); // UE4 HALF_WORLD_MAX.
        return direction;
    }

    static Vector3f position(Vector3f particle,Vector3f camera,float offset) {
        if(offset==0)return new Vector3f(particle);
        return new Vector3f(particle).add(displacement(offset,new Vector3f(camera).sub(particle)));
    }

    static Vector3f viewPosition(Matrix4f frame,Vector3f sourcePosition,boolean local,float unitScale,float offset) {
        Vector3f view=frame.transformPosition(new Vector3f(sourcePosition));
        if(offset==0)return view;
        if(local){
            float determinant=frame.determinant3x3();
            if(!Float.isFinite(determinant)||determinant==0)throw new IllegalArgumentException("Singular NZM camera offset frame");
            Vector3f camera=new Matrix4f(frame).invert().transformPosition(new Vector3f());
            return frame.transformPosition(position(sourcePosition,camera,offset));
        }
        if(!Float.isFinite(unitScale)||unitScale<=0)throw new IllegalArgumentException("Missing NZM source unit scale");
        // World particles are already placed. Remove only the calibrated unit metric,
        // never the emitter scale; source Update deliberately does not rescale its value.
        return position(view.div(unitScale),new Vector3f(),offset).mul(unitScale);
    }
}
