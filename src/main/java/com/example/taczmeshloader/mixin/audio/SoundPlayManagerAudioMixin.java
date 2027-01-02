package com.example.taczmeshloader.mixin.audio;

import com.example.taczmeshloader.client.audio.FirstPersonWeaponAudioTracker;
import com.example.taczmeshloader.client.audio.WeaponAudioStateMachine.ActionCategory;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.display.SoundData;
import com.tacz.guns.client.sound.GunSoundInstance;
import com.tacz.guns.client.sound.SoundPlayManager;
import com.tacz.guns.network.message.ServerMessageSound;
import com.tacz.guns.resource.pojo.data.gun.GunData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 接管 TaCZ SoundPlayManager 的第一人称动作音效句柄与开火打断钩子（包含 LRTactical 经由 ObjectAnimationSoundChannel 触发的全部近战/战术动作音效）。
 * priority = 1100 确保在 DrawSoundMixin（默认 1000）完成静音取消判定之后执行。
 */
@Mixin(value = SoundPlayManager.class, remap = false, priority = 1100)
public abstract class SoundPlayManagerAudioMixin {

    @Inject(method = "playMessageSound", at = @At("HEAD"), require = 0)
    private static void tml$enterMessageSound(ServerMessageSound message, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.enterNetworkMessage();
    }

    @Inject(method = "playMessageSound", at = @At("RETURN"), require = 0)
    private static void tml$exitMessageSound(ServerMessageSound message, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.exitNetworkMessage();
    }

    @Inject(method = "playShootSound", at = @At("HEAD"), require = 0)
    private static void tml$onPlayShootSound(LivingEntity entity, GunDisplayInstance display, GunData gunData, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.onLocalPlayerShoot(entity);
    }

    @Inject(method = "playSilenceSound", at = @At("HEAD"), require = 0)
    private static void tml$onPlaySilenceSound(LivingEntity entity, GunDisplayInstance display, GunData gunData, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.onLocalPlayerShoot(entity);
    }

    @Inject(method = "playDrawSound", at = @At("HEAD"), require = 0)
    private static void tml$enterDrawSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_DRAW);
    }

    @Inject(method = "playDrawSound", at = @At("RETURN"), require = 0)
    private static void tml$exitDrawSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playPutAwaySound", at = @At("HEAD"), require = 0)
    private static void tml$enterPutAwaySound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_PUT_AWAY);
    }

    @Inject(method = "playPutAwaySound", at = @At("RETURN"), require = 0)
    private static void tml$exitPutAwaySound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playReloadSound", at = @At("HEAD"), require = 0)
    private static void tml$enterReloadSound(LivingEntity entity, GunDisplayInstance display, boolean noAmmo, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_RELOAD);
    }

    @Inject(method = "playReloadSound", at = @At("RETURN"), require = 0)
    private static void tml$exitReloadSound(LivingEntity entity, GunDisplayInstance display, boolean noAmmo, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playUnloadSound", at = @At("HEAD"), require = 0)
    private static void tml$enterUnloadSound(LivingEntity entity, ResourceLocation gunId, ResourceLocation gunDisplayId, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_RELOAD);
    }

    @Inject(method = "playUnloadSound", at = @At("RETURN"), require = 0)
    private static void tml$exitUnloadSound(LivingEntity entity, ResourceLocation gunId, ResourceLocation gunDisplayId, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playInspectSound", at = @At("HEAD"), require = 0)
    private static void tml$enterInspectSound(LivingEntity entity, GunDisplayInstance display, boolean noAmmo, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_INSPECT);
    }

    @Inject(method = "playInspectSound", at = @At("RETURN"), require = 0)
    private static void tml$exitInspectSound(LivingEntity entity, GunDisplayInstance display, boolean noAmmo, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playBoltSound", at = @At("HEAD"), require = 0)
    private static void tml$enterBoltSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_BOLT);
    }

    @Inject(method = "playBoltSound", at = @At("RETURN"), require = 0)
    private static void tml$exitBoltSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playMeleeBayonetSound", at = @At("HEAD"), require = 0)
    private static void tml$enterMeleeBayonetSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_MELEE);
    }

    @Inject(method = "playMeleeBayonetSound", at = @At("RETURN"), require = 0)
    private static void tml$exitMeleeBayonetSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playMeleePushSound", at = @At("HEAD"), require = 0)
    private static void tml$enterMeleePushSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_MELEE);
    }

    @Inject(method = "playMeleePushSound", at = @At("RETURN"), require = 0)
    private static void tml$exitMeleePushSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(method = "playMeleeStockSound", at = @At("HEAD"), require = 0)
    private static void tml$enterMeleeStockSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.beginDirectActionSound(entity, ActionCategory.ACTION_MELEE);
    }

    @Inject(method = "playMeleeStockSound", at = @At("RETURN"), require = 0)
    private static void tml$exitMeleeStockSound(LivingEntity entity, GunDisplayInstance display, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.endDirectActionSound();
    }

    @Inject(
            method = "playClientSound(Lnet/minecraft/world/entity/Entity;Lcom/tacz/guns/client/resource/pojo/display/SoundData;FFI)Lcom/tacz/guns/client/sound/GunSoundInstance;",
            at = @At("RETURN"),
            require = 0
    )
    private static void tml$onDirectDisplaySoundPlayed(Entity entity, SoundData soundData, float volume, float pitch, int distance,
                                                       CallbackInfoReturnable<GunSoundInstance> cir) {
        FirstPersonWeaponAudioTracker.onDirectDisplaySoundReturned(entity, cir.getReturnValue());
    }

    @Inject(
            method = "playAnimationSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/resources/ResourceLocation;FFI)Lcom/tacz/guns/client/sound/GunSoundInstance;",
            at = @At("RETURN"),
            require = 0
    )
    private static void tml$onAnimationSoundPlayed(Entity entity, ResourceLocation soundName, float volume, float pitch, int distance,
                                                   CallbackInfoReturnable<GunSoundInstance> cir) {
        FirstPersonWeaponAudioTracker.onAnimationSoundPlayed(entity, soundName, cir.getReturnValue());
    }
}
