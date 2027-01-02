package com.example.taczmeshloader.charm;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jetbrains.annotations.NotNull;

import javax.annotation.Nullable;

/**
 * Shared client UI styling primitives aligned with TaCZ's native {@code GunRefitScreen}
 * palette (matte charcoal surfaces, sunken slider tracks, crisp 1px warm ivory borders,
 * and subtle tactical gold accents).
 */
@OnlyIn(Dist.CLIENT)
public final class CharmUiStyle {

    public static final int BG_SCRIM = 0x55000000;
    public static final int BG_PANEL = 0xCC1C1C1C;
    public static final int BG_CARD = 0xAF222222;
    public static final int BG_BTN = 0xAF222222;
    public static final int BG_BTN_HOVER = 0xD0323232;
    public static final int BG_BTN_SELECTED = 0xD8383428;
    public static final int BG_BTN_DISABLED = 0x66181818;
    public static final int BG_TRACK = 0xDD111111;

    public static final int BORDER_SUBTLE = 0x44F3EFE0;
    public static final int BORDER_CREAM = 0xFFF3EFE0;
    public static final int BORDER_GOLD = 0xFFE5C158;
    public static final int BORDER_GOLD_DIM = 0x88E5C158;
    public static final int BORDER_DISABLED = 0x22F3EFE0;

    public static final int TEXT_PRIMARY = 0xFFF3EFE0;
    public static final int TEXT_MUTED = 0xFFCCCCCC;
    public static final int TEXT_DIM = 0xFF7D7A72;
    public static final int TEXT_GOLD = 0xFFE5C158;
    public static final int TEXT_GREEN = 0xFF55FF55;
    public static final int TEXT_RED = 0xFFFF5555;

    public static final int AXIS_X = 0xFFE06060;
    public static final int AXIS_Y = 0xFF5CE070;
    public static final int AXIS_Z = 0xFF60A5FA;
    public static final int AXIS_SCALE = 0xFFE5C158;

    private CharmUiStyle() {}

    public static void drawPanel(GuiGraphics g, int x, int y, int w, int h) {
        g.fill(x, y, x + w, y + h, BG_PANEL);
        g.renderOutline(x, y, w, h, BORDER_SUBTLE);
        if (w > 2) {
            g.fill(x + 1, y, x + w - 1, y + 1, 0xBBF3EFE0);
        }
    }

    public static void drawHeaderBar(
            GuiGraphics g,
            Font font,
            int x,
            int y,
            int w,
            Component title,
            @Nullable Component rightTag
    ) {
        drawHeaderBar(g, font, x, y, w, title, rightTag, 0);
    }

    public static void drawHeaderBar(
            GuiGraphics g,
            Font font,
            int x,
            int y,
            int w,
            Component title,
            @Nullable Component rightTag,
            int rightReservedPx
    ) {
        int maxTitleEnd = x + w - 8 - rightReservedPx;
        if (rightTag != null) {
            int rw = font.width(rightTag);
            int tagX = maxTitleEnd - rw;
            g.drawString(font, rightTag, tagX, y + 6, TEXT_GOLD, false);
            maxTitleEnd = tagX - 6;
        }
        int availTitleW = Math.max(24, maxTitleEnd - (x + 8));
        String titleStr = font.plainSubstrByWidth(title.getString(), availTitleW);
        g.drawString(font, titleStr, x + 8, y + 6, TEXT_PRIMARY, false);
        g.fill(x + 6, y + 17, x + w - 6, y + 18, 0x33F3EFE0);
    }

    public static void drawSectionLabel(GuiGraphics g, Font font, int x, int y, int w, Component label) {
        g.drawString(font, label, x, y, TEXT_MUTED, false);
        int lw = font.width(label);
        int ruleStart = x + lw + 5;
        int ruleEnd = x + w;
        if (ruleEnd - ruleStart > 8) {
            g.fill(ruleStart, y + 4, ruleEnd, y + 5, 0x2AF3EFE0);
        }
    }

    public static void drawSearchFieldFrame(GuiGraphics g, int x, int y, int w, int h, boolean focused) {
        g.fill(x, y, x + w, y + h, 0xDD141414);
        g.renderOutline(x, y, w, h, focused ? BORDER_CREAM : BORDER_SUBTLE);
    }

    public static void drawStatusToast(GuiGraphics g, Font font, int x, int y, int w, Component msg) {
        g.fill(x, y, x + w, y + 14, 0xDD1A261A);
        g.renderOutline(x, y, w, 14, 0xAA55FF55);
        int sw = font.width(msg);
        g.drawString(font, msg, x + (w - sw) / 2, y + 3, TEXT_GREEN, false);
    }

    /** Flat tactical button matching TaCZ {@code FlatColorButton} styling. */
    public static final class TacticalButton extends Button {

        private boolean accent = false;
        private boolean selected = false;

        public TacticalButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }

        public TacticalButton accent(boolean accent) {
            this.accent = accent;
            return this;
        }

        public TacticalButton selected(boolean selected) {
            this.selected = selected;
            return this;
        }

        @Override
        public void renderWidget(@NotNull GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int x = getX();
            int y = getY();
            boolean hovered = isHoveredOrFocused();

            int fill;
            int border;
            int textColor;
            if (!active) {
                fill = BG_BTN_DISABLED;
                border = BORDER_DISABLED;
                textColor = TEXT_DIM;
            } else if (selected) {
                fill = hovered ? 0xE6443F30 : BG_BTN_SELECTED;
                border = accent ? BORDER_GOLD : BORDER_CREAM;
                textColor = accent ? TEXT_GOLD : TEXT_PRIMARY;
            } else if (hovered) {
                fill = BG_BTN_HOVER;
                border = accent ? BORDER_GOLD : BORDER_CREAM;
                textColor = TEXT_PRIMARY;
            } else {
                fill = BG_BTN;
                border = accent ? BORDER_GOLD_DIM : BORDER_SUBTLE;
                textColor = accent ? TEXT_GOLD : TEXT_PRIMARY;
            }

            g.fill(x, y, x + width, y + height, fill);
            g.renderOutline(x, y, width, height, border);
            Font font = Minecraft.getInstance().font;
            this.renderScrollingString(g, font, 2, textColor);
        }
    }
}
