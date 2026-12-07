package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.core.PolyMesh;
import com.example.taczmeshloader.render.dissolve.RestPivotHolder;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Stores each {@link PolyMesh}'s absolute rest-pose bone pivot for model-space dissolve math. */
@Mixin(value = PolyMesh.class, remap = false)
public class PolyMeshPivotMixin implements RestPivotHolder {

    @Unique
    private float[] tml$restPivot;

    @Inject(method = "<init>(Lcom/google/gson/JsonObject;FF[F)V", at = @At("RETURN"), remap = false)
    private void tml$capturePivot(JsonObject meshObj, float texWidth, float texHeight, float[] absPivot, CallbackInfo ci) {
        if (absPivot != null && absPivot.length >= 3) {
            this.tml$restPivot = new float[]{absPivot[0], absPivot[1], absPivot[2]};
        } else {
            this.tml$restPivot = new float[]{0.0f, 0.0f, 0.0f};
        }
    }

    @Override
    public float[] tml$getRestPivot() {
        return this.tml$restPivot;
    }
}
