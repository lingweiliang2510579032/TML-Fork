package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCardSlot;
import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.GunSkinSlot;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.killfx.GunKillFxSlot;
import com.example.taczmeshloader.killfx.KillFxCardItem;
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killfx.ManageWeaponKillFxPayload;
import com.example.taczmeshloader.killicon.GunKillIconSlot;
import com.example.taczmeshloader.killicon.KillIconCardItem;
import com.example.taczmeshloader.killicon.KillIconDefinition;
import com.example.taczmeshloader.killicon.KillIconLogic;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.killicon.ManageWeaponKillIconPayload;
import com.example.taczmeshloader.network.SetGunSkinPayload;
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
import net.minecraft.client.gui.components.Button;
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
 * Adds the unified bottom-right Skin, Charm/Doll/Brainlayers, and Kill Icon slot bar and picker
 * column to TaCZ's Z-key {@link GunRefitScreen} on MC 1.21.1 NeoForge using public screen events.
 */
@OnlyIn(Dist.CLIENT)
public final class CharmRefitScreenHook {

    private static final int SLOT = GunRefitScreen.SLOT_SIZE;
    private static final int PAGE_SIZE = 8;
    private static final int RIGHT_MARGIN = SLOT + 12;
    private static final int BOTTOM_ROW_MARGIN = 28;
    private static final int BOTTOM_SLOT_STEP = SLOT + 2;
    private static final int UNLOAD_ABOVE_OFFSET_Y = 10;
    private static final int LIST_Y = 50;

    private record SlotCandidate(int slotIndex, ResourceLocation entryId, boolean compatible, @Nullable ItemStack virtualStack) {}
    private record SkinCandidate(int cardSlot, String skinId, ItemStack displayStack) {}

    private static boolean skinSelected = false;
    private static boolean charmSelected = false;
    private static boolean killIconSelected = false;
    private static boolean killFxSelected = false;
    private static int skinPage = 0;
    private static int charmPage = 0;
    private static int killIconPage = 0;
    private static int killFxPage = 0;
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
            skinSelected = false;
            charmSelected = false;
            killIconSelected = false;
            killFxSelected = false;
            skinPage = 0;
            charmPage = 0;
            killIconPage = 0;
            killFxPage = 0;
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
                .append(TaczAddonCompat.isLiberateAttachmentClient() ? '1' : '0')
                .append('|')
                .append(TmlItemData.getTag(inv.getItem(inv.selected)))
                .append('|')
                .append(RefitTransform.getCurrentTransformType());
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack item = inv.items.get(i);
            if (item.getItem() instanceof WeaponCharmItem
                    || item.getItem() instanceof SkinCardItem
                    || item.getItem() instanceof KillIconCardItem
                    || item.getItem() instanceof KillFxCardItem
                    || BrainlayersCharmCompat.isBeadArtwork(item)) {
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
        int skinX = screen.width - RIGHT_MARGIN - 24;
        int charmX = skinX - BOTTOM_SLOT_STEP;
        int killIconX = charmX - BOTTOM_SLOT_STEP;
        int killFxX = killIconX - BOTTOM_SLOT_STEP;
        int colX = screen.width - RIGHT_MARGIN;

        boolean inOverview = RefitTransform.getCurrentTransformType() == AttachmentType.NONE;
        if (!inOverview) {
            skinSelected = false;
            charmSelected = false;
            killIconSelected = false;
        }

        // --- Skin Slot ---
        GunSkinCatalog.Info skinInfo = GunSkinCatalog.refittable(gun);
        boolean skinSupported = skinInfo != null;
        boolean showSkinColumn = skinSelected && inOverview && skinSupported;
        out.add(new GunSkinSlot(skinX, rowY, inv, gunSlot, showSkinColumn, b -> {
            if (GunSkinCatalog.refittable(inv.getItem(gunSlot)) == null) return;
            if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                RefitTransform.changeRefitScreenView(AttachmentType.NONE);
            }
            skinSelected = !skinSelected;
            charmSelected = false;
            killIconSelected = false;
            skinPage = 0;
            screen.resize(mc, screen.width, screen.height);
            refresh(screen);
        }));

        if (showSkinColumn && skinInfo != null) {
            ResourceLocation gunId = WeaponIdHelper.weaponId(gun);
            List<SkinCandidate> cards = matchingSkinCards(inv, gunId, skinInfo);
            int totalPage = cards.isEmpty() ? 0 : (cards.size() - 1) / PAGE_SIZE;
            skinPage = Math.max(0, Math.min(skinPage, totalPage));
            int pageStart = skinPage * PAGE_SIZE;
            int shown = 0;
            for (int k = pageStart; k < cards.size() && shown < PAGE_SIZE; k++, shown++) {
                final SkinCandidate cand = cards.get(k);
                Button.OnPress onPress = b -> PacketDistributor.sendToServer(
                        new SetGunSkinPayload(gunSlot, skinInfo.nbtKey, cand.skinId, cand.cardSlot));
                if (cand.cardSlot >= 0) {
                    out.add(new GunSkinCardSlot(colX, LIST_Y + shown * SLOT, cand.cardSlot, inv, onPress));
                } else {
                    out.add(new GunSkinCardSlot(colX, LIST_Y + shown * SLOT, cand.displayStack, onPress));
                }
            }
            if (skinPage < totalPage) {
                out.add(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                        b -> { skinPage++; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
            }
            if (skinPage > 0) {
                out.add(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                        b -> { skinPage--; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
            }
            String installed = GunSkinSlot.installedSkin(gun, skinInfo);
            if (!installed.isEmpty() && !installed.equals(skinInfo.ids.get(0))) {
                out.add(new RefitUnloadButton(skinX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y, b -> {
                    PacketDistributor.sendToServer(new SetGunSkinPayload(gunSlot, skinInfo.nbtKey, skinInfo.ids.get(0), -1));
                    refresh(screen);
                }));
            }
        }

        // --- Charm / Doll / Brainlayers Slot ---
        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gun);
        ResourceLocation gunId = WeaponIdHelper.weaponId(gun);
        boolean socketSupported = (socketCfg == null || !socketCfg.isDisabled())
                && CharmCatalog.supportsCharmSlot(gunId, WeaponIdHelper.displayId(gun));
        boolean hasEquippedCharm = WeaponCharmItem.hasGunCharm(gun);
        boolean charmsAvailable = !CharmCatalog.all().isEmpty()
                || hasEquippedCharm
                || BrainlayersCharmCompat.isLoaded();
        if (charmsAvailable) {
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
                        skinSelected = false;
                        killIconSelected = false;
                        charmPage = 0;
                        screen.resize(mc, screen.width, screen.height);
                        refresh(screen);
                    }
            ));

            if (showCharmColumn && (socketSupported || hasEquippedCharm)) {
                if (socketSupported && gunId != null) {
                    List<SlotCandidate> entries = matchingCharms(inv, gunId);
                    int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                    charmPage = Math.max(0, Math.min(charmPage, totalPage));
                    int pageStart = charmPage * PAGE_SIZE;
                    int shown = 0;
                    for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                        final SlotCandidate candidate = entries.get(k);
                        Button.OnPress onPress = b -> {
                            if (!candidate.compatible) {
                                if (mc.player != null) {
                                    mc.player.displayClientMessage(
                                            Component.translatable("message.taczmeshloader.charm.incompatible"), true);
                                }
                                return;
                            }
                            if (candidate.slotIndex >= 0 && BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(candidate.entryId)) {
                                installExternalCharm(gunSlot, candidate.slotIndex);
                            } else {
                                installCharm(gunSlot, candidate.entryId);
                            }
                        };
                        if (candidate.virtualStack != null) {
                            out.add(new GunCharmSlot.CharmItemSlot(colX, LIST_Y + shown * SLOT, candidate.virtualStack, candidate.compatible, onPress));
                        } else {
                            out.add(new GunCharmSlot.CharmItemSlot(colX, LIST_Y + shown * SLOT, candidate.slotIndex, inv, candidate.compatible, onPress));
                        }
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
        } else {
            charmSelected = false;
        }

        // --- Kill Icon Slot ---
        boolean killIconSupported = KillIconRegistry.supportsKillIconSlot(gunId, WeaponIdHelper.displayId(gun));
        boolean hasEquippedKillIcon = KillIconCardItem.hasWeaponKillIcon(gun);
        boolean killIconsAvailable = !KillIconRegistry.allDefinitions().isEmpty() || hasEquippedKillIcon;
        if (killIconsAvailable) {
            boolean showKillIconColumn = killIconSelected && inOverview;
            out.add(new GunKillIconSlot(
                    killIconX, rowY, inv, gunSlot, showKillIconColumn, killIconSupported,
                    () -> uninstallKillIcon(screen, gunSlot),
                    b -> {
                        if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(gunSlot))) return;
                        if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                            RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                        }
                        killIconSelected = !killIconSelected;
                        skinSelected = false;
                        charmSelected = false;
                        killFxSelected = false;
                        killIconPage = 0;
                        screen.resize(mc, screen.width, screen.height);
                        refresh(screen);
                    }
            ));

            if (showKillIconColumn && (killIconSupported || hasEquippedKillIcon)) {
                if (killIconSupported && gunId != null) {
                    List<SlotCandidate> entries = matchingKillIcons(inv, gunId);
                    int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                    killIconPage = Math.max(0, Math.min(killIconPage, totalPage));
                    int pageStart = killIconPage * PAGE_SIZE;
                    int shown = 0;
                    for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                        final SlotCandidate candidate = entries.get(k);
                        Button.OnPress onPress = b -> {
                            if (!candidate.compatible) {
                                if (mc.player != null) {
                                    mc.player.displayClientMessage(
                                            Component.translatable("message.taczmeshloader.killicon.incompatible"), true);
                                }
                                return;
                            }
                            PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(
                                    gunSlot, candidate.entryId.toString(), candidate.slotIndex));
                        };
                        if (candidate.virtualStack != null) {
                            out.add(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + shown * SLOT, candidate.virtualStack, candidate.compatible, onPress));
                        } else {
                            out.add(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + shown * SLOT, candidate.slotIndex, inv, candidate.compatible, onPress));
                        }
                    }
                    if (killIconPage < totalPage) {
                        out.add(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                                b -> { killIconPage++; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                    }
                    if (killIconPage > 0) {
                        out.add(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                                b -> { killIconPage--; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                    }
                }
                if (hasEquippedKillIcon) {
                    out.add(new RefitUnloadButton(killIconX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                            b -> uninstallKillIcon(screen, gunSlot)));
                }
            }
        } else {
            killIconSelected = false;
        }

        // --- KillFX Slot (4th slot) ---
        boolean killFxSupported = KillFxRegistry.supportsKillFxSlot(gunId, WeaponIdHelper.displayId(gun));
        boolean hasEquippedKillFx = KillFxCardItem.hasWeaponKillFx(gun);
        boolean killFxAvailable = !KillFxRegistry.allDefinitions().isEmpty() || hasEquippedKillFx;
        if (killFxAvailable) {
            boolean showKillFxColumn = killFxSelected && inOverview;
            out.add(new GunKillFxSlot(
                    killFxX, rowY, inv, gunSlot, showKillFxColumn, killFxSupported,
                    () -> uninstallKillFx(screen, gunSlot),
                    b -> {
                        if (!killFxSupported && !KillFxCardItem.hasWeaponKillFx(inv.getItem(gunSlot))) return;
                        if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                            RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                        }
                        killFxSelected = !killFxSelected;
                        skinSelected = false;
                        charmSelected = false;
                        killIconSelected = false;
                        killFxPage = 0;
                        screen.resize(mc, screen.width, screen.height);
                        refresh(screen);
                    }
            ));

            if (showKillFxColumn && (killFxSupported || hasEquippedKillFx)) {
                if (killFxSupported && gunId != null) {
                    List<SlotCandidate> entries = matchingKillFx(inv, gunId, gun);
                    int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                    killFxPage = Math.max(0, Math.min(killFxPage, totalPage));
                    int pageStart = killFxPage * PAGE_SIZE;
                    int shown = 0;
                    for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                        final SlotCandidate candidate = entries.get(k);
                        Button.OnPress onPress = b -> {
                            if (!candidate.compatible) {
                                if (mc.player != null) {
                                    mc.player.displayClientMessage(
                                            Component.translatable("message.taczmeshloader.killfx.incompatible"), true);
                                }
                                return;
                            }
                            PacketDistributor.sendToServer(new ManageWeaponKillFxPayload(
                                    gunSlot, candidate.entryId.toString(), candidate.slotIndex));
                        };
                        if (candidate.virtualStack != null) {
                            out.add(new GunKillFxSlot.KillFxItemSlot(colX, LIST_Y + shown * SLOT, candidate.virtualStack, candidate.compatible, onPress));
                        } else {
                            out.add(new GunKillFxSlot.KillFxItemSlot(colX, LIST_Y + shown * SLOT, candidate.slotIndex, inv, candidate.compatible, onPress));
                        }
                    }
                    if (killFxPage < totalPage) {
                        out.add(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                                b -> { killFxPage++; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                    }
                    if (killFxPage > 0) {
                        out.add(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                                b -> { killFxPage--; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                    }
                }
                if (hasEquippedKillFx) {
                    out.add(new RefitUnloadButton(killFxX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                            b -> uninstallKillFx(screen, gunSlot)));
                }
            }
        } else {
            killFxSelected = false;
        }
    }

    private static List<SkinCandidate> matchingSkinCards(Inventory inv, @Nullable ResourceLocation gunId, GunSkinCatalog.Info info) {
        List<SkinCandidate> out = new ArrayList<>();
        if (gunId == null) return out;
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        if (liberated) {
            for (String sid : info.ids) {
                if (sid == null || sid.isEmpty()) continue;
                out.add(new SkinCandidate(-1, sid, SkinCardItem.create(gunId, sid, 1)));
            }
            return out;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof SkinCardItem)) continue;
            if (!SkinWeapon.matchesWeaponOrModePartner(SkinCardItem.gunId(st), gunId)) continue;
            String sid = SkinCardItem.skinId(st);
            if (!sid.isEmpty() && info.ids.contains(sid)) {
                out.add(new SkinCandidate(i, sid, st));
            }
        }
        return out;
    }

    private static List<SlotCandidate> matchingCharms(Inventory inv, ResourceLocation gunId) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (BrainlayersCharmCompat.isBeadArtwork(st)) {
                compatible.add(new SlotCandidate(i, BrainlayersCharmCompat.SENTINEL_CHARM_ID, true, null));
            }
        }
        if (liberated) {
            for (CharmDefinition def : CharmCatalog.all()) {
                if (def == null || def.id() == null) continue;
                boolean ok = CharmLogic.isCompatible(def, gunId, null, Collections.emptySet());
                ItemStack virt = WeaponCharmItem.create(def.id());
                if (ok) compatible.add(new SlotCandidate(-1, def.id(), true, virt));
                else incompatible.add(new SlotCandidate(-1, def.id(), false, virt));
            }
            compatible.addAll(incompatible);
            return compatible;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof WeaponCharmItem)) continue;
            ResourceLocation cid = WeaponCharmItem.charmId(st);
            if (cid == null) continue;
            CharmDefinition def = CharmCatalog.get(cid);
            if (def == null) continue;
            boolean ok = CharmLogic.isCompatible(def, gunId, null, Collections.emptySet());
            if (ok) compatible.add(new SlotCandidate(i, cid, true, null));
            else incompatible.add(new SlotCandidate(i, cid, false, null));
        }
        compatible.addAll(incompatible);
        return compatible;
    }

    private static List<SlotCandidate> matchingKillIcons(Inventory inv, ResourceLocation gunId) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        if (liberated) {
            for (KillIconDefinition def : KillIconRegistry.allDefinitions()) {
                if (def == null || def.id == null) continue;
                boolean ok = KillIconLogic.isCompatible(def, gunId, null, Collections.emptySet());
                ItemStack virt = KillIconCardItem.create(def.id);
                if (ok) compatible.add(new SlotCandidate(-1, def.id, true, virt));
                else incompatible.add(new SlotCandidate(-1, def.id, false, virt));
            }
            compatible.addAll(incompatible);
            return compatible;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof KillIconCardItem)) continue;
            ResourceLocation iid = KillIconCardItem.killIconId(st);
            if (iid == null) continue;
            KillIconDefinition def = KillIconRegistry.getDefinition(iid);
            if (def == null) continue;
            boolean ok = KillIconLogic.isCompatible(def, gunId, null, Collections.emptySet());
            if (ok) compatible.add(new SlotCandidate(i, iid, true, null));
            else incompatible.add(new SlotCandidate(i, iid, false, null));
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

    private static List<SlotCandidate> matchingKillFx(Inventory inv, ResourceLocation gunId, ItemStack gunStack) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        if (liberated) {
            for (KillFxDefinition def : KillFxRegistry.allDefinitions().values()) {
                if (def == null || def.id == null) continue;
                boolean ok = KillFxRegistry.isCompatible(def, gunId, gunStack);
                ItemStack virt = KillFxCardItem.create(def.id);
                if (ok) compatible.add(new SlotCandidate(-1, def.id, true, virt));
                else incompatible.add(new SlotCandidate(-1, def.id, false, virt));
            }
            compatible.addAll(incompatible);
            return compatible;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof KillFxCardItem)) continue;
            ResourceLocation fid = KillFxCardItem.killFxId(st);
            if (fid == null) continue;
            KillFxDefinition def = KillFxRegistry.getDefinition(fid);
            if (def == null) continue;
            boolean ok = KillFxRegistry.isCompatible(def, gunId, gunStack);
            if (ok) compatible.add(new SlotCandidate(i, fid, true, null));
            else incompatible.add(new SlotCandidate(i, fid, false, null));
        }
        compatible.addAll(incompatible);
        return compatible;
    }

    private static void uninstallKillFx(GunRefitScreen screen, int gunSlot) {
        PacketDistributor.sendToServer(new ManageWeaponKillFxPayload(gunSlot, "", -1));
        refresh(screen);
    }

    private static void uninstallKillIcon(GunRefitScreen screen, int gunSlot) {
        PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(gunSlot, "", -1));
        refresh(screen);
    }
}
