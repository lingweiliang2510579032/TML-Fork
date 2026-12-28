package com.example.taczmeshloader.client;

import com.example.taczmeshloader.charm.BrainlayersCharmCompat;
import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmDefinition;
import com.example.taczmeshloader.charm.CharmEditorScreen;
import com.example.taczmeshloader.charm.CharmLogic;
import com.example.taczmeshloader.charm.CharmPickerScreen;
import com.example.taczmeshloader.charm.CharmPresetStore;
import com.example.taczmeshloader.charm.CharmSocketConfig;
import com.example.taczmeshloader.charm.CharmTransform;
import com.example.taczmeshloader.charm.CharmUiStyle;
import com.example.taczmeshloader.charm.GunCharmSlot;
import com.example.taczmeshloader.charm.ManageGunCharmPayload;
import com.example.taczmeshloader.charm.WeaponCharmItem;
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
import com.tacz.guns.client.gui.components.refit.IComponentTooltip;
import com.tacz.guns.client.gui.components.refit.IStackTooltip;
import com.tacz.guns.client.gui.components.refit.RefitTurnPageButton;
import com.tacz.guns.client.gui.components.refit.RefitUnloadButton;
import com.tacz.guns.client.input.RefitKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Blur-free Z-key cosmetic refit screen for LR Tactical melee weapons (Skin, Charm/Bead, Kill Icon).
 */
@OnlyIn(Dist.CLIENT)
public final class MeleeSkinScreen extends Screen {

    private enum Tab {
        NONE, SKIN, CHARM, KILLICON, KILLFX
    }

    private record SlotCandidate(int slotIndex, ResourceLocation entryId, boolean compatible, ItemStack virtualStack) {}
    private record SkinCandidate(int cardSlot, String skinId, ItemStack displayStack) {}

    private static final int PAGE_SIZE = 8;
    private static final int SLOT = 18;
    private static final int TYPE_ROW_Y = 10;
    private static final int LIST_Y = 50;

    private final int weaponSlot;
    private final ResourceLocation weaponId;
    private final boolean throwableOnly;
    private Tab activeTab;
    private int page;
    private String inventorySignature = "";

    private MeleeSkinScreen(int slot, ResourceLocation id, Tab initialTab, boolean throwableOnly) {
        super(Component.translatable("taczmeshloader.type.skin.name"));
        this.weaponSlot = slot;
        this.weaponId = id;
        this.throwableOnly = throwableOnly;
        this.activeTab = initialTab;
    }

    public static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() != 1
                || !RefitKey.REFIT_KEY.matches(event.getKey(), event.getScanCode())
                || !RefitKey.REFIT_KEY.getKeyModifier().isActive(KeyConflictContext.IN_GAME)
                || mc.screen != null
                || mc.player == null
                || mc.player.isSpectator()) {
            return;
        }
        ItemStack stack = mc.player.getMainHandItem();
        boolean melee = SkinWeapon.isMelee(stack);
        boolean throwable = !melee && SkinWeapon.isThrowable(stack);
        if (!melee && !throwable) return;
        ResourceLocation id = SkinWeapon.killIconWeaponId(stack);
        if (id == null) return;

        if (throwable) {
            boolean killIconOk = (KillIconRegistry.supportsKillIconSlot(id, WeaponIdHelper.displayId(stack))
                    && !KillIconRegistry.allDefinitions().isEmpty())
                    || KillIconCardItem.hasWeaponKillIcon(stack);
            if (!killIconOk) return;
            mc.setScreen(new MeleeSkinScreen(mc.player.getInventory().selected, id, Tab.KILLICON, true));
            return;
        }

        boolean skinOk = GunSkinCatalog.refittable(stack) != null;
        CharmSocketConfig sc = CharmSocketConfig.forStack(stack);
        boolean charmOk = ((sc == null || !sc.isDisabled()) && CharmCatalog.supportsCharmSlot(id, null)
                && (!CharmCatalog.all().isEmpty() || BrainlayersCharmCompat.isLoaded()))
                || WeaponCharmItem.hasGunCharm(stack);
        boolean killIconOk = KillIconRegistry.supportsKillIconSlot(id, WeaponIdHelper.displayId(stack))
                && (!KillIconRegistry.allDefinitions().isEmpty() || KillIconCardItem.hasWeaponKillIcon(stack));
        boolean killFxOk = KillFxRegistry.supportsKillFxSlot(id, WeaponIdHelper.displayId(stack))
                && (!KillFxRegistry.allDefinitions().isEmpty() || KillFxCardItem.hasWeaponKillFx(stack));
        if (!skinOk && !charmOk && !killIconOk && !killFxOk) return;

        Tab initial = skinOk ? Tab.SKIN : (charmOk ? Tab.CHARM : (killIconOk ? Tab.KILLICON : Tab.KILLFX));
        mc.setScreen(new MeleeSkinScreen(mc.player.getInventory().selected, id, initial, false));
    }

    @Override
    protected void init() {
        if (minecraft == null || minecraft.player == null) return;
        Inventory inv = minecraft.player.getInventory();
        ItemStack weapon = inv.getItem(weaponSlot);
        if (!weaponId.equals(SkinWeapon.killIconWeaponId(weapon))) {
            onClose();
            return;
        }

        boolean killIconSupported = KillIconRegistry.supportsKillIconSlot(weaponId, WeaponIdHelper.displayId(weapon));
        boolean hasEquippedKillIcon = KillIconCardItem.hasWeaponKillIcon(weapon);

        if (throwableOnly) {
            if (!killIconSupported && !hasEquippedKillIcon) {
                onClose();
                return;
            }
            int killIconX = width - 30;
            int colX = width - 30;
            addRenderableWidget(new GunKillIconSlot(
                    killIconX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.KILLICON, killIconSupported,
                    () -> {
                        PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, "", -1));
                        rebuildWidgets();
                    },
                    b -> {
                        if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(weaponSlot))) return;
                        activeTab = (activeTab == Tab.KILLICON) ? Tab.NONE : Tab.KILLICON;
                        page = 0;
                        rebuildWidgets();
                    }
            ));
            if (activeTab == Tab.KILLICON) {
                if (hasEquippedKillIcon) {
                    addRenderableWidget(new RefitUnloadButton(killIconX + 5, TYPE_ROW_Y + SLOT + 2, b -> {
                        PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, "", -1));
                        rebuildWidgets();
                    }));
                }
                if (killIconSupported) {
                    List<SlotCandidate> entries = matchingKillIcons(inv);
                    int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                    page = Math.max(0, Math.min(page, totalPage));
                    int start = page * PAGE_SIZE;
                    for (int i = 0; i < PAGE_SIZE && start + i < entries.size(); i++) {
                        final SlotCandidate c = entries.get(start + i);
                        Button.OnPress onPress = b -> {
                            if (!c.compatible) return;
                            PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, c.entryId.toString(), c.slotIndex));
                        };
                        if (c.virtualStack != null) {
                            addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + i * SLOT, c.virtualStack, c.compatible, onPress));
                        } else {
                            addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + i * SLOT, c.slotIndex, inv, c.compatible, onPress));
                        }
                    }
                    addPageButtons(colX, totalPage);
                }
            }
            inventorySignature = computeSignature(inv);
            return;
        }

        GunSkinCatalog.Info skinInfo = GunSkinCatalog.refittable(weapon);
        boolean skinSupported = skinInfo != null;
        CharmSocketConfig sc = CharmSocketConfig.forStack(weapon);
        boolean charmSupported = (sc == null || !sc.isDisabled()) && CharmCatalog.supportsCharmSlot(weaponId, null);
        boolean hasEquippedCharm = WeaponCharmItem.hasGunCharm(weapon);
        boolean killFxSupported = KillFxRegistry.supportsKillFxSlot(weaponId, WeaponIdHelper.displayId(weapon));
        boolean hasEquippedKillFx = KillFxCardItem.hasWeaponKillFx(weapon);

        if (!skinSupported && !charmSupported && !hasEquippedCharm && !killIconSupported && !hasEquippedKillIcon
                && !killFxSupported && !hasEquippedKillFx) {
            onClose();
            return;
        }

        int skinX = width - 30;
        int charmX = width - 48;
        int killIconX = width - 66;
        int killFxX = width - 84;
        int colX = width - 30;

        addRenderableWidget(new GunSkinSlot(skinX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.SKIN, b -> {
            if (GunSkinCatalog.refittable(inv.getItem(weaponSlot)) == null) return;
            activeTab = (activeTab == Tab.SKIN) ? Tab.NONE : Tab.SKIN;
            page = 0;
            rebuildWidgets();
        }));

        addRenderableWidget(new GunCharmSlot(
                charmX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.CHARM, charmSupported,
                () -> {
                    PacketDistributor.sendToServer(new ManageGunCharmPayload(weaponSlot, "", null, -1));
                    rebuildWidgets();
                },
                b -> {
                    if (!charmSupported && !WeaponCharmItem.hasGunCharm(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.CHARM) ? Tab.NONE : Tab.CHARM;
                    page = 0;
                    rebuildWidgets();
                }
        ));

        addRenderableWidget(new GunKillIconSlot(
                killIconX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.KILLICON, killIconSupported,
                () -> {
                    PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, "", -1));
                    rebuildWidgets();
                },
                b -> {
                    if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.KILLICON) ? Tab.NONE : Tab.KILLICON;
                    page = 0;
                    rebuildWidgets();
                }
        ));

        addRenderableWidget(new GunKillFxSlot(
                killFxX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.KILLFX, killFxSupported,
                () -> {
                    PacketDistributor.sendToServer(new ManageWeaponKillFxPayload(weaponSlot, "", -1));
                    rebuildWidgets();
                },
                b -> {
                    if (!killFxSupported && !KillFxCardItem.hasWeaponKillFx(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.KILLFX) ? Tab.NONE : Tab.KILLFX;
                    page = 0;
                    rebuildWidgets();
                }
        ));

        if (activeTab == Tab.SKIN && skinInfo != null) {
            String installed = GunSkinSlot.installedSkin(weapon, skinInfo);
            if (!installed.isEmpty() && !installed.equals(skinInfo.ids.get(0))) {
                addRenderableWidget(new RefitUnloadButton(skinX + 5, TYPE_ROW_Y + SLOT + 2, b -> {
                    PacketDistributor.sendToServer(new SetGunSkinPayload(weaponSlot, skinInfo.nbtKey, skinInfo.ids.get(0), -1));
                    rebuildWidgets();
                }));
            }
            List<SkinCandidate> cards = matchingSkinCards(inv, skinInfo);
            int totalPage = cards.isEmpty() ? 0 : (cards.size() - 1) / PAGE_SIZE;
            page = Math.max(0, Math.min(page, totalPage));
            int start = page * PAGE_SIZE;
            for (int i = 0; i < PAGE_SIZE && start + i < cards.size(); i++) {
                final SkinCandidate cand = cards.get(start + i);
                Button.OnPress onPress = b -> PacketDistributor.sendToServer(
                        new SetGunSkinPayload(weaponSlot, skinInfo.nbtKey, cand.skinId, cand.cardSlot));
                if (cand.cardSlot >= 0) {
                    addRenderableWidget(new GunSkinCardSlot(colX, LIST_Y + i * SLOT, cand.cardSlot, inv, onPress));
                } else {
                    addRenderableWidget(new GunSkinCardSlot(colX, LIST_Y + i * SLOT, cand.displayStack, onPress));
                }
            }
            addPageButtons(colX, totalPage);
        } else if (activeTab == Tab.CHARM && (charmSupported || hasEquippedCharm)) {
            if (hasEquippedCharm) {
                addRenderableWidget(new RefitUnloadButton(charmX + 5, TYPE_ROW_Y + SLOT + 2, b -> {
                    PacketDistributor.sendToServer(new ManageGunCharmPayload(weaponSlot, "", null, -1));
                    rebuildWidgets();
                }));
            }
            if (charmSupported) {
                List<SlotCandidate> entries = matchingCharms(inv);
                int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                page = Math.max(0, Math.min(page, totalPage));
                int start = page * PAGE_SIZE;
                for (int i = 0; i < PAGE_SIZE && start + i < entries.size(); i++) {
                    final SlotCandidate c = entries.get(start + i);
                    Button.OnPress onPress = b -> {
                        if (!c.compatible) return;
                        if (c.slotIndex >= 0 && BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(c.entryId)) {
                            CharmTransform preset = CharmPresetStore.getPreset(weaponId, "", CharmDefinition.MOUNT_PENDANT);
                            PacketDistributor.sendToServer(new ManageGunCharmPayload(weaponSlot, "", preset, c.slotIndex));
                        } else {
                            CharmDefinition def = CharmCatalog.get(c.entryId);
                            CharmTransform preset = def != null
                                    ? CharmPresetStore.getPreset(weaponId, "", def.mountType()) : null;
                            PacketDistributor.sendToServer(new ManageGunCharmPayload(weaponSlot, c.entryId.toString(), preset, -1));
                        }
                    };
                    if (c.virtualStack != null) {
                        addRenderableWidget(new GunCharmSlot.CharmItemSlot(colX, LIST_Y + i * SLOT, c.virtualStack, c.compatible, onPress));
                    } else {
                        addRenderableWidget(new GunCharmSlot.CharmItemSlot(colX, LIST_Y + i * SLOT, c.slotIndex, inv, c.compatible, onPress));
                    }
                }
                addPageButtons(colX, totalPage);
                addRenderableWidget(new CharmUiStyle.TacticalButton(
                        colX - 58, LIST_Y, 54, 16,
                        Component.translatable("taczmeshloader.refit.charm.picker_btn"),
                        b -> minecraft.setScreen(new CharmPickerScreen(this, weaponSlot))
                ));
            }
            CharmUiStyle.TacticalButton editBtn = new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y + 18, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.editor_btn"),
                    b -> {
                        if (WeaponCharmItem.hasGunCharm(inv.getItem(weaponSlot))) {
                            minecraft.setScreen(new CharmEditorScreen(this, weaponSlot));
                        }
                    }
            ).accent(hasEquippedCharm);
            editBtn.active = hasEquippedCharm;
            addRenderableWidget(editBtn);
        } else if (activeTab == Tab.KILLICON && (killIconSupported || hasEquippedKillIcon)) {
            if (hasEquippedKillIcon) {
                addRenderableWidget(new RefitUnloadButton(killIconX + 5, TYPE_ROW_Y + SLOT + 2, b -> {
                    PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, "", -1));
                    rebuildWidgets();
                }));
            }
            if (killIconSupported) {
                List<SlotCandidate> entries = matchingKillIcons(inv);
                int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                page = Math.max(0, Math.min(page, totalPage));
                int start = page * PAGE_SIZE;
                for (int i = 0; i < PAGE_SIZE && start + i < entries.size(); i++) {
                    final SlotCandidate c = entries.get(start + i);
                    Button.OnPress onPress = b -> {
                        if (!c.compatible) return;
                        PacketDistributor.sendToServer(new ManageWeaponKillIconPayload(weaponSlot, c.entryId.toString(), c.slotIndex));
                    };
                    if (c.virtualStack != null) {
                        addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + i * SLOT, c.virtualStack, c.compatible, onPress));
                    } else {
                        addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(colX, LIST_Y + i * SLOT, c.slotIndex, inv, c.compatible, onPress));
                    }
                }
                addPageButtons(colX, totalPage);
            }
        } else if (activeTab == Tab.KILLFX && (killFxSupported || hasEquippedKillFx)) {
            if (hasEquippedKillFx) {
                addRenderableWidget(new RefitUnloadButton(killFxX + 5, TYPE_ROW_Y + SLOT + 2, b -> {
                    PacketDistributor.sendToServer(new ManageWeaponKillFxPayload(weaponSlot, "", -1));
                    rebuildWidgets();
                }));
            }
            if (killFxSupported) {
                List<SlotCandidate> entries = matchingKillFx(inv, weapon);
                int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
                page = Math.max(0, Math.min(page, totalPage));
                int start = page * PAGE_SIZE;
                for (int i = 0; i < PAGE_SIZE && start + i < entries.size(); i++) {
                    final SlotCandidate c = entries.get(start + i);
                    Button.OnPress onPress = b -> {
                        if (!c.compatible) return;
                        PacketDistributor.sendToServer(new ManageWeaponKillFxPayload(weaponSlot, c.entryId.toString(), c.slotIndex));
                    };
                    if (c.virtualStack != null) {
                        addRenderableWidget(new GunKillFxSlot.KillFxItemSlot(colX, LIST_Y + i * SLOT, c.virtualStack, c.compatible, onPress));
                    } else {
                        addRenderableWidget(new GunKillFxSlot.KillFxItemSlot(colX, LIST_Y + i * SLOT, c.slotIndex, inv, c.compatible, onPress));
                    }
                }
                addPageButtons(colX, totalPage);
            }
        }

        inventorySignature = computeSignature(inv);
    }

    private void addPageButtons(int colX, int totalPage) {
        if (page < totalPage) {
            addRenderableWidget(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false, b -> {
                page++;
                rebuildWidgets();
            }));
        }
        if (page > 0) {
            addRenderableWidget(new RefitTurnPageButton(colX, LIST_Y - 10, true, b -> {
                page--;
                rebuildWidgets();
            }));
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (minecraft == null || minecraft.player == null) return;
        Inventory inv = minecraft.player.getInventory();
        if (!weaponId.equals(SkinWeapon.killIconWeaponId(inv.getItem(weaponSlot)))) {
            onClose();
            return;
        }
        String sig = computeSignature(inv);
        if (!sig.equals(inventorySignature)) {
            rebuildWidgets();
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // Intentionally empty: avoid MC 1.21.1 Gaussian menu blur so the held melee weapon stays sharp.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        for (var child : children()) {
            if (child instanceof IStackTooltip st) {
                st.renderTooltip(stack -> graphics.renderTooltip(font, stack, mouseX, mouseY));
            } else if (child instanceof IComponentTooltip ct) {
                ct.renderTooltip(lines -> graphics.renderComponentTooltip(font, lines, mouseX, mouseY));
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (RefitKey.REFIT_KEY.matches(key, scan)) {
            if (minecraft != null) minecraft.tell(this::onClose);
            else onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    private String computeSignature(Inventory inv) {
        StringBuilder sb = new StringBuilder();
        sb.append(weaponSlot).append('|').append(activeTab).append('|').append(page)
                .append('|').append(TaczAddonCompat.isLiberateAttachmentClient() ? '1' : '0')
                .append('|').append(TmlItemData.getTag(inv.getItem(weaponSlot)));
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (st.getItem() instanceof SkinCardItem
                    || st.getItem() instanceof WeaponCharmItem
                    || st.getItem() instanceof KillIconCardItem
                    || st.getItem() instanceof KillFxCardItem
                    || BrainlayersCharmCompat.isBeadArtwork(st)) {
                sb.append(';').append(i).append(':').append(st.getCount()).append(TmlItemData.getTag(st));
            }
        }
        return sb.toString();
    }

    private List<SkinCandidate> matchingSkinCards(Inventory inv, GunSkinCatalog.Info info) {
        List<SkinCandidate> out = new ArrayList<>();
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            for (String sid : info.ids) {
                if (sid == null || sid.isEmpty()) continue;
                out.add(new SkinCandidate(-1, sid, SkinCardItem.create(weaponId, sid, 1)));
            }
            return out;
        }
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof SkinCardItem)) continue;
            if (!SkinWeapon.matchesWeaponOrModePartner(SkinCardItem.gunId(st), weaponId)) continue;
            String sid = SkinCardItem.skinId(st);
            if (!sid.isEmpty() && info.ids.contains(sid)) {
                out.add(new SkinCandidate(i, sid, st));
            }
        }
        return out;
    }

    private List<SlotCandidate> matchingKillFx(Inventory inv, ItemStack weapon) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            for (KillFxDefinition def : KillFxRegistry.allDefinitions().values()) {
                if (def == null || def.id == null) continue;
                boolean ok = KillFxRegistry.isCompatible(def, weaponId, weapon);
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
            boolean ok = KillFxRegistry.isCompatible(def, weaponId, weapon);
            if (ok) compatible.add(new SlotCandidate(i, fid, true, null));
            else incompatible.add(new SlotCandidate(i, fid, false, null));
        }
        compatible.addAll(incompatible);
        return compatible;
    }

    private List<SlotCandidate> matchingCharms(Inventory inv) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (BrainlayersCharmCompat.isBeadArtwork(st)) {
                compatible.add(new SlotCandidate(i, BrainlayersCharmCompat.SENTINEL_CHARM_ID, true, null));
            }
        }
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            for (CharmDefinition def : CharmCatalog.all()) {
                if (def == null || def.id() == null) continue;
                boolean ok = CharmLogic.isCompatible(def, weaponId, null, Collections.emptySet());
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
            boolean ok = CharmLogic.isCompatible(def, weaponId, null, Collections.emptySet());
            if (ok) compatible.add(new SlotCandidate(i, cid, true, null));
            else incompatible.add(new SlotCandidate(i, cid, false, null));
        }
        compatible.addAll(incompatible);
        return compatible;
    }

    private List<SlotCandidate> matchingKillIcons(Inventory inv) {
        List<SlotCandidate> compatible = new ArrayList<>();
        List<SlotCandidate> incompatible = new ArrayList<>();
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            for (KillIconDefinition def : KillIconRegistry.allDefinitions()) {
                if (def == null || def.id == null) continue;
                boolean ok = KillIconLogic.isCompatible(def, weaponId, null, Collections.emptySet());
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
            boolean ok = KillIconLogic.isCompatible(def, weaponId, null, Collections.emptySet());
            if (ok) compatible.add(new SlotCandidate(i, iid, true, null));
            else incompatible.add(new SlotCandidate(i, iid, false, null));
        }
        compatible.addAll(incompatible);
        return compatible;
    }
}
