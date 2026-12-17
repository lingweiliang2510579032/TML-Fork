package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.util.TmlItemData;
import com.example.taczmeshloader.util.WeaponIdHelper;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.animation.screen.RefitTransform;
import com.tacz.guns.client.gui.GunRefitScreen;
import com.tacz.guns.client.gui.components.refit.RefitTurnPageButton;
import com.tacz.guns.client.gui.components.refit.RefitUnloadButton;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Adds the weapon charm / doll / Brainlayers bead slot and picker column to TaCZ's Z-key
 * {@link GunRefitScreen} on MC 1.21.1 NeoForge using public screen events only.
 */
@OnlyIn(Dist.CLIENT)
public final class CharmRefitScreenHook {

    private static final int SLOT = GunRefitScreen.SLOT_SIZE;
    private static final int PAGE_SIZE = 8;
    private static final int RIGHT_MARGIN = SLOT + 12;
    private static final int BOTTOM_ROW_MARGIN = 28;
    private static final int UNLOAD_ABOVE_OFFSET_Y = 10;
    private static final int LIST_Y = 50;

    private record SlotCandidate(int slotIndex, ResourceLocation entryId, boolean compatible) {}

    private static boolean charmSelected = false;
    private static int charmPage = 0;
    private static WeakReference<Screen> lastScreen = new WeakReference<>(null);
    private static String lastInventorySignature = "";
    @Nullable private static ScreenEvent.Init.Post lastInitEvent = null;
    private static final List<AbstractWidget> ATTACHED = new ArrayList<>();

    private CharmRefitScreenHook() {}

    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof GunRefitScreen screen)) return;
        lastInitEvent = event;
        attach(screen);
    }

    public static void onScreenRender(ScreenEvent.Render.Pre event) {
        if (!(event.getScreen() instanceof GunRefitScreen screen)) return;
        if (lastInitEvent == null || lastScreen.get() != screen) return;
        for (AbstractWidget w : ATTACHED) {
            if (!lastInitEvent.getListenersList().contains(w)) {
                attach(screen);
                return;
            }
        }
        String sig = computeInventorySignature(Minecraft.getInstance());
        if (!sig.equals(lastInventorySignature)) {
            attach(screen);
        }
    }

    public static void refresh(GunRefitScreen screen) {
        attach(screen);
    }

    private static void attach(GunRefitScreen screen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || lastInitEvent == null) return;
        if (lastScreen.get() != screen) {
            lastScreen = new WeakReference<>(screen);
            lastInventorySignature = "";
            charmSelected = false;
            charmPage = 0;
        }
        List<AbstractWidget> out = new ArrayList<>();
        try {
            rebuild(out, screen, mc);
        } catch (Throwable ignored) {
        }
        for (AbstractWidget old : ATTACHED) {
            lastInitEvent.removeListener(old);
        }
        ATTACHED.clear();
        for (AbstractWidget w : out) {
            lastInitEvent.addListener(w);
            ATTACHED.add(w);
        }
        lastInventorySignature = computeInventorySignature(mc);
    }

    private static String computeInventorySignature(Minecraft mc) {
        if (mc == null || mc.player == null) return "";
        Inventory inv = mc.player.getInventory();
        StringBuilder sb = new StringBuilder();
        sb.append(inv.selected)
                .append('|')
                .append(TmlItemData.getTag(inv.getItem(inv.selected)))
                .append('|')
                .append(RefitTransform.getCurrentTransformType());
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack item = inv.items.get(i);
            if (item.getItem() instanceof WeaponCharmItem || BrainlayersCharmCompat.isBeadArtwork(item)) {
                sb.append(';').append(i).append(':').append(item.getCount()).append(TmlItemData.getTag(item));
            }
        }
        return sb.toString();
    }

    private static void rebuild(List<AbstractWidget> out, GunRefitScreen screen, Minecraft mc) {
        Inventory inv = mc.player.getInventory();
        final int gunSlot = inv.selected;
        ItemStack gun = inv.getItem(gunSlot);
        if (gun.isEmpty() || IGun.getIGunOrNull(gun) == null) return;

        int rowY = Math.max(40, screen.height - BOTTOM_ROW_MARGIN);
        int charmX = screen.width - RIGHT_MARGIN - 24;

        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gun);
        ResourceLocation gunId = WeaponIdHelper.weaponId(gun);
        boolean socketSupported = (socketCfg == null || !socketCfg.isDisabled())
                && CharmCatalog.supportsCharmSlot(gunId, WeaponIdHelper.displayId(gun));
        boolean hasEquippedCharm = WeaponCharmItem.hasGunCharm(gun);
        boolean charmsAvailable = !CharmCatalog.all().isEmpty()
                || hasEquippedCharm
                || BrainlayersCharmCompat.isLoaded();
        if (!charmsAvailable) {
            charmSelected = false;
            return;
        }

        boolean inOverview = RefitTransform.getCurrentTransformType() == AttachmentType.NONE;
        if (!inOverview) {
            charmSelected = false;
        }
        boolean showCharmColumn = charmSelected && inOverview;

        out.add(new GunCharmSlot(
                charmX, rowY, inv, gunSlot, showCharmColumn, socketSupported,
                () -> uninstallCharm(screen, gunSlot),
                b -> {
                    if (!socketSupported && !WeaponCharmItem.hasGunCharm(inv.getItem(gunSlot))) return;
                    if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                        RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                    }
                    charmSelected = !charmSelected;
                    charmPage = 0;
                    screen.resize(mc, screen.width, screen.height);
                    refresh(screen);
                }
        ));

        if (!showCharmColumn || (!socketSupported && !hasEquippedCharm)) return;

        int colX = screen.width - RIGHT_MARGIN;
        if (socketSupported && gunId != null) {
            List<SlotCandidate> entries = matchingCharms(inv, gunId);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            charmPage = Math.max(0, Math.min(charmPage, totalPage));
            int pageStart = charmPage * PAGE_SIZE;
            int shown = 0;
            for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                final SlotCandidate candidate = entries.get(k);
                out.add(new GunCharmSlot.CharmItemSlot(
                        colX, LIST_Y + shown * SLOT, candidate.slotIndex, inv, candidate.compatible,
                        b -> {
                            if (!candidate.compatible) {
                                if (mc.player != null) {
                                    mc.player.displayClientMessage(
                                            Component.translatable("message.taczmeshloader.charm.incompatible"), true);
                                }
                                return;
                            }
                            if (BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(candidate.entryId)) {
                                installExternalCharm(gunSlot, candidate.slotIndex);
                            } else {
                                installCharm(gunSlot, candidate.entryId);
                            }
                        }
                ));
            }
            if (charmPage < totalPage) {
                out.add(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                        b -> { charmPage++; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
            }
            if (charmPage > 0) {
                out.add(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                        b -> { charmPage--; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
            }
            out.add(new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.picker_btn"),
                    b -> mc.setScreen(new CharmPickerScreen(screen, gunSlot))
            ));
            CharmUiStyle.TacticalButton editPosBtn = new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y + 18, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.editor_btn"),
                    b -> {
                        if (WeaponCharmItem.hasGunCharm(mc.player != null ? mc.player.getInventory().getItem(gunSlot) : ItemStack.EMPTY)) {
                            mc.setScreen(new CharmEditorScreen(screen, gunSlot));
                        }
                    }
            ).accent(hasEquippedCharm);
            editPosBtn.active = hasEquippedCharm;
            out.add(editPosBtn);
        } else if (hasEquippedCharm) {
            out.add(new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y + 18, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.editor_btn"),
                    b -> mc.setScreen(new CharmEditorScreen(screen, gunSlot))
            ).accent(true));
        }
        if (hasEquippedCharm) {
            out.add(new RefitUnloadButton(charmX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                    b -> uninstallCharm(screen, gunSlot)));
        }
    }

    private static List<SlotCandidate> matchingCharms(Inventory inv, ResourceLocation gunId) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (BrainlayersCharmCompat.isBeadArtwork(st)) {
                compatible.add(new SlotCandidate(i, BrainlayersCharmCompat.SENTINEL_CHARM_ID, true));
                continue;
            }
            if (!(st.getItem() instanceof WeaponCharmItem)) continue;
            ResourceLocation cid = WeaponCharmItem.charmId(st);
            if (cid == null) continue;
            CharmDefinition def = CharmCatalog.get(cid);
            if (def == null) continue;
            boolean ok = CharmLogic.isCompatible(def, gunId, null, Collections.emptySet());
            if (ok) compatible.add(new SlotCandidate(i, cid, true));
            else incompatible.add(new SlotCandidate(i, cid, false));
        }
        compatible.addAll(incompatible);
        return compatible;
    }

    private static void installCharm(int gunSlot, ResourceLocation charmId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        CharmDefinition def = CharmCatalog.get(charmId);
        CharmTransform preset = def != null
                ? CharmPresetStore.getPreset(WeaponIdHelper.weaponId(gun), "", def.mountType())
                : null;
        PacketDistributor.sendToServer(new ManageGunCharmPayload(gunSlot, charmId.toString(), preset, -1));
    }

    private static void installExternalCharm(int gunSlot, int sourceInvSlot) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        CharmTransform preset = CharmPresetStore.getPreset(WeaponIdHelper.weaponId(gun), "", CharmDefinition.MOUNT_PENDANT);
        PacketDistributor.sendToServer(new ManageGunCharmPayload(gunSlot, "", preset, sourceInvSlot));
    }

    private static void uninstallCharm(GunRefitScreen screen, int gunSlot) {
        PacketDistributor.sendToServer(new ManageGunCharmPayload(gunSlot, "", null, -1));
        refresh(screen);
    }
}
