package com.example.taczmeshloader.config;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * In-game Forge Mods -> Config screen for TacZMeshLoader.
 * Uses a fixed header, a scissor-clipped scrollable viewport, and a fixed footer
 * so all controls remain accessible and non-overlapping at any window height or GUI scale.
 */
@OnlyIn(Dist.CLIENT)
public final class TmlConfigScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int HEADER_HEIGHT = 26;
    private static final int FOOTER_BAR_HEIGHT = 28;
    private static final int SCROLL_STEP_PX = 22;
    private static final int SCROLLBAR_WIDTH = 5;
    private static final int SCROLLBAR_GAP = 5;

    // Content-relative vertical layout coordinates (scrollOffset == 0 -> top of content)
    private static final int REL_KILL_TOP = 4;
    private static final int REL_KILLS_ROW = 17;
    private static final int REL_KILLS_PRESETS = 37;
    private static final int REL_BOSS_ROW = 57;
    private static final int REL_COOLDOWN_ROW = 78;
    private static final int REL_CD_PRESETS = 98;
    private static final int REL_KILL_BOTTOM = 119;

    private static final int REL_PROJ_TOP = 124;
    private static final int REL_EXPLOSION_ROW = 137;
    private static final int REL_BURN_ROW = 157;
    private static final int REL_PROJ_BOTTOM = 179;

    private static final int REL_CLIENT_TOP = 184;
    private static final int REL_STARFLOW_ROW = 197;
    private static final int REL_AIM_CYCLE_ROW = 217;
    private static final int REL_SNIPER_SCOPE_STYLE_ROW = 237;
    private static final int REL_KNIFE_MARK_ROW = 257;
    private static final int REL_KNIFE_MARK_PRESETS = 277;
    private static final int REL_TEX_QUALITY_ROW = 298;
    private static final int REL_CLIENT_BOTTOM = 320;

    private static final int CONTENT_HEIGHT = 325;

    private static final int[] KILL_PRESETS = {0, 1, 2, 3, 5, 10};
    private static final int[] COOLDOWN_PRESETS = {-1, 0, 20, 60};
    private static final int[] KNIFE_MARK_PRESETS = {0, 15, 30, 90, 300};

    private record PresetSlot(Button button, int value) {}
    private record ScrollWidget(AbstractWidget widget, int relY) {}

    @Nullable
    private final Screen parent;

    private int killsDraft;
    private boolean bossDraft;
    private int cooldownDraft;
    private boolean explosionDestroyDraft;
    private boolean burnIgniteDraft;
    private boolean starflowDraft;
    private boolean aimCycleDraft;
    private boolean classicSniperScopeDraft;
    private int knifeMarkDurationDraft;
    private boolean textureQualityDraft;

    private EditBox killsBox;
    private EditBox cooldownBox;
    private EditBox knifeMarkDurationBox;
    private CycleButton<Boolean> bossButton;
    private CycleButton<Boolean> explosionDestroyButton;
    private CycleButton<Boolean> burnIgniteButton;
    private CycleButton<Boolean> starflowButton;
    private CycleButton<Boolean> aimCycleButton;
    private CycleButton<Boolean> classicSniperScopeButton;
    private CycleButton<Boolean> textureQualityButton;

    private final List<PresetSlot> killPresetButtons = new ArrayList<>();
    private final List<PresetSlot> cooldownPresetButtons = new ArrayList<>();
    private final List<PresetSlot> knifeMarkPresetButtons = new ArrayList<>();
    private final List<ScrollWidget> scrollWidgets = new ArrayList<>();
    private final List<AbstractWidget> footerWidgets = new ArrayList<>();

    private int panelLeft;
    private int viewTop;
    private int viewBottom;
    private int viewHeight;
    private int footerTop;
    private int contentBaseTop;
    private int scrollOffset;
    private int maxScroll;
    private boolean draggingScrollbar;
    private int scrollbarDragGrabOffset;
    private boolean suppressBoxEvents;

    public TmlConfigScreen(@Nullable Screen parent) {
        super(Component.translatable("taczmeshloader.config.title"));
        this.parent = parent;
        this.killsDraft = TmlCommonConfig.killsPerTrigger();
        this.bossDraft = TmlCommonConfig.alwaysTriggerOnBoss();
        this.cooldownDraft = TmlCommonConfig.cooldownTicksOverride();
        this.explosionDestroyDraft = TmlCommonConfig.explosionDestroyBlocks();
        this.burnIgniteDraft = TmlCommonConfig.burnIgniteBlocks();
        this.starflowDraft = TmlClientConfig.starflowEnabled();
        this.aimCycleDraft = TmlClientConfig.aimCycleZoomEnabled();
        this.classicSniperScopeDraft = TmlClientConfig.classicSniperScopeEnabled();
        this.knifeMarkDurationDraft = TmlClientConfig.knifeMarkDurationSeconds();
        this.textureQualityDraft = TmlClientConfig.textureQualityScalingEnabled();
    }

    @Override
    protected void init() {
        killPresetButtons.clear();
        cooldownPresetButtons.clear();
        knifeMarkPresetButtons.clear();
        scrollWidgets.clear();
        footerWidgets.clear();
        draggingScrollbar = false;

        panelLeft = (this.width - PANEL_WIDTH) / 2;
        footerTop = this.height - FOOTER_BAR_HEIGHT;
        viewTop = HEADER_HEIGHT + 2;
        viewBottom = Math.max(viewTop + 40, footerTop - 2);
        viewHeight = viewBottom - viewTop;

        maxScroll = Math.max(0, CONTENT_HEIGHT - viewHeight);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        contentBaseTop = (maxScroll == 0)
                ? viewTop + (viewHeight - CONTENT_HEIGHT) / 2
                : viewTop;

        int rightEdge = panelLeft + PANEL_WIDTH - 8;
        int plusX = rightEdge - 20;
        int boxX = plusX - 58;
        int minusX = boxX - 22;
        int presetStartX = panelLeft + 8;

        // Card 1: KillFX gameplay settings
        addScrollWidget(Button.builder(Component.literal("-"), b -> setKillsValue(killsDraft - 1))
                .bounds(minusX, 0, 20, 18)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.kills_per_trigger.tip")))
                .build(), REL_KILLS_ROW);

        killsBox = new EditBox(this.font, boxX, 0, 54, 18,
                Component.translatable("taczmeshloader.config.killfx.kills_per_trigger"));
        killsBox.setMaxLength(5);
        killsBox.setFilter(s -> s.isEmpty() || s.chars().allMatch(Character::isDigit));
        killsBox.setValue(Integer.toString(killsDraft));
        killsBox.setTooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.kills_per_trigger.tip")));
        killsBox.setResponder(s -> {
            if (!suppressBoxEvents && !s.isEmpty()) {
                try {
                    killsDraft = TmlCommonConfig.clampKillsPerTrigger(Integer.parseInt(s));
                } catch (NumberFormatException ignored) {
                }
            }
        });
        addScrollWidget(killsBox, REL_KILLS_ROW);

        addScrollWidget(Button.builder(Component.literal("+"), b -> setKillsValue(killsDraft + 1))
                .bounds(plusX, 0, 20, 18)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.kills_per_trigger.tip")))
                .build(), REL_KILLS_ROW);

        int presetW = 50;
        int presetGap = 4;
        for (int i = 0; i < KILL_PRESETS.length; i++) {
            int val = KILL_PRESETS[i];
            Component label = val == 0
                    ? Component.translatable("taczmeshloader.config.preset.off")
                    : Component.translatable("taczmeshloader.config.preset.kills", val);
            Button pb = addScrollWidget(Button.builder(label, b -> setKillsValue(val))
                    .bounds(presetStartX + i * (presetW + presetGap), 0, presetW, 17)
                    .build(), REL_KILLS_PRESETS);
            killPresetButtons.add(new PresetSlot(pb, val));
        }

        bossButton = addScrollWidget(CycleButton.onOffBuilder(bossDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.killfx.boss.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.killfx.boss"),
                        (btn, val) -> bossDraft = val), REL_BOSS_ROW);

        cooldownBox = new EditBox(this.font, rightEdge - 72, 0, 72, 18,
                Component.translatable("taczmeshloader.config.killfx.cooldown"));
        cooldownBox.setMaxLength(6);
        cooldownBox.setFilter(TmlConfigScreen::isValidSignedIntPrefix);
        cooldownBox.setValue(Integer.toString(cooldownDraft));
        cooldownBox.setTooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.cooldown.tip")));
        cooldownBox.setResponder(s -> {
            if (!suppressBoxEvents && !s.isEmpty() && !"-".equals(s)) {
                try {
                    cooldownDraft = TmlCommonConfig.clampCooldownTicksOverride(Integer.parseInt(s));
                } catch (NumberFormatException ignored) {
                }
            }
        });
        addScrollWidget(cooldownBox, REL_COOLDOWN_ROW);

        int cdW = 78;
        int cdGap = 4;
        for (int i = 0; i < COOLDOWN_PRESETS.length; i++) {
            int val = COOLDOWN_PRESETS[i];
            Component label = switch (val) {
                case -1 -> Component.translatable("taczmeshloader.config.preset.cd_default");
                case 0 -> Component.translatable("taczmeshloader.config.preset.cd_none");
                default -> Component.translatable("taczmeshloader.config.preset.cd_ticks", val);
            };
            Button pb = addScrollWidget(Button.builder(label, b -> setCooldownValue(val))
                    .bounds(presetStartX + i * (cdW + cdGap), 0, cdW, 17)
                    .build(), REL_CD_PRESETS);
            cooldownPresetButtons.add(new PresetSlot(pb, val));
        }

        // Card 2: Projectile terrain interaction toggles
        explosionDestroyButton = addScrollWidget(CycleButton.onOffBuilder(explosionDestroyDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.projectile.explosion_destroy.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.projectile.explosion_destroy"),
                        (btn, val) -> explosionDestroyDraft = val), REL_EXPLOSION_ROW);

        burnIgniteButton = addScrollWidget(CycleButton.onOffBuilder(burnIgniteDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.projectile.burn_ignite.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.projectile.burn_ignite"),
                        (btn, val) -> burnIgniteDraft = val), REL_BURN_ROW);

        // Card 3: Client display & control settings
        starflowButton = addScrollWidget(CycleButton.onOffBuilder(starflowDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.starflow.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.client.starflow"),
                        (btn, val) -> starflowDraft = val), REL_STARFLOW_ROW);

        aimCycleButton = addScrollWidget(CycleButton.onOffBuilder(aimCycleDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.aim_cycle.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.client.aim_cycle"),
                        (btn, val) -> aimCycleDraft = val), REL_AIM_CYCLE_ROW);

        classicSniperScopeButton = addScrollWidget(CycleButton.<Boolean>builder(val -> Component.translatable(
                        Boolean.TRUE.equals(val)
                                ? "taczmeshloader.config.client.sniper_scope_style.classic"
                                : "taczmeshloader.config.client.sniper_scope_style.tacz"))
                .withValues(Boolean.FALSE, Boolean.TRUE)
                .withInitialValue(classicSniperScopeDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.sniper_scope_style.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.client.sniper_scope_style"),
                        (btn, val) -> classicSniperScopeDraft = val), REL_SNIPER_SCOPE_STYLE_ROW);

        addScrollWidget(Button.builder(Component.literal("-"), b -> setKnifeMarkDurationValue(knifeMarkDurationDraft - 5))
                .bounds(minusX, 0, 20, 18)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.client.knife_mark_duration.tip")))
                .build(), REL_KNIFE_MARK_ROW);

        knifeMarkDurationBox = new EditBox(this.font, boxX, 0, 54, 18,
                Component.translatable("taczmeshloader.config.client.knife_mark_duration"));
        knifeMarkDurationBox.setMaxLength(4);
        knifeMarkDurationBox.setFilter(s -> s.isEmpty() || s.chars().allMatch(Character::isDigit));
        knifeMarkDurationBox.setValue(Integer.toString(knifeMarkDurationDraft));
        knifeMarkDurationBox.setTooltip(Tooltip.create(Component.translatable("taczmeshloader.config.client.knife_mark_duration.tip")));
        knifeMarkDurationBox.setResponder(s -> {
            if (!suppressBoxEvents && !s.isEmpty()) {
                try {
                    knifeMarkDurationDraft = TmlClientConfig.clampKnifeMarkDurationSeconds(Integer.parseInt(s));
                } catch (NumberFormatException ignored) {
                }
            }
        });
        addScrollWidget(knifeMarkDurationBox, REL_KNIFE_MARK_ROW);

        addScrollWidget(Button.builder(Component.literal("+"), b -> setKnifeMarkDurationValue(knifeMarkDurationDraft + 5))
                .bounds(plusX, 0, 20, 18)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.client.knife_mark_duration.tip")))
                .build(), REL_KNIFE_MARK_ROW);

        int kmW = 61;
        int kmGap = 4;
        for (int i = 0; i < KNIFE_MARK_PRESETS.length; i++) {
            int val = KNIFE_MARK_PRESETS[i];
            Component label = val == 0
                    ? Component.translatable("taczmeshloader.config.preset.off")
                    : Component.translatable("taczmeshloader.config.preset.seconds", val);
            Button pb = addScrollWidget(Button.builder(label, b -> setKnifeMarkDurationValue(val))
                    .bounds(presetStartX + i * (kmW + kmGap), 0, kmW, 17)
                    .build(), REL_KNIFE_MARK_PRESETS);
            knifeMarkPresetButtons.add(new PresetSlot(pb, val));
        }

        textureQualityButton = addScrollWidget(CycleButton.onOffBuilder(textureQualityDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.texture_quality.tip")))
                .create(rightEdge - 102, 0, 102, 18,
                        Component.translatable("taczmeshloader.config.client.texture_quality"),
                        (btn, val) -> textureQualityDraft = val), REL_TEX_QUALITY_ROW);

        // Fixed footer buttons
        int footerY = footerTop + 4;
        int footerW = 104;
        int footerGap = 14;
        int footerStart = panelLeft + (PANEL_WIDTH - (footerW * 3 + footerGap * 2)) / 2;

        addFooterWidget(Button.builder(Component.translatable("taczmeshloader.config.reset"), b -> applyDefaultsToDraft())
                .bounds(footerStart, footerY, footerW, 20)
                .build());
        addFooterWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(footerStart + footerW + footerGap, footerY, footerW, 20)
                .build());
        addFooterWidget(Button.builder(Component.translatable("taczmeshloader.config.save_done"), b -> saveAndClose())
                .bounds(footerStart + (footerW + footerGap) * 2, footerY, footerW, 20)
                .build());

        updateScrollPositions();
    }

    private <T extends AbstractWidget> T addScrollWidget(T widget, int relY) {
        addWidget(widget);
        scrollWidgets.add(new ScrollWidget(widget, relY));
        return widget;
    }

    private <T extends AbstractWidget> T addFooterWidget(T widget) {
        addWidget(widget);
        footerWidgets.add(widget);
        return widget;
    }

    private void updateScrollPositions() {
        int base = contentBaseTop - scrollOffset;
        for (ScrollWidget sw : scrollWidgets) {
            sw.widget.setY(base + sw.relY);
        }
    }

    private void setScrollOffset(int next) {
        int clamped = Math.max(0, Math.min(maxScroll, next));
        if (clamped != scrollOffset) {
            scrollOffset = clamped;
            updateScrollPositions();
        }
    }

    private void ensureWidgetVisible(AbstractWidget w) {
        if (maxScroll <= 0) return;
        int top = w.getY();
        int bottom = top + w.getHeight();
        if (top < viewTop) {
            setScrollOffset(scrollOffset - (viewTop - top + 4));
        } else if (bottom > viewBottom) {
            setScrollOffset(scrollOffset + (bottom - viewBottom + 4));
        }
    }

    private int scrollbarTrackX() {
        return panelLeft + PANEL_WIDTH + SCROLLBAR_GAP;
    }

    private int scrollbarThumbHeight() {
        if (maxScroll <= 0) return viewHeight;
        return Math.max(20, (int) Math.round((double) viewHeight * viewHeight / CONTENT_HEIGHT));
    }

    private int scrollbarThumbY() {
        if (maxScroll <= 0) return viewTop;
        int thumbH = scrollbarThumbHeight();
        int travel = Math.max(1, viewHeight - thumbH);
        return viewTop + (int) Math.round((double) scrollOffset * travel / maxScroll);
    }

    @Override
    public void tick() {
        super.tick();
        if (killsBox != null) killsBox.tick();
        if (cooldownBox != null) cooldownBox.tick();
        if (knifeMarkDurationBox != null) knifeMarkDurationBox.tick();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (maxScroll > 0) {
            setScrollOffset(scrollOffset - (int) Math.round(delta * SCROLL_STEP_PX));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (maxScroll > 0 && button == 0) {
            int trackX = scrollbarTrackX();
            if (mouseX >= trackX - 2 && mouseX <= trackX + SCROLLBAR_WIDTH + 3
                    && mouseY >= viewTop && mouseY < viewBottom) {
                int thumbY = scrollbarThumbY();
                int thumbH = scrollbarThumbHeight();
                if (mouseY >= thumbY && mouseY <= thumbY + thumbH) {
                    scrollbarDragGrabOffset = (int) Math.round(mouseY) - thumbY;
                } else {
                    scrollbarDragGrabOffset = thumbH / 2;
                    int travel = Math.max(1, viewHeight - thumbH);
                    double ratio = (mouseY - viewTop - scrollbarDragGrabOffset) / travel;
                    setScrollOffset((int) Math.round(ratio * maxScroll));
                }
                draggingScrollbar = true;
                this.setFocused(null);
                return true;
            }
        }

        if (mouseY >= footerTop) {
            for (AbstractWidget fw : footerWidgets) {
                if (fw.mouseClicked(mouseX, mouseY, button)) {
                    this.setFocused(fw);
                    if (button == 0) this.setDragging(true);
                    return true;
                }
            }
            this.setFocused(null);
            return false;
        }

        if (mouseY < viewTop) {
            this.setFocused(null);
            return false;
        }

        for (ScrollWidget sw : scrollWidgets) {
            AbstractWidget w = sw.widget;
            if (w.getY() + w.getHeight() <= viewTop || w.getY() >= viewBottom) continue;
            if (w.mouseClicked(mouseX, mouseY, button)) {
                this.setFocused(w);
                if (button == 0) this.setDragging(true);
                ensureWidgetVisible(w);
                return true;
            }
        }
        this.setFocused(null);
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingScrollbar && button == 0 && maxScroll > 0) {
            int thumbH = scrollbarThumbHeight();
            int travel = Math.max(1, viewHeight - thumbH);
            double ratio = (mouseY - viewTop - scrollbarDragGrabOffset) / travel;
            setScrollOffset((int) Math.round(ratio * maxScroll));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && draggingScrollbar) {
            draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (maxScroll > 0 && !(this.getFocused() instanceof EditBox)) {
            if (keyCode == GLFW.GLFW_KEY_UP) {
                setScrollOffset(scrollOffset - 18);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_DOWN) {
                setScrollOffset(scrollOffset + 18);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_PAGE_UP) {
                setScrollOffset(scrollOffset - Math.max(24, viewHeight - 24));
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_PAGE_DOWN) {
                setScrollOffset(scrollOffset + Math.max(24, viewHeight - 24));
                return true;
            }
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void setKillsValue(int next) {
        killsDraft = TmlCommonConfig.clampKillsPerTrigger(next);
        if (killsBox != null) {
            suppressBoxEvents = true;
            killsBox.setValue(Integer.toString(killsDraft));
            suppressBoxEvents = false;
        }
    }

    private void setCooldownValue(int next) {
        cooldownDraft = TmlCommonConfig.clampCooldownTicksOverride(next);
        if (cooldownBox != null) {
            suppressBoxEvents = true;
            cooldownBox.setValue(Integer.toString(cooldownDraft));
            suppressBoxEvents = false;
        }
    }

    private void setKnifeMarkDurationValue(int next) {
        knifeMarkDurationDraft = TmlClientConfig.clampKnifeMarkDurationSeconds(next);
        if (knifeMarkDurationBox != null) {
            suppressBoxEvents = true;
            knifeMarkDurationBox.setValue(Integer.toString(knifeMarkDurationDraft));
            suppressBoxEvents = false;
        }
    }

    private void applyDefaultsToDraft() {
        setKillsValue(TmlCommonConfig.DEFAULT_KILLS_PER_TRIGGER);
        bossDraft = TmlCommonConfig.DEFAULT_ALWAYS_TRIGGER_ON_BOSS;
        if (bossButton != null) bossButton.setValue(bossDraft);
        setCooldownValue(TmlCommonConfig.DEFAULT_COOLDOWN_TICKS_OVERRIDE);
        explosionDestroyDraft = TmlCommonConfig.DEFAULT_EXPLOSION_DESTROY_BLOCKS;
        if (explosionDestroyButton != null) explosionDestroyButton.setValue(explosionDestroyDraft);
        burnIgniteDraft = TmlCommonConfig.DEFAULT_BURN_IGNITE_BLOCKS;
        if (burnIgniteButton != null) burnIgniteButton.setValue(burnIgniteDraft);
        starflowDraft = TmlClientConfig.DEFAULT_STARFLOW_ENABLED;
        if (starflowButton != null) starflowButton.setValue(starflowDraft);
        aimCycleDraft = TmlClientConfig.DEFAULT_AIM_CYCLE;
        if (aimCycleButton != null) aimCycleButton.setValue(aimCycleDraft);
        classicSniperScopeDraft = TmlClientConfig.DEFAULT_CLASSIC_SNIPER_SCOPE;
        if (classicSniperScopeButton != null) classicSniperScopeButton.setValue(classicSniperScopeDraft);
        setKnifeMarkDurationValue(TmlClientConfig.DEFAULT_KNIFE_MARK_DURATION_SECONDS);
        textureQualityDraft = TmlClientConfig.DEFAULT_TEXTURE_QUALITY_SCALING_ENABLED;
        if (textureQualityButton != null) textureQualityButton.setValue(textureQualityDraft);
    }

    private void saveAndClose() {
        killsDraft = parseOrKeep(killsBox != null ? killsBox.getValue() : "", killsDraft);
        cooldownDraft = parseOrKeep(cooldownBox != null ? cooldownBox.getValue() : "", cooldownDraft);
        knifeMarkDurationDraft = TmlClientConfig.clampKnifeMarkDurationSeconds(
                parseOrKeep(knifeMarkDurationBox != null ? knifeMarkDurationBox.getValue() : "", knifeMarkDurationDraft));

        TmlCommonConfig.setKillsPerTrigger(killsDraft);
        TmlCommonConfig.setAlwaysTriggerOnBoss(bossDraft);
        TmlCommonConfig.setCooldownTicksOverride(cooldownDraft);
        TmlCommonConfig.setExplosionDestroyBlocks(explosionDestroyDraft);
        TmlCommonConfig.setBurnIgniteBlocks(burnIgniteDraft);
        TmlCommonConfig.save();

        TmlClientConfig.setStarflowEnabled(starflowDraft);
        TmlClientConfig.setAimCycleZoomEnabled(aimCycleDraft);
        TmlClientConfig.setClassicSniperScopeEnabled(classicSniperScopeDraft);
        TmlClientConfig.setKnifeMarkDurationSeconds(knifeMarkDurationDraft);
        TmlClientConfig.setTextureQualityScalingEnabled(textureQualityDraft);
        TmlClientConfig.save();

        onClose();
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);

        // Fixed header bar
        graphics.fill(0, 0, this.width, HEADER_HEIGHT, 0xB8090C12);
        graphics.fill(0, HEADER_HEIGHT - 1, this.width, HEADER_HEIGHT, 0x8049576E);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, 4, 0xFFFFFF);
        Component summary = killsSummaryComponent();
        int summaryColor = isRemoteMultiplayer() ? 0xFFBB55 : (killsDraft == 0 ? 0xFF7777 : 0x77EE99);
        graphics.drawCenteredString(this.font, summary, this.width / 2, 15, summaryColor);

        // Scissor-clipped scrollable viewport
        int yOff = contentBaseTop - scrollOffset;
        boolean inViewport = mouseY >= viewTop && mouseY < viewBottom
                && mouseX >= panelLeft - 4 && mouseX <= panelLeft + PANEL_WIDTH + 4;
        int vpMouseX = inViewport ? mouseX : -10000;
        int vpMouseY = inViewport ? mouseY : -10000;

        graphics.enableScissor(panelLeft - 4, viewTop, panelLeft + PANEL_WIDTH + 4, viewBottom);

        int killCardTop = yOff + REL_KILL_TOP;
        int killCardBottom = yOff + REL_KILL_BOTTOM;
        int projectileCardTop = yOff + REL_PROJ_TOP;
        int projectileCardBottom = yOff + REL_PROJ_BOTTOM;
        int clientCardTop = yOff + REL_CLIENT_TOP;
        int clientCardBottom = yOff + REL_CLIENT_BOTTOM;

        // Card backdrops
        graphics.fill(panelLeft, killCardTop, panelLeft + PANEL_WIDTH, killCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, killCardTop, PANEL_WIDTH, killCardBottom - killCardTop, 0x9949576E);

        graphics.fill(panelLeft, projectileCardTop, panelLeft + PANEL_WIDTH, projectileCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, projectileCardTop, PANEL_WIDTH, projectileCardBottom - projectileCardTop, 0x9949576E);

        graphics.fill(panelLeft, clientCardTop, panelLeft + PANEL_WIDTH, clientCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, clientCardTop, PANEL_WIDTH, clientCardBottom - clientCardTop, 0x9949576E);

        // Section 1 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.killfx"),
                panelLeft + 8, killCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.kills_per_trigger"),
                panelLeft + 8, yOff + REL_KILLS_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.boss"),
                panelLeft + 8, yOff + REL_BOSS_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.cooldown"),
                panelLeft + 8, yOff + REL_COOLDOWN_ROW + 5, 0xEAEFF7);

        // Section 2 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.projectile"),
                panelLeft + 8, projectileCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.projectile.explosion_destroy"),
                panelLeft + 8, yOff + REL_EXPLOSION_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.projectile.burn_ignite"),
                panelLeft + 8, yOff + REL_BURN_ROW + 5, 0xEAEFF7);

        // Section 3 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.client"),
                panelLeft + 8, clientCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.starflow"),
                panelLeft + 8, yOff + REL_STARFLOW_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.aim_cycle"),
                panelLeft + 8, yOff + REL_AIM_CYCLE_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.sniper_scope_style"),
                panelLeft + 8, yOff + REL_SNIPER_SCOPE_STYLE_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.knife_mark_duration"),
                panelLeft + 8, yOff + REL_KNIFE_MARK_ROW + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.texture_quality"),
                panelLeft + 8, yOff + REL_TEX_QUALITY_ROW + 5, 0xEAEFF7);

        for (ScrollWidget sw : scrollWidgets) {
            AbstractWidget w = sw.widget;
            if (w.getY() + w.getHeight() <= viewTop || w.getY() >= viewBottom) continue;
            w.render(graphics, vpMouseX, vpMouseY, partialTick);
        }

        // Subtle gold outline on currently matched preset pills (clipped inside viewport)
        for (PresetSlot slot : killPresetButtons) {
            if (slot.value == killsDraft) {
                Button b = slot.button;
                graphics.renderOutline(b.getX() - 1, b.getY() - 1, b.getWidth() + 2, b.getHeight() + 2, 0xFFFFD15C);
            }
        }
        for (PresetSlot slot : cooldownPresetButtons) {
            if (slot.value == cooldownDraft) {
                Button b = slot.button;
                graphics.renderOutline(b.getX() - 1, b.getY() - 1, b.getWidth() + 2, b.getHeight() + 2, 0xFFFFD15C);
            }
        }
        for (PresetSlot slot : knifeMarkPresetButtons) {
            if (slot.value == knifeMarkDurationDraft) {
                Button b = slot.button;
                graphics.renderOutline(b.getX() - 1, b.getY() - 1, b.getWidth() + 2, b.getHeight() + 2, 0xFFFFD15C);
            }
        }

        graphics.disableScissor();

        // Scroll edge fade indicators
        if (scrollOffset > 0) {
            graphics.fillGradient(panelLeft, viewTop, panelLeft + PANEL_WIDTH, viewTop + 10, 0xAA080B10, 0x00080B10);
        }
        if (scrollOffset < maxScroll) {
            graphics.fillGradient(panelLeft, viewBottom - 10, panelLeft + PANEL_WIDTH, viewBottom, 0x00080B10, 0xAA080B10);
        }

        // Right scrollbar track & thumb
        if (maxScroll > 0) {
            int trackX = scrollbarTrackX();
            int thumbY = scrollbarThumbY();
            int thumbH = scrollbarThumbHeight();
            boolean hoverBar = draggingScrollbar || (mouseX >= trackX - 2 && mouseX <= trackX + SCROLLBAR_WIDTH + 3
                    && mouseY >= thumbY && mouseY <= thumbY + thumbH);
            graphics.fill(trackX, viewTop, trackX + SCROLLBAR_WIDTH, viewBottom, 0x66121824);
            graphics.fill(trackX, thumbY, trackX + SCROLLBAR_WIDTH, thumbY + thumbH,
                    hoverBar ? 0xEEB8CCE8 : 0xBB7A8FA8);
        }

        // Fixed footer bar (drawn last, never overlapped)
        graphics.fill(0, footerTop, this.width, this.height, 0xC8090C12);
        graphics.fill(0, footerTop, this.width, footerTop + 1, 0x8049576E);
        for (AbstractWidget fw : footerWidgets) {
            fw.render(graphics, mouseX, mouseY, partialTick);
        }

        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private Component killsSummaryComponent() {
        if (isRemoteMultiplayer()) {
            return Component.translatable("taczmeshloader.config.summary.remote_server");
        }
        if (killsDraft <= 0) {
            return Component.translatable("taczmeshloader.config.summary.disabled");
        }
        if (killsDraft == 1) {
            return Component.translatable("taczmeshloader.config.summary.every");
        }
        return Component.translatable("taczmeshloader.config.summary.interval", killsDraft);
    }

    private boolean isRemoteMultiplayer() {
        return this.minecraft != null && this.minecraft.level != null && !this.minecraft.hasSingleplayerServer();
    }

    private static boolean isValidSignedIntPrefix(String s) {
        if (s.isEmpty() || "-".equals(s)) return true;
        int start = s.charAt(0) == '-' ? 1 : 0;
        for (int i = start; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static int parseOrKeep(String raw, int fallback) {
        if (raw == null || raw.isEmpty() || "-".equals(raw)) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
