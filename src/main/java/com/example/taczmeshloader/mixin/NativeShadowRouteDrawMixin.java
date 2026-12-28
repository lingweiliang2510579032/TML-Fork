package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.material.NativeShadowRouteWitness;
import com.mojang.blaze3d.vertex.VertexBuffer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe VertexBuffer draws for native shadow route verification. */
@OnlyIn(Dist.CLIENT)
@Mixin(VertexBuffer.class)
public abstract class NativeShadowRouteDrawMixin {
    @Shadow
    private int indexCount;
    @Shadow
    private int arrayObjectId;
    @Shadow
    private VertexFormat.Mode mode;

    @Inject(
            method = "_drawWithShader(Lorg/joml/Matrix4f;Lorg/joml/Matrix4f;Lnet/minecraft/client/renderer/ShaderInstance;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/mojang/blaze3d/vertex/VertexBuffer;draw()V",
                    shift = At.Shift.BEFORE
            ),
            require = 1,
            allow = 1
    )
    private void tml$observeOwnShadowBatch(Matrix4f modelViewMatrix, Matrix4f projectionMatrix,
                                            ShaderInstance shaderInstance, CallbackInfo ci) {
        NativeShadowRouteWitness.draw(shaderInstance, this.indexCount, this.mode.name(), this.arrayObjectId);
    }
}
