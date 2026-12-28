package com.example.taczmeshloader.network;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.tacz.guns.api.entity.IGunOperator;
import com.tacz.guns.api.item.IGun;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** A single secondary trigger passes the normal server operator exactly once. */
public record SecondaryFirePayload(int slot, ResourceLocation gunId, long timestamp) implements CustomPacketPayload {

    public static final Type<SecondaryFirePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "secondary_fire"));

    public static final StreamCodec<RegistryFriendlyByteBuf, SecondaryFirePayload> STREAM_CODEC =
            StreamCodec.of(
                    (buf, m) -> {
                        buf.writeVarInt(m.slot);
                        buf.writeResourceLocation(m.gunId);
                        buf.writeLong(m.timestamp);
                    },
                    buf -> new SecondaryFirePayload(buf.readVarInt(), buf.readResourceLocation(), buf.readLong())
            );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(SecondaryFirePayload m, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            if (!player.isAlive() || player.isSpectator()
                    || m.slot < 0 || m.slot > 8 || player.getInventory().selected != m.slot) return;
            ItemStack stack = player.getMainHandItem();
            if (!(stack.getItem() instanceof IGun gun) || !m.gunId.equals(gun.getGunId(stack))
                    || SecondaryFirePolicy.count(stack) < 1 || !SecondaryFirePolicy.disableAds(stack)) return;
            IGunOperator operator = IGunOperator.fromLivingEntity(player);
            if (operator.getDataHolder().currentGunItem == null
                    || operator.getDataHolder().currentGunItem.get() != stack) return;
            SecondaryFirePolicy.inServerScope(operator.getDataHolder(), () ->
                    operator.shoot(player::getXRot, player::getYRot, m.timestamp, 0f));
        });
    }
}
