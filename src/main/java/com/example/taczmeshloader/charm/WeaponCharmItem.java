package com.example.taczmeshloader.charm;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Generic weapon charm item ({@code taczmeshloader:weapon_charm}).
 * Carries {@code {"CharmId": "<ns>:<id>"}} NBT identifying the {@link CharmDefinition}.
 */
public class WeaponCharmItem extends Item {

    public static final String TAG_CHARM_ID = CharmLogic.TAG_ITEM_CHARM_ID;
    public static final String TAG_GUN_CHARM_ID = CharmLogic.TAG_GUN_CHARM_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/item/weapon_charm.png");

    private static final Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

    public WeaponCharmItem(Properties properties) {
        super(properties);
    }

    @Nullable
    public static ResourceLocation charmId(@Nullable ItemStack stack) {
        return CharmLogic.readItemCharmId(stack);
    }

    @Nullable
    public static ResourceLocation gunCharmId(@Nullable ItemStack gunStack) {
        return CharmLogic.readGunCharmId(gunStack);
    }

    @Nullable
    public static String rawGunCharmId(@Nullable ItemStack gunStack) {
        return CharmLogic.rawGunCharmId(gunStack);
    }

    public static boolean hasGunCharm(@Nullable ItemStack gunStack) {
        return CharmLogic.rawGunCharmId(gunStack) != null;
    }

    public static ItemStack create(ResourceLocation charmId) {
        return create(charmId, 1);
    }

    public static ItemStack create(ResourceLocation charmId, int count) {
        return CharmLogic.createCharmStack(com.example.taczmeshloader.item.ModItems.WEAPON_CHARM.get(), charmId, count);
    }

    public static void clearClientIconCache() {
        CLIENT_ICON_CACHE.clear();
    }

    @Override
    public Component getName(ItemStack stack) {
        ResourceLocation id = charmId(stack);
        if (id == null) {
            return super.getName(stack);
        }
        CharmDefinition def = CharmCatalog.get(id);
        if (def != null && def.displayNameKey() != null && !def.displayNameKey().isBlank()) {
            return Component.translatable(def.displayNameKey());
        }
        return Component.translatable("charm." + id.getNamespace() + "." + id.getPath() + ".name");
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("taczmeshloader.tooltip.charm.usage").withStyle(ChatFormatting.GRAY));
        ResourceLocation id = charmId(stack);
        if (id != null) {
            CharmDefinition def = CharmCatalog.get(id);
            if (def != null && !def.compatibleTags().isEmpty()) {
                tooltip.add(Component.translatable(
                        "taczmeshloader.tooltip.charm.tags",
                        String.join(", ", def.compatibleTags())
                ).withStyle(ChatFormatting.DARK_AQUA));
            }
            if (flag.isAdvanced()) {
                tooltip.add(Component.literal(id.toString()).withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        super.appendHoverText(stack, level, tooltip, flag);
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
                        renderer = new CharmItemRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            });
        }

        private static final class CharmItemRenderer extends net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer {

            CharmItemRenderer(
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
            ResourceLocation charmId = charmId(stack);
            if (charmId == null) return FALLBACK_ICON;

            ResourceLocation cached = CLIENT_ICON_CACHE.get(charmId);
            if (cached != null) return cached;

            ResourceLocation resolved = FALLBACK_ICON;
            CharmDefinition def = CharmCatalog.get(charmId);
            if (def != null && def.icon() != null) {
                ResourceLocation candidate = def.icon();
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
                                    "dynamic/charm_icon/" + charmId.getNamespace() + "/" + charmId.getPath()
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
            CLIENT_ICON_CACHE.put(charmId, resolved);
            return resolved;
        }
    }
}
