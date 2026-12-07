package com.example.taczmeshloader.killfx;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.charm.ManageGunCharmC2SPacket;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinWeapon;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Generic final KillFX card item ({@code taczmeshloader:killfx_card}).
 * Carries {@code {"KillFxId": "<ns>:<id>"}} NBT identifying the {@link KillFxDefinition}.
 */
public class KillFxCardItem extends Item {

    public static final String TAG_KILLFX_ID = KillFxLogic.TAG_ITEM_KILLFX_ID;
    public static final String TAG_WEAPON_KILLFX_ID = KillFxLogic.TAG_WEAPON_KILLFX_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/item/killfx_card.png");

    private static final Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

    public KillFxCardItem(Properties properties) {
        super(properties);
    }

    @Nullable
    public static ResourceLocation killFxId(@Nullable ItemStack stack) {
        return KillFxLogic.readItemKillFxId(stack);
    }

    @Nullable
    public static ResourceLocation weaponKillFxId(@Nullable ItemStack weaponStack) {
        return KillFxLogic.readWeaponKillFxId(weaponStack);
    }

    @Nullable
    public static String rawWeaponKillFxId(@Nullable ItemStack weaponStack) {
        return KillFxLogic.rawWeaponKillFxId(weaponStack);
    }

    public static boolean hasWeaponKillFx(@Nullable ItemStack weaponStack) {
        return KillFxLogic.rawWeaponKillFxId(weaponStack) != null;
    }

    public static ItemStack create(ResourceLocation killFxId) {
        return create(killFxId, 1);
    }

    public static ItemStack create(ResourceLocation killFxId, int count) {
        return KillFxLogic.createCardStack(ModItems.KILLFX_CARD.get(), killFxId, count);
    }

    public static void clearClientIconCache() {
        CLIENT_ICON_CACHE.clear();
    }

    @Override
    public @NotNull Component getName(@NotNull ItemStack stack) {
        ResourceLocation id = killFxId(stack);
        if (id == null) {
            return super.getName(stack);
        }
        KillFxDefinition def = KillFxRegistry.getDefinition(id);
        if (def != null && def.displayNameKey != null && !def.displayNameKey.isBlank()) {
            return Component.translatable(def.displayNameKey);
        }
        return Component.translatable("killfx." + id.getNamespace() + "." + id.getPath() + ".name");
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level level,
                                @NotNull List<Component> tooltip, @NotNull TooltipFlag flag) {
        tooltip.add(Component.translatable("taczmeshloader.tooltip.killfx.usage").withStyle(ChatFormatting.GRAY));
        ResourceLocation id = killFxId(stack);
        if (id != null) {
            KillFxDefinition def = KillFxRegistry.getDefinition(id);
            if (def != null && !def.compatibleTags.isEmpty()) {
                tooltip.add(Component.translatable(
                        "taczmeshloader.tooltip.killfx.tags",
                        String.join(", ", def.compatibleTags)
                ).withStyle(ChatFormatting.DARK_AQUA));
            }
            if (flag.isAdvanced()) {
                tooltip.add(Component.literal(id.toString()).withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        super.appendHoverText(stack, level, tooltip, flag);
    }

    @Override
    public @NotNull InteractionResultHolder<ItemStack> use(@NotNull Level level, @NotNull Player player,
                                                           @NotNull InteractionHand hand) {
        ItemStack card = player.getItemInHand(hand);
        InteractionHand otherHand = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack other = player.getItemInHand(otherHand);
        ResourceLocation weaponId = SkinWeapon.id(other);

        if (weaponId == null) {
            if (level.isClientSide) {
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.need_weapon")
                                .withStyle(ChatFormatting.RED),
                        true
                );
            }
            return InteractionResultHolder.fail(card);
        }

        ResourceLocation fxId = killFxId(card);
        if (fxId == null) {
            return InteractionResultHolder.fail(card);
        }

        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(card, true);
        }

        KillFxDefinition def = KillFxRegistry.getDefinition(fxId);
        if (def == null) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killfx.unknown").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        ResourceLocation displayId = ManageGunCharmC2SPacket.resolveWeaponDisplayId(other);
        if (!KillFxRegistry.supportsKillFxSlot(weaponId, displayId)) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killfx.no_slot").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(other, weaponId);
        Set<String> weaponTags = ManageGunCharmC2SPacket.collectWeaponTags(other, weaponId);
        if (!KillFxLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killfx.incompatible").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        if (fxId.equals(KillFxLogic.readWeaponKillFxId(other))) {
            return InteractionResultHolder.pass(card);
        }

        CharmLogic.SlotInventory inv = KillFxLogic.playerInventoryWithOffhand(player.getInventory());
        int weaponSlot = otherHand == InteractionHand.MAIN_HAND
                ? player.getInventory().selected
                : player.getInventory().items.size();
        int preferredCardSlot = hand == InteractionHand.MAIN_HAND
                ? player.getInventory().selected
                : player.getInventory().items.size();
        boolean creative = player.getAbilities().instabuild;

        KillFxLogic.Result result = KillFxLogic.installOrSwap(
                inv, weaponSlot, ModItems.KILLFX_CARD.get(), fxId, creative, preferredCardSlot);

        switch (result) {
            case SUCCESS -> {
                player.getInventory().setChanged();
                player.containerMenu.broadcastChanges();
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.applied", getName(card))
                                .withStyle(ChatFormatting.AQUA),
                        true
                );
                return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), false);
            }
            case INVENTORY_FULL -> {
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killfx.inventory_full")
                                .withStyle(ChatFormatting.RED),
                        true
                );
                return InteractionResultHolder.fail(card);
            }
            default -> {
                return InteractionResultHolder.fail(card);
            }
        }
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.init(consumer);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientRender {

        private ClientRender() {}

        static void init(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(new IClientItemExtensions() {
                private net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer renderer;

                @Override
                public net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer getCustomRenderer() {
                    if (renderer == null) {
                        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                        renderer = new KillFxCardRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            });
        }

        private static final class KillFxCardRenderer extends net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer {

            KillFxCardRenderer(
                    net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher dispatcher,
                    net.minecraft.client.model.geom.EntityModelSet modelSet
            ) {
                super(dispatcher, modelSet);
            }

            @Override
            public void renderByItem(
                    ItemStack stack,
                    net.minecraft.world.item.ItemDisplayContext displayContext,
                    com.mojang.blaze3d.vertex.PoseStack poseStack,
                    net.minecraft.client.renderer.MultiBufferSource buffer,
                    int packedLight,
                    int packedOverlay
            ) {
                ResourceLocation tex = resolveClientIconTexture(stack);
                com.mojang.blaze3d.vertex.VertexConsumer vc = buffer.getBuffer(
                        net.minecraft.client.renderer.RenderType.entityTranslucent(tex));
                com.mojang.blaze3d.vertex.PoseStack.Pose pose = poseStack.last();
                org.joml.Matrix4f mat = pose.pose();
                org.joml.Matrix3f norm = pose.normal();

                // Front (+Z) face: UV (0,0) top-left -> (1,1) bottom-right
                vc.vertex(mat, 0f, 0f, 0.501f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 0f, 0.501f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.501f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.501f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();

                // Back (-Z) face for world drop & item-frame rotation
                vc.vertex(mat, 1f, 0f, 0.499f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 0f, 0.499f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.499f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.499f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
            }
        }

        static ResourceLocation resolveClientIconTexture(ItemStack stack) {
            ResourceLocation fxId = killFxId(stack);
            if (fxId == null) return FALLBACK_ICON;

            ResourceLocation cached = CLIENT_ICON_CACHE.get(fxId);
            if (cached != null) return cached;

            ResourceLocation resolved = FALLBACK_ICON;
            KillFxDefinition def = KillFxRegistry.getDefinition(fxId);
            if (def != null && def.icon != null) {
                ResourceLocation candidate = def.icon;
                net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
                if (mc.getResourceManager().getResource(candidate).isPresent()) {
                    resolved = candidate;
                } else {
                    byte[] bytes = CharmCatalog.readTaczAssetBytes(candidate);
                    if (bytes != null) {
                        try {
                            com.mojang.blaze3d.platform.NativeImage img =
                                    com.mojang.blaze3d.platform.NativeImage.read(new ByteArrayInputStream(bytes));
                            ResourceLocation dynId = ResourceLocation.tryBuild(
                                    "taczmeshloader",
                                    "dynamic/killfx_icon/" + fxId.getNamespace() + "/" + fxId.getPath()
                            );
                            if (dynId != null) {
                                mc.getTextureManager().register(
                                        dynId, new net.minecraft.client.renderer.texture.DynamicTexture(img));
                                resolved = dynId;
                            } else {
                                img.close();
                            }
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            CLIENT_ICON_CACHE.put(fxId, resolved);
            return resolved;
        }
    }
}
