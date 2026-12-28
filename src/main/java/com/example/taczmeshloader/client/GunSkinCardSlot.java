package com.example.taczmeshloader.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.gui.components.refit.IStackTooltip;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import java.util.function.Consumer;

/**
 * Inventory skin card candidate slot shown in the Z-key weapon refit column.
 */
@OnlyIn(Dist.CLIENT)
public class GunSkinCardSlot extends Button implements IStackTooltip {

    private final int slotIndex;
    private final Inventory inventory;
    private final ItemStack virtualStack;

    public GunSkinCardSlot(int x, int y, int slotIndex, Inventory inventory, OnPress onPress) {
        super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
        this.slotIndex = slotIndex;
        this.inventory = inventory;
        this.virtualStack = ItemStack.EMPTY;
    }

    public GunSkinCardSlot(int x, int y, ItemStack virtualStack, OnPress onPress) {
        super(x, y, GunRefitScreen.SLOT_SIZE, GunRefitScreen.SLOT_SIZE, Component.empty(), onPress, DEFAULT_NARRATION);
        this.slotIndex = -1;
        this.inventory = null;
        this.virtualStack = virtualStack == null ? ItemStack.EMPTY : virtualStack.copy();
    }

    public int getSlotIndex() {
        return slotIndex;
    }

    private ItemStack displayStack() {
        if (!virtualStack.isEmpty()) return virtualStack;
        return (inventory != null && 0 <= slotIndex && slotIndex < inventory.getContainerSize())
                ? inventory.getItem(slotIndex) : ItemStack.EMPTY;
    }

    @Override
    public void renderTooltip(Consumer<ItemStack> consumer) {
        if (this.isHoveredOrFocused()) {
            ItemStack st = displayStack();
            if (!st.isEmpty()) consumer.accept(st);
        }
    }

    @Override
    public void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        RenderSystem.disableDepthTest();
        RenderSystem.enableBlend();
        int x = getX();
        int y = getY();
        if (isHoveredOrFocused()) {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x, y, 0, 0, width, height, 18, 18);
        } else {
            graphics.blit(GunRefitScreen.SLOT_TEXTURE, x + 1, y + 1, 1, 1, width - 2, height - 2, 18, 18);
        }
        graphics.renderItem(displayStack(), x + 1, y + 1);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }
}
