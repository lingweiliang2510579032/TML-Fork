package com.example.taczmeshloader.killicon;

import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.gui.components.refit.IComponentTooltip;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Kill Icon type slot and inventory card picker slot for Z-key weapon refit screens.
 */
@OnlyIn(Dist.CLIENT)
public class GunKillIconSlot extends Button implements IComponentTooltip {

    private static final int ICON_SIZE = GunRefitScreen.ICON_UV_SIZE; // 32
    private static final int SLASH_ICON_U = GunRefitScreen.ICON_UV_SIZE * 6;
    private static final ResourceLocation KILLICON_ICON =
            ResourceLocation.tryBuild("taczmeshloader", "textures/gui/killicon_slot_icon.png");

    private final Inventory inventory;
    private final int weaponSlot;
    private final boolean selected;
    private final boolean slotSupported;
    @Nullable
    private final Runnable onQuickUnequip;

    public GunKillIconSlot(
            int x,
            int y,
            Inventory inventory,
            int weaponSlot,
            boolean selected,
            boolean slotSupported,
            @Nullable Runnable onQuickUnequip,
            OnPress onPress
    ) {
        super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
        this.inventory = inventory;
        this.weaponSlot = weaponSlot;
        this.selected = selected;
        this.slotSupported = slotSupported;
        this.onQuickUnequip = onQuickUnequip;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 1 && visible && clicked(mouseX, mouseY) && onQuickUnequip != null && !equippedStack().isEmpty()) {
            playDownSound(Minecraft.getInstance().getSoundManager());
            onQuickUnequip.run();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void renderTooltip(Consumer<List<Component>> consumer) {
        if (!this.isHoveredOrFocused()) return;
        ItemStack equipped = equippedStack();
        if (!equipped.isEmpty()) {
            List<Component> lines = new ArrayList<>(IComponentTooltip.getTooltipFromItem(equipped));
            lines.add(Component.translatable("taczmeshloader.refit.killicon.quick_unequip")
                    .withStyle(ChatFormatting.DARK_GRAY));
            consumer.accept(lines);
            return;
        }
        if (!slotSupported) {
            consumer.accept(List.of(
                    Component.translatable("taczmeshloader.type.killicon.name"),
                    Component.translatable("taczmeshloader.refit.killicon.no_slot").withStyle(ChatFormatting.RED)
            ));
            return;
        }
        consumer.accept(List.of(
                Component.translatable("taczmeshloader.type.killicon.name"),
                Component.translatable("taczmeshloader.refit.killicon.empty_tooltip").withStyle(ChatFormatting.GRAY)
        ));
    }

    @Override
    public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        int x = getX();
        int y = getY();

        if (isHoveredOrFocused() || selected) {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x, y, 0, 0, width, height,
                    GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
        } else {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x + 1, y + 1, 1, 1, width - 2, height - 2,
                    GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
        }

        ItemStack equipped = equippedStack();
        boolean empty = equipped.isEmpty();
        if (!empty) {
            graphics.renderItem(equipped, x + 1, y + 1);
        } else if (!slotSupported) {
            graphics.blit(GunRefitScreen.ICONS_TEXTURE, x + 2, y + 2, width - 4, height - 4,
                    SLASH_ICON_U, 0, GunRefitScreen.ICON_UV_SIZE, GunRefitScreen.ICON_UV_SIZE,
                    GunRefitScreen.getSlotsTextureWidth(), GunRefitScreen.ICON_UV_SIZE);
        } else {
            graphics.blit(KILLICON_ICON, x + 2, y + 2, width - 4, height - 4,
                    0, 0, ICON_SIZE, ICON_SIZE, ICON_SIZE, ICON_SIZE);
        }

        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();

        if (isHoveredOrFocused()) {
            Minecraft mc = Minecraft.getInstance();
            Component label = !empty
                    ? equipped.getHoverName()
                    : Component.translatable("taczmeshloader.type.killicon.name");
            int screenW = mc.getWindow().getGuiScaledWidth();
            int screenH = mc.getWindow().getGuiScaledHeight();
            int nameY = (y > screenH - 48)
                    ? (selected && !empty ? y - 20 : y - 10)
                    : (y + 20 + (selected && !empty ? 10 : 0));
            int halfW = mc.font.width(label) / 2;
            int centerX = x + width / 2;
            if (screenW > halfW * 2 + 8) {
                centerX = Math.max(halfW + 4, Math.min(screenW - halfW - 4, centerX));
            }
            graphics.drawCenteredString(mc.font, label, centerX, nameY, 0xFFFFFF);
        }
    }

    private ItemStack equippedStack() {
        ItemStack weapon = inventory.getItem(weaponSlot);
        ResourceLocation iconId = KillIconCardItem.weaponKillIconId(weapon);
        return iconId == null ? ItemStack.EMPTY : KillIconCardItem.create(iconId);
    }

    /** Inventory picker entry widget shown beneath the Kill Icon column when open. */
    @OnlyIn(Dist.CLIENT)
    public static final class KillIconItemSlot extends Button implements IComponentTooltip {

        private final Inventory inventory;
        private final int slotIndex;
        private final boolean compatible;
        @Nullable
        private final ItemStack virtualStack;

        public KillIconItemSlot(
                int x,
                int y,
                int slotIndex,
                Inventory inventory,
                boolean compatible,
                OnPress onPress
        ) {
            super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
            this.slotIndex = slotIndex;
            this.inventory = inventory;
            this.compatible = compatible;
            this.virtualStack = null;
        }

        public KillIconItemSlot(
                int x,
                int y,
                ItemStack displayStack,
                boolean compatible,
                OnPress onPress
        ) {
            super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
            this.slotIndex = -1;
            this.inventory = null;
            this.compatible = compatible;
            this.virtualStack = displayStack == null ? ItemStack.EMPTY : displayStack.copy();
        }

        private ItemStack displayStack() {
            if (virtualStack != null) {
                return virtualStack;
            }
            if (inventory != null && slotIndex >= 0 && slotIndex < inventory.getContainerSize()) {
                return inventory.getItem(slotIndex);
            }
            return ItemStack.EMPTY;
        }

        @Override
        public void renderTooltip(Consumer<List<Component>> consumer) {
            if (!this.isHoveredOrFocused()) return;
            ItemStack stack = displayStack();
            if (stack.isEmpty()) return;
            List<Component> lines = new ArrayList<>(IComponentTooltip.getTooltipFromItem(stack));
            if (!compatible) {
                lines.add(Component.translatable("taczmeshloader.refit.killicon.incompatible")
                        .withStyle(ChatFormatting.RED));
            }
            consumer.accept(lines);
        }

        @Override
        public void renderWidget(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            RenderSystem.disableDepthTest();
            RenderSystem.enableBlend();
            int x = getX();
            int y = getY();

            if (isHoveredOrFocused()) {
                graphics.blit(GunRefitScreen.SLOT_TEXTURE, x, y, 0, 0, width, height,
                        GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
            } else {
                graphics.blit(GunRefitScreen.SLOT_TEXTURE, x + 1, y + 1, 1, 1, width - 2, height - 2,
                        GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE);
            }

            ItemStack stack = displayStack();
            graphics.renderItem(stack, x + 1, y + 1);
            if (stack.getCount() > 1) {
                graphics.renderItemDecorations(Minecraft.getInstance().font, stack, x + 1, y + 1);
            }

            if (!compatible) {
                graphics.fill(x + 1, y + 1, x + width - 1, y + height - 1, 0x80202020);
                graphics.blit(GunRefitScreen.ICONS_TEXTURE, x + 2, y + 2, width - 4, height - 4,
                        SLASH_ICON_U, 0, GunRefitScreen.ICON_UV_SIZE, GunRefitScreen.ICON_UV_SIZE,
                        GunRefitScreen.getSlotsTextureWidth(), GunRefitScreen.ICON_UV_SIZE);
            }

            RenderSystem.disableBlend();
            RenderSystem.enableDepthTest();
        }
    }
}
