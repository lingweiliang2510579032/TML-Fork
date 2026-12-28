package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.material.NativeShadowRouteWitness;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Isolated diagnostic hook, before Minecraft closes render resources and the window. */
@Mixin(Minecraft.class)
public abstract class NativeShadowRouteCloseMixin {
    @Inject(method="close()V",at=@At("HEAD"),require=1,allow=1,remap=false)
    private void tml$closeShadowOwner(CallbackInfo ci){
        try{NativeShadowRouteWitness.shutdown();}
        catch(Throwable diagnosticFailure){
            // The strict journal check reports this failure; the host must still close its window.
        }
    }
}
