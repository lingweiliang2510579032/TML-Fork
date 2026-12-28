package com.example.taczmeshloader.client;

import com.example.taczmeshloader.TacZMeshLoaderMod;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.util.TmlItemData;
import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.gui.components.refit.IStackTooltip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.function.Consumer;

/**
 * Skin slot button rendered inside the Z-key refit bar matching TaCZ's native slot styling.
 */
@OnlyIn(Dist.CLIENT)
public class GunSkinSlot extends Button implements IStackTooltip {

    private static final int SLASH_ICON_U = GunRefitScreen.ICON_UV_SIZE * 6;
    private static final ResourceLocation SKIN_ICON =
            ResourceLocation.fromNamespaceAndPath(TacZMeshLoaderMod.MOD_ID, "textures/gui/skin_slot_icon.png");
    private static final int ICON_SIZE = GunRefitScreen.ICON_UV_SIZE;

    private final Inventory inventory;
    private final int gunSlot;
    private final boolean selected;

    public GunSkinSlot(int x, int y, Inventory inventory, int gunSlot, boolean selected, OnPress onPress) {
        super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
        this.inventory = inventory;
        this.gunSlot = gunSlot;
        this.selected = selected;
    }

    private ItemStack cardStack() {
        ItemStack gun = inventory.getItem(gunSlot);
        GunSkinCatalog.Info info = GunSkinCatalog.refittable(gun);
        if (info == null) return ItemStack.EMPTY;
        String skin = installedSkin(gun, info);
        if (skin.isEmpty() || skin.equals(info.ids.get(0))) return ItemStack.EMPTY;
        ResourceLocation id = SkinWeapon.id(gun);
        return id == null ? ItemStack.EMPTY : SkinCardItem.create(id, skin, 1);
    }

    public static String installedSkin(ItemStack gun, GunSkinCatalog.Info info) {
        CompoundTag tag = TmlItemData.getTag(gun);
        if (tag == null || !tag.contains(info.nbtKey)) return "";
        return tag.getString(info.nbtKey);
    }

    @Override
    public void renderTooltip(Consumer<ItemStack> consumer) {
        if (!this.isHoveredOrFocused()) return;
        ItemStack card = cardStack();
        if (!card.isEmpty()) consumer.accept(card);
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        ItemStack gun = inventory.getItem(gunSlot);
        GunSkinCatalog.Info info = GunSkinCatalog.refittable(gun);
        ItemStack card = cardStack();
        int x = this.getX();
        int y = this.getY();

        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        if (this.isHoveredOrFocused() || selected) {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x, y, 0, 0, width, height,
                    GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
        } else {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x + 1, y + 1, 1, 1, width - 2, height - 2,
                    GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
        }

        if (info == null) {
            graphics.blit(GunRefitScreen.ICONS_TEXTURE, x + 2, y + 2, width - 4, height - 4,
                    SLASH_ICON_U, 0, GunRefitScreen.ICON_UV_SIZE, GunRefitScreen.ICON_UV_SIZE,
                    GunRefitScreen.getSlotsTextureWidth(), GunRefitScreen.ICON_UV_SIZE);
        } else if (!card.isEmpty()) {
            graphics.renderItem(card, x + 1, y + 1);
        } else {
            graphics.blit(SKIN_ICON, x + 2, y + 2, width - 4, height - 4,
                    0, 0, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
        }
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();

        if (this.isHoveredOrFocused()) {
            Minecraft mc = Minecraft.getInstance();
            Font font = mc.font;
            Component label = Component.translatable("taczmeshloader.type.skin.name");
            int screenW = mc.getWindow().getGuiScaledWidth();
            int screenH = mc.getWindow().getGuiScaledHeight();
            boolean empty = card.isEmpty();
            int nameY = (y > screenH - 48)
                    ? (selected && !empty ? y - 20 : y - 10)
                    : (y + 20 + (selected && !empty ? 10 : 0));
            int halfW = font.width(label) / 2;
            int centerX = x + width / 2;
            if (screenW > halfW * 2 + 8) {
                centerX = Math.max(halfW + 4, Math.min(screenW - halfW - 4, centerX));
            }
            graphics.drawCenteredString(font, label, centerX, nameY, 0xFFFFFF);
        }
    }
}
