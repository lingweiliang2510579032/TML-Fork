package com.example.taczmeshloader.mixin.scorpion;
import com.example.taczmeshloader.scorpion.NativeProjectileOrigins;
import com.example.taczmeshloader.scorpion.ScorpionClock;
import com.example.taczmeshloader.scorpion.client.ScorpionTracerAnchors;
import com.tacz.guns.client.renderer.entity.EntityBulletRenderer;
import com.tacz.guns.entity.EntityKineticBullet;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=EntityBulletRenderer.class,remap=false)
public abstract class ScorpionTracerMixin {
    @Inject(method="renderTracerAmmo",at=@At("HEAD"),cancellable=true)
    private void tml$actualMuzzle(EntityKineticBullet bullet,float[] color,float partialTicks,PoseStack pose,int light,CallbackInfo ci) {
        var mc=Minecraft.getInstance();
        if(NativeProjectileOrigins.get(bullet)==null||bullet.getOwner()!=mc.player||!mc.options.getCameraType().isFirstPerson())return;
        if(bullet.getFirstPersonRenderOffset()==null&&!ScorpionTracerAnchors.initialize(bullet,ScorpionClock.nowMillis()))ci.cancel();
    }
}
