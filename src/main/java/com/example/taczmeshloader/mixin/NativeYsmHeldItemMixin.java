package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.nzmrender.NativeHeldItemScope;
import com.elfmcys.yesstevemodel.OOOO0O0O000O000000oOOO0o;
import com.elfmcys.yesstevemodel.o000OO00oooOo00000ooo0Oo;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemDisplayContext;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets="com.elfmcys.yesstevemodel.o000Oo0OO0O00Oo0OOoOoooO",remap=false)
public abstract class NativeYsmHeldItemMixin {
    @WrapOperation(method="Oo0Oo0o00O00Oo0OOoOOoooo(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILcom/elfmcys/yesstevemodel/oo0OooOO0oOoOoOoo00oO000;FFFFFF)V",
        at=@At(value="INVOKE",target="Lcom/elfmcys/yesstevemodel/o000Oo0OO0O00Oo0OOoOoooO;Oo0Oo0o00O00Oo0OOoOOoooo(Lcom/elfmcys/yesstevemodel/OOOO0O0O000O000000oOOO0o;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemDisplayContext;Lnet/minecraft/world/entity/HumanoidArm;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",remap=false),require=2,allow=2)
    private void tml$held(@Coerce Object renderer, OOOO0O0O000O000000oOOO0o model,
                          LivingEntity entity, ItemStack item, ItemDisplayContext context, HumanoidArm arm,
                          PoseStack stack, MultiBufferSource buffers, int light, Operation<Void> original) {
        if(!(entity instanceof Player player)) {
            original.call(renderer,model,entity,item,context,arm,stack,buffers,light); return;
        }
        Matrix4f base=new Matrix4f(stack.last().pose());
        try(NativeHeldItemScope scope=new NativeHeldItemScope(player,stack,item,context,()->tml$hands(model,base));
            com.example.taczmeshloader.nzmrender.material.NativeShadowGpuRoute.Source shadowSource=com.example.taczmeshloader.nzmrender.material.NativeShadowGpuRoute.source(buffers,player)) {
            original.call(renderer,model,entity,item,context,arm,stack,buffers,light);
        }
    }

    @Unique private static Matrix4f[] tml$hands(OOOO0O0O000O000000oOOO0o model, Matrix4f base) {
        Matrix4f left=tml$activeHand(base,model.OOOOo0O0oO0OOo0O0O0Oo0O0(),model.Ooooo0oooO0oooOOOoO0000O());
        if(left==null) return null;
        Matrix4f right=tml$activeHand(base,model.oo0OoO00oOoo000O0000o0oo(),model.oooooooOOoOOoO00OooOo00O());
        return right==null ? null : new Matrix4f[]{left,right};
    }

    @Unique private static Matrix4f tml$activeHand(Matrix4f base,
            java.util.List<com.elfmcys.yesstevemodel.Oo0o00oOOo0OO000000O0oO0> primary,
            java.util.List<java.util.List<com.elfmcys.yesstevemodel.Oo0o00oOOo0OO000000O0oO0>> extras) {
        PoseStack scratch=new PoseStack();
        if(primary!=null && !primary.isEmpty()) {
            scratch.last().pose().set(base);
            if(!o000OO00oooOo00000ooo0Oo.Oo0Oo0o00O00Oo0OOoOOoooo(scratch,primary)) {
                return new Matrix4f(scratch.last().pose()).translate(0,-.0625f,-.1f).rotateX(-(float)Math.PI/2);
            }
        }
        if(extras!=null) {
            for(var chain : extras) {
                if(chain==null || chain.isEmpty()) continue;
                scratch.last().pose().set(base);
                if(!o000OO00oooOo00000ooo0Oo.Oo0Oo0o00O00Oo0OOoOOoooo(scratch,chain)) {
                    return new Matrix4f(scratch.last().pose()).translate(0,-.0625f,-.1f).rotateX(-(float)Math.PI/2);
                }
            }
        }
        return null;
    }
}
