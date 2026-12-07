package com.example.taczmeshloader.mixin.draw;
import com.example.taczmeshloader.draw.DrawProfileServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
@Mixin(ItemEntity.class)
public abstract class DrawProfilePickupMixin {
 @Redirect(method="playerTouch",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"),require=1)
 private boolean tml$successfulPickup(Inventory inventory,ItemStack stack){return DrawProfileServer.pickup(inventory,stack);}
}
