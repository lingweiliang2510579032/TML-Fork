package com.example.taczmeshloader.killicon;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.item.ModItems;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generic HUD Kill Icon card item ({@code taczmeshloader:killicon_card}) for MC 1.21.1 NeoForge.
 * Carries {@code {"KillIconId": "<ns>:<id>"}} in {@code DataComponents.CUSTOM_DATA}.
 */
public class KillIconCardItem extends Item {

    public static final String TAG_KILLICON_ID = KillIconLogic.TAG_ITEM_KILLICON_ID;
    public static final String TAG_WEAPON_KILLICON_ID = KillIconLogic.TAG_WEAPON_KILLICON_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "textures/item/killicon_card.png");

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
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.clearCache();
        }
    }

    @Override
    public Component getName(ItemStack stack) {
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
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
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
        super.appendHoverText(stack, context, tooltip, flag);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack card = player.getItemInHand(hand);
        InteractionHand otherHand = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack other = player.getItemInHand(otherHand);
        ResourceLocation weaponId = SkinWeapon.killIconWeaponId(other);

        if (weaponId == null) {
            if (level.isClientSide) {
                player.displayClientMessage(
                        Component.translatable("message.taczmeshloader.killicon.need_weapon").withStyle(ChatFormatting.RED),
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

        ResourceLocation displayId = WeaponIdHelper.displayId(other);
        if (!KillIconRegistry.supportsKillIconSlot(weaponId, displayId)) {
            player.displayClientMessage(
                    Component.translatable("message.taczmeshloader.killicon.no_slot").withStyle(ChatFormatting.RED),
                    true
            );
            return InteractionResultHolder.fail(card);
        }

        if (!KillIconLogic.isCompatible(def, weaponId, null, Collections.emptySet())) {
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
                        Component.translatable("message.taczmeshloader.killicon.inventory_full").withStyle(ChatFormatting.RED),
                        true
                );
                return InteractionResultHolder.fail(card);
            }
            default -> {
                return InteractionResultHolder.fail(card);
            }
        }
    }

    @OnlyIn(Dist.CLIENT)
    public static final class ClientRender {

        private static final Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

        private ClientRender() {}

        static void clearCache() {
            CLIENT_ICON_CACHE.clear();
        }

        public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
            event.registerItem(new IClientItemExtensions() {
                private BlockEntityWithoutLevelRenderer renderer;

                @Override
                public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                    if (renderer == null) {
                        Minecraft mc = Minecraft.getInstance();
                        renderer = new KillIconCardRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            }, ModItems.KILLICON_CARD.get());
        }

        private static final class KillIconCardRenderer extends BlockEntityWithoutLevelRenderer {

            KillIconCardRenderer(BlockEntityRenderDispatcher dispatcher, EntityModelSet modelSet) {
                super(dispatcher, modelSet);
            }

            @Override
            public void renderByItem(
                    ItemStack stack,
                    ItemDisplayContext displayContext,
                    PoseStack poseStack,
                    MultiBufferSource buffer,
                    int packedLight,
                    int packedOverlay
            ) {
                ResourceLocation tex = resolveClientIconTexture(stack);
                VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(tex));
                PoseStack.Pose pose = poseStack.last();
                Matrix4f mat = pose.pose();
                int light = displayContext == ItemDisplayContext.GUI ? LightTexture.FULL_BRIGHT : packedLight;

                vc.addVertex(mat, 0f, 0f, 0.501f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 1f, 0f, 0.501f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 1f, 1f, 0.501f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 0f, 1f, 0.501f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, 1f);

                vc.addVertex(mat, 1f, 0f, 0.499f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 0f, 0f, 0.499f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 0f, 1f, 0.499f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 1f, 1f, 0.499f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(packedOverlay).setLight(light).setNormal(pose, 0f, 0f, -1f);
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
                    Minecraft mc = Minecraft.getInstance();
                    if (mc.getResourceManager().getResource(candidate).isPresent()) {
                        resolved = candidate;
                    } else {
                        byte[] bytes = CharmCatalog.readTaczAssetBytes(candidate);
                        if (bytes != null) {
                            try {
                                NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                                ResourceLocation dynId = ResourceLocation.tryBuild(
                                        TacZMeshLoaderMod.MOD_ID,
                                        "dynamic/killicon_icon/" + iconId.getNamespace() + "/" + iconId.getPath()
                                );
                                if (dynId != null) {
                                    mc.getTextureManager().register(dynId, new DynamicTexture(img));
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
