package com.example.taczmeshloader.mixin.dissolve;

import com.example.taczmeshloader.render.dissolve.GunConfigDissolveAccess;
import com.example.taczmeshloader.render.dissolve.MeshDissolveConfig;
import com.example.taczmeshloader.tacz.GunConfig;
import com.google.gson.JsonObject;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Parses optional {@code extras.dissolve} configuration into {@link GunConfig}. */
@Mixin(value = GunConfig.class, remap = false)
public class GunConfigDissolveMixin implements GunConfigDissolveAccess {

    @Unique
    private MeshDissolveConfig tml$dissolveConfig;

    @Inject(method = "fromGeo(Lcom/google/gson/JsonObject;)Lcom/example/taczmeshloader/tacz/GunConfig;", at = @At("RETURN"), remap = false)
    private static void tml$parseDissolve(JsonObject geoRoot, CallbackInfoReturnable<GunConfig> cir) {
        GunConfig cfg = cir.getReturnValue();
        if (cfg != null) {
            ((GunConfigDissolveAccess) (Object) cfg).tml$setDissolveConfig(MeshDissolveConfig.fromGeo(geoRoot));
        }
    }

    @Override
    public void tml$setDissolveConfig(MeshDissolveConfig config) {
        this.tml$dissolveConfig = config;
    }

    @Override
    public MeshDissolveConfig tml$getDissolveConfig() {
        return this.tml$dissolveConfig;
    }
}
