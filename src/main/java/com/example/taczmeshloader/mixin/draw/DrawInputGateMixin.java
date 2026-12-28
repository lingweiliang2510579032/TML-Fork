package com.example.taczmeshloader.mixin.draw;
import org.spongepowered.asm.mixin.*;import org.spongepowered.asm.mixin.injection.*;import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;import com.tacz.guns.api.client.animation.statemachine.*;import com.example.taczmeshloader.draw.client.DrawProfileClient;
@Mixin(value=AnimationStateMachine.class,remap=false)
public abstract class DrawInputGateMixin {@Shadow protected AnimationStateContext context;@Inject(method="trigger",at=@At("HEAD"),cancellable=true,require=1)private void tml$gate(String input,CallbackInfo ci){if(!DrawProfileClient.input(context,input))ci.cancel();}}
