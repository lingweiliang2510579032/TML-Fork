package com.example.taczmeshloader.item;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.util.TmlItemData;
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
import net.minecraft.nbt.CompoundTag;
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
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generic weapon skin card item ({@code taczmeshloader:skin_card}) for MC 1.21.1 NeoForge.
 * Carries {@code GunId} and {@code Skin} inside {@code DataComponents.CUSTOM_DATA}.
 */
public class SkinCardItem extends Item {

    public static final String SKIN_NBT_KEY = "MeshSkin";
    public static final String TAG_GUN_ID = "GunId";
    public static final String TAG_SKIN = "Skin";

    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "textures/item/skin_card.png");

    public SkinCardItem(Properties properties) {
        super(properties);
    }

    @Nullable
    public static ResourceLocation gunId(@Nullable ItemStack stack) {
        CompoundTag tag = TmlItemData.getTag(stack);
        if (tag == null || !tag.contains(TAG_GUN_ID)) return null;
        return ResourceLocation.tryParse(tag.getString(TAG_GUN_ID));
    }

    public static String skinId(@Nullable ItemStack stack) {
        CompoundTag tag = TmlItemData.getTag(stack);
        return tag == null ? "" : tag.getString(TAG_SKIN);
    }

    public static ItemStack create(ResourceLocation gunId, String skin, int count) {
        ItemStack stack = new ItemStack(ModItems.SKIN_CARD.get(), Math.max(1, count));
        TmlItemData.updateTag(stack, tag -> {
            tag.putString(TAG_GUN_ID, gunId.toString());
            tag.putString(TAG_SKIN, skin);
        });
        return stack;
    }

    public static void clearClientIconCache() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.clearCache();
        }
    }

    @Override
    public Component getName(ItemStack stack) {
        String skin = displayName(gunId(stack), skinId(stack));
        if (skin.isEmpty()) return Component.translatable("item.taczmeshloader.skin_card");
        return Component.translatable("item.taczmeshloader.skin_card.named", skin);
    }

    private static String displayName(@Nullable ResourceLocation gunId, String skinId) {
        if (FMLEnvironment.dist != Dist.CLIENT) {
            return skinId == null ? "" : skinId;
        }
        try {
            return GunSkinCatalog.skinName(gunId, skinId);
        } catch (Throwable t) {
            return skinId == null ? "" : skinId;
        }
    }

    private static String gunDisplayName(@Nullable ResourceLocation gunId) {
        if (FMLEnvironment.dist != Dist.CLIENT) {
            return gunId == null ? "" : gunId.toString();
        }
        try {
            return GunSkinCatalog.gunName(gunId);
        } catch (Throwable t) {
            return gunId == null ? "" : gunId.toString();
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        ResourceLocation gun = gunId(stack);
        tooltip.add(Component.translatable("item.taczmeshloader.skin_card.tip.gun",
                gunDisplayName(gun)).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("item.taczmeshloader.skin_card.tip.use").withStyle(ChatFormatting.DARK_GRAY));
        super.appendHoverText(stack, context, tooltip, flag);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack card = player.getItemInHand(hand);
        InteractionHand other = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack target = player.getItemInHand(other);
        ResourceLocation gunId = gunId(card);
        String skin = skinId(card);
        ResourceLocation targetId = SkinWeapon.id(target);

        if (gunId == null || skin.isEmpty() || targetId == null) {
            if (level.isClientSide) {
                player.displayClientMessage(Component.translatable("item.taczmeshloader.skin_card.msg.need_gun")
                        .withStyle(ChatFormatting.RED), true);
            }
            return InteractionResultHolder.fail(card);
        }
        if (!SkinWeapon.matchesWeaponOrModePartner(gunId, target)) {
            if (level.isClientSide) {
                player.displayClientMessage(Component.translatable("item.taczmeshloader.skin_card.msg.wrong_gun")
                        .withStyle(ChatFormatting.RED), true);
            }
            return InteractionResultHolder.fail(card);
        }
        if (level.isClientSide) {
            player.displayClientMessage(Component.translatable("item.taczmeshloader.skin_card.msg.applied",
                    displayName(gunId, skin)).withStyle(ChatFormatting.AQUA), true);
            return InteractionResultHolder.sidedSuccess(card, true);
        }
        TmlItemData.updateTag(target, tag -> tag.putString(SKIN_NBT_KEY, skin));
        if (!player.getAbilities().instabuild) {
            card.shrink(1);
        }
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
        return InteractionResultHolder.success(card);
    }

    @OnlyIn(Dist.CLIENT)
    public static final class ClientRender {

        private static final Map<String, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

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
                        renderer = new SkinCardRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            }, ModItems.SKIN_CARD.get());
        }

        private static final class SkinCardRenderer extends BlockEntityWithoutLevelRenderer {

            SkinCardRenderer(BlockEntityRenderDispatcher dispatcher, EntityModelSet modelSet) {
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
            ResourceLocation gunId = gunId(stack);
            String skin = skinId(stack);
            if (gunId == null || skin.isEmpty()) return FALLBACK_ICON;

            String cacheKey = gunId + "|" + skin;
            ResourceLocation cached = CLIENT_ICON_CACHE.get(cacheKey);
            if (cached != null) return cached;

            Minecraft mc = Minecraft.getInstance();
            ResourceLocation resolved = null;

            ResourceLocation explicitIcon = GunSkinCatalog.skinIcon(gunId, skin);
            if (explicitIcon != null) {
                resolved = loadDirectOrDynamic(mc, explicitIcon,
                        "dynamic/skin_card_icon/" + gunId.getNamespace() + "/"
                                + sanitizeSegment(gunId.getPath()) + "/" + sanitizeSegment(skin));
            }

            if (resolved == null) {
                ResourceLocation slotCand = GunSkinCatalog.skinSlot(gunId, skin);
                if (slotCand == null) {
                    slotCand = GunSkinCatalog.weaponSlotFallback(gunId);
                }
                if (slotCand != null) {
                    resolved = buildSynthesizedCard(mc, slotCand, gunId, skin);
                }
            }

            if (resolved == null) {
                resolved = FALLBACK_ICON;
            }
            CLIENT_ICON_CACHE.put(cacheKey, resolved);
            return resolved;
        }

        @Nullable
        private static ResourceLocation loadDirectOrDynamic(Minecraft mc, ResourceLocation loc, String dynPath) {
            try {
                if (mc.getResourceManager() != null && mc.getResourceManager().getResource(loc).isPresent()) {
                    return loc;
                }
            } catch (Throwable ignored) {
            }
            byte[] bytes = CharmCatalog.readTaczAssetBytes(loc);
            if (bytes != null) {
                try {
                    NativeImage img = com.example.taczmeshloader.client.TmlNativeImageIO.read(new ByteArrayInputStream(bytes));
                    ResourceLocation dynId = ResourceLocation.tryBuild(TacZMeshLoaderMod.MOD_ID, dynPath);
                    if (dynId != null) {
                        mc.getTextureManager().register(dynId, new DynamicTexture(img));
                        return dynId;
                    }
                    img.close();
                } catch (Throwable ignored) {
                }
            }
            return null;
        }

        @Nullable
        private static ResourceLocation buildSynthesizedCard(Minecraft mc, ResourceLocation slotLoc,
                                                             ResourceLocation gunId, String skin) {
            NativeImage src = null;
            try {
                if (mc.getResourceManager() != null) {
                    var res = mc.getResourceManager().getResource(slotLoc);
                    if (res.isPresent()) {
                        try (InputStream is = res.get().open()) {
                            src = com.example.taczmeshloader.client.TmlNativeImageIO.read(is);
                        }
                    }
                }
                if (src == null) {
                    byte[] bytes = CharmCatalog.readTaczAssetBytes(slotLoc);
                    if (bytes != null) {
                        src = com.example.taczmeshloader.client.TmlNativeImageIO.read(new ByteArrayInputStream(bytes));
                    }
                }
                if (src == null) return null;

                final int size = 128;
                NativeImage card = new NativeImage(NativeImage.Format.RGBA, size, size, false);
                int accent = accentAbgrForSkin(skin);
                int borderOuter = 0xEE181D26;
                int bgInner = 0xE2242B38;

                for (int y = 0; y < size; y++) {
                    for (int x = 0; x < size; x++) {
                        int dEdge = Math.min(Math.min(x, size - 1 - x), Math.min(y, size - 1 - y));
                        int cornerDist = cornerDistance(x, y, size);
                        if (cornerDist > 12) {
                            card.setPixelRGBA(x, y, 0);
                        } else if (dEdge < 3 || (dEdge >= 3 && dEdge < 6 && cornerDist > 8)) {
                            card.setPixelRGBA(x, y, borderOuter);
                        } else if (dEdge < 7) {
                            card.setPixelRGBA(x, y, accent);
                        } else {
                            card.setPixelRGBA(x, y, bgInner);
                        }
                    }
                }

                for (int y = 9; y < 22; y++) {
                    for (int x = 9; x < 26; x++) {
                        boolean edge = x == 9 || x == 25 || y == 9 || y == 21;
                        card.setPixelRGBA(x, y, edge ? 0xFF8C5A08 : 0xFFFFD15C);
                    }
                }

                int sw = src.getWidth();
                int sh = src.getHeight();
                int box = 96;
                int ox = (size - box) / 2;
                int oy = (size - box) / 2;
                for (int dy = 0; dy < box; dy++) {
                    int sy = Math.min(sh - 1, (dy * sh) / box);
                    for (int dx = 0; dx < box; dx++) {
                        int sx = Math.min(sw - 1, (dx * sw) / box);
                        int abgr = src.getPixelRGBA(sx, sy);
                        int a = (abgr >>> 24) & 0xFF;
                        if (a <= 8) continue;
                        int dst = card.getPixelRGBA(ox + dx, oy + dy);
                        card.setPixelRGBA(ox + dx, oy + dy, blendOverAbgr(dst, abgr));
                    }
                }

                ResourceLocation dynId = ResourceLocation.tryBuild(
                        TacZMeshLoaderMod.MOD_ID,
                        "dynamic/skin_card_gen/" + gunId.getNamespace() + "/"
                                + sanitizeSegment(gunId.getPath()) + "/" + sanitizeSegment(skin));
                if (dynId != null) {
                    mc.getTextureManager().register(dynId, new DynamicTexture(card));
                    return dynId;
                }
                card.close();
                return null;
            } catch (Throwable ignored) {
                return null;
            } finally {
                if (src != null) src.close();
            }
        }

        private static int cornerDistance(int x, int y, int size) {
            int cx = x < 10 ? 10 - x : (x >= size - 10 ? x - (size - 11) : 0);
            int cy = y < 10 ? 10 - y : (y >= size - 10 ? y - (size - 11) : 0);
            return (int) Math.round(Math.hypot(cx, cy));
        }

        private static int accentAbgrForSkin(String skin) {
            float hue = ((skin.hashCode() & 0x7FFFFFFF) % 360) / 360.0f;
            int rgb = java.awt.Color.HSBtoRGB(hue, 0.72f, 0.95f);
            int r = (rgb >>> 16) & 0xFF;
            int g = (rgb >>> 8) & 0xFF;
            int b = rgb & 0xFF;
            return (0xFF << 24) | (b << 16) | (g << 8) | r;
        }

        private static int blendOverAbgr(int dst, int src) {
            int sa = (src >>> 24) & 0xFF;
            if (sa >= 250) return src;
            int sr = src & 0xFF, sg = (src >>> 8) & 0xFF, sb = (src >>> 16) & 0xFF;
            int dr = dst & 0xFF, dg = (dst >>> 8) & 0xFF, db = (dst >>> 16) & 0xFF, da = (dst >>> 24) & 0xFF;
            int inv = 255 - sa;
            int r = (sr * sa + dr * inv + 127) / 255;
            int g = (sg * sa + dg * inv + 127) / 255;
            int b = (sb * sa + db * inv + 127) / 255;
            int a = Math.max(da, sa);
            return (a << 24) | (b << 16) | (g << 8) | r;
        }

        private static String sanitizeSegment(String s) {
            String lower = s.toLowerCase(Locale.ROOT);
            StringBuilder sb = new StringBuilder(lower.length());
            for (int i = 0; i < lower.length(); i++) {
                char c = lower.charAt(i);
                if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-') {
                    sb.append(c);
                } else {
                    sb.append('_');
                }
            }
            return sb.length() == 0 ? "default" : sb.toString();
        }
    }
}
