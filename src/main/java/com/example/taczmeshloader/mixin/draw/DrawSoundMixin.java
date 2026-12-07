package com.example.taczmeshloader.mixin.draw;
import org.spongepowered.asm.mixin.Mixin;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;import com.tacz.guns.client.sound.SoundPlayManager;import com.tacz.guns.client.resource.GunDisplayInstance;import net.minecraft.world.entity.LivingEntity;import com.example.taczmeshloader.draw.client.DrawProfileClient;
@Mixin(value=SoundPlayManager.class,remap=false)
public abstract class DrawSoundMixin {@Inject(method="playDrawSound",at=@At("HEAD"),cancellable=true,require=1)private static void tml$mute(LivingEntity e,GunDisplayInstance d,CallbackInfo ci){if(DrawProfileClient.mute(e))ci.cancel();}}
