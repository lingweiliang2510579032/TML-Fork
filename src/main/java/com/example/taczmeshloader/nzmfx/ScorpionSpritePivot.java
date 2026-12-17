package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonObject;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Cascade UV-space pivot: offset the geometry before sprite rotation, leaving UVs intact. */
final class ScorpionSpritePivot {
    private ScorpionSpritePivot() {}

    static float[][] corners(float halfWidth, float halfHeight, JsonObject modules) {
        float[][] result={{-halfWidth,-halfHeight,0,1},{halfWidth,-halfHeight,1,1},
                          {halfWidth,halfHeight,1,0},{-halfWidth,halfHeight,0,0}};
        JsonObject module=object(modules,"ParticleModulePivotOffset");
        if(module.has("bEnabled")&&!module.get("bEnabled").getAsBoolean())return result;
        JsonObject pivot=object(module,"PivotOffset");
        float x=(float)number(pivot,"X",0),y=(float)number(pivot,"Y",0);
        // Upstream uses size*(UV + pivot - .5). Here +V points down the view plane.
        // Keep the existing zero-pivot arithmetic exact, including signed zero.
        if(x!=0)for(float[] corner:result)corner[0]+=2*halfWidth*x;
        if(y!=0)for(float[] corner:result)corner[1]-=2*halfHeight*y;
        return result;
    }
}
