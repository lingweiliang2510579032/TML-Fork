package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.item.ModItems;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Generic weapon charm / doll item ({@code taczmeshloader:weapon_charm}) for MC 1.21.1 NeoForge.
 * Carries {@code {"CharmId": "<ns>:<id>"}} in {@code DataComponents.CUSTOM_DATA}.
 */
public class WeaponCharmItem extends Item {

    public static final String TAG_CHARM_ID = CharmLogic.TAG_ITEM_CHARM_ID;
    public static final String TAG_GUN_CHARM_ID = CharmLogic.TAG_GUN_CHARM_ID;
    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "textures/item/weapon_charm.png");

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
        return CharmLogic.createCharmStack(ModItems.WEAPON_CHARM.get(), charmId, count);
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
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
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
        super.appendHoverText(stack, context, tooltip, flag);
    }

    @OnlyIn(Dist.CLIENT)
    public static final class ClientRender {

        private static final int MAX_UPLOADS_PER_TICK = 8;
        private static final Map<ResourceLocation, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();
        private static final Set<ResourceLocation> PENDING_ICON_DECODES = ConcurrentHashMap.newKeySet();
        private static final ConcurrentLinkedQueue<DecodedIcon> READY_ICON_UPLOADS = new ConcurrentLinkedQueue<>();

        private record DecodedIcon(ResourceLocation charmId, NativeImage image) {}

        private static final ExecutorService ICON_DECODER_POOL =
                Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "TML-CharmIconDecoder");
                    t.setDaemon(true);
                    return t;
                });

        private ClientRender() {}

        public static void registerClientExtensions(RegisterClientExtensionsEvent event) {
            event.registerItem(new IClientItemExtensions() {
                private BlockEntityWithoutLevelRenderer renderer;

                @Override
                public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                    if (renderer == null) {
                        Minecraft mc = Minecraft.getInstance();
                        renderer = new CharmItemRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            }, ModItems.WEAPON_CHARM.get());
        }

        public static void onClientTick(ClientTickEvent.Post event) {
            drainUploadBudget(MAX_UPLOADS_PER_TICK);
        }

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

        private static void drainUploadBudget(int limit) {
            if (READY_ICON_UPLOADS.isEmpty()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc == null || mc.getTextureManager() == null) return;
            int uploaded = 0;
            while (uploaded < limit) {
                DecodedIcon decoded = READY_ICON_UPLOADS.poll();
                if (decoded == null) break;
                uploaded++;
                ResourceLocation charmId = decoded.charmId();
                try {
                    ResourceLocation dynId = ResourceLocation.tryBuild(
                            TacZMeshLoaderMod.MOD_ID,
                            "dynamic/charm_icon/" + charmId.getNamespace() + "/" + charmId.getPath()
                    );
                    if (dynId != null) {
                        mc.getTextureManager().register(dynId, new DynamicTexture(decoded.image()));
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

        private static final class CharmItemRenderer extends BlockEntityWithoutLevelRenderer {

            CharmItemRenderer(BlockEntityRenderDispatcher dispatcher, EntityModelSet modelSet) {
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

                // Front (+Z) face
                vc.addVertex(mat, 0f, 0f, 0.501f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 1f, 0f, 0.501f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 1f, 1f, 0.501f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);
                vc.addVertex(mat, 0f, 1f, 0.501f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, 1f);

                // Back (-Z) face
                vc.addVertex(mat, 1f, 0f, 0.499f).setColor(255, 255, 255, 255).setUv(0f, 1f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 0f, 0f, 0.499f).setColor(255, 255, 255, 255).setUv(1f, 1f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 0f, 1f, 0.499f).setColor(255, 255, 255, 255).setUv(1f, 0f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, -1f);
                vc.addVertex(mat, 1f, 1f, 0.499f).setColor(255, 255, 255, 255).setUv(0f, 0f).setOverlay(packedOverlay).setLight(packedLight).setNormal(pose, 0f, 0f, -1f);
            }
        }

        public static ResourceLocation resolveClientIconTexture(@Nullable ItemStack stack) {
            return resolveClientIconTexture(charmId(stack));
        }

        public static ResourceLocation resolveClientIconTexture(@Nullable ResourceLocation charmId) {
            if (charmId == null) return FALLBACK_ICON;

            ResourceLocation cached = CLIENT_ICON_CACHE.get(charmId);
            if (cached != null) return cached;

            drainUploadBudget(4);
            cached = CLIENT_ICON_CACHE.get(charmId);
            if (cached != null) return cached;

            CharmDefinition def = CharmCatalog.get(charmId);
            if (def == null || def.icon() == null) {
                CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
                return FALLBACK_ICON;
            }

            final ResourceLocation candidate = def.icon();
            Minecraft mc = Minecraft.getInstance();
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
                NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                READY_ICON_UPLOADS.offer(new DecodedIcon(charmId, img));
            } catch (Throwable ignored) {
                CLIENT_ICON_CACHE.put(charmId, FALLBACK_ICON);
            } finally {
                PENDING_ICON_DECODES.remove(charmId);
            }
        }
    }
}
