package com.example.taczmeshloader.mixin.audio;

import com.example.taczmeshloader.client.audio.FirstPersonWeaponAudioTracker;
import com.tacz.guns.api.client.animation.ObjectAnimation;
import com.tacz.guns.api.client.animation.ObjectAnimationRunner;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 为第一人称动画音轨注入当前动画名与单次运行轮次（runId），
 * 确保同一动画内的连续多关键帧拟音不会被自身后续关键帧误断，而新一轮挥砍/动作可精准打断旧残响。
 */
@Mixin(value = ObjectAnimationRunner.class, remap = false)
public abstract class ObjectAnimationRunnerAudioMixin {

    @Shadow @Final private ObjectAnimation animation;
    @Shadow private boolean running;
    @Shadow private boolean pausing;
    @Shadow private long progressNs;

    @Unique
    private long tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();

    @Inject(method = "reset()V", at = @At("HEAD"), require = 0)
    private void tml$onResetAudioRun(CallbackInfo ci) {
        this.tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();
    }

    @Inject(method = "run()V", at = @At("HEAD"), require = 0)
    private void tml$onStartAudioRun(CallbackInfo ci) {
        if (!this.running && !this.pausing) {
            this.tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();
        }
    }

    @Inject(method = "setProgressNs(J)V", at = @At("HEAD"), require = 0)
    private void tml$onRewindProgress(long nextProgressNs, CallbackInfo ci) {
        if (nextProgressNs < this.progressNs) {
            this.tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();
        }
    }

    @Inject(method = "update(Z)V", at = @At("HEAD"), require = 0)
    private void tml$pushAnimAudioCtx(boolean blend, CallbackInfo ci) {
        if (this.tml$audioRunId == 0L) {
            this.tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();
        }
        FirstPersonWeaponAudioTracker.pushAnimationContext(
                this.animation != null ? this.animation.name : null,
                this.tml$audioRunId);
    }

    @Inject(method = "update(Z)V", at = @At("RETURN"), require = 0)
    private void tml$popAnimAudioCtx(boolean blend, CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.popAnimationContext();
    }

    @Inject(method = "updateSoundOnly()V", at = @At("HEAD"), require = 0)
    private void tml$pushSoundOnlyAudioCtx(CallbackInfo ci) {
        if (this.tml$audioRunId == 0L) {
            this.tml$audioRunId = FirstPersonWeaponAudioTracker.nextAnimationRunId();
        }
        FirstPersonWeaponAudioTracker.pushAnimationContext(
                this.animation != null ? this.animation.name : null,
                this.tml$audioRunId);
    }

    @Inject(method = "updateSoundOnly()V", at = @At("RETURN"), require = 0)
    private void tml$popSoundOnlyAudioCtx(CallbackInfo ci) {
        FirstPersonWeaponAudioTracker.popAnimationContext();
    }
}
