package com.example.taczmeshloader.network;

import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import java.util.function.Supplier;

/** A single secondary trigger still passes the normal server operator exactly once. */
public record SecondaryFireMessage(int slot, ResourceLocation gunId, long timestamp) {
    public static void encode(SecondaryFireMessage m,FriendlyByteBuf b) {
        b.writeVarInt(m.slot); b.writeResourceLocation(m.gunId); b.writeLong(m.timestamp);
    }
    public static SecondaryFireMessage decode(FriendlyByteBuf b) {
        return new SecondaryFireMessage(b.readVarInt(),b.readResourceLocation(),b.readLong());
    }
    public static void handle(SecondaryFireMessage m,Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context ctx=supplier.get();
        if(ctx.getDirection()!=NetworkDirection.PLAY_TO_SERVER) { ctx.setPacketHandled(true); return; }
        ctx.enqueueWork(() -> {
            var player=ctx.getSender();
            if(player==null || !player.isAlive() || player.isSpectator()
                || m.slot<0 || m.slot>8 || player.getInventory().selected!=m.slot) return;
            ItemStack stack=player.getMainHandItem();
            if(!(stack.getItem() instanceof IGun gun) || !m.gunId.equals(gun.getGunId(stack))
                || SecondaryFirePolicy.count(stack)<1 || !SecondaryFirePolicy.disableAds(stack)) return;
            IGunOperator operator=IGunOperator.fromLivingEntity(player);
            if(operator.getDataHolder().currentGunItem==null
                || operator.getDataHolder().currentGunItem.get()!=stack) return;
            SecondaryFirePolicy.inServerScope(operator.getDataHolder(),() ->
                operator.shoot(player::getXRot,player::getYRot,m.timestamp,0f));
        });
        ctx.setPacketHandled(true);
    }
}
