package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.network.SecondaryFirePolicy;
import com.tacz.guns.client.event.RenderCrosshairEvent;
import com.tacz.guns.client.renderer.crosshair.CrosshairType;
import net.minecraft.client.Minecraft;
import org.luaj.vm2.LuaValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Optional gunpack override; retains TaCZ visibility and hit-marker handling. */
@Mixin(value = RenderCrosshairEvent.class, remap = false)
public abstract class GunCrosshairMixin {
    private static CrosshairType tml$select(CrosshairType original, LuaValue parameters) {
        return parameters != null && parameters.istable()
                && "cross_1".equals(parameters.get("crosshair_type").optjstring(""))
                ? CrosshairType.CROSS_1 : original;
    }

    @ModifyArg(
            method = "renderCrosshair",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/tacz/guns/client/renderer/crosshair/CrosshairType;getTextureLocation(Lcom/tacz/guns/client/renderer/crosshair/CrosshairType;)Lnet/minecraft/resources/ResourceLocation;"
            ),
            index = 0,
            require = 1
    )
    private static CrosshairType tml$crosshair(CrosshairType original) {
        var player = Minecraft.getInstance().player;
        return player == null ? original
                : tml$select(original, SecondaryFirePolicy.parameters(player.getMainHandItem()));
    }
}
