package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.GunSkinScreenHook;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.network.GunSkinNetwork;
import com.tacz.guns.client.gui.GunRefitScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.glfw.GLFW;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

/**
 * Interactive in-game 3D mount editor for weapon charms and dolls.
 *
 * <p>Supports unrestricted logarithmic zoom around the live 3D charm anchor, left/right
 * panel docking &amp; collapse so 1P weapons are never covered, 1:1 perspective-matched
 * drag panning, one-click charm focus, and mouse-wheel fine tuning on hovered sliders.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CharmEditorScreen extends Screen {

    private static final int PANEL_WIDTH = 208;
    private static final int COLLAPSED_HEIGHT = 21;

    @Nullable
    private final Screen parent;
    private final int gunSlot;
    private int panelLeft;
    private int panelTop;
    private int panelBottom;
    private int boneSectionY;

    private CharmUiStyle.TacticalButton dockSideBtn;
    private CharmUiStyle.TacticalButton collapseBtn;
    private CharmUiStyle.TacticalButton viewModeBtn;
    private CharmUiStyle.TacticalButton gizmoBtn;
    private CharmUiStyle.TacticalButton bonePrevBtn;
    private CharmUiStyle.TacticalButton boneSelectBtn;
    private CharmUiStyle.TacticalButton boneNextBtn;
    private CharmUiStyle.TacticalButton physBtn;
    private CharmUiStyle.TacticalButton adsHideBtn;
    private CharmUiStyle.TacticalButton animTestBtn;
    private final List<PrecisionSlider> sliders = new ArrayList<>(7);

    private int dragMode = 0; // 0 = none, 1 = orbit (pending/active), 2 = pan
    private boolean orbitDragActivated = false;
    private double pressStartX = 0.0;
    private double pressStartY = 0.0;
    private long lastViewportLeftClickMs = 0L;
    private double lastClickX = 0.0;
    private double lastClickY = 0.0;

    private int animCycleIndex = 0;
    private @Nullable Component statusBanner = null;
    private long statusBannerExpireMs = 0L;

    public CharmEditorScreen(@Nullable Screen parent, int gunSlot) {
        super(Component.translatable("taczmeshloader.charm_editor.title"));
        this.parent = parent;
        this.gunSlot = gunSlot;
    }

    @Override
    protected void init() {
        sliders.clear();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            onClose();
            return;
        }
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        ResourceLocation charmId = WeaponCharmItem.gunCharmId(gun);
        CharmDefinition def = charmId != null ? CharmCatalog.get(charmId) : null;
        boolean isExternal = def == null && BrainlayersCharmCompat.hasGunExternalCharm(gun);
        ResourceLocation effectiveCharmId = isExternal ? BrainlayersCharmCompat.SENTINEL_CHARM_ID : charmId;
        if (gun.isEmpty() || (def == null && !isExternal) || effectiveCharmId == null) {
            onClose();
            return;
        }

        if (!CharmEditorSession.isActive() || CharmEditorSession.getGunSlot() != gunSlot || !effectiveCharmId.equals(CharmEditorSession.getCharmId())) {
            CharmSocketConfig cfg = CharmSocketConfig.forStack(gun);
            String activeSkin = readSkinId(gun);
            String mountType = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;
            CharmSocketConfig.ResolvedSocket defaultSock = CharmSocketConfig.resolveEffectiveSocket(
                    cfg,
                    CharmEditorSession.getAvailableBones(),
                    CharmEditorSession.getAvailableBoneParents(),
                    activeSkin,
                    mountType,
                    null
            );
            CharmTransform initial = CharmTransform.readFromGun(gun);
            if (initial == null) {
                initial = CharmPresetStore.getPreset(SkinWeapon.id(gun), activeSkin, mountType);
            }
            CharmEditorSession.begin(gunSlot, gun, def, defaultSock, initial);
        }

        boolean dockLeft = CharmEditorSession.isPanelDockLeft();
        boolean collapsed = CharmEditorSession.isPanelCollapsed();

        panelLeft = dockLeft ? 4 : (this.width - PANEL_WIDTH - 4);
        panelTop = 4;
        panelBottom = collapsed ? (panelTop + COLLAPSED_HEIGHT) : (this.height - 4);

        // Header bar dock-switch & collapse controls
        dockSideBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                panelLeft + PANEL_WIDTH - 36, panelTop + 3, 15, 12,
                Component.literal(dockLeft ? ">>" : "<<"), b -> {
            CharmEditorSession.togglePanelDockSide();
            rebuildWidgets();
        }));

        collapseBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                panelLeft + PANEL_WIDTH - 19, panelTop + 3, 13, 12,
                Component.literal(collapsed ? "+" : "-"), b -> {
            CharmEditorSession.togglePanelCollapsed();
            rebuildWidgets();
        }));

        if (collapsed) {
            return;
        }

        int innerX = panelLeft + 6;
        int innerW = PANEL_WIDTH - 12;
        int y = panelTop + 21;

        // Row 1: [ViewMode 54] [Focus 34] [Side 34] [Reset 34] [Axes 32]
        int wView = 54;
        int wAct = 34;
        int wGizmo = innerW - (wView + wAct * 3 + 8);

        viewModeBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, wView, 15, viewModeLabel(), b -> {
            boolean prevDock = CharmEditorSession.isPanelDockLeft();
            CharmEditorSession.toggleViewMode();
            if (prevDock != CharmEditorSession.isPanelDockLeft()) {
                rebuildWidgets();
            } else {
                syncWidgetsFromDraft();
            }
        }).selected(CharmEditorSession.isViewOrbitMode()));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + wView + 2, y, wAct, 15,
                Component.translatable("taczmeshloader.charm_editor.focus_cam"),
                b -> focusCharmAndNotify()).accent(true));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + wView + 4 + wAct, y, wAct, 15,
                Component.translatable("taczmeshloader.charm_editor.side_cam"), b -> {
            CharmEditorSession.setSideProfileCamera();
            syncWidgetsFromDraft();
        }));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + wView + 6 + wAct * 2, y, wAct, 15,
                Component.translatable("taczmeshloader.charm_editor.reset_cam"), b -> {
            CharmEditorSession.resetCamera();
            syncWidgetsFromDraft();
        }));

        gizmoBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                innerX + wView + 8 + wAct * 3, y, wGizmo, 15,
                gizmoLabel(), b -> {
            CharmEditorSession.toggleGizmo();
            syncWidgetsFromDraft();
        }).selected(CharmEditorSession.isShowGizmo()));
        y += 18;

        // Bone selector header + controls
        boneSectionY = y;
        y += 10;
        bonePrevBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, 16, 15, Component.literal("<"), b -> stepBone(-1)));
        boneSelectBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + 18, y, innerW - 36, 15, boneLabel(), b -> resetBoneToDefault()));
        boneNextBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + innerW - 16, y, 16, 15, Component.literal(">"), b -> stepBone(1)));
        y += 17;

        // 7 Precision Sliders with hover mouse-wheel fine adjustment
        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.off_x"),
                CharmTransform.MIN_OFFSET, CharmTransform.MAX_OFFSET, 0.005, 0.0, "%.3f",
                CharmUiStyle.AXIS_X,
                () -> CharmEditorSession.getLiveDraft().offsetX(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withOffsets(
                        (float) v, CharmEditorSession.getLiveDraft().offsetY(), CharmEditorSession.getLiveDraft().offsetZ())));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.off_y"),
                CharmTransform.MIN_OFFSET, CharmTransform.MAX_OFFSET, 0.005, 0.0, "%.3f",
                CharmUiStyle.AXIS_Y,
                () -> CharmEditorSession.getLiveDraft().offsetY(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withOffsets(
                        CharmEditorSession.getLiveDraft().offsetX(), (float) v, CharmEditorSession.getLiveDraft().offsetZ())));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.off_z"),
                CharmTransform.MIN_OFFSET, CharmTransform.MAX_OFFSET, 0.005, 0.0, "%.3f",
                CharmUiStyle.AXIS_Z,
                () -> CharmEditorSession.getLiveDraft().offsetZ(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withOffsets(
                        CharmEditorSession.getLiveDraft().offsetX(), CharmEditorSession.getLiveDraft().offsetY(), (float) v)));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.rot_x"),
                -180.0, 180.0, 1.0, 0.0, "%.0f°",
                CharmUiStyle.AXIS_X,
                () -> CharmEditorSession.getLiveDraft().rotXDeg(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withRotations(
                        (float) v, CharmEditorSession.getLiveDraft().rotYDeg(), CharmEditorSession.getLiveDraft().rotZDeg())));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.rot_y"),
                -180.0, 180.0, 1.0, 0.0, "%.0f°",
                CharmUiStyle.AXIS_Y,
                () -> CharmEditorSession.getLiveDraft().rotYDeg(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withRotations(
                        CharmEditorSession.getLiveDraft().rotXDeg(), (float) v, CharmEditorSession.getLiveDraft().rotZDeg())));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.rot_z"),
                -180.0, 180.0, 1.0, 0.0, "%.0f°",
                CharmUiStyle.AXIS_Z,
                () -> CharmEditorSession.getLiveDraft().rotZDeg(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withRotations(
                        CharmEditorSession.getLiveDraft().rotXDeg(), CharmEditorSession.getLiveDraft().rotYDeg(), (float) v)));
        y += 15;

        addSliderRow(innerX, y, innerW,
                Component.translatable("taczmeshloader.charm_editor.scale"),
                CharmTransform.MIN_SCALE, CharmTransform.MAX_SCALE, 0.05, 1.0, "%.2f",
                CharmUiStyle.AXIS_SCALE,
                () -> CharmEditorSession.getLiveDraft().scale(),
                v -> CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withScale((float) v)));
        y += 17;

        // Quick action row 1: Mirror, Physics mode, Hide in ADS
        int qW = (innerW - 4) / 3;
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, qW, 15,
                Component.translatable("taczmeshloader.charm_editor.mirror"), b -> {
            CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().mirroredSide());
            syncWidgetsFromDraft();
        }));

        physBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + qW + 2, y, qW, 15,
                physicsLabel(), b -> {
            byte cur = CharmEditorSession.getLiveDraft().physicsMode();
            byte next = (byte) ((cur + 1) % 5);
            CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withPhysicsMode(next));
            syncWidgetsFromDraft();
        }));

        adsHideBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + qW * 2 + 4, y, innerW - (qW * 2 + 4), 15,
                adsHideLabel(), b -> {
            boolean next = !CharmEditorSession.getLiveDraft().hideInAds();
            CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withHideInAds(next));
            syncWidgetsFromDraft();
        }).selected(CharmEditorSession.getLiveDraft().hideInAds()));
        y += 17;

        // Quick action row 2: Shake physics test, Preview Anim, Copy JSON
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, qW, 15,
                Component.translatable("taczmeshloader.charm_editor.shake"),
                b -> CharmEditorSession.triggerPhysicsImpulse(0.24f, 0.14f, -0.18f)));

        animTestBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + qW + 2, y, qW, 15,
                Component.translatable("taczmeshloader.charm_editor.test_anim"),
                b -> triggerNextPreviewAnim()));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + qW * 2 + 4, y, innerW - (qW * 2 + 4), 15,
                Component.translatable("taczmeshloader.charm_editor.copy_json"), b -> {
            String socketKey = CharmDefinition.MOUNT_DOLL.equalsIgnoreCase(CharmEditorSession.getMountType())
                    ? "doll_socket" : "charm_socket";
            String json = CharmEditorSession.getLiveDraft().toCharmSocketJson(
                    CharmEditorSession.getActiveResolvedBone(), socketKey);
            Minecraft.getInstance().keyboardHandler.setClipboard(json);
            showStatus(Component.translatable("taczmeshloader.charm_editor.copied"));
        }));

        // Footer buttons anchored cleanly at panel bottom
        int footY = Math.max(y + 18, panelBottom - 21);
        int fSaveW = 78;
        int fResetW = 62;
        int fBackW = innerW - fSaveW - fResetW - 4;
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, footY, fSaveW, 17,
                Component.translatable("taczmeshloader.charm_editor.save"), b -> saveAndSync()).accent(true));
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + fSaveW + 2, footY, fResetW, 17,
                Component.translatable("taczmeshloader.charm_editor.restore"), b -> restoreDefault()));
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + fSaveW + fResetW + 4, footY, fBackW, 17,
                Component.translatable("taczmeshloader.charm_editor.close"), b -> onClose()));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        CharmEditorSession.end();
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(parent);
        if (parent instanceof GunRefitScreen grs) {
            GunSkinScreenHook.refresh(grs);
        }
    }

    @Override
    public void removed() {
        if (Minecraft.getInstance().screen != this) {
            CharmEditorSession.end();
        }
        super.removed();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (boneSelectBtn != null) {
            boneSelectBtn.setMessage(boneLabel());
        }

        boolean collapsed = CharmEditorSession.isPanelCollapsed();
        CharmUiStyle.drawPanel(g, panelLeft, panelTop, PANEL_WIDTH, panelBottom - panelTop);

        CharmDefinition def = CharmCatalog.get(CharmEditorSession.getCharmId());
        Component header;
        if (def != null) {
            header = Component.translatable(def.displayNameKey());
        } else if (BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(CharmEditorSession.getCharmId())
                && Minecraft.getInstance().player != null) {
            ItemStack ext = BrainlayersCharmCompat.readGunCharmItem(
                    Minecraft.getInstance().player.getInventory().getItem(gunSlot));
            header = !ext.isEmpty() ? ext.getHoverName() : this.title;
        } else {
            header = this.title;
        }
        String mountKey = (def != null && def.isDoll())
                ? "taczmeshloader.charm.mount_type.doll"
                : "taczmeshloader.charm.mount_type.pendant";
        CharmUiStyle.drawHeaderBar(g, this.font, panelLeft, panelTop, PANEL_WIDTH, header,
                Component.translatable(mountKey), 36);

        if (!collapsed) {
            CharmUiStyle.drawSectionLabel(g, this.font, panelLeft + 6, boneSectionY, PANEL_WIDTH - 12,
                    Component.translatable("taczmeshloader.charm_editor.bone_label"));

            int footRuleY = Math.max(panelTop + 206, panelBottom - 25);
            g.fill(panelLeft + 6, footRuleY, panelLeft + PANEL_WIDTH - 6, footRuleY + 1, 0x2AF3EFE0);
        }

        // Viewport controls hint + live zoom badge placed on the unobstructed side
        int hintX = (CharmEditorSession.isPanelDockLeft() && !collapsed) ? (panelLeft + PANEL_WIDTH + 6) : 6;
        int hintY = (CharmEditorSession.isPanelDockLeft() && collapsed) ? (panelBottom + 4) : 6;
        Component hint = Component.translatable("taczmeshloader.charm_editor.viewport_hint");
        String zoomStr = String.format(Locale.ROOT, "%.1fx", CharmEditorSession.getZoom());
        Component zoomBadge = Component.translatable("taczmeshloader.charm_editor.zoom_badge", zoomStr);
        int hw = this.font.width(hint);
        int zw = this.font.width(zoomBadge);
        int maxHintW = Math.max(80, this.width - hintX - (CharmEditorSession.isPanelDockLeft() ? 8 : (collapsed ? 8 : PANEL_WIDTH + 12)));
        if (hw + zw + 22 <= maxHintW) {
            g.fill(hintX, hintY, hintX + 8 + hw, hintY + 14, CharmUiStyle.BG_CARD);
            g.renderOutline(hintX, hintY, 8 + hw, 14, CharmUiStyle.BORDER_SUBTLE);
            g.drawString(this.font, hint, hintX + 4, hintY + 3, CharmUiStyle.TEXT_MUTED, false);

            int zx = hintX + 11 + hw;
            g.fill(zx, hintY, zx + 8 + zw, hintY + 14, CharmUiStyle.BG_CARD);
            g.renderOutline(zx, hintY, 8 + zw, 14, CharmUiStyle.BORDER_GOLD_DIM);
            g.drawString(this.font, zoomBadge, zx + 4, hintY + 3, CharmUiStyle.TEXT_GOLD, false);
        } else {
            g.fill(hintX, hintY, hintX + 8 + zw, hintY + 14, CharmUiStyle.BG_CARD);
            g.renderOutline(hintX, hintY, 8 + zw, 14, CharmUiStyle.BORDER_GOLD_DIM);
            g.drawString(this.font, zoomBadge, hintX + 4, hintY + 3, CharmUiStyle.TEXT_GOLD, false);
        }

        if (statusBanner != null && System.currentTimeMillis() < statusBannerExpireMs) {
            int toastW = Math.min(Math.max(120, maxHintW), Math.max(120, this.font.width(statusBanner) + 16));
            CharmUiStyle.drawStatusToast(g, this.font, hintX, hintY + 17, toastW, statusBanner);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private boolean isInsidePanel(double mouseX, double mouseY) {
        return mouseX >= panelLeft && mouseX <= (panelLeft + PANEL_WIDTH)
                && mouseY >= panelTop && mouseY <= panelBottom;
    }

    private float computeViewportOffsetRatioX() {
        if (CharmEditorSession.isPanelCollapsed() || this.width <= PANEL_WIDTH + 20) {
            return 0.0f;
        }
        float freeCenterPx = CharmEditorSession.isPanelDockLeft()
                ? ((panelLeft + PANEL_WIDTH) + this.width) * 0.5f
                : (panelLeft * 0.5f);
        return (freeCenterPx - (this.width * 0.5f)) / (float) this.width;
    }

    private void focusCharmAndNotify() {
        float aspect = this.height > 0 ? ((float) this.width / (float) this.height) : 1.777f;
        CharmEditorSession.focusOnCharm(computeViewportOffsetRatioX(), aspect);
        syncWidgetsFromDraft();
        String zStr = String.format(Locale.ROOT, "%.1f", CharmEditorSession.getZoom());
        showStatus(Component.translatable("taczmeshloader.charm_editor.focused", zStr));
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_TAB || keyCode == GLFW.GLFW_KEY_H) {
            CharmEditorSession.togglePanelCollapsed();
            rebuildWidgets();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_F) {
            focusCharmAndNotify();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_R) {
            CharmEditorSession.resetCamera();
            syncWidgetsFromDraft();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (!isInsidePanel(mouseX, mouseY)) {
            if (button == 0) {
                long now = System.currentTimeMillis();
                if (now - lastViewportLeftClickMs < 280L
                        && Math.hypot(mouseX - lastClickX, mouseY - lastClickY) < 8.0) {
                    lastViewportLeftClickMs = 0L;
                    dragMode = 0;
                    focusCharmAndNotify();
                    return true;
                }
                lastViewportLeftClickMs = now;
                lastClickX = mouseX;
                lastClickY = mouseY;
                pressStartX = mouseX;
                pressStartY = mouseY;
                if (hasShiftDown()) {
                    dragMode = 2;
                } else {
                    dragMode = 1;
                    orbitDragActivated = CharmEditorSession.isOrbitMode();
                    if (orbitDragActivated) {
                        CharmEditorSession.reanchorPivotToCharm();
                    }
                }
                return true;
            }
            if (button == 1 || button == 2) {
                dragMode = 2;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragMode == 1 && button == 0) {
            if (!orbitDragActivated) {
                if (Math.hypot(mouseX - pressStartX, mouseY - pressStartY) < 2.0) {
                    return true;
                }
                CharmEditorSession.setViewOrbitMode(true);
                CharmEditorSession.reanchorPivotToCharm();
                orbitDragActivated = true;
                syncWidgetsFromDraft();
            }
            float damp = 1.0f / Math.max(1.0f, (float) Math.pow(Math.max(1.0f, CharmEditorSession.getZoom()), 0.22));
            CharmEditorSession.addOrbitDelta((float) (dragX * 0.60 * damp), (float) (dragY * 0.52 * damp));
            return true;
        }
        if (dragMode == 2 && (button == 1 || button == 2 || button == 0)) {
            float depth = CharmEditorSession.getActivePivotDepth();
            float scalePerPx = (2.0f * depth * 0.7002f) / Math.max(120.0f, (float) this.height);
            CharmEditorSession.addPanDelta((float) dragX * scalePerPx, (float) (-dragY) * scalePerPx);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragMode = 0;
        orbitDragActivated = false;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (delta == 0.0) {
            return false;
        }
        if (!CharmEditorSession.isPanelCollapsed()) {
            for (PrecisionSlider slider : sliders) {
                if (slider.isMouseOver(mouseX, mouseY)) {
                    slider.stepByWheel(delta);
                    return true;
                }
            }
        }
        if (!isInsidePanel(mouseX, mouseY)) {
            float step = hasShiftDown() ? 1.36f : 1.18f;
            CharmEditorSession.zoomByFactor(delta > 0 ? step : (1.0f / step));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void addSliderRow(
            int x,
            int y,
            int totalW,
            Component label,
            double min,
            double max,
            double step,
            double resetValue,
            String format,
            int axisColor,
            DoubleSupplier getter,
            DoubleConsumer setter
    ) {
        int btnW = 14;
        addRenderableWidget(new CharmUiStyle.TacticalButton(x, y, btnW, 13, Component.literal("-"), b -> {
            double mul = hasShiftDown() ? 5.0 : (hasControlDown() || hasAltDown() ? 0.2 : 1.0);
            setter.accept(Mth.clamp(getter.getAsDouble() - step * mul, min, max));
        }));

        PrecisionSlider slider = new PrecisionSlider(
                x + btnW + 2, y, totalW - (btnW * 2 + 4), 13,
                label, min, max, step, resetValue, format, axisColor, getter, setter);
        sliders.add(slider);
        addRenderableWidget(slider);

        addRenderableWidget(new CharmUiStyle.TacticalButton(x + totalW - btnW, y, btnW, 13, Component.literal("+"), b -> {
            double mul = hasShiftDown() ? 5.0 : (hasControlDown() || hasAltDown() ? 0.2 : 1.0);
            setter.accept(Mth.clamp(getter.getAsDouble() + step * mul, min, max));
        }));
    }

    private void stepBone(int dir) {
        List<String> bones = CharmEditorSession.getAvailableBones();
        if (bones.isEmpty()) return;
        String current = CharmEditorSession.getLiveDraft().bone();
        if (current.isEmpty()) {
            current = CharmEditorSession.getActiveResolvedBone();
        }
        int idx = bones.indexOf(current);
        int nextIdx = idx < 0
                ? (dir > 0 ? 0 : bones.size() - 1)
                : Math.floorMod(idx + dir, bones.size());
        CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withBone(bones.get(nextIdx)));
        syncWidgetsFromDraft();
    }

    private void resetBoneToDefault() {
        CharmEditorSession.setLiveDraft(CharmEditorSession.getLiveDraft().withBone(""));
        syncWidgetsFromDraft();
    }

    private void triggerNextPreviewAnim() {
        CharmDefinition def = CharmCatalog.get(CharmEditorSession.getCharmId());
        if (def == null) {
            CharmEditorSession.triggerPhysicsImpulse(0.22f, 0.1f, -0.15f);
            return;
        }
        String[] slots = {"fire", "reload", "inspect", "draw"};
        for (int i = 0; i < slots.length; i++) {
            String cand = slots[(animCycleIndex + i) % slots.length];
            String animName = switch (cand) {
                case "fire" -> def.fireAnimation();
                case "reload" -> def.reloadAnimation();
                case "inspect" -> def.inspectAnimation();
                case "draw" -> def.drawAnimation();
                default -> null;
            };
            if (animName != null && !animName.isBlank()) {
                animCycleIndex = (animCycleIndex + i + 1) % slots.length;
                CharmEditorSession.triggerPreviewAnimation(cand);
                showStatus(Component.translatable("taczmeshloader.charm_editor.anim_playing", cand.toUpperCase(Locale.ROOT)));
                return;
            }
        }
        CharmEditorSession.triggerPhysicsImpulse(0.22f, 0.1f, -0.15f);
    }

    @Nullable
    private CharmSocketConfig.ResolvedSocket resolveCurrentDefaultSocket() {
        Minecraft mc = Minecraft.getInstance();
        CharmSocketConfig cfg = null;
        if (mc.player != null) {
            ItemStack gun = mc.player.getInventory().getItem(gunSlot);
            if (!gun.isEmpty()) {
                cfg = CharmSocketConfig.forStack(gun);
            }
        }
        CharmSocketConfig.ResolvedSocket liveDefault = CharmSocketConfig.resolveEffectiveSocket(
                cfg,
                CharmEditorSession.getAvailableBones(),
                CharmEditorSession.getAvailableBoneParents(),
                CharmEditorSession.getSkinId(),
                CharmEditorSession.getMountType(),
                null
        );
        return liveDefault != null ? liveDefault : CharmEditorSession.getResolvedDefaultSocket();
    }

    private void saveAndSync() {
        CharmTransform draft = CharmEditorSession.getLiveDraft().sanitize();
        CharmSocketConfig.ResolvedSocket defSock = resolveCurrentDefaultSocket();
        if (!draft.bone().isEmpty() && defSock != null && draft.bone().equals(defSock.bone())) {
            draft = draft.withBone("");
        }
        CharmEditorSession.setLiveDraft(draft);
        CharmEditorSession.commitBaseline(draft);

        GunSkinNetwork.CHANNEL.sendToServer(new UpdateGunCharmTransformC2SPacket(gunSlot, false, draft));
        CharmPresetStore.savePreset(
                CharmEditorSession.getWeaponId(),
                CharmEditorSession.getSkinId(),
                CharmEditorSession.getMountType(),
                draft
        );
        syncWidgetsFromDraft();
        showStatus(Component.translatable("taczmeshloader.charm_editor.saved"));
    }

    private void restoreDefault() {
        CharmDefinition def = CharmCatalog.get(CharmEditorSession.getCharmId());
        CharmSocketConfig.ResolvedSocket defSock = resolveCurrentDefaultSocket();
        CharmTransform restored = defSock != null
                ? new CharmTransform(
                        "",
                        defSock.offsetX(), defSock.offsetY(), defSock.offsetZ(),
                        defSock.rotXDeg(), defSock.rotYDeg(), defSock.rotZDeg(),
                        defSock.scale(),
                        CharmTransform.PHYS_AUTO,
                        def != null && def.hideInAds()
                ).sanitize()
                : CharmTransform.IDENTITY;
        CharmEditorSession.setLiveDraft(restored);
        CharmPresetStore.clearPreset(
                CharmEditorSession.getWeaponId(),
                CharmEditorSession.getSkinId(),
                CharmEditorSession.getMountType()
        );
        GunSkinNetwork.CHANNEL.sendToServer(new UpdateGunCharmTransformC2SPacket(gunSlot, true, null));
        syncWidgetsFromDraft();
        showStatus(Component.translatable("taczmeshloader.charm_editor.restored"));
    }

    private void syncWidgetsFromDraft() {
        if (dockSideBtn != null) {
            dockSideBtn.setMessage(Component.literal(CharmEditorSession.isPanelDockLeft() ? ">>" : "<<"));
        }
        if (collapseBtn != null) {
            collapseBtn.setMessage(Component.literal(CharmEditorSession.isPanelCollapsed() ? "+" : "-"));
        }
        if (viewModeBtn != null) {
            viewModeBtn.setMessage(viewModeLabel());
            viewModeBtn.selected(CharmEditorSession.isViewOrbitMode());
        }
        if (gizmoBtn != null) {
            gizmoBtn.setMessage(gizmoLabel());
            gizmoBtn.selected(CharmEditorSession.isShowGizmo());
        }
        if (boneSelectBtn != null) boneSelectBtn.setMessage(boneLabel());
        if (physBtn != null) {
            physBtn.setMessage(physicsLabel());
            physBtn.selected(CharmEditorSession.getLiveDraft().physicsMode() != CharmTransform.PHYS_AUTO);
        }
        if (adsHideBtn != null) {
            adsHideBtn.setMessage(adsHideLabel());
            adsHideBtn.selected(CharmEditorSession.getLiveDraft().hideInAds());
        }
    }

    private void showStatus(Component msg) {
        this.statusBanner = msg;
        this.statusBannerExpireMs = System.currentTimeMillis() + 2600L;
    }

    private Component viewModeLabel() {
        return CharmEditorSession.isViewOrbitMode()
                ? Component.translatable("taczmeshloader.charm_editor.view_orbit")
                : Component.translatable("taczmeshloader.charm_editor.view_1p");
    }

    private Component gizmoLabel() {
        return CharmEditorSession.isShowGizmo()
                ? Component.translatable("taczmeshloader.charm_editor.gizmo_on")
                : Component.translatable("taczmeshloader.charm_editor.gizmo_off");
    }

    private Component boneLabel() {
        String b = CharmEditorSession.getLiveDraft().bone();
        if (b.isEmpty()) b = CharmEditorSession.getActiveResolvedBone();
        if (b.isEmpty()) b = "-";
        if (b.length() > 19) b = b.substring(0, 17) + "..";
        return Component.literal(b);
    }

    private Component physicsLabel() {
        byte mode = CharmEditorSession.getLiveDraft().physicsMode();
        String key = switch (mode) {
            case CharmTransform.PHYS_RIGID -> "taczmeshloader.charm_editor.phys_rigid";
            case CharmTransform.PHYS_TIGHT -> "taczmeshloader.charm_editor.phys_tight";
            case CharmTransform.PHYS_NORMAL -> "taczmeshloader.charm_editor.phys_normal";
            case CharmTransform.PHYS_LOOSE -> "taczmeshloader.charm_editor.phys_loose";
            default -> "taczmeshloader.charm_editor.phys_auto";
        };
        return Component.translatable(key);
    }

    private Component adsHideLabel() {
        return CharmEditorSession.getLiveDraft().hideInAds()
                ? Component.translatable("taczmeshloader.charm_editor.ads_hide_on")
                : Component.translatable("taczmeshloader.charm_editor.ads_hide_off");
    }

    private static String readSkinId(ItemStack gunStack) {
        if (gunStack.getTag() == null) return "";
        try {
            String key = GunSkinCatalog.nbtKeyOfGun(gunStack);
            if (key != null && !key.isEmpty() && gunStack.getTag().contains(key)) {
                return gunStack.getTag().getString(key);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** Sunken tactical bar slider aligned with {@link com.tacz.guns.client.gui.components.refit.GunPropertyDiagrams}. */
    private final class PrecisionSlider extends AbstractWidget {

        private final Component label;
        private final double min;
        private final double max;
        private final double step;
        private final double resetValue;
        private final String format;
        private final int axisColor;
        private final DoubleSupplier getter;
        private final DoubleConsumer setter;
        private boolean dragging = false;

        PrecisionSlider(
                int x, int y, int width, int height,
                Component label, double min, double max, double step, double resetValue,
                String format, int axisColor, DoubleSupplier getter, DoubleConsumer setter
        ) {
            super(x, y, width, height, label);
            this.label = label;
            this.min = min;
            this.max = max;
            this.step = step;
            this.resetValue = resetValue;
            this.format = format;
            this.axisColor = axisColor;
            this.getter = getter;
            this.setter = setter;
        }

        void stepByWheel(double wheelDelta) {
            double dir = wheelDelta > 0 ? 1.0 : -1.0;
            double mul = hasShiftDown() ? 5.0 : (hasControlDown() || hasAltDown() ? 0.2 : 1.0);
            setter.accept(Mth.clamp(getter.getAsDouble() + dir * step * mul, min, max));
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            double val = Mth.clamp(getter.getAsDouble(), min, max);
            double norm = (max > min) ? (val - min) / (max - min) : 0.0;
            double resetNorm = (max > min) ? Mth.clamp((resetValue - min) / (max - min), 0.0, 1.0) : 0.0;

            int x = getX();
            int y = getY();
            boolean hot = dragging || isHoveredOrFocused();

            g.fill(x, y, x + width, y + height, CharmUiStyle.BG_TRACK);
            g.renderOutline(x, y, width, height, hot ? CharmUiStyle.BORDER_CREAM : CharmUiStyle.BORDER_SUBTLE);
            g.fill(x + 1, y + 1, x + 3, y + height - 1, axisColor);

            int trackLeft = x + 3;
            int trackSpan = Math.max(1, width - 4);
            int fillW = (int) Math.round(norm * trackSpan);
            if (fillW > 0) {
                g.fill(trackLeft, y + 1, trackLeft + fillW, y + height - 1, hot ? 0x58F3EFE0 : 0x38F3EFE0);
            }

            int resetX = trackLeft + (int) Math.round(resetNorm * trackSpan);
            g.fill(resetX, y + 1, Math.min(x + width - 1, resetX + 1), y + height - 1, 0x44F3EFE0);

            int cursorX = Mth.clamp(trackLeft + fillW - 1, trackLeft, x + width - 3);
            g.fill(cursorX, y + 1, cursorX + 2, y + height - 1, hot ? CharmUiStyle.BORDER_GOLD : CharmUiStyle.BORDER_CREAM);

            int textY = y + (height - 8) / 2 + 1;
            g.drawString(font, label.getString(), x + 6, textY, CharmUiStyle.TEXT_MUTED, false);
            String valStr = String.format(Locale.ROOT, format, val);
            int vw = font.width(valStr);
            g.drawString(font, valStr, x + width - vw - 4, textY, CharmUiStyle.TEXT_PRIMARY, false);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (!clicked(mouseX, mouseY)) return false;
            if (button == 1) {
                setter.accept(Mth.clamp(resetValue, min, max));
                return true;
            }
            if (button == 0) {
                dragging = true;
                setFromMouseX(mouseX);
                return true;
            }
            return false;
        }

        @Override
        public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
            if (dragging && button == 0) {
                setFromMouseX(mouseX);
                return true;
            }
            return false;
        }

        @Override
        public boolean mouseReleased(double mouseX, double mouseY, int button) {
            dragging = false;
            return super.mouseReleased(mouseX, mouseY, button);
        }

        private void setFromMouseX(double mouseX) {
            double frac = Mth.clamp((mouseX - (getX() + 3.0)) / Math.max(1.0, width - 4.0), 0.0, 1.0);
            setter.accept(min + frac * (max - min));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
