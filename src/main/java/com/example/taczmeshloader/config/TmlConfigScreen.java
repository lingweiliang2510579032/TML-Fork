package com.example.taczmeshloader.config;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * In-game Forge Mods -> Config screen for TacZMeshLoader.
 * Exposes live-saving KillFX trigger interval/boss/cooldown settings and client visual toggles
 * using vanilla Minecraft widgets with zero external config-library dependencies.
 */
@OnlyIn(Dist.CLIENT)
public final class TmlConfigScreen extends Screen {
    private static final int PANEL_WIDTH = 340;
    private static final int[] KILL_PRESETS = {0, 1, 2, 3, 5, 10};
    private static final int[] COOLDOWN_PRESETS = {-1, 0, 20, 60};

    private record PresetSlot(Button button, int value) {}

    @Nullable
    private final Screen parent;

    private int killsDraft;
    private boolean bossDraft;
    private int cooldownDraft;
    private boolean explosionDestroyDraft;
    private boolean burnIgniteDraft;
    private boolean starflowDraft;
    private boolean aimCycleDraft;

    private EditBox killsBox;
    private EditBox cooldownBox;
    private CycleButton<Boolean> bossButton;
    private CycleButton<Boolean> explosionDestroyButton;
    private CycleButton<Boolean> burnIgniteButton;
    private CycleButton<Boolean> starflowButton;
    private CycleButton<Boolean> aimCycleButton;
    private final List<PresetSlot> killPresetButtons = new ArrayList<>();
    private final List<PresetSlot> cooldownPresetButtons = new ArrayList<>();

    private int panelLeft;
    private int panelTop;
    private int killCardTop;
    private int killCardBottom;
    private int projectileCardTop;
    private int projectileCardBottom;
    private int clientCardTop;
    private int clientCardBottom;
    private int killsRowY;
    private int bossRowY;
    private int cooldownRowY;
    private int explosionRowY;
    private int burnRowY;
    private int starflowRowY;
    private int aimCycleRowY;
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
    }

    @Override
    protected void init() {
        killPresetButtons.clear();
        cooldownPresetButtons.clear();

        panelLeft = (this.width - PANEL_WIDTH) / 2;
        int totalH = 290;
        panelTop = Math.max(4, (this.height - totalH) / 2);

        // Card 1: KillFX gameplay settings
        killCardTop = panelTop + 26;
        killsRowY = killCardTop + 14;
        int presetsY = killsRowY + 23;
        bossRowY = presetsY + 22;
        cooldownRowY = bossRowY + 23;
        int cdPresetsY = cooldownRowY + 21;
        killCardBottom = cdPresetsY + 21;

        int rightEdge = panelLeft + PANEL_WIDTH - 8;
        int stepperRight = rightEdge;
        int plusX = stepperRight - 20;
        int boxX = plusX - 58;
        int minusX = boxX - 22;

        addRenderableWidget(Button.builder(Component.literal("-"), b -> setKillsValue(killsDraft - 1))
                .bounds(minusX, killsRowY, 20, 20)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.kills_per_trigger.tip")))
                .build());

        killsBox = new EditBox(this.font, boxX, killsRowY, 54, 20,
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
        addRenderableWidget(killsBox);

        addRenderableWidget(Button.builder(Component.literal("+"), b -> setKillsValue(killsDraft + 1))
                .bounds(plusX, killsRowY, 20, 20)
                .tooltip(Tooltip.create(Component.translatable("taczmeshloader.config.killfx.kills_per_trigger.tip")))
                .build());

        // Quick preset buttons for kills_per_trigger
        int presetW = 50;
        int presetGap = 4;
        int presetStartX = panelLeft + 8;
        for (int i = 0; i < KILL_PRESETS.length; i++) {
            int val = KILL_PRESETS[i];
            Component label = val == 0
                    ? Component.translatable("taczmeshloader.config.preset.off")
                    : Component.translatable("taczmeshloader.config.preset.kills", val);
            Button pb = addRenderableWidget(Button.builder(label, b -> setKillsValue(val))
                    .bounds(presetStartX + i * (presetW + presetGap), presetsY, presetW, 18)
                    .build());
            killPresetButtons.add(new PresetSlot(pb, val));
        }

        bossButton = addRenderableWidget(CycleButton.onOffBuilder(bossDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.killfx.boss.tip")))
                .create(rightEdge - 102, bossRowY, 102, 20,
                        Component.translatable("taczmeshloader.config.killfx.boss"),
                        (btn, val) -> bossDraft = val));

        cooldownBox = new EditBox(this.font, rightEdge - 72, cooldownRowY, 72, 18,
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
        addRenderableWidget(cooldownBox);

        int cdW = 78;
        int cdGap = 4;
        for (int i = 0; i < COOLDOWN_PRESETS.length; i++) {
            int val = COOLDOWN_PRESETS[i];
            Component label = switch (val) {
                case -1 -> Component.translatable("taczmeshloader.config.preset.cd_default");
                case 0 -> Component.translatable("taczmeshloader.config.preset.cd_none");
                default -> Component.translatable("taczmeshloader.config.preset.cd_ticks", val);
            };
            Button pb = addRenderableWidget(Button.builder(label, b -> setCooldownValue(val))
                    .bounds(presetStartX + i * (cdW + cdGap), cdPresetsY, cdW, 17)
                    .build());
            cooldownPresetButtons.add(new PresetSlot(pb, val));
        }

        // Card 2: Projectile terrain interaction toggles
        projectileCardTop = killCardBottom + 4;
        explosionRowY = projectileCardTop + 13;
        burnRowY = explosionRowY + 21;
        projectileCardBottom = burnRowY + 22;

        explosionDestroyButton = addRenderableWidget(CycleButton.onOffBuilder(explosionDestroyDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.projectile.explosion_destroy.tip")))
                .create(rightEdge - 102, explosionRowY, 102, 18,
                        Component.translatable("taczmeshloader.config.projectile.explosion_destroy"),
                        (btn, val) -> explosionDestroyDraft = val));

        burnIgniteButton = addRenderableWidget(CycleButton.onOffBuilder(burnIgniteDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.projectile.burn_ignite.tip")))
                .create(rightEdge - 102, burnRowY, 102, 18,
                        Component.translatable("taczmeshloader.config.projectile.burn_ignite"),
                        (btn, val) -> burnIgniteDraft = val));

        // Card 3: Client display & control toggles
        clientCardTop = projectileCardBottom + 4;
        starflowRowY = clientCardTop + 13;
        aimCycleRowY = starflowRowY + 21;
        clientCardBottom = aimCycleRowY + 22;

        starflowButton = addRenderableWidget(CycleButton.onOffBuilder(starflowDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.starflow.tip")))
                .create(rightEdge - 102, starflowRowY, 102, 18,
                        Component.translatable("taczmeshloader.config.client.starflow"),
                        (btn, val) -> starflowDraft = val));

        aimCycleButton = addRenderableWidget(CycleButton.onOffBuilder(aimCycleDraft)
                .displayOnlyValue()
                .withTooltip(v -> Tooltip.create(Component.translatable("taczmeshloader.config.client.aim_cycle.tip")))
                .create(rightEdge - 102, aimCycleRowY, 102, 18,
                        Component.translatable("taczmeshloader.config.client.aim_cycle"),
                        (btn, val) -> aimCycleDraft = val));

        // Footer buttons
        int footerY = Math.min(this.height - 24, clientCardBottom + 6);
        int footerW = 104;
        int footerGap = 14;
        int footerStart = panelLeft + (PANEL_WIDTH - (footerW * 3 + footerGap * 2)) / 2;

        addRenderableWidget(Button.builder(Component.translatable("taczmeshloader.config.reset"), b -> applyDefaultsToDraft())
                .bounds(footerStart, footerY, footerW, 20)
                .build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                .bounds(footerStart + footerW + footerGap, footerY, footerW, 20)
                .build());
        addRenderableWidget(Button.builder(Component.translatable("taczmeshloader.config.save_done"), b -> saveAndClose())
                .bounds(footerStart + (footerW + footerGap) * 2, footerY, footerW, 20)
                .build());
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
    }

    private void saveAndClose() {
        killsDraft = parseOrKeep(killsBox != null ? killsBox.getValue() : "", killsDraft);
        cooldownDraft = parseOrKeep(cooldownBox != null ? cooldownBox.getValue() : "", cooldownDraft);

        TmlCommonConfig.setKillsPerTrigger(killsDraft);
        TmlCommonConfig.setAlwaysTriggerOnBoss(bossDraft);
        TmlCommonConfig.setCooldownTicksOverride(cooldownDraft);
        TmlCommonConfig.setExplosionDestroyBlocks(explosionDestroyDraft);
        TmlCommonConfig.setBurnIgniteBlocks(burnIgniteDraft);
        TmlCommonConfig.save();

        TmlClientConfig.setStarflowEnabled(starflowDraft);
        TmlClientConfig.setAimCycleZoomEnabled(aimCycleDraft);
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

        // Card backdrops for crisp contrast over world/panorama
        graphics.fill(panelLeft, killCardTop, panelLeft + PANEL_WIDTH, killCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, killCardTop, PANEL_WIDTH, killCardBottom - killCardTop, 0x9949576E);

        graphics.fill(panelLeft, projectileCardTop, panelLeft + PANEL_WIDTH, projectileCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, projectileCardTop, PANEL_WIDTH, projectileCardBottom - projectileCardTop, 0x9949576E);

        graphics.fill(panelLeft, clientCardTop, panelLeft + PANEL_WIDTH, clientCardBottom, 0x8C10141C);
        graphics.renderOutline(panelLeft, clientCardTop, PANEL_WIDTH, clientCardBottom - clientCardTop, 0x9949576E);

        // Header & live KillFX summary
        graphics.drawCenteredString(this.font, this.title, this.width / 2, panelTop, 0xFFFFFF);
        Component summary = killsSummaryComponent();
        int summaryColor = isRemoteMultiplayer() ? 0xFFBB55 : (killsDraft == 0 ? 0xFF7777 : 0x77EE99);
        graphics.drawCenteredString(this.font, summary, this.width / 2, panelTop + 12, summaryColor);

        // Section 1 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.killfx"),
                panelLeft + 8, killCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.kills_per_trigger"),
                panelLeft + 8, killsRowY + 6, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.boss"),
                panelLeft + 8, bossRowY + 6, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.killfx.cooldown"),
                panelLeft + 8, cooldownRowY + 5, 0xEAEFF7);

        // Section 2 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.projectile"),
                panelLeft + 8, projectileCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.projectile.explosion_destroy"),
                panelLeft + 8, explosionRowY + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.projectile.burn_ignite"),
                panelLeft + 8, burnRowY + 5, 0xEAEFF7);

        // Section 3 header & labels
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.section.client"),
                panelLeft + 8, clientCardTop + 3, 0x88CCFF);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.starflow"),
                panelLeft + 8, starflowRowY + 5, 0xEAEFF7);
        graphics.drawString(this.font, Component.translatable("taczmeshloader.config.client.aim_cycle"),
                panelLeft + 8, aimCycleRowY + 5, 0xEAEFF7);

        super.render(graphics, mouseX, mouseY, partialTick);

        // Subtle gold outline on currently matched preset pills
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
