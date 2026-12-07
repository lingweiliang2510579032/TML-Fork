package com.example.taczmeshloader.mixin.draw;
import com.example.taczmeshloader.draw.DrawProfileServer;
import com.tacz.guns.entity.shooter.LivingEntityDrawGun;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
@Mixin(value=LivingEntityDrawGun.class,remap=false)
public abstract class DrawProfileGunMixin {
 @Shadow @Final private LivingEntity shooter;
 @Shadow @Final private ShooterDataHolder data;
 @Inject(method="draw",at=@At("HEAD"),cancellable=true,require=1)
 private void tml$gate(Supplier<ItemStack> supplier,CallbackInfo ci){if(!DrawProfileServer.enter(shooter,supplier))ci.cancel();}
 @Inject(method="getDrawCoolDown",at=@At("HEAD"),cancellable=true,require=1)
 private void tml$duration(CallbackInfoReturnable<Long> cir){
  if(data.currentGunItem==null)return;ItemStack stack=data.currentGunItem.get();double seconds=DrawProfileServer.duration(shooter,stack);
  if(Double.isFinite(seconds)&&stack.getItem() instanceof IGun gun&&TimelessAPI.getCommonGunIndex(gun.getGunId(stack)).isPresent())cir.setReturnValue(DrawProfileServer.cooldown(seconds,System.currentTimeMillis(),data.drawTimestamp));
 }
}
