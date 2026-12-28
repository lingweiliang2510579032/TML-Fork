package com.example.taczmeshloader.killicon;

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
 * Generic HUD Kill Icon card item ({@code taczmeshloader:killicon_card}).
 * Carries {@code {"KillIconId": "<ns>:<id>"}} NBT identifying the {@link KillIconDefinition}.
 */
public class KillIconCardItem extends Item {

    public static final String TAG_KILLICON_ID = KillIconLogic.TAG_ITEM_KILLICON_ID;
    public static final String TAG_WEAPON_KILLICON_ID = KillIconLogic.TAG_WEAPON_KILLICON_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/item/killicon_card.png");

    private static final Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

    public KillIconCardItem(Properties properties) {
        super(properties);
    }

    @Nullable
    public static ResourceLocation killIconId(@Nullable ItemStack stack) {
        return KillIconLogic.readItemKillIconId(stack);
    }

    @Nullable
    public static ResourceLocation weaponKillIconId(@Nullable ItemStack weaponStack) {
        return KillIconLogic.readWeaponKillIconId(weaponStack);
    }

    @Nullable
    public static String rawWeaponKillIconId(@Nullable ItemStack weaponStack) {
        return KillIconLogic.rawWeaponKillIconId(weaponStack);
    }

    public static boolean hasWeaponKillIcon(@Nullable ItemStack weaponStack) {
        return KillIconLogic.rawWeaponKillIconId(weaponStack) != null;
    }

    public static ItemStack create(ResourceLocation killIconId) {
        return create(killIconId, 1);
    }

    public static ItemStack create(ResourceLocation killIconId, int count) {
        return KillIconLogic.createCardStack(ModItems.KILLICON_CARD.get(), killIconId, count);
    }

    public static void clearClientIconCache() {
        CLIENT_ICON_CACHE.clear();
    }

    @Override
    public @NotNull Component getName(@NotNull ItemStack stack) {
        ResourceLocation id = killIconId(stack);
        if (id == null) {
            return super.getName(stack);
        }
        KillIconDefinition def = KillIconRegistry.getDefinition(id);
        if (def != null && def.displayNameKey != null && !def.displayNameKey.isBlank()) {
            return Component.translatable(def.displayNameKey);
        }
        return Component.translatable("killicon." + id.getNamespace() + "." + id.getPath() + ".name");
    }

    @Override
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level level,
                                @NotNull List<Component> tooltip, @NotNull TooltipFlag flag) {
        tooltip.add(Component.translatable("taczmeshloader.tooltip.killicon.usage").withStyle(ChatFormatting.GRAY));
        ResourceLocation id = killIconId(stack);
        if (id != null) {
            KillIconDefinition def = KillIconRegistry.getDefinition(id);
            if (def != null && !def.compatibleTags.isEmpty()) {
                tooltip.add(Component.translatable(
                        "taczmeshloader.tooltip.killicon.tags",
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
                        Component.translatable("message.taczmeshloader.killicon.need_weapon")
                                .withStyle(ChatFormatting.RED),
                        true
                );
            }
            return InteractionResultHolder.fail(card);
        }

        ResourceLocation iconId = killIconId(card);
        if (iconId == null) {
            return InteractionResultHolder.fail(card);
        }

        if (level.isClientSide) {
            return InteractionResultHolder.sidedSuccess(card, true);
        }

        KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
        if (def == null) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killicon.unknown").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        ResourceLocation displayId = ManageGunCharmC2SPacket.resolveWeaponDisplayId(other);
        if (!KillIconRegistry.supportsKillIconSlot(weaponId, displayId)) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killicon.no_slot").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(other, weaponId);
        Set<String> weaponTags = ManageGunCharmC2SPacket.collectWeaponTags(other, weaponId);
        if (!KillIconLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killicon.incompatible").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        if (iconId.equals(KillIconLogic.readWeaponKillIconId(other))) {
            return InteractionResultHolder.pass(card);
        }

        CharmLogic.SlotInventory inv = KillIconLogic.playerInventoryWithOffhand(player.getInventory());
        int weaponSlot = otherHand == InteractionHand.MAIN_HAND
                ? player.getInventory().selected
                : player.getInventory().items.size();
        int preferredCardSlot = hand == InteractionHand.MAIN_HAND
                ? player.getInventory().selected
                : player.getInventory().items.size();
        boolean creative = player.getAbilities().instabuild;

        KillIconLogic.Result result = KillIconLogic.installOrSwap(
                inv, weaponSlot, ModItems.KILLICON_CARD.get(), iconId, creative, preferredCardSlot);

        switch (result) {
            case SUCCESS -> {
                player.getInventory().setChanged();
                player.containerMenu.broadcastChanges();
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.applied", getName(card))
                                .withStyle(ChatFormatting.GOLD),
                        true
                );
                return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), false);
            }
            case INVENTORY_FULL -> {
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.inventory_full")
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
                        renderer = new KillIconCardRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            });
        }

        private static final class KillIconCardRenderer extends net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer {

            KillIconCardRenderer(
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

                vc.vertex(mat, 0f, 0f, 0.501f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 0f, 0.501f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.501f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.501f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, 1f).endVertex();

                vc.vertex(mat, 1f, 0f, 0.499f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 0f, 0.499f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.499f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.499f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(packedLight).normal(norm, 0f, 0f, -1f).endVertex();
            }
        }

        static ResourceLocation resolveClientIconTexture(ItemStack stack) {
            ResourceLocation iconId = killIconId(stack);
            if (iconId == null) return FALLBACK_ICON;

            ResourceLocation cached = CLIENT_ICON_CACHE.get(iconId);
            if (cached != null) return cached;

            ResourceLocation resolved = FALLBACK_ICON;
            KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
            if (def != null) {
                ResourceLocation candidate = def.icon != null ? def.icon : def.texture;
                if (candidate != null) {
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
                                        "dynamic/killicon_icon/" + iconId.getNamespace() + "/" + iconId.getPath()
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
            }
            CLIENT_ICON_CACHE.put(iconId, resolved);
            return resolved;
        }
    }
}
