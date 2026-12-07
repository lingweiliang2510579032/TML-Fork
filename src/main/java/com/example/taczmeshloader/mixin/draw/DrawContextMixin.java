package com.example.taczmeshloader.mixin.draw;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;import com.tacz.guns.client.animation.statemachine.GunAnimationStateContext;import net.minecraft.world.item.ItemStack;import com.example.taczmeshloader.draw.client.*;
@Mixin(value=GunAnimationStateContext.class,remap=false)
public abstract class DrawContextMixin implements DrawContextAccess {
 @Unique private DrawEquipState.Selection tml$selection;@Unique private boolean tml$optIn;
 @Override public String getDrawAnimation(){return DrawProfileClient.animation(this,tml$selection);}
 @Override public double getDrawDurationSeconds(){return DrawProfileClient.duration(this,tml$selection);}
 @Override public boolean tml$isDrawProfile(){return tml$optIn;}
 @Override public void tml$drawSelection(DrawEquipState.Selection s){tml$selection=s;}
 @Inject(method="setCurrentGunItem",at=@At("RETURN"),require=1)private void tml$snapshot(ItemStack s,CallbackInfo ci){tml$optIn=DrawProfileClient.optIn(s);}
}
