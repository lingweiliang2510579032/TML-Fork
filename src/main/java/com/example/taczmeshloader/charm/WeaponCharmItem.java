package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.TacZMeshLoaderMod;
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
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Generic weapon charm / doll item ({@code taczmeshloader:weapon_charm}).
 * Carries {@code {"CharmId": "<ns>:<id>"}} NBT identifying the {@link CharmDefinition}.
 *
 * <p>Item icons are decoded asynchronously off-thread and uploaded to GPU textures with a strict
 * per-frame upload budget so opening creative tabs or large charm pickers never causes frame hitches.</p>
 */
public class WeaponCharmItem extends Item {

    public static final String TAG_CHARM_ID = CharmLogic.TAG_ITEM_CHARM_ID;
    public static final String TAG_GUN_CHARM_ID = CharmLogic.TAG_GUN_CHARM_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/item/weapon_charm.png");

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
        return CharmLogic.hasGunCharm(gunStack);
    }

    public static ItemStack equippedDisplayStack(@Nullable ItemStack gunStack) {
        if (gunStack == null || gunStack.isEmpty()) {
            return ItemStack.EMPTY;
        }
        ItemStack ext = BrainlayersCharmCompat.readGunCharmItem(gunStack);
        if (!ext.isEmpty()) {
            return ext;
        }
        ResourceLocation charmId = gunCharmId(gunStack);
        return charmId == null ? ItemStack.EMPTY : create(charmId);
    }

    public static ItemStack create(ResourceLocation charmId) {
        return create(charmId, 1);
    }

    public static ItemStack create(ResourceLocation charmId, int count) {
        return CharmLogic.createCharmStack(com.example.taczmeshloader.item.ModItems.WEAPON_CHARM.get(), charmId, count);
    }

    public static void clearClientIconCache() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.clearCache();
        }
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
        ResourceLocation id = charmId(stack);
        if (id != null) {
            CharmDefinition def = CharmCatalog.get(id);
            if (def != null) {
                String typeKey = def.isDoll()
                        ? "taczmeshloader.charm.mount_type.doll"
                        : "taczmeshloader.charm.mount_type.pendant";
                tooltip.add(Component.translatable(
                        "taczmeshloader.tooltip.charm.category",
                        Component.translatable(typeKey),
                        def.category().toUpperCase(Locale.ROOT)
                ).withStyle(ChatFormatting.AQUA));
            }
            tooltip.add(Component.translatable("taczmeshloader.tooltip.charm.usage").withStyle(ChatFormatting.GRAY));
            if (def != null && !def.compatibleTags().isEmpty()) {
                tooltip.add(Component.translatable(
                        "taczmeshloader.tooltip.charm.tags",
                        String.join(", ", def.compatibleTags())
                ).withStyle(ChatFormatting.DARK_AQUA));
            }
            if (flag.isAdvanced()) {
                tooltip.add(Component.literal(id.toString()).withStyle(ChatFormatting.DARK_GRAY));
            }
        } else {
            tooltip.add(Component.translatable("taczmeshloader.tooltip.charm.usage").withStyle(ChatFormatting.GRAY));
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
    @Mod.EventBusSubscriber(modid = TacZMeshLoaderMod.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
    public static final class ClientRender {

        private static final int MAX_UPLOADS_PER_FRAME = 4;
        private static final java.util.Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE =
                new java.util.concurrent.ConcurrentHashMap<>();
        private static final java.util.Set<ResourceLocation> PENDING_ICON_DECODES =
                java.util.concurrent.ConcurrentHashMap.newKeySet();
        private static final java.util.concurrent.ConcurrentLinkedQueue<DecodedIcon> READY_ICON_UPLOADS =
                new java.util.concurrent.ConcurrentLinkedQueue<>();

        private record DecodedIcon(ResourceLocation charmId, com.mojang.blaze3d.platform.NativeImage image) {}

        private static final java.util.concurrent.ExecutorService ICON_DECODER_POOL =
                java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "TML-CharmIconDecoder");
                    t.setDaemon(true);
                    return t;
                });
        private static int uploadsThisFrame = 0;

        private ClientRender() {}

        static void clearCache() {
            CLIENT_ICON_CACHE.clear();
            PENDING_ICON_DECODES.clear();
            DecodedIcon stale;
            while ((stale = READY_ICON_UPLOADS.poll()) != null) {
                try {
                    stale.image().close();
                } catch (Throwable ignored) {
                }
            }
        }

        @net.minecraftforge.eventbus.api.SubscribeEvent
        public static void onRenderTick(net.minecraftforge.event.TickEvent.RenderTickEvent event) {
            if (event.phase == net.minecraftforge.event.TickEvent.RenderTickEvent.Phase.START) {
                uploadsThisFrame = 0;
                drainUploadBudget();
            }
        }

        private static void drainUploadBudget() {
            if (READY_ICON_UPLOADS.isEmpty() || uploadsThisFrame >= MAX_UPLOADS_PER_FRAME) {
                return;
            }
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return;
            while (uploadsThisFrame < MAX_UPLOADS_PER_FRAME) {
                DecodedIcon decoded = READY_ICON_UPLOADS.poll();
                if (decoded == null) break;
                uploadsThisFrame++;
                ResourceLocation charmId = decoded.charmId();
                try {
                    ResourceLocation dynId = ResourceLocation.tryBuild(
                            "taczmeshloader",
                            "dynamic/charm_icon/" + charmId.getNamespace() + "/" + charmId.getPath()
                    );
                    if (dynId != null) {
                        mc.getTextureManager().register(dynId,
                                new net.minecraft.client.renderer.texture.DynamicTexture(decoded.image()));
                        CLIENT_ICON_CACHE.put(charmId, dynId);
                    } else {
                        decoded.image().close();
                        CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
                    }
                } catch (Throwable ignored) {
                    try {
                        decoded.image().close();
                    } catch (Throwable ignored2) {
                    }
                    CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
                }
            }
        }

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

        public static ResourceLocation resolveClientIconTexture(@Nullable ItemStack stack) {
            return resolveClientIconTexture(charmId(stack));
        }

        public static ResourceLocation resolveClientIconTexture(@Nullable ResourceLocation charmId) {
            if (charmId == null) return FALLBACK_ICON;

            ResourceLocation cached = CLIENT_ICON_CACHE.get(charmId);
            if (cached != null) return cached;

            drainUploadBudget();
            cached = CLIENT_ICON_CACHE.get(charmId);
            if (cached != null) return cached;

            CharmDefinition def = CharmCatalog.get(charmId);
            if (def == null || def.icon() == null) {
                CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
                return FALLBACK_ICON;
            }

            final ResourceLocation candidate = def.icon();
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            try {
                if (mc != null && mc.getResourceManager().getResource(candidate).isPresent()) {
                    CLIENT_ICON_CACHE.put(charmId, candidate);
                    return candidate;
                }
            } catch (Throwable ignored) {
            }

            if (PENDING_ICON_DECODES.add(charmId)) {
                ICON_DECODER_POOL.execute(() -> decodeIconAsync(charmId, candidate));
            }
            return FALLBACK_ICON;
        }

        private static void decodeIconAsync(ResourceLocation charmId, ResourceLocation candidate) {
            try {
                byte[] bytes = CharmCatalog.readTaczAssetBytes(candidate);
                if (bytes == null) {
                    CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
                    return;
                }
                com.mojang.blaze3d.platform.NativeImage img =
                        com.mojang.blaze3d.platform.NativeImage.read(new java.io.ByteArrayInputStream(bytes));
                READY_ICON_UPLOADS.offer(new DecodedIcon(charmId, img));
            } catch (Throwable ignored) {
                CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
            } finally {
                PENDING_ICON_DECODES.remove(charmId);
            }
        }
    }
}
