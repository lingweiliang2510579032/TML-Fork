package com.example.taczmeshloader.mixin;

import com.example.taczmeshloader.client.DrawProfileCompat;
import com.tacz.guns.client.animation.statemachine.GunAnimationStateContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Exposes {@code getDrawAnimation()} and {@code getDrawDurationSeconds()} on TaCZ's
 * {@link GunAnimationStateContext} so gunpacks using synchronized draw-profile state
 * machines run cleanly on MC 1.21.1 NeoForge without Lua nil-call crashes.
 */
@Mixin(value = GunAnimationStateContext.class, remap = false)
public abstract class DrawContextMixin {

    @Shadow
    private ItemStack currentGunItem;

    @Unique
    public String getDrawAnimation() {
        return DrawProfileCompat.resolveDrawAnimation(
                (GunAnimationStateContext) (Object) this,
                this.currentGunItem
        );
    }

    @Unique
    public double getDrawDurationSeconds() {
        return DrawProfileCompat.resolveDrawDurationSeconds(getDrawAnimation());
    }
}
