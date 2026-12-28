package com.example.taczmeshloader.client;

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
import com.example.taczmeshloader.charm.ManageGunCharmC2SPacket;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.SkinCardItem;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.killfx.GunKillFxSlot;
import com.example.taczmeshloader.killfx.KillFxCardItem;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket;
import com.example.taczmeshloader.killicon.GunKillIconSlot;
import com.example.taczmeshloader.killicon.KillIconCardItem;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket;
import com.example.taczmeshloader.network.GunSkinNetwork;
import com.example.taczmeshloader.network.SetGunSkinMessage;
import com.tacz.guns.client.gui.components.refit.IComponentTooltip;
import com.tacz.guns.client.gui.components.refit.IStackTooltip;
import com.tacz.guns.client.gui.components.refit.RefitTurnPageButton;
import com.tacz.guns.client.gui.components.refit.RefitUnloadButton;
import com.tacz.guns.client.input.RefitKey;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** LRT has no refit screen; reuse the gun refit cosmetic controls on the same remappable Z key. */
@Mod.EventBusSubscriber(value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MeleeSkinScreen extends Screen {

    private enum Tab {
        NONE, SKIN, CHARM, KILLFX, KILLICON
    }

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
        super(Component.translatable(throwableOnly
                ? "taczmeshloader.type.killicon.name"
                : "taczmeshloader.type.skin.name"));
        this.weaponSlot = slot;
        this.weaponId = id;
        this.throwableOnly = throwableOnly;
        this.activeTab = initialTab;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (event.getAction() != 1 || !RefitKey.REFIT_KEY.matches(event.getKey(), event.getScanCode())
                || !RefitKey.REFIT_KEY.getKeyModifier().isActive(KeyConflictContext.IN_GAME)
                || mc.screen != null || mc.player == null || mc.player.isSpectator()) return;
        ItemStack stack = mc.player.getMainHandItem();
        boolean melee = SkinWeapon.isMelee(stack);
        boolean throwable = !melee && SkinWeapon.isThrowable(stack);
        if (!melee && !throwable) return;
        ResourceLocation id = SkinWeapon.killIconWeaponId(stack);
        if (id == null) return;

        if (throwable) {
            boolean killIconOk = KillIconRegistry.supportsKillIconSlotClient(stack) || KillIconCardItem.hasWeaponKillIcon(stack);
            if (!killIconOk) return;
            mc.setScreen(new MeleeSkinScreen(mc.player.getInventory().selected, id, Tab.KILLICON, true));
            return;
        }

        boolean skinOk = GunSkinCatalog.refittable(stack) != null;
        CharmSocketConfig sc = CharmSocketConfig.forStack(stack);
        boolean charmOk = ((sc == null || !sc.isDisabled()) && CharmCatalog.supportsCharmSlot(id, null) && !CharmCatalog.all().isEmpty())
                || WeaponCharmItem.hasGunCharm(stack);
        boolean killFxOk = KillFxRegistry.supportsKillFxSlotClient(stack) || KillFxCardItem.hasWeaponKillFx(stack);
        boolean killIconOk = KillIconRegistry.supportsKillIconSlotClient(stack) || KillIconCardItem.hasWeaponKillIcon(stack);
        if (!skinOk && !charmOk && !killFxOk && !killIconOk) return;

        Tab initial = skinOk ? Tab.SKIN : (charmOk ? Tab.CHARM : (killFxOk ? Tab.KILLFX : Tab.KILLICON));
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

        boolean killIconSupported = KillIconRegistry.supportsKillIconSlotClient(weapon);
        boolean hasEquippedKillIcon = KillIconCardItem.hasWeaponKillIcon(weapon);

        if (throwableOnly) {
            if (!killIconSupported && !hasEquippedKillIcon) {
                onClose();
                return;
            }
            int killIconX = width - 30;
            int colX = width - 30;
            addRenderableWidget(new GunKillIconSlot(
                    killIconX,
                    TYPE_ROW_Y,
                    inv,
                    weaponSlot,
                    activeTab == Tab.KILLICON,
                    killIconSupported,
                    () -> sendKillIcon(""),
                    b -> {
                        if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(weaponSlot))) return;
                        activeTab = (activeTab == Tab.KILLICON) ? Tab.NONE : Tab.KILLICON;
                        page = 0;
                        rebuild();
                    }
            ));
            if (activeTab == Tab.KILLICON) {
                buildKillIconColumn(inv, weapon, killIconX, colX, killIconSupported, hasEquippedKillIcon);
            }
            return;
        }

        GunSkinCatalog.Info skinInfo = GunSkinCatalog.refittable(weapon);
        boolean skinSupported = skinInfo != null;
        CharmSocketConfig sc = CharmSocketConfig.forStack(weapon);
        boolean charmSupported = (sc == null || !sc.isDisabled()) && CharmCatalog.supportsCharmSlot(weaponId, null);
        boolean hasEquippedCharm = WeaponCharmItem.hasGunCharm(weapon);
        boolean killFxSupported = KillFxRegistry.supportsKillFxSlotClient(weapon);
        boolean hasEquippedKillFx = KillFxCardItem.hasWeaponKillFx(weapon);

        if (!skinSupported && !charmSupported && !hasEquippedCharm
                && !killFxSupported && !hasEquippedKillFx
                && !killIconSupported && !hasEquippedKillIcon) {
            onClose();
            return;
        }

        int skinX = width - 30;
        int charmX = width - 48;
        int killFxX = width - 66;
        int killIconX = width - 84;
        int colX = width - 30;

        addRenderableWidget(new GunSkinSlot(skinX, TYPE_ROW_Y, inv, weaponSlot, activeTab == Tab.SKIN, b -> {
            if (GunSkinCatalog.refittable(inv.getItem(weaponSlot)) == null) return;
            activeTab = (activeTab == Tab.SKIN) ? Tab.NONE : Tab.SKIN;
            page = 0;
            rebuild();
        }));

        addRenderableWidget(new GunCharmSlot(
                charmX,
                TYPE_ROW_Y,
                inv,
                weaponSlot,
                activeTab == Tab.CHARM,
                charmSupported,
                () -> sendCharm(""),
                b -> {
                    if (!charmSupported && !WeaponCharmItem.hasGunCharm(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.CHARM) ? Tab.NONE : Tab.CHARM;
                    page = 0;
                    rebuild();
                }
        ));

        addRenderableWidget(new GunKillFxSlot(
                killFxX,
                TYPE_ROW_Y,
                inv,
                weaponSlot,
                activeTab == Tab.KILLFX,
                killFxSupported,
                () -> sendKillFx(""),
                b -> {
                    if (!killFxSupported && !KillFxCardItem.hasWeaponKillFx(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.KILLFX) ? Tab.NONE : Tab.KILLFX;
                    page = 0;
                    rebuild();
                }
        ));

        addRenderableWidget(new GunKillIconSlot(
                killIconX,
                TYPE_ROW_Y,
                inv,
                weaponSlot,
                activeTab == Tab.KILLICON,
                killIconSupported,
                () -> sendKillIcon(""),
                b -> {
                    if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(weaponSlot))) return;
                    activeTab = (activeTab == Tab.KILLICON) ? Tab.NONE : Tab.KILLICON;
                    page = 0;
                    rebuild();
                }
        ));

        switch (activeTab) {
            case SKIN -> {
                if (skinSupported) {
                    buildSkinColumn(inv, weapon, skinInfo, skinX, colX);
                }
            }
            case CHARM -> {
                if (charmSupported || hasEquippedCharm) {
                    buildCharmColumn(inv, weapon, charmX, colX, charmSupported, hasEquippedCharm);
                }
            }
            case KILLFX -> {
                if (killFxSupported || hasEquippedKillFx) {
                    buildKillFxColumn(inv, weapon, killFxX, colX, killFxSupported, hasEquippedKillFx);
                }
            }
            case KILLICON -> {
                if (killIconSupported || hasEquippedKillIcon) {
                    buildKillIconColumn(inv, weapon, killIconX, colX, killIconSupported, hasEquippedKillIcon);
                }
            }
            case NONE -> {
            }
        }
    }

    private void buildSkinColumn(Inventory inv, ItemStack weapon, GunSkinCatalog.Info info, int skinX, int colX) {
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        List<GunSkinScreenHook.SkinCandidate> cards =
                GunSkinScreenHook.matchingSkinCandidates(inv, weaponId, info, liberated, true);
        int totalPage = cards.isEmpty() ? 0 : (cards.size() - 1) / PAGE_SIZE;
        page = Math.max(0, Math.min(page, totalPage));
        for (int n = page * PAGE_SIZE; n < cards.size() && n < (page + 1) * PAGE_SIZE; n++) {
            GunSkinScreenHook.SkinCandidate cand = cards.get(n);
            int yPos = LIST_Y + (n % PAGE_SIZE) * SLOT;
            if (cand.virtualStack() != null) {
                addRenderableWidget(new GunSkinCardSlot(colX, yPos, cand.virtualStack(),
                        b -> sendSkin(new SetGunSkinMessage(weaponSlot, info.nbtKey, cand.skinId(), -1))));
            } else {
                addRenderableWidget(new GunSkinCardSlot(colX, yPos, cand.cardSlot(), inv,
                        b -> sendSkin(new SetGunSkinMessage(weaponSlot, info.nbtKey, cand.skinId(), cand.cardSlot()))));
            }
        }
        addPageButtons(colX, totalPage);
        String skin = GunSkinSlot.installedSkin(weapon, info);
        if (!skin.isEmpty() && !skin.equals(info.ids.get(0))) {
            addRenderableWidget(new RefitUnloadButton(skinX + 5, TYPE_ROW_Y + SLOT + 2,
                    b -> sendSkin(new SetGunSkinMessage(weaponSlot, info.nbtKey, info.ids.get(0)))));
        }
    }

    private void buildCharmColumn(
            Inventory inv,
            ItemStack weapon,
            int charmX,
            int colX,
            boolean charmSupported,
            boolean hasEquippedCharm
    ) {
        if (charmSupported) {
            String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(weapon, weaponId);
            Set<String> tags = ManageGunCharmC2SPacket.collectWeaponTags(weapon, weaponId);
            List<GunSkinScreenHook.SlotCandidate> entries = GunSkinScreenHook.matchingCharms(inv, weaponId, weaponType, tags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            page = Math.max(0, Math.min(page, totalPage));
            int start = page * PAGE_SIZE;
            for (int k = start, row = 0; k < entries.size() && row < PAGE_SIZE; k++, row++) {
                GunSkinScreenHook.SlotCandidate cand = entries.get(k);
                net.minecraft.client.gui.components.Button.OnPress onPress = b -> {
                    if (!cand.compatible()) {
                        if (minecraft != null && minecraft.player != null) {
                            minecraft.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.charm.incompatible"), true);
                        }
                        return;
                    }
                    if (cand.slotIndex() >= 0
                            && com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID != null
                            && com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(cand.entryId())) {
                        sendExternalCharm(cand.slotIndex());
                    } else {
                        sendCharm(cand.entryId().toString());
                    }
                };
                if (cand.virtualStack() != null) {
                    addRenderableWidget(new GunCharmSlot.CharmItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.virtualStack(),
                            cand.compatible(),
                            onPress
                    ));
                } else {
                    addRenderableWidget(new GunCharmSlot.CharmItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.slotIndex(),
                            inv,
                            cand.compatible(),
                            onPress
                    ));
                }
            }
            addPageButtons(colX, totalPage);
            addRenderableWidget(new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.picker_btn"),
                    b -> {
                        if (minecraft != null) minecraft.setScreen(new CharmPickerScreen(this, weaponSlot));
                    }
            ));
            CharmUiStyle.TacticalButton editPosBtn = new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y + 18, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.editor_btn"),
                    b -> {
                        if (minecraft != null && WeaponCharmItem.hasGunCharm(inv.getItem(weaponSlot))) {
                            minecraft.setScreen(new CharmEditorScreen(this, weaponSlot));
                        }
                    }
            ).accent(hasEquippedCharm);
            editPosBtn.active = hasEquippedCharm;
            addRenderableWidget(editPosBtn);
        } else if (hasEquippedCharm) {
            addRenderableWidget(new CharmUiStyle.TacticalButton(
                    colX - 58, LIST_Y + 18, 54, 16,
                    Component.translatable("taczmeshloader.refit.charm.editor_btn"),
                    b -> {
                        if (minecraft != null) minecraft.setScreen(new CharmEditorScreen(this, weaponSlot));
                    }
            ).accent(true));
        }
        if (hasEquippedCharm) {
            addRenderableWidget(new RefitUnloadButton(charmX + 5, TYPE_ROW_Y + SLOT + 2,
                    b -> sendCharm("")));
        }
    }

    private void buildKillFxColumn(
            Inventory inv,
            ItemStack weapon,
            int killFxX,
            int colX,
            boolean killFxSupported,
            boolean hasEquippedKillFx
    ) {
        if (killFxSupported) {
            String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(weapon, weaponId);
            Set<String> tags = ManageGunCharmC2SPacket.collectWeaponTags(weapon, weaponId);
            List<GunSkinScreenHook.SlotCandidate> entries = GunSkinScreenHook.matchingKillFx(inv, weaponId, weaponType, tags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            page = Math.max(0, Math.min(page, totalPage));
            int start = page * PAGE_SIZE;
            for (int k = start, row = 0; k < entries.size() && row < PAGE_SIZE; k++, row++) {
                GunSkinScreenHook.SlotCandidate cand = entries.get(k);
                net.minecraft.client.gui.components.Button.OnPress onPress = b -> {
                    if (!cand.compatible()) {
                        if (minecraft != null && minecraft.player != null) {
                            minecraft.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.killfx.incompatible"), true);
                        }
                        return;
                    }
                    sendKillFx(cand.entryId().toString());
                };
                if (cand.virtualStack() != null) {
                    addRenderableWidget(new GunKillFxSlot.KillFxItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.virtualStack(),
                            cand.compatible(),
                            onPress
                    ));
                } else {
                    addRenderableWidget(new GunKillFxSlot.KillFxItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.slotIndex(),
                            inv,
                            cand.compatible(),
                            onPress
                    ));
                }
            }
            addPageButtons(colX, totalPage);
        }
        if (hasEquippedKillFx) {
            addRenderableWidget(new RefitUnloadButton(killFxX + 5, TYPE_ROW_Y + SLOT + 2,
                    b -> sendKillFx("")));
        }
    }

    private void buildKillIconColumn(
            Inventory inv,
            ItemStack weapon,
            int killIconX,
            int colX,
            boolean killIconSupported,
            boolean hasEquippedKillIcon
    ) {
        if (killIconSupported) {
            String weaponType = throwableOnly
                    ? "throwable"
                    : ManageGunCharmC2SPacket.resolveWeaponType(weapon, weaponId);
            Set<String> tags = ManageGunCharmC2SPacket.collectWeaponTags(weapon, weaponId);
            List<GunSkinScreenHook.SlotCandidate> entries = GunSkinScreenHook.matchingKillIcons(inv, weaponId, weaponType, tags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            page = Math.max(0, Math.min(page, totalPage));
            int start = page * PAGE_SIZE;
            for (int k = start, row = 0; k < entries.size() && row < PAGE_SIZE; k++, row++) {
                GunSkinScreenHook.SlotCandidate cand = entries.get(k);
                net.minecraft.client.gui.components.Button.OnPress onPress = b -> {
                    if (!cand.compatible()) {
                        if (minecraft != null && minecraft.player != null) {
                            minecraft.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.killicon.incompatible"), true);
                        }
                        return;
                    }
                    sendKillIcon(cand.entryId().toString());
                };
                if (cand.virtualStack() != null) {
                    addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.virtualStack(),
                            cand.compatible(),
                            onPress
                    ));
                } else {
                    addRenderableWidget(new GunKillIconSlot.KillIconItemSlot(
                            colX,
                            LIST_Y + row * SLOT,
                            cand.slotIndex(),
                            inv,
                            cand.compatible(),
                            onPress
                    ));
                }
            }
            addPageButtons(colX, totalPage);
        }
        if (hasEquippedKillIcon) {
            addRenderableWidget(new RefitUnloadButton(killIconX + 5, TYPE_ROW_Y + SLOT + 2,
                    b -> sendKillIcon("")));
        }
    }

    private void addPageButtons(int colX, int totalPage) {
        if (page < totalPage) {
            addRenderableWidget(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                    b -> { page++; rebuild(); }));
        }
        if (page > 0) {
            addRenderableWidget(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                    b -> { page--; rebuild(); }));
        }
    }

    private void sendSkin(SetGunSkinMessage message) { GunSkinNetwork.CHANNEL.sendToServer(message); }
    private void sendCharm(String charmId) {
        CharmTransform preset = null;
        if (charmId != null && !charmId.isEmpty() && minecraft != null && minecraft.player != null) {
            CharmDefinition def = CharmCatalog.get(ResourceLocation.tryParse(charmId));
            if (def != null) {
                ItemStack weapon = minecraft.player.getInventory().getItem(weaponSlot);
                String skinId = "";
                try {
                    String key = GunSkinCatalog.nbtKeyOfGun(weapon);
                    if (weapon.getTag() != null && weapon.getTag().contains(key)) {
                        skinId = weapon.getTag().getString(key);
                    }
                } catch (Throwable ignored) {
                }
                preset = CharmPresetStore.getPreset(weaponId, skinId, def.mountType());
            }
        }
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(weaponSlot, charmId, preset));
    }
    private void sendExternalCharm(int sourceInvSlot) {
        CharmTransform preset = null;
        if (minecraft != null && minecraft.player != null) {
            ItemStack weapon = minecraft.player.getInventory().getItem(weaponSlot);
            String skinId = "";
            try {
                String key = GunSkinCatalog.nbtKeyOfGun(weapon);
                if (weapon.getTag() != null && weapon.getTag().contains(key)) {
                    skinId = weapon.getTag().getString(key);
                }
            } catch (Throwable ignored) {
            }
            preset = CharmPresetStore.getPreset(weaponId, skinId, CharmDefinition.MOUNT_PENDANT);
        }
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(weaponSlot, "", preset, sourceInvSlot));
    }
    private void sendKillFx(String killFxId) { GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillFxC2SPacket(weaponSlot, killFxId)); }
    private void sendKillIcon(String killIconId) { GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillIconC2SPacket(weaponSlot, killIconId)); }
    private void rebuild() { clearWidgets(); init(); }

    @Override
    public void tick() {
        if (minecraft == null || minecraft.player == null) { onClose(); return; }
        Inventory inv = minecraft.player.getInventory();
        if (inv.selected != weaponSlot || !weaponId.equals(SkinWeapon.killIconWeaponId(inv.getItem(weaponSlot)))) {
            onClose();
            return;
        }
        // Only rebuild after the authoritative inventory update, so consumed/returned cards stay in sync.
        StringBuilder key = new StringBuilder(String.valueOf(inv.getItem(weaponSlot).getTag()))
                .append('|')
                .append(TaczAddonCompat.isLiberateAttachmentClient());
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack item = inv.items.get(i);
            if (item.getItem() instanceof SkinCardItem
                    || item.getItem() instanceof WeaponCharmItem
                    || item.getItem() instanceof KillFxCardItem
                    || item.getItem() instanceof KillIconCardItem) {
                key.append(i).append(':').append(item.getCount()).append(item.getTag());
            }
        }
        String signature = key.toString();
        if (!signature.equals(inventorySignature)) {
            inventorySignature = signature;
            rebuild();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawString(font, Component.literal(GunSkinCatalog.gunName(weaponId)), 12, 12, 0xFFFFFF);
        for (var child : children()) {
            if (child instanceof IComponentTooltip tooltip) {
                tooltip.renderTooltip(lines -> graphics.renderComponentTooltip(font, lines, mouseX, mouseY));
            }
            if (child instanceof IStackTooltip tooltip) {
                tooltip.renderTooltip(stack -> graphics.renderTooltip(font, stack, mouseX, mouseY));
            }
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (RefitKey.REFIT_KEY.matches(key, scan)) {
            if (minecraft != null) minecraft.tell(this::onClose);
            else onClose();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
