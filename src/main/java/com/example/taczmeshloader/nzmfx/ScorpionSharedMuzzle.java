package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Only the three verified 3P BodyMesh muzzle sources may use the authoritative fired side. */
final class ScorpionSharedMuzzle {
    static boolean accepts(JsonObject binding,boolean thirdPerson,String event) {
        if(!thirdPerson||!"Weapon.Event.BeginFire".equals(event)
            ||!str(binding,"side").equals("UNRESOLVED")
            ||!str(binding,"socket").equals("MuzzleFlashSocket"))return false;
        String family=str(binding,"family");
        if(!ExGunFxProfile.get().isSharedMuzzleFamily(family))return false;
        JsonObject source=object(binding,"source");
        if(!str(object(object(source,"AttachParent"),"TargetTag"),"TagName").equals("Component.Object.BodyMesh")
            ||!ScorpionParticleConditions.event(object(source,"StartPlayConditions"),event))return false;
        JsonArray effects=array(source,"Effects");
        if(effects.size()!=1||!effects.get(0).isJsonObject())return false;
        String particle=str(object(effects.get(0).getAsJsonObject(),"ParticleAsset"),"ObjectPath").split("\\.")[0];
        return ExGunFxProfile.get().isSharedMuzzleParticle(particle);
    }
}
