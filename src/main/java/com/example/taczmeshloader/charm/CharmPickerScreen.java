package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.client.GunSkinCatalog;
import com.example.taczmeshloader.client.GunSkinScreenHook;
import com.example.taczmeshloader.compat.TaczAddonCompat;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.network.GunSkinNetwork;
import com.mojang.blaze3d.systems.RenderSystem;
import com.tacz.guns.client.gui.GunRefitScreen;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Searchable, categorized grid picker for equipping weapon charms and dolls.
 *
 * <p>Styled consistently with TaCZ's native {@link GunRefitScreen} palette
 * ({@link CharmUiStyle}): matte charcoal surfaces, 1px warm ivory hairlines, sunken
 * search box, and flat tactical buttons.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CharmPickerScreen extends Screen {

    private static final int TILE_SIZE = 34;
    private static final int TILE_GAP = 4;

    private record Entry(
            @Nullable CharmDefinition def,
            boolean compatible,
            int invCount,
            int externalSlot,
            ItemStack externalStack
    ) {}

    @Nullable
    private final Screen parent;
    private final int gunSlot;

    private EditBox searchBox;
    private int searchFrameX;
    private int searchFrameY;
    private int searchFrameW;
    private String searchQuery = "";
    private int mountFilter = 0; // 0 = all, 1 = pendant, 2 = doll
    private int categoryIdx = 0;
    private final List<String> categories = new ArrayList<>();
    private boolean inventoryOnly;
    private boolean lastBrowseAll;
    private int lastInventorySignature = Integer.MIN_VALUE;
    private int page = 0;

    private final List<Entry> filtered = new ArrayList<>();
    private int panelLeft;
    private int panelTop;
    private int panelWidth;
    private int panelHeight;
    private int gridLeft;
    private int gridTop;
    private int cols;
    private int rows;

    private CharmUiStyle.TacticalButton mountFilterBtn;
    private CharmUiStyle.TacticalButton categoryFilterBtn;
    private CharmUiStyle.TacticalButton scopeFilterBtn;
    private CharmUiStyle.TacticalButton prevPageBtn;
    private CharmUiStyle.TacticalButton nextPageBtn;
    private CharmUiStyle.TacticalButton unequipBtn;
    private CharmUiStyle.TacticalButton openEditorBtn;

    public CharmPickerScreen(@Nullable Screen parent, int gunSlot) {
        super(Component.translatable("taczmeshloader.charm_picker.title"));
        this.parent = parent;
        this.gunSlot = gunSlot;
        Minecraft mc = Minecraft.getInstance();
        this.lastBrowseAll = canBrowseAll(mc);
        this.inventoryOnly = !this.lastBrowseAll;
    }

    private static boolean isCreative(Minecraft mc) {
        return mc.player != null && mc.player.getAbilities().instabuild;
    }

    private static boolean canBrowseAll(Minecraft mc) {
        return isCreative(mc) || TaczAddonCompat.isLiberateAttachmentClient();
    }

    @Override
    protected void init() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            onClose();
            return;
        }
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        if (gun.isEmpty() || SkinWeapon.id(gun) == null) {
            onClose();
            return;
        }

        boolean browseAll = canBrowseAll(mc);
        this.lastBrowseAll = browseAll;
        if (!browseAll) {
            this.inventoryOnly = true;
        }

        rebuildCategories();

        panelWidth = Math.min(444, this.width - 20);
        panelHeight = Math.min(286, this.height - 16);
        panelLeft = (this.width - panelWidth) / 2;
        panelTop = (this.height - panelHeight) / 2;

        int pad = 10;
        int row1Y = panelTop + 23;
        searchFrameX = panelLeft + pad;
        searchFrameY = row1Y;
        searchFrameW = browseAll
                ? Math.max(90, panelWidth - pad * 2 - 206)
                : Math.max(90, panelWidth - pad * 2 - 138);

        searchBox = new EditBox(this.font, searchFrameX + 4, searchFrameY + 4, searchFrameW - 8, 12,
                Component.translatable("taczmeshloader.charm_picker.search"));
        searchBox.setBordered(false);
        searchBox.setTextColor(CharmUiStyle.TEXT_PRIMARY);
        searchBox.setTextColorUneditable(CharmUiStyle.TEXT_DIM);
        searchBox.setMaxLength(64);
        searchBox.setValue(searchQuery);
        searchBox.setHint(Component.translatable("taczmeshloader.charm_picker.search_hint"));
        searchBox.setResponder(text -> {
            searchQuery = text != null ? text : "";
            page = 0;
            rebuildFilteredList();
        });
        addRenderableWidget(searchBox);

        int bx = searchFrameX + searchFrameW + 4;
        mountFilterBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(bx, row1Y, 64, 16, mountFilterLabel(), b -> {
            mountFilter = (mountFilter + 1) % 3;
            page = 0;
            mountFilterBtn.setMessage(mountFilterLabel());
            mountFilterBtn.selected(mountFilter != 0);
            rebuildFilteredList();
        }).selected(mountFilter != 0));

        bx += 66;
        categoryFilterBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(bx, row1Y, 68, 16, categoryFilterLabel(), b -> {
            categoryIdx = (categoryIdx + 1) % Math.max(1, categories.size());
            page = 0;
            categoryFilterBtn.setMessage(categoryFilterLabel());
            categoryFilterBtn.selected(categoryIdx != 0);
            rebuildFilteredList();
        }).selected(categoryIdx != 0));

        bx += 70;
        if (browseAll) {
            scopeFilterBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(bx, row1Y, 66, 16, scopeFilterLabel(), b -> {
                inventoryOnly = !inventoryOnly;
                page = 0;
                scopeFilterBtn.setMessage(scopeFilterLabel());
                scopeFilterBtn.selected(!inventoryOnly);
                rebuildFilteredList();
            }).selected(!inventoryOnly));
        } else {
            scopeFilterBtn = null;
        }

        gridTop = row1Y + 23;
        int footerH = 44;
        int availGridW = panelWidth - pad * 2;
        int availGridH = Math.max(TILE_SIZE + 4, panelHeight - (gridTop - panelTop) - footerH);
        cols = Math.max(1, (availGridW + TILE_GAP) / (TILE_SIZE + TILE_GAP));
        rows = Math.max(1, (availGridH + TILE_GAP) / (TILE_SIZE + TILE_GAP));
        int actualGridW = cols * TILE_SIZE + (cols - 1) * TILE_GAP;
        gridLeft = panelLeft + (panelWidth - actualGridW) / 2;

        int footerY = panelTop + panelHeight - 23;
        int navY = footerY - 19;
        prevPageBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(panelLeft + pad, navY, 22, 15, Component.literal("<"), b -> {
            if (page > 0) {
                page--;
                updateFooterState();
            }
        }));

        nextPageBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(panelLeft + pad + 25, navY, 22, 15, Component.literal(">"), b -> {
            int maxPage = maxPage();
            if (page < maxPage) {
                page++;
                updateFooterState();
            }
        }));

        int btnW = Math.min(92, (panelWidth - pad * 2 - 12) / 3);
        unequipBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                panelLeft + pad, footerY, btnW, 17,
                Component.translatable("taczmeshloader.charm_picker.unequip"),
                b -> sendEquip("")
        ));

        openEditorBtn = addRenderableWidget(new CharmUiStyle.TacticalButton(
                panelLeft + pad + btnW + 6, footerY, btnW + 24, 17,
                Component.translatable("taczmeshloader.charm_picker.open_editor"),
                b -> openEditor()
        ));

        addRenderableWidget(new CharmUiStyle.TacticalButton(
                panelLeft + panelWidth - pad - Math.max(64, btnW - 10), footerY, Math.max(64, btnW - 10), 17,
                Component.translatable("taczmeshloader.charm_picker.back"),
                b -> onClose()
        ));

        rebuildFilteredList();
        lastInventorySignature = computeInventorySignature(mc);
        setInitialFocus(searchBox);
    }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        boolean browseAll = canBrowseAll(mc);
        if (browseAll != lastBrowseAll) {
            lastBrowseAll = browseAll;
            inventoryOnly = !browseAll;
            page = 0;
            this.rebuildWidgets();
            return;
        }
        int sig = computeInventorySignature(mc);
        if (sig != lastInventorySignature) {
            lastInventorySignature = sig;
            rebuildCategories();
            if (categoryFilterBtn != null) {
                categoryFilterBtn.setMessage(categoryFilterLabel());
                categoryFilterBtn.selected(categoryIdx != 0);
            }
            rebuildFilteredList();
        }
    }

    private int computeInventorySignature(Minecraft mc) {
        if (mc.player == null) return 0;
        Inventory inv = mc.player.getInventory();
        int h = canBrowseAll(mc) ? 1 : 0;
        ItemStack gun = inv.getItem(gunSlot);
        ResourceLocation eq = WeaponCharmItem.gunCharmId(gun);
        h = 31 * h + (eq != null ? eq.hashCode() : 0);
        net.minecraft.nbt.CompoundTag extTag = BrainlayersCharmCompat.readGunCharmItemTag(gun);
        h = 31 * h + (extTag != null ? extTag.hashCode() : 0);
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (BrainlayersCharmCompat.isBeadArtwork(st)) {
                h = 31 * h + i;
                h = 31 * h + st.getCount();
                h = 31 * h + (st.getTag() != null ? st.getTag().hashCode() : 0);
                continue;
            }
            if (!(st.getItem() instanceof WeaponCharmItem)) continue;
            ResourceLocation cid = WeaponCharmItem.charmId(st);
            h = 31 * h + i;
            h = 31 * h + (cid != null ? cid.hashCode() : 0);
            h = 31 * h + st.getCount();
        }
        return h;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(parent);
        if (parent instanceof GunRefitScreen grs) {
            GunSkinScreenHook.refresh(grs);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Subtle scrim preserving visibility of the live 3D weapon behind Refit
        g.fill(0, 0, this.width, this.height, CharmUiStyle.BG_SCRIM);

        CharmUiStyle.drawPanel(g, panelLeft, panelTop, panelWidth, panelHeight);

        Minecraft mc = Minecraft.getInstance();
        ItemStack gun = mc.player != null ? mc.player.getInventory().getItem(gunSlot) : ItemStack.EMPTY;
        ResourceLocation equippedId = WeaponCharmItem.gunCharmId(gun);
        ItemStack equippedExternal = BrainlayersCharmCompat.readGunCharmItem(gun);
        updateFooterState(equippedId, !equippedExternal.isEmpty());

        Component eqRight = null;
        if (!equippedExternal.isEmpty()) {
            eqRight = Component.translatable("taczmeshloader.charm_picker.equipped", equippedExternal.getHoverName());
        } else if (equippedId != null) {
            CharmDefinition eqDef = CharmCatalog.get(equippedId);
            Component eqName = eqDef != null
                    ? Component.translatable(eqDef.displayNameKey())
                    : Component.literal(equippedId.toString());
            eqRight = Component.translatable("taczmeshloader.charm_picker.equipped", eqName);
        }
        CharmUiStyle.drawHeaderBar(g, this.font, panelLeft, panelTop, panelWidth, this.title, eqRight);

        CharmUiStyle.drawSearchFieldFrame(g, searchFrameX, searchFrameY, searchFrameW, 16, searchBox != null && searchBox.isFocused());

        int perPage = Math.max(1, cols * rows);
        int maxPage = maxPage();
        page = Math.max(0, Math.min(page, maxPage));
        int start = page * perPage;

        Entry hoveredEntry = null;
        if (filtered.isEmpty()) {
            Component emptyMsg = (!canBrowseAll(mc) && searchQuery.isBlank() && mountFilter == 0 && categoryIdx == 0)
                    ? Component.translatable("taczmeshloader.charm_picker.empty_survival")
                    : Component.translatable("taczmeshloader.charm_picker.empty");
            int mw = this.font.width(emptyMsg);
            g.drawString(this.font, emptyMsg, panelLeft + (panelWidth - mw) / 2, gridTop + 26, CharmUiStyle.TEXT_DIM, false);
        } else {
            for (int i = 0; i < perPage && start + i < filtered.size(); i++) {
                Entry entry = filtered.get(start + i);
                int col = i % cols;
                int row = i / cols;
                int tx = gridLeft + col * (TILE_SIZE + TILE_GAP);
                int ty = gridTop + row * (TILE_SIZE + TILE_GAP);
                boolean hovered = mouseX >= tx && mouseX < tx + TILE_SIZE && mouseY >= ty && mouseY < ty + TILE_SIZE;
                boolean isExternal = entry.def == null && !entry.externalStack.isEmpty();
                boolean equipped = isExternal
                        ? (!equippedExternal.isEmpty() && ItemStack.isSameItemSameTags(equippedExternal, entry.externalStack))
                        : (equippedId != null && entry.def != null && equippedId.equals(entry.def.id()));
                boolean browseAll = canBrowseAll(mc);
                boolean usable = entry.compatible && (browseAll || entry.invCount > 0);

                int inset = (hovered || equipped) ? 0 : 1;
                int bg = equipped ? CharmUiStyle.BG_BTN_SELECTED
                        : (hovered ? CharmUiStyle.BG_BTN_HOVER : (usable ? CharmUiStyle.BG_CARD : CharmUiStyle.BG_BTN_DISABLED));
                int border = equipped ? CharmUiStyle.BORDER_GOLD
                        : (hovered ? CharmUiStyle.BORDER_CREAM : (usable ? CharmUiStyle.BORDER_SUBTLE : CharmUiStyle.BORDER_DISABLED));

                g.fill(tx + inset, ty + inset, tx + TILE_SIZE - inset, ty + TILE_SIZE - inset, bg);
                g.renderOutline(tx + inset, ty + inset, TILE_SIZE - inset * 2, TILE_SIZE - inset * 2, border);

                if (isExternal) {
                    g.renderItem(entry.externalStack, tx + (TILE_SIZE - 16) / 2, ty + (TILE_SIZE - 16) / 2);
                    g.fill(tx + 2, ty + 2, tx + 11, ty + 11, 0xCC1C1C1C);
                    g.renderOutline(tx + 2, ty + 2, 9, 9, CharmUiStyle.BORDER_GOLD_DIM);
                    g.drawString(this.font, Component.translatable("taczmeshloader.charm_picker.badge_bead"), tx + 3, ty + 3, CharmUiStyle.TEXT_GOLD, false);
                } else {
                    ResourceLocation iconTex = WeaponCharmItem.ClientRender.resolveClientIconTexture(entry.def.id());
                    RenderSystem.enableBlend();
                    if (!usable) {
                        RenderSystem.setShaderColor(0.45f, 0.45f, 0.45f, 0.72f);
                    }
                    g.blit(iconTex, tx + 3, ty + 3, 0, 0, TILE_SIZE - 6, TILE_SIZE - 6, TILE_SIZE - 6, TILE_SIZE - 6);
                    RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
                    RenderSystem.disableBlend();

                    if (entry.def.isDoll()) {
                        g.fill(tx + 2, ty + 2, tx + 11, ty + 11, 0xCC1C1C1C);
                        g.renderOutline(tx + 2, ty + 2, 9, 9, CharmUiStyle.BORDER_GOLD_DIM);
                        g.drawString(this.font, "偶", tx + 3, ty + 3, CharmUiStyle.TEXT_GOLD, false);
                    }
                }

                if (equipped) {
                    g.fill(tx + TILE_SIZE - 5, ty + 2, tx + TILE_SIZE - 2, ty + 5, CharmUiStyle.BORDER_GOLD);
                }
                if (entry.invCount > 0) {
                    String cnt = "x" + entry.invCount;
                    int cw = this.font.width(cnt);
                    g.drawString(this.font, cnt, tx + TILE_SIZE - cw - 2, ty + TILE_SIZE - 10, CharmUiStyle.TEXT_PRIMARY, true);
                }
                if (hovered) {
                    hoveredEntry = entry;
                }
            }
        }

        // Subtle separator above footer actions
        int footerRuleY = panelTop + panelHeight - 27;
        g.fill(panelLeft + 8, footerRuleY, panelLeft + panelWidth - 8, footerRuleY + 1, 0x2AF3EFE0);

        String pageStr = (page + 1) + " / " + (maxPage + 1) + "  (" + filtered.size() + ")";
        g.drawString(this.font, pageStr, panelLeft + 62, panelTop + panelHeight - 38, CharmUiStyle.TEXT_MUTED, false);

        super.render(g, mouseX, mouseY, partialTick);

        if (hoveredEntry != null) {
            renderEntryTooltip(g, hoveredEntry, mouseX, mouseY, mc);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) {
            return true;
        }
        if (button != 0) {
            return false;
        }
        int perPage = Math.max(1, cols * rows);
        int start = page * perPage;
        for (int i = 0; i < perPage && start + i < filtered.size(); i++) {
            int col = i % cols;
            int row = i / cols;
            int tx = gridLeft + col * (TILE_SIZE + TILE_GAP);
            int ty = gridTop + row * (TILE_SIZE + TILE_GAP);
            if (mouseX >= tx && mouseX < tx + TILE_SIZE && mouseY >= ty && mouseY < ty + TILE_SIZE) {
                onEntryClicked(filtered.get(start + i));
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (delta > 0 && page > 0) {
            page--;
            return true;
        }
        if (delta < 0 && page < maxPage()) {
            page++;
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    private void onEntryClicked(Entry entry) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        if (!entry.compatible) {
            mc.player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.incompatible"), true);
            return;
        }
        boolean browseAll = canBrowseAll(mc);
        if (!browseAll && entry.invCount <= 0) {
            mc.player.displayClientMessage(Component.translatable("message.taczmeshloader.charm.missing_item"), true);
            return;
        }
        if (entry.def == null && entry.externalSlot >= 0) {
            Minecraft mc2 = Minecraft.getInstance();
            if (mc2.player == null) return;
            ItemStack gun = mc2.player.getInventory().getItem(gunSlot);
            CharmTransform preset = CharmPresetStore.getPreset(SkinWeapon.id(gun), readSkinId(gun), CharmDefinition.MOUNT_PENDANT);
            GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(gunSlot, "", preset, entry.externalSlot));
            return;
        }
        sendEquip(entry.def.id().toString());
    }

    private void sendEquip(String charmIdStr) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        CharmTransform preset = null;
        if (!charmIdStr.isEmpty()) {
            CharmDefinition def = CharmCatalog.get(ResourceLocation.tryParse(charmIdStr));
            if (def != null) {
                ResourceLocation weaponId = SkinWeapon.id(gun);
                String skinId = readSkinId(gun);
                preset = CharmPresetStore.getPreset(weaponId, skinId, def.mountType());
            }
        }
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(gunSlot, charmIdStr, preset));
    }

    private void openEditor() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        ItemStack gun = mc.player.getInventory().getItem(gunSlot);
        if (!WeaponCharmItem.hasGunCharm(gun)) return;
        mc.setScreen(new CharmEditorScreen(this, gunSlot));
    }

    private void rebuildCategories() {
        categories.clear();
        categories.add("");
        Minecraft mc = Minecraft.getInstance();
        boolean browseAll = canBrowseAll(mc);
        Set<ResourceLocation> ownedIds = null;
        if (!browseAll && mc.player != null) {
            ownedIds = new LinkedHashSet<>();
            Inventory inv = mc.player.getInventory();
            for (int i = 0; i < inv.items.size(); i++) {
                ItemStack st = inv.items.get(i);
                if (!(st.getItem() instanceof WeaponCharmItem)) continue;
                ResourceLocation id = WeaponCharmItem.charmId(st);
                if (id != null && st.getCount() > 0) {
                    ownedIds.add(id);
                }
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        if (mc.player != null) {
            Inventory inv = mc.player.getInventory();
            for (int i = 0; i < inv.items.size(); i++) {
                if (BrainlayersCharmCompat.isBeadArtwork(inv.items.get(i))) {
                    seen.add(BrainlayersCharmCompat.CATEGORY_ID);
                    break;
                }
            }
        }
        for (CharmDefinition def : CharmCatalog.all()) {
            if (ownedIds != null && !ownedIds.contains(def.id())) {
                continue;
            }
            String cat = def.category();
            if (cat != null && !cat.isBlank()) {
                seen.add(cat.toLowerCase(Locale.ROOT));
            }
        }
        List<String> sorted = new ArrayList<>(seen);
        sorted.sort(String::compareTo);
        categories.addAll(sorted);
        if (categoryIdx >= categories.size()) {
            categoryIdx = 0;
        }
    }

    private void rebuildFilteredList() {
        filtered.clear();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Inventory inv = mc.player.getInventory();
        ItemStack gun = inv.getItem(gunSlot);
        ResourceLocation weaponId = SkinWeapon.id(gun);
        if (weaponId == null) return;
        String weaponType = ManageGunCharmC2SPacket.resolveWeaponType(gun, weaponId);
        Set<String> weaponTags = ManageGunCharmC2SPacket.collectWeaponTags(gun, weaponId);

        Map<ResourceLocation, Integer> invCounts = new LinkedHashMap<>();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack st = inv.items.get(i);
            if (!(st.getItem() instanceof WeaponCharmItem)) continue;
            ResourceLocation id = WeaponCharmItem.charmId(st);
            if (id != null) {
                invCounts.merge(id, Math.max(1, st.getCount()), Integer::sum);
            }
        }

        String activeCat = categories.isEmpty() ? "" : categories.get(categoryIdx);
        String q = searchQuery.trim().toLowerCase(Locale.ROOT);

        List<Entry> compatibleFirst = new ArrayList<>();
        List<Entry> incompatibleAfter = new ArrayList<>();

        boolean browseAll = canBrowseAll(mc);
        boolean effectiveInventoryOnly = !browseAll || inventoryOnly;

        for (CharmDefinition def : CharmCatalog.all()) {
            int count = invCounts.getOrDefault(def.id(), 0);
            if (effectiveInventoryOnly && count <= 0) {
                continue;
            }
            if (mountFilter == 1 && def.isDoll()) continue;
            if (mountFilter == 2 && !def.isDoll()) continue;
            if (!activeCat.isEmpty() && !activeCat.equalsIgnoreCase(def.category())) continue;

            if (!q.isEmpty() && !matchesQuery(def, q)) {
                continue;
            }

            boolean ok = CharmLogic.isCompatible(def, weaponId, weaponType, weaponTags);
            Entry entry = new Entry(def, ok, count, -1, ItemStack.EMPTY);
            if (ok) {
                compatibleFirst.add(entry);
            } else {
                incompatibleAfter.add(entry);
            }
        }
        if (mountFilter != 2 && (activeCat.isEmpty() || BrainlayersCharmCompat.CATEGORY_ID.equalsIgnoreCase(activeCat))) {
            for (int i = 0; i < inv.items.size(); i++) {
                ItemStack st = inv.items.get(i);
                if (!BrainlayersCharmCompat.isBeadArtwork(st)) continue;
                if (!q.isEmpty() && !matchesExternalQuery(st, q)) continue;
                compatibleFirst.add(new Entry(null, true, Math.max(1, st.getCount()), i, st.copy()));
            }
        }
        filtered.addAll(compatibleFirst);
        filtered.addAll(incompatibleAfter);
        updateFooterState();
    }

    private boolean matchesExternalQuery(ItemStack stack, String q) {
        if (BrainlayersCharmCompat.CATEGORY_ID.contains(q) || "拼豆".contains(q) || "bead".contains(q)) return true;
        if (stack.getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)) return true;
        return BrainlayersCharmCompat.BEAD_ARTWORK_ITEM_ID != null
                && BrainlayersCharmCompat.BEAD_ARTWORK_ITEM_ID.toString().toLowerCase(Locale.ROOT).contains(q);
    }

    private boolean matchesQuery(CharmDefinition def, String q) {
        if (def.id().toString().toLowerCase(Locale.ROOT).contains(q)) return true;
        if (def.category().toLowerCase(Locale.ROOT).contains(q)) return true;
        String localized = Component.translatable(def.displayNameKey()).getString().toLowerCase(Locale.ROOT);
        if (localized.contains(q)) return true;
        for (String tag : def.compatibleTags()) {
            if (tag.toLowerCase(Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    private void renderEntryTooltip(GuiGraphics g, Entry entry, int mouseX, int mouseY, Minecraft mc) {
        List<Component> lines = new ArrayList<>();
        if (entry.def == null && !entry.externalStack.isEmpty()) {
            lines.add(entry.externalStack.getHoverName().copy().withStyle(ChatFormatting.WHITE));
            lines.add(Component.translatable(
                    "taczmeshloader.tooltip.charm.category",
                    Component.translatable("taczmeshloader.charm.mount_type.pendant"),
                    BrainlayersCharmCompat.CATEGORY_ID.toUpperCase(Locale.ROOT)
            ).withStyle(ChatFormatting.GOLD));
            String dims = BrainlayersCharmCompat.describeDimensions(entry.externalStack);
            if (dims != null) {
                lines.add(Component.translatable("taczmeshloader.tooltip.charm.bead_size", dims)
                        .withStyle(ChatFormatting.AQUA));
            }
            lines.add(Component.translatable("taczmeshloader.charm_picker.click_equip").withStyle(ChatFormatting.GREEN));
            if (BrainlayersCharmCompat.BEAD_ARTWORK_ITEM_ID != null) {
                lines.add(Component.literal(BrainlayersCharmCompat.BEAD_ARTWORK_ITEM_ID.toString()).withStyle(ChatFormatting.DARK_GRAY));
            }
            g.renderComponentTooltip(this.font, lines, mouseX, mouseY);
            return;
        }
        lines.add(Component.translatable(entry.def.displayNameKey()).withStyle(ChatFormatting.WHITE));
        String typeKey = entry.def.isDoll()
                ? "taczmeshloader.charm.mount_type.doll"
                : "taczmeshloader.charm.mount_type.pendant";
        lines.add(Component.translatable(
                "taczmeshloader.tooltip.charm.category",
                Component.translatable(typeKey),
                entry.def.category().toUpperCase(Locale.ROOT)
        ).withStyle(ChatFormatting.GOLD));

        boolean browseAll = canBrowseAll(mc);
        if (!entry.compatible) {
            lines.add(Component.translatable("taczmeshloader.refit.charm.incompatible").withStyle(ChatFormatting.RED));
        } else if (!browseAll && entry.invCount <= 0) {
            lines.add(Component.translatable("taczmeshloader.charm_picker.missing_hint").withStyle(ChatFormatting.YELLOW));
        } else {
            lines.add(Component.translatable("taczmeshloader.charm_picker.click_equip").withStyle(ChatFormatting.GREEN));
        }
        lines.add(Component.literal(entry.def.id().toString()).withStyle(ChatFormatting.DARK_GRAY));
        g.renderComponentTooltip(this.font, lines, mouseX, mouseY);
    }

    private void updateFooterState() {
        Minecraft mc = Minecraft.getInstance();
        ItemStack gun = mc.player != null ? mc.player.getInventory().getItem(gunSlot) : ItemStack.EMPTY;
        updateFooterState(WeaponCharmItem.gunCharmId(gun), BrainlayersCharmCompat.hasGunExternalCharm(gun));
    }

    private void updateFooterState(@Nullable ResourceLocation equippedId, boolean hasExternal) {
        int maxP = maxPage();
        if (prevPageBtn != null) prevPageBtn.active = page > 0;
        if (nextPageBtn != null) nextPageBtn.active = page < maxP;
        boolean has = equippedId != null || hasExternal;
        if (unequipBtn != null) unequipBtn.active = has;
        if (openEditorBtn != null) {
            openEditorBtn.active = has;
            openEditorBtn.accent(has);
        }
    }

    private int maxPage() {
        int perPage = Math.max(1, cols * rows);
        return filtered.isEmpty() ? 0 : (filtered.size() - 1) / perPage;
    }

    private Component mountFilterLabel() {
        return switch (mountFilter) {
            case 1 -> Component.translatable("taczmeshloader.charm_picker.filter_pendant");
            case 2 -> Component.translatable("taczmeshloader.charm_picker.filter_doll");
            default -> Component.translatable("taczmeshloader.charm_picker.filter_all");
        };
    }

    private Component categoryFilterLabel() {
        String cat = (categoryIdx >= 0 && categoryIdx < categories.size()) ? categories.get(categoryIdx) : "";
        return cat.isEmpty()
                ? Component.translatable("taczmeshloader.charm_picker.cat_all")
                : Component.literal(cat.toUpperCase(Locale.ROOT));
    }

    private Component scopeFilterLabel() {
        return inventoryOnly
                ? Component.translatable("taczmeshloader.charm_picker.scope_inv")
                : Component.translatable("taczmeshloader.charm_picker.scope_all");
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
}
