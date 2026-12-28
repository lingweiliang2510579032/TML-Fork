package com.example.taczmeshloader.item;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.TmlNativeImageIO;
import com.mojang.blaze3d.platform.NativeImage;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.fml.loading.FMLEnvironment;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 皮肤卡（通用物品）：一张卡对应“某把武器/近战的某套皮肤”。
 *
 * <p>图标优先读皮肤包声明的 {@code extras.skins[].icon}；若未声明，则自动基于对应皮肤或武器的
 * {@code slot} 贴图合成带高对比区分边框的动态卡片图标，兜底 {@code textures/item/skin_card.png}。</p>
 */
public class SkinCardItem extends Item {

    /** 存皮肤选择的 NBT 键（与 geo extras 的 skin_nbt_key 默认值一致）。 */
    public static final String SKIN_NBT_KEY = "MeshSkin";

    public static final String TAG_GUN_ID = "GunId";
    public static final String TAG_SKIN = "Skin";

    public static final ResourceLocation FALLBACK_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/item/skin_card.png");

    public SkinCardItem(Properties properties) {
        super(properties);
    }

    /** 这张卡描述的武器 id。 */
    @Nullable
    public static ResourceLocation gunId(ItemStack stack) {
        if (stack.getTag() == null || !stack.getTag().contains(TAG_GUN_ID)) return null;
        return ResourceLocation.tryParse(stack.getTag().getString(TAG_GUN_ID));
    }

    /** 这张卡描述的皮肤 id。 */
    public static String skinId(ItemStack stack) {
        return stack.getTag() == null ? "" : stack.getTag().getString(TAG_SKIN);
    }

    public static ItemStack create(ResourceLocation gunId, String skin, int count) {
        ItemStack stack = new ItemStack(ModItems.SKIN_CARD.get(), count);
        stack.getOrCreateTag().putString(TAG_GUN_ID, gunId.toString());
        stack.getOrCreateTag().putString(TAG_SKIN, skin);
        return stack;
    }

    public static void clearClientIconCache() {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.clearCache();
        }
    }

    @Override
    public @NotNull Component getName(@NotNull ItemStack stack) {
        String skin = displayName(gunId(stack), skinId(stack));
        if (skin.isEmpty()) return Component.translatable("item.taczmeshloader.skin_card");
        return Component.translatable("item.taczmeshloader.skin_card.named", skin);
    }

    /** 皮肤显示名：只在客户端读枪包数据（服务端退化成 id），用 dist 守卫避免专用服务器踩到客户端类。 */
    private static String displayName(ResourceLocation gunId, String skinId) {
        if (FMLEnvironment.dist != Dist.CLIENT) {
            return skinId == null ? "" : skinId;
        }
        try {
            return GunSkinCatalog.skinName(gunId, skinId);
        } catch (Throwable t) {
            return skinId == null ? "" : skinId;
        }
    }

    private static String gunDisplayName(ResourceLocation gunId) {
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
    public void appendHoverText(@NotNull ItemStack stack, @Nullable Level level,
                                @NotNull List<Component> tooltip, @NotNull TooltipFlag flag) {
        ResourceLocation gun = gunId(stack);
        tooltip.add(Component.translatable("item.taczmeshloader.skin_card.tip.gun",
                        gunDisplayName(gun)).withStyle(ChatFormatting.AQUA));
        tooltip.add(Component.translatable("item.taczmeshloader.skin_card.tip.use").withStyle(ChatFormatting.DARK_GRAY));
    }

    @Override
    public @NotNull InteractionResultHolder<ItemStack> use(@NotNull Level level, @NotNull Player player,
                                                           @NotNull InteractionHand hand) {
        ItemStack card = player.getItemInHand(hand);
        InteractionHand other = hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack target = player.getItemInHand(other);
        ResourceLocation gunId = gunId(card);
        String skin = skinId(card);

        if (gunId == null || skin.isEmpty() || SkinWeapon.id(target) == null) {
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
        String key = SKIN_NBT_KEY;
        target.getOrCreateTag().putString(key, skin);
        if (!player.getAbilities().instabuild) card.shrink(1);
        return InteractionResultHolder.success(card);
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        if (FMLEnvironment.dist == Dist.CLIENT) {
            ClientRender.init(consumer);
        }
    }

    @OnlyIn(Dist.CLIENT)
    private static final class ClientRender {

        private static final Map<String, ResourceLocation> CLIENT_ICON_CACHE = new ConcurrentHashMap<>();

        private ClientRender() {}

        static void clearCache() {
            CLIENT_ICON_CACHE.clear();
        }

        static void init(Consumer<IClientItemExtensions> consumer) {
            consumer.accept(new IClientItemExtensions() {
                private BlockEntityWithoutLevelRenderer renderer;

                @Override
                public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                    if (renderer == null) {
                        Minecraft mc = Minecraft.getInstance();
                        renderer = new SkinCardRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels());
                    }
                    return renderer;
                }
            });
        }

        private static final class SkinCardRenderer extends BlockEntityWithoutLevelRenderer {

            SkinCardRenderer(BlockEntityRenderDispatcher dispatcher, EntityModelSet modelSet) {
                super(dispatcher, modelSet);
            }

            @Override
            public void renderByItem(
                    ItemStack stack,
                    ItemDisplayContext displayContext,
                    com.mojang.blaze3d.vertex.PoseStack poseStack,
                    MultiBufferSource buffer,
                    int packedLight,
                    int packedOverlay
            ) {
                ResourceLocation tex = resolveClientIconTexture(stack);
                com.mojang.blaze3d.vertex.VertexConsumer vc = buffer.getBuffer(RenderType.entityTranslucent(tex));
                com.mojang.blaze3d.vertex.PoseStack.Pose pose = poseStack.last();
                org.joml.Matrix4f mat = pose.pose();
                org.joml.Matrix3f norm = pose.normal();

                int light = displayContext == ItemDisplayContext.GUI
                        ? net.minecraft.client.renderer.LightTexture.FULL_BRIGHT
                        : packedLight;

                vc.vertex(mat, 0f, 0f, 0.501f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 0f, 0.501f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.501f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, 1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.501f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, 1f).endVertex();

                vc.vertex(mat, 1f, 0f, 0.499f).color(255, 255, 255, 255).uv(0f, 1f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 0f, 0.499f).color(255, 255, 255, 255).uv(1f, 1f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 0f, 1f, 0.499f).color(255, 255, 255, 255).uv(1f, 0f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, -1f).endVertex();
                vc.vertex(mat, 1f, 1f, 0.499f).color(255, 255, 255, 255).uv(0f, 0f).overlayCoords(packedOverlay).uv2(light).normal(norm, 0f, 0f, -1f).endVertex();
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

            // 1. Explicit per-skin icon declared in geo extras.skins[].icon
            ResourceLocation explicitIcon = GunSkinCatalog.skinIcon(gunId, skin);
            if (explicitIcon != null) {
                resolved = loadDirectOrDynamic(mc, explicitIcon,
                        "dynamic/skin_card_icon/" + gunId.getNamespace() + "/"
                                + sanitizeSegment(gunId.getPath()) + "/" + sanitizeSegment(skin));
            }

            // 2. Fallback: synthesize distinct card framing around per-skin slot or weapon slot texture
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
                    NativeImage img = TmlNativeImageIO.read(new ByteArrayInputStream(bytes));
                    ResourceLocation dynId = ResourceLocation.tryBuild("taczmeshloader", dynPath);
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
                            src = TmlNativeImageIO.read(is);
                        }
                    }
                }
                if (src == null) {
                    byte[] bytes = CharmCatalog.readTaczAssetBytes(slotLoc);
                    if (bytes != null) {
                        src = TmlNativeImageIO.read(new ByteArrayInputStream(bytes));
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

                // Small gold skin-card badge in top-left corner (9..25, 9..21)
                for (int y = 9; y < 22; y++) {
                    for (int x = 9; x < 26; x++) {
                        boolean edge = x == 9 || x == 25 || y == 9 || y == 21;
                        card.setPixelRGBA(x, y, edge ? 0xFF8C5A08 : 0xFFFFD15C);
                    }
                }

                // Blit weapon/skin slot centered inside [14..114, 14..114]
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
                        "taczmeshloader",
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
