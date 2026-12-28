package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.util.WeaponIdHelper;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleSupplier;

/**
 * Interactive in-game 3D mount editor for weapon charms, dolls, and Brainlayers perler bead artworks
 * (MC 1.21.1 NeoForge).
 */
@OnlyIn(Dist.CLIENT)
public final class CharmEditorScreen extends Screen {

    private static final int PANEL_WIDTH = 208;

    @Nullable private final Screen parent;
    private final int gunSlot;
    private int panelLeft;
    private int panelTop;
    private int panelBottom;
    private int boneSectionY;

    private CharmUiStyle.TacticalButton viewModeBtn;
    private CharmUiStyle.TacticalButton gizmoBtn;
    private CharmUiStyle.TacticalButton boneSelectBtn;
    private CharmUiStyle.TacticalButton physBtn;
    private CharmUiStyle.TacticalButton adsHideBtn;

    private int dragMode = 0; // 0 = none, 1 = orbit, 2 = pan
    private int animCycleIndex = 0;
    @Nullable private Component statusBanner = null;
    private long statusBannerExpireMs = 0L;

    public CharmEditorScreen(@Nullable Screen parent, int gunSlot) {
        super(Component.translatable("taczmeshloader.charm_editor.title"));
        this.parent = parent;
        this.gunSlot = gunSlot;
    }

    @Override
    protected void init() {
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
            String mountType = def != null ? def.mountType() : CharmDefinition.MOUNT_PENDANT;
            CharmSocketConfig.ResolvedSocket defaultSock = CharmSocketConfig.resolveEffectiveSocket(
                    cfg,
                    CharmEditorSession.getAvailableBones(),
                    CharmEditorSession.getAvailableBoneParents(),
                    "",
                    mountType,
                    null
            );
            CharmTransform initial = CharmTransform.readFromGun(gun);
            if (initial == null) {
                initial = CharmPresetStore.getPreset(WeaponIdHelper.weaponId(gun), "", mountType);
            }
            CharmEditorSession.begin(gunSlot, gun, def, defaultSock, initial);
        }

        panelLeft = this.width - PANEL_WIDTH - 4;
        panelTop = 4;
        panelBottom = this.height - 4;

        int innerX = panelLeft + 6;
        int innerW = PANEL_WIDTH - 12;
        int y = panelTop + 21;

        int wView = 72;
        int wBtn = (innerW - wView - 6) / 3;
        viewModeBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, wView, 15, viewModeLabel(), b -> {
            CharmEditorSession.toggleViewMode();
            syncWidgetsFromDraft();
        }).selected(CharmEditorSession.isViewOrbitMode()));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + wView + 2, y, wBtn, 15,
                Component.translatable("taczmeshloader.charm_editor.side_cam"), b -> {
            CharmEditorSession.setViewOrbitMode(true);
            CharmEditorSession.setSideProfileCamera();
            syncWidgetsFromDraft();
        }));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + wView + 4 + wBtn, y, wBtn, 15,
                Component.translatable("taczmeshloader.charm_editor.reset_cam"), b -> {
            CharmEditorSession.setViewOrbitMode(true);
            CharmEditorSession.resetCamera();
            syncWidgetsFromDraft();
        }));

        gizmoBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                innerX + wView + 6 + wBtn * 2, y, innerW - (wView + 6 + wBtn * 2), 15,
                gizmoLabel(), b -> {
            CharmEditorSession.toggleGizmo();
            syncWidgetsFromDraft();
        }).selected(CharmEditorSession.isShowGizmo()));
        y += 18;

        boneSectionY = y;
        y += 10;
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, 16, 15, Component.literal("<"), b -> stepBone(-1)));
        boneSelectBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + 18, y, innerW - 36, 15, boneLabel(), b -> resetBoneToDefault()));
        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + innerW - 16, y, 16, 15, Component.literal(">"), b -> stepBone(1)));
        y += 17;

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

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX, y, qW, 15,
                Component.translatable("taczmeshloader.charm_editor.shake"),
                b -> CharmEditorSession.triggerPhysicsImpulse(0.24f, 0.14f, -0.18f)));

        addRenderableWidget(new CharmUiStyle.TacticalButton(innerX + qW + 2, y, qW, 15,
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
            CharmRefitScreenHook.refresh(grs);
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
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        CharmUiStyle.drawPanel(g, panelLeft, panelTop, PANEL_WIDTH, panelBottom - panelTop);
        int footRuleY = Math.max(panelTop + 206, panelBottom - 25);
        g.fill(panelLeft + 6, footRuleY, panelLeft + PANEL_WIDTH - 6, footRuleY + 1, 0x2AF3EFE0);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        if (boneSelectBtn != null) {
            boneSelectBtn.setMessage(boneLabel());
        }

        super.render(g, mouseX, mouseY, partialTick);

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
                Component.translatable(mountKey));

        CharmUiStyle.drawSectionLabel(g, this.font, panelLeft + 6, boneSectionY, PANEL_WIDTH - 12,
                Component.translatable("taczmeshloader.charm_editor.bone_label"));

        Component hint = Component.translatable("taczmeshloader.charm_editor.viewport_hint");
        int hw = this.font.width(hint);
        g.fill(6, 6, 14 + hw, 20, CharmUiStyle.BG_CARD);
        g.renderOutline(6, 6, 8 + hw, 14, CharmUiStyle.BORDER_SUBTLE);
        g.drawString(this.font, hint, 10, 9, CharmUiStyle.TEXT_MUTED, false);

        if (statusBanner != null && System.currentTimeMillis() < statusBannerExpireMs) {
            int toastW = Math.min(panelLeft - 14, Math.max(120, this.font.width(statusBanner) + 16));
            CharmUiStyle.drawStatusToast(g, this.font, 6, 23, toastW, statusBanner);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (mouseX < panelLeft) {
            if (button == 0) {
                dragMode = 1;
                if (!CharmEditorSession.isOrbitMode()) {
                    CharmEditorSession.setViewOrbitMode(true);
                    syncWidgetsFromDraft();
                }
                return true;
            }
            if (button == 1) {
                dragMode = 2;
                if (!CharmEditorSession.isOrbitMode()) {
                    CharmEditorSession.setViewOrbitMode(true);
                    syncWidgetsFromDraft();
                }
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (dragMode == 1 && button == 0) {
            CharmEditorSession.addOrbitDelta((float) (dragX * 0.65), (float) (-dragY * 0.55));
            return true;
        }
        if (dragMode == 2 && button == 1) {
            CharmEditorSession.addPanDelta((float) (dragX * 0.0028), (float) (-dragY * 0.0028));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        dragMode = 0;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX < panelLeft) {
            CharmEditorSession.addZoomDelta(scrollY > 0 ? 0.10f : -0.10f);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void addSliderRow(
            int x, int y, int totalW, Component label,
            double min, double max, double step, double resetValue,
            String format, int axisColor, DoubleSupplier getter, DoubleConsumer setter
    ) {
        int btnW = 14;
        addRenderableWidget(new CharmUiStyle.TacticalButton(x, y, btnW, 13, Component.literal("-"), b -> {
            double mul = hasShiftDown() ? 5.0 : 1.0;
            setter.accept(Mth.clamp(getter.getAsDouble() - step * mul, min, max));
        }));

        addRenderableWidget(new PrecisionSlider(
                x + btnW + 2, y, totalW - (btnW * 2 + 4), 13,
                label, min, max, resetValue, format, axisColor, getter, setter));

        addRenderableWidget(new CharmUiStyle.TacticalButton(x + totalW - btnW, y, btnW, 13, Component.literal("+"), b -> {
            double mul = hasShiftDown() ? 5.0 : 1.0;
            setter.accept(Mth.clamp(getter.getAsDouble() + step * mul, min, max));
        }));
    }

    private void stepBone(int dir) {
        List<String> bones = CharmEditorSession.getAvailableBones();
        if (bones.isEmpty()) return;
        String current = CharmEditorSession.getLiveDraft().bone();
        if (current.isEmpty()) current = CharmEditorSession.getActiveResolvedBone();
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
            if (!gun.isEmpty()) cfg = CharmSocketConfig.forStack(gun);
        }
        CharmSocketConfig.ResolvedSocket liveDefault = CharmSocketConfig.resolveEffectiveSocket(
                cfg,
                CharmEditorSession.getAvailableBones(),
                CharmEditorSession.getAvailableBoneParents(),
                "",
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

        PacketDistributor.sendToServer(new UpdateGunCharmTransformPayload(gunSlot, false, draft));
        CharmPresetStore.savePreset(
                CharmEditorSession.getWeaponId(),
                "",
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
        CharmPresetStore.clearPreset(CharmEditorSession.getWeaponId(), "", CharmEditorSession.getMountType());
        PacketDistributor.sendToServer(new UpdateGunCharmTransformPayload(gunSlot, true, null));
        syncWidgetsFromDraft();
        showStatus(Component.translatable("taczmeshloader.charm_editor.restored"));
    }

    private void syncWidgetsFromDraft() {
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

    private final class PrecisionSlider extends AbstractWidget {

        private final Component label;
        private final double min;
        private final double max;
        private final double resetValue;
        private final String format;
        private final int axisColor;
        private final DoubleSupplier getter;
        private final DoubleConsumer setter;
        private boolean dragging = false;

        PrecisionSlider(
                int x, int y, int width, int height,
                Component label, double min, double max, double resetValue,
                String format, int axisColor, DoubleSupplier getter, DoubleConsumer setter
        ) {
            super(x, y, width, height, label);
            this.label = label;
            this.min = min;
            this.max = max;
            this.resetValue = resetValue;
            this.format = format;
            this.axisColor = axisColor;
            this.getter = getter;
            this.setter = setter;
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
