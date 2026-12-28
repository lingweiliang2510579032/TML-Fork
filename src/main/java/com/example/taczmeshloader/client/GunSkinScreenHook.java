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
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.killfx.KillFxLogic;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killfx.ManageWeaponKillFxC2SPacket;
import com.example.taczmeshloader.killicon.GunKillIconSlot;
import com.example.taczmeshloader.killicon.KillIconCardItem;
import com.example.taczmeshloader.killicon.KillIconDefinition;
import com.example.taczmeshloader.killicon.KillIconLogic;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.killicon.ManageWeaponKillIconC2SPacket;
import com.example.taczmeshloader.network.GunSkinNetwork;
import com.example.taczmeshloader.network.SetGunSkinMessage;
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
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * 在 TaCZ 改装界面（按 Z）里按 TaCZ 自己的排布规则追加"皮肤"槽，规则与配件槽完全一致：
 * <ul>
 *   <li><b>类型行</b>：TaCZ 是 {@code startX = width - 30}、每加一个类型槽 {@code startX -= 18}
 *       （NONE 不占位），皮肤槽接在这一行最左、{@code y = 10}；不支持的枪画斜杠；</li>
 *   <li><b>选中皮肤槽后</b>：右侧背包列（{@code x = width - 30}，从 {@code y = 50} 往下）列出这把枪的
 *       皮肤卡，每页 8 个（与 TaCZ 的 {@code INVENTORY_ATTACHMENT_SLOT_COUNT} 相同），多于 8 个时用
 *       TaCZ 的翻页按钮；</li>
 *   <li><b>已装皮肤时</b>：在皮肤槽下方画 TaCZ 的"卸载"按钮，点了回到默认皮肤（原皮）。</li>
 * </ul>
 * 位置常量、外框、图标、翻页与卸载按钮全部复用 TaCZ 自己的字段/控件，保证与配件槽看起来一模一样。
 *
 * <p>挂载方式（只用公开 API，不碰 mixin）：首次 {@code ScreenEvent.Init.Post} 记下事件（它的
 * listener 列表就是界面自己的 list，引用一直在），把控件 addListener 进去；之后每一帧
 * {@code ScreenEvent.Render.Pre} 自检一次——TaCZ 每次点槽/换页都会 {@code this.init()} 并
 * {@code clearWidgets()} 把我们的控件清掉，自检发现不在列表里就立刻补回来。
 * （0.3.6 用过"跟着 TaCZ init 挂"的 mixin，但 mixin 不允许继承目标类、@Invoker 又拿不到混淆映射，
 * 两条路都不通，所以改回纯公开 API + 每帧自检。）</p>
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GunSkinScreenHook {

    private GunSkinScreenHook() {}

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final int SLOT = GunRefitScreen.SLOT_SIZE;
    /** 与 TaCZ 的 INVENTORY_ATTACHMENT_SLOT_COUNT 一致。 */
    private static final int PAGE_SIZE = 8;
    /** TaCZ: startX = width - 30 = width - SLOT_SIZE - 12。 */
    private static final int RIGHT_MARGIN = SLOT + 12;
    /** 右下角独立安全区距屏幕底边偏移（避开顶部详情按钮、左侧属性图与右侧 8 格候选列）。 */
    private static final int BOTTOM_ROW_MARGIN = 28;
    private static final int BOTTOM_SLOT_STEP = SLOT + 2;
    private static final int UNLOAD_ABOVE_OFFSET_Y = 10;
    private static final int LIST_Y = 50;

    /**
     * 计算右下角 TML 拓展类型行坐标：{@code [rowY, skinX, charmX, killFxX, killIconX]}。
     * <p>置于右侧候选列 {@code colX = width - 30} 左侧 6px 处，纵向位于 {@code height - 28}，
     * 在 {@code 427x240 .. 640x360} 全分辨率下与左上详情按钮 {@code [11..299, 11..27]}、
     * 左侧展开属性面板及右侧 8 格列表+翻页按钮完全零重叠。</p>
     */
    public static int[] computeBottomRightSlotRow(int screenWidth, int screenHeight) {
        int rowY = Math.max(40, screenHeight - BOTTOM_ROW_MARGIN);
        int skinX = screenWidth - RIGHT_MARGIN - 24;
        int charmX = skinX - BOTTOM_SLOT_STEP;
        int killFxX = charmX - BOTTOM_SLOT_STEP;
        int killIconX = killFxX - BOTTOM_SLOT_STEP;
        return new int[]{rowY, skinX, charmX, killFxX, killIconX};
    }

    /** 皮肤/挂饰/终结特效/击杀图标类型是否被选中（互斥）。 */
    private static boolean skinSelected = false;
    private static boolean charmSelected = false;
    private static boolean killFxSelected = false;
    private static boolean killIconSelected = false;
    private static int page = 0;
    private static int charmPage = 0;
    private static int killFxPage = 0;
    private static int killIconPage = 0;
    private static WeakReference<Screen> lastScreen = new WeakReference<>(null);
    private static String lastInventorySignature = "";
    /** 诊断用：本次 build 列出的可装皮肤卡数量。 */
    private static int cardCount = -1;
    /** 最近一次 Init.Post 事件：它的 listener 列表就是界面自己的 list（clearWidgets 清的是同一个 list）。 */
    private static ScreenEvent.Init.Post lastInitEvent = null;
    /** 本次挂上去的控件（自检用：还在不在列表里）。 */
    private static final List<AbstractWidget> ATTACHED = new ArrayList<>();

    /** 改装界面 init 完成：记下事件并把控件挂上去。 */
    @SubscribeEvent
    public static void onScreenInit(ScreenEvent.Init.Post event) {
        if (!(event.getScreen() instanceof GunRefitScreen screen)) return;
        lastInitEvent = event;
        attach(screen);
    }

    /**
     * 每帧自检：TaCZ 自己 init() 过之后 clearWidgets() 会把我们的控件清掉，发现不在列表里就补回来。
     * 只用公开 API（{@code Init.Post#getListenersList} 返回的就是界面自己的 children 列表）。
     */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Pre event) {
        if (!(event.getScreen() instanceof GunRefitScreen screen)) return;
        if (lastInitEvent == null || lastScreen.get() != screen) return;
        for (AbstractWidget w : ATTACHED) {
            if (!lastInitEvent.getListenersList().contains(w)) {
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    LOG.info("[SkinDbg] 皮肤槽被界面清掉，补挂 selected={} 卡数={}", skinSelected, cardCount);
                }
                attach(screen);
                return;
            }
        }
        String sig = computeInventorySignature(Minecraft.getInstance());
        if (!sig.equals(lastInventorySignature)) {
            attach(screen);
            return;
        }
    }

    /** 构造并挂上本次需要的全部控件（幂等：每次都会重新构造一套）。 */
    private static void attach(GunRefitScreen screen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || lastInitEvent == null) return;
        if (lastScreen.get() != screen) {          // 换了界面实例（重开/换枪）就回到未选中
            lastScreen = new WeakReference<>(screen);
            lastInventorySignature = "";
            skinSelected = false;
            charmSelected = false;
            killFxSelected = false;
            killIconSelected = false;
            page = 0;
            charmPage = 0;
            killFxPage = 0;
            killIconPage = 0;
        }
        cardCount = -1;
        List<AbstractWidget> out = new ArrayList<>();
        try {
            rebuild(out, screen, mc);
        } catch (Throwable t) {
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                LOG.warn("[SkinDbg] 皮肤槽初始化异常（已吞掉）", t);
            } else {
                LOG.debug("[SkinDbg] 皮肤槽初始化异常（已吞掉）: {}", t.toString());
            }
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
        if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
            LOG.info("[SkinDbg] 皮肤槽挂载: 控件={} selected={} 卡数={} TaCZ类型={}",
                    out.size(), skinSelected, cardCount, RefitTransform.getCurrentTransformType());
        }
    }

    private static String computeInventorySignature(Minecraft mc) {
        if (mc == null || mc.player == null) return "";
        Inventory inv = mc.player.getInventory();
        StringBuilder sb = new StringBuilder();
        sb.append(inv.selected)
                .append('|')
                .append(inv.getItem(inv.selected).getTag())
                .append('|')
                .append(RefitTransform.getCurrentTransformType())
                .append('|')
                .append(TaczAddonCompat.isLiberateAttachmentClient());
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack item = inv.items.get(i);
            if (item.getItem() instanceof SkinCardItem
                    || item.getItem() instanceof WeaponCharmItem
                    || item.getItem() instanceof KillFxCardItem
                    || item.getItem() instanceof KillIconCardItem
                    || com.example.taczmeshloader.charm.BrainlayersCharmCompat.isBeadArtwork(item)) {
                sb.append(';').append(i).append(':').append(item.getCount()).append(item.getTag());
            }
        }
        return sb.toString();
    }

    /** 状态变化后立刻重排（TaCZ 的 init() 清空之后在同一帧内把我们的控件补回去，避免闪一下）。 */
    public static void refresh(GunRefitScreen screen) {
        attach(screen);
    }

    private static void rebuild(List<AbstractWidget> out, GunRefitScreen screen, Minecraft mc) {
        Inventory inv = mc.player.getInventory();
        final int gunSlot = inv.selected;
        int[] rowCoords = computeBottomRightSlotRow(screen.width, screen.height);
        int rowY = rowCoords[0];
        int skinX = rowCoords[1];
        int charmX = rowCoords[2];
        int killFxX = rowCoords[3];
        int killIconX = rowCoords[4];
        ItemStack gun = inv.getItem(gunSlot);
        GunSkinCatalog.Info info = GunSkinCatalog.refittable(gun);
        CharmSocketConfig socketCfg = CharmSocketConfig.forStack(gun);
        ResourceLocation gunIdForCharm = SkinWeapon.id(gun);
        boolean socketSupported = (socketCfg == null || !socketCfg.isDisabled())
                && CharmCatalog.supportsCharmSlot(gunIdForCharm, null);
        boolean hasEquippedCharm = WeaponCharmItem.hasGunCharm(gun);
        boolean charmsAvailable = !com.example.taczmeshloader.charm.CharmCatalog.all().isEmpty()
                || hasEquippedCharm
                || com.example.taczmeshloader.charm.BrainlayersCharmCompat.isLoaded();
        if (!charmsAvailable) {
            charmSelected = false;
            killFxX = skinX - BOTTOM_SLOT_STEP;
            killIconX = killFxX - BOTTOM_SLOT_STEP;
        }
        boolean killFxSupported = KillFxRegistry.supportsKillFxSlotClient(gun);
        boolean hasEquippedKillFx = KillFxCardItem.hasWeaponKillFx(gun);
        boolean killIconSupported = KillIconRegistry.supportsKillIconSlotClient(gun);
        boolean hasEquippedKillIcon = KillIconCardItem.hasWeaponKillIcon(gun);

        // TaCZ 自己的"背包配件列"和我们的列表共用右侧列坐标 ⇒ 同一时刻只留一个
        boolean inOverview = RefitTransform.getCurrentTransformType() == AttachmentType.NONE;
        if (!inOverview) {
            skinSelected = false;
            charmSelected = false;
            killFxSelected = false;
            killIconSelected = false;
        }
        boolean showSkinColumn = skinSelected && inOverview;
        boolean showCharmColumn = charmSelected && inOverview;
        boolean showKillFxColumn = killFxSelected && inOverview;
        boolean showKillIconColumn = killIconSelected && inOverview;

        out.add(new GunSkinSlot(skinX, rowY, inv, gunSlot, showSkinColumn, b -> {
            if (GunSkinCatalog.refittable(inv.getItem(gunSlot)) == null) {          // 不支持：点了不反应
                if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                    LOG.info("[SkinDbg] 皮肤槽点击被忽略（这把枪没有可换的皮肤）");
                }
                return;
            }
            if (com.example.taczmeshloader.util.TmlDebug.ENABLED) {
                LOG.info("[SkinDbg] 皮肤槽点击: selected {} -> {}", skinSelected, !skinSelected);
            }
            // 选中皮肤前先请 TaCZ 退回"概览"，否则它的配件列会跟我们叠在同一列
            if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                RefitTransform.changeRefitScreenView(AttachmentType.NONE);
            }
            charmSelected = false;
            charmPage = 0;
            killFxSelected = false;
            killFxPage = 0;
            killIconSelected = false;
            killIconPage = 0;
            skinSelected = !skinSelected;
            page = 0;
            screen.resize(mc, screen.width, screen.height);   // init() 是 protected，resize 是它的 public 包装
            refresh(screen);
        }));

        if (charmsAvailable) {
            out.add(new GunCharmSlot(
                    charmX,
                    rowY,
                    inv,
                    gunSlot,
                    showCharmColumn,
                    socketSupported,
                    () -> uninstallCharm(screen, gunSlot),
                    b -> {
                        if (!socketSupported && !WeaponCharmItem.hasGunCharm(inv.getItem(gunSlot))) {
                            return;
                        }
                        if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                            RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                        }
                        skinSelected = false;
                        page = 0;
                        killFxSelected = false;
                        killFxPage = 0;
                        killIconSelected = false;
                        killIconPage = 0;
                        charmSelected = !charmSelected;
                        charmPage = 0;
                        screen.resize(mc, screen.width, screen.height);
                        refresh(screen);
                    }
            ));
        }

        out.add(new GunKillFxSlot(
                killFxX,
                rowY,
                inv,
                gunSlot,
                showKillFxColumn,
                killFxSupported,
                () -> uninstallKillFx(screen, gunSlot),
                b -> {
                    if (!killFxSupported && !KillFxCardItem.hasWeaponKillFx(inv.getItem(gunSlot))) {
                        return;
                    }
                    if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                        RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                    }
                    skinSelected = false;
                    page = 0;
                    charmSelected = false;
                    charmPage = 0;
                    killIconSelected = false;
                    killIconPage = 0;
                    killFxSelected = !killFxSelected;
                    killFxPage = 0;
                    screen.resize(mc, screen.width, screen.height);
                    refresh(screen);
                }
        ));

        out.add(new GunKillIconSlot(
                killIconX,
                rowY,
                inv,
                gunSlot,
                showKillIconColumn,
                killIconSupported,
                () -> uninstallKillIcon(screen, gunSlot),
                b -> {
                    if (!killIconSupported && !KillIconCardItem.hasWeaponKillIcon(inv.getItem(gunSlot))) {
                        return;
                    }
                    if (RefitTransform.getCurrentTransformType() != AttachmentType.NONE) {
                        RefitTransform.changeRefitScreenView(AttachmentType.NONE);
                    }
                    skinSelected = false;
                    page = 0;
                    charmSelected = false;
                    charmPage = 0;
                    killFxSelected = false;
                    killFxPage = 0;
                    killIconSelected = !killIconSelected;
                    killIconPage = 0;
                    screen.resize(mc, screen.width, screen.height);
                    refresh(screen);
                }
        ));

        if (showSkinColumn && info != null) {
            IGun iGun = IGun.getIGunOrNull(gun);
            if (iGun != null) {
                // 背包列：与 TaCZ 的 addInventoryAttachmentButtons 同一套坐标
                int colX = screen.width - RIGHT_MARGIN;
                boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
                List<SkinCandidate> cards = matchingSkinCandidates(inv, iGun.getGunId(gun), info, liberated);
                cardCount = cards.size();
                int totalPage = cards.isEmpty() ? 0 : (cards.size() - 1) / PAGE_SIZE;
                page = Math.max(0, Math.min(page, totalPage));
                int pageStart = page * PAGE_SIZE;
                int shown = 0;
                for (int k = pageStart; k < cards.size() && shown < PAGE_SIZE; k++, shown++) {
                    final SkinCandidate cand = cards.get(k);
                    int yPos = LIST_Y + shown * SLOT;
                    if (cand.virtualStack() != null) {
                        out.add(new GunSkinCardSlot(colX, yPos, cand.virtualStack(),
                                b -> installVirtualSkin(screen, gunSlot, info.nbtKey, cand.skinId())));
                    } else {
                        out.add(new GunSkinCardSlot(colX, yPos, cand.cardSlot(), inv,
                                b -> install(screen, inv, gunSlot, cand.cardSlot(), info.nbtKey)));
                    }
                }
                if (page < totalPage) {
                    out.add(new RefitTurnPageButton(colX, LIST_Y + SLOT * PAGE_SIZE + 2, false,
                            b -> { page++; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                }
                if (page > 0) {
                    out.add(new RefitTurnPageButton(colX, LIST_Y - 10, true,
                            b -> { page--; screen.resize(mc, screen.width, screen.height); refresh(screen); }));
                }
                // 已装皮肤 → 右下角槽位正上方绘制卸载按钮
                String installed = GunSkinSlot.installedSkin(gun, info);
                if (!installed.isEmpty() && !installed.equals(info.ids.get(0))) {
                    out.add(new RefitUnloadButton(skinX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                            b -> uninstall(screen, gunSlot, info)));
                }
            }
        }

        if (showCharmColumn && (socketSupported || hasEquippedCharm)) {
            buildCharmColumn(out, screen, mc, inv, gunSlot, charmX, rowY, gun, socketSupported, hasEquippedCharm);
        }

        if (showKillFxColumn && (killFxSupported || hasEquippedKillFx)) {
            buildKillFxColumn(out, screen, mc, inv, gunSlot, killFxX, rowY, gun, killFxSupported, hasEquippedKillFx);
        }

        if (showKillIconColumn && (killIconSupported || hasEquippedKillIcon)) {
            buildKillIconColumn(out, screen, mc, inv, gunSlot, killIconX, rowY, gun, killIconSupported, hasEquippedKillIcon);
        }
    }

    private static void buildCharmColumn(
            List<AbstractWidget> out,
            GunRefitScreen screen,
            Minecraft mc,
            Inventory inv,
            int gunSlot,
            int charmTypeX,
            int rowY,
            ItemStack gun,
            boolean socketSupported,
            boolean hasEquippedCharm
    ) {
        IGun iGun = IGun.getIGunOrNull(gun);
        if (iGun == null) return;

        int colX = screen.width - RIGHT_MARGIN;
        if (socketSupported) {
            ResourceLocation gunId = iGun.getGunId(gun);
            String gunType = ManageGunCharmC2SPacket.resolveGunType(gunId);
            Set<String> gunTags = ManageGunCharmC2SPacket.collectGunTags(gun, gunId);

            List<SlotCandidate> entries = matchingCharms(inv, gunId, gunType, gunTags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            charmPage = Math.max(0, Math.min(charmPage, totalPage));
            int pageStart = charmPage * PAGE_SIZE;
            int shown = 0;
            for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                final SlotCandidate candidate = entries.get(k);
                Button.OnPress onPress = b -> {
                    if (!candidate.compatible()) {
                        if (mc.player != null) {
                            mc.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.charm.incompatible"),
                                    true
                            );
                        }
                        return;
                    }
                    if (candidate.slotIndex() >= 0
                            && com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID != null
                            && com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID.equals(candidate.entryId())) {
                        installExternalCharm(screen, gunSlot, candidate.slotIndex());
                    } else {
                        installCharm(screen, gunSlot, candidate.entryId());
                    }
                };
                if (candidate.virtualStack() != null) {
                    out.add(new GunCharmSlot.CharmItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.virtualStack(),
                            candidate.compatible(),
                            onPress
                    ));
                } else {
                    out.add(new GunCharmSlot.CharmItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.slotIndex(),
                            inv,
                            candidate.compatible(),
                            onPress
                    ));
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
            out.add(new RefitUnloadButton(charmTypeX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                    b -> uninstallCharm(screen, gunSlot)));
        }
    }

    private static void buildKillFxColumn(
            List<AbstractWidget> out,
            GunRefitScreen screen,
            Minecraft mc,
            Inventory inv,
            int gunSlot,
            int killFxTypeX,
            int rowY,
            ItemStack gun,
            boolean killFxSupported,
            boolean hasEquippedKillFx
    ) {
        IGun iGun = IGun.getIGunOrNull(gun);
        if (iGun == null) return;

        int colX = screen.width - RIGHT_MARGIN;
        if (killFxSupported) {
            ResourceLocation gunId = iGun.getGunId(gun);
            String gunType = ManageGunCharmC2SPacket.resolveGunType(gunId);
            Set<String> gunTags = ManageGunCharmC2SPacket.collectGunTags(gun, gunId);

            List<SlotCandidate> entries = matchingKillFx(inv, gunId, gunType, gunTags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            killFxPage = Math.max(0, Math.min(killFxPage, totalPage));
            int pageStart = killFxPage * PAGE_SIZE;
            int shown = 0;
            for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                final SlotCandidate candidate = entries.get(k);
                Button.OnPress onPress = b -> {
                    if (!candidate.compatible()) {
                        if (mc.player != null) {
                            mc.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.killfx.incompatible"),
                                    true
                            );
                        }
                        return;
                    }
                    installKillFx(screen, gunSlot, candidate.entryId());
                };
                if (candidate.virtualStack() != null) {
                    out.add(new GunKillFxSlot.KillFxItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.virtualStack(),
                            candidate.compatible(),
                            onPress
                    ));
                } else {
                    out.add(new GunKillFxSlot.KillFxItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.slotIndex(),
                            inv,
                            candidate.compatible(),
                            onPress
                    ));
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
            out.add(new RefitUnloadButton(killFxTypeX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                    b -> uninstallKillFx(screen, gunSlot)));
        }
    }

    private static void buildKillIconColumn(
            List<AbstractWidget> out,
            GunRefitScreen screen,
            Minecraft mc,
            Inventory inv,
            int gunSlot,
            int killIconTypeX,
            int rowY,
            ItemStack gun,
            boolean killIconSupported,
            boolean hasEquippedKillIcon
    ) {
        IGun iGun = IGun.getIGunOrNull(gun);
        if (iGun == null) return;

        int colX = screen.width - RIGHT_MARGIN;
        if (killIconSupported) {
            ResourceLocation gunId = iGun.getGunId(gun);
            String gunType = ManageGunCharmC2SPacket.resolveGunType(gunId);
            Set<String> gunTags = ManageGunCharmC2SPacket.collectWeaponTags(gun, gunId);

            List<SlotCandidate> entries = matchingKillIcons(inv, gunId, gunType, gunTags);
            int totalPage = entries.isEmpty() ? 0 : (entries.size() - 1) / PAGE_SIZE;
            killIconPage = Math.max(0, Math.min(killIconPage, totalPage));
            int pageStart = killIconPage * PAGE_SIZE;
            int shown = 0;
            for (int k = pageStart; k < entries.size() && shown < PAGE_SIZE; k++, shown++) {
                final SlotCandidate candidate = entries.get(k);
                Button.OnPress onPress = b -> {
                    if (!candidate.compatible()) {
                        if (mc.player != null) {
                            mc.player.displayClientMessage(
                                    Component.translatable("message.taczmeshloader.killicon.incompatible"),
                                    true
                            );
                        }
                        return;
                    }
                    installKillIcon(screen, gunSlot, candidate.entryId());
                };
                if (candidate.virtualStack() != null) {
                    out.add(new GunKillIconSlot.KillIconItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.virtualStack(),
                            candidate.compatible(),
                            onPress
                    ));
                } else {
                    out.add(new GunKillIconSlot.KillIconItemSlot(
                            colX,
                            LIST_Y + shown * SLOT,
                            candidate.slotIndex(),
                            inv,
                            candidate.compatible(),
                            onPress
                    ));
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
            out.add(new RefitUnloadButton(killIconTypeX + 5, rowY - UNLOAD_ABOVE_OFFSET_Y,
                    b -> uninstallKillIcon(screen, gunSlot)));
        }
    }

    private static final Comparator<ResourceLocation> RESOURCE_ID_ORDER =
            Comparator.comparing(ResourceLocation::getNamespace).thenComparing(ResourceLocation::getPath);

    public record SlotCandidate(
            int slotIndex,
            ResourceLocation entryId,
            boolean compatible,
            @Nullable ItemStack virtualStack
    ) {
        public SlotCandidate(int slotIndex, ResourceLocation entryId, boolean compatible) {
            this(slotIndex, entryId, compatible, null);
        }
    }

    public record SkinCandidate(int cardSlot, String skinId, @Nullable ItemStack virtualStack) {}

    public static List<SlotCandidate> matchingCharms(
            Inventory inv,
            @Nullable ResourceLocation weaponId,
            @Nullable String weaponType,
            Set<String> weaponTags
    ) {
        List<SlotCandidate> compatibleList = new ArrayList<>();
        List<SlotCandidate> incompatibleList = new ArrayList<>();
        boolean liberated = TaczAddonCompat.isLiberateAttachmentClient();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (com.example.taczmeshloader.charm.BrainlayersCharmCompat.isBeadArtwork(s)) {
                if (com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID != null) {
                    compatibleList.add(new SlotCandidate(i, com.example.taczmeshloader.charm.BrainlayersCharmCompat.SENTINEL_CHARM_ID, true));
                }
                continue;
            }
            if (liberated) continue;
            if (!(s.getItem() instanceof WeaponCharmItem)) continue;
            ResourceLocation charmId = WeaponCharmItem.charmId(s);
            if (charmId == null) continue;
            CharmDefinition def = CharmCatalog.get(charmId);
            if (def == null) continue;
            boolean ok = CharmLogic.isCompatible(def, weaponId, weaponType, weaponTags);
            SlotCandidate cand = new SlotCandidate(i, charmId, ok);
            if (ok) compatibleList.add(cand);
            else incompatibleList.add(cand);
        }
        if (liberated) {
            List<CharmDefinition> defs = new ArrayList<>();
            for (CharmDefinition def : CharmCatalog.all()) {
                if (def != null && CharmLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                    defs.add(def);
                }
            }
            defs.sort(Comparator.comparing(CharmDefinition::id, RESOURCE_ID_ORDER));
            for (CharmDefinition def : defs) {
                compatibleList.add(new SlotCandidate(-1, def.id(), true, WeaponCharmItem.create(def.id())));
            }
            return compatibleList;
        }
        compatibleList.addAll(incompatibleList);
        return compatibleList;
    }

    public static List<SlotCandidate> matchingKillFx(
            Inventory inv,
            @Nullable ResourceLocation weaponId,
            @Nullable String weaponType,
            Set<String> weaponTags
    ) {
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            List<KillFxDefinition> defs = new ArrayList<>();
            for (KillFxDefinition def : KillFxRegistry.allDefinitions().values()) {
                if (def != null && KillFxLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                    defs.add(def);
                }
            }
            defs.sort(Comparator.comparing(d -> d.id, RESOURCE_ID_ORDER));
            List<SlotCandidate> out = new ArrayList<>(defs.size());
            for (KillFxDefinition def : defs) {
                out.add(new SlotCandidate(-1, def.id, true, KillFxCardItem.create(def.id)));
            }
            return out;
        }
        List<SlotCandidate> compatibleList = new ArrayList<>();
        List<SlotCandidate> incompatibleList = new ArrayList<>();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (!(s.getItem() instanceof KillFxCardItem)) continue;
            ResourceLocation fxId = KillFxCardItem.killFxId(s);
            if (fxId == null) continue;
            KillFxDefinition def = KillFxRegistry.getDefinition(fxId);
            if (def == null) continue;
            boolean ok = KillFxLogic.isCompatible(def, weaponId, weaponType, weaponTags);
            SlotCandidate cand = new SlotCandidate(i, fxId, ok);
            if (ok) compatibleList.add(cand);
            else incompatibleList.add(cand);
        }
        compatibleList.addAll(incompatibleList);
        return compatibleList;
    }

    public static List<SlotCandidate> matchingKillIcons(
            Inventory inv,
            @Nullable ResourceLocation weaponId,
            @Nullable String weaponType,
            Set<String> weaponTags
    ) {
        if (TaczAddonCompat.isLiberateAttachmentClient()) {
            List<KillIconDefinition> defs = new ArrayList<>();
            for (KillIconDefinition def : KillIconRegistry.allDefinitions().values()) {
                if (def != null && KillIconLogic.isCompatible(def, weaponId, weaponType, weaponTags)) {
                    defs.add(def);
                }
            }
            defs.sort(Comparator.comparing(d -> d.id, RESOURCE_ID_ORDER));
            List<SlotCandidate> out = new ArrayList<>(defs.size());
            for (KillIconDefinition def : defs) {
                out.add(new SlotCandidate(-1, def.id, true, KillIconCardItem.create(def.id)));
            }
            return out;
        }
        List<SlotCandidate> compatibleList = new ArrayList<>();
        List<SlotCandidate> incompatibleList = new ArrayList<>();
        for (int i = 0; i < inv.items.size(); i++) {
            ItemStack s = inv.items.get(i);
            if (!(s.getItem() instanceof KillIconCardItem)) continue;
            ResourceLocation iconId = KillIconCardItem.killIconId(s);
            if (iconId == null) continue;
            KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
            if (def == null) continue;
            boolean ok = KillIconLogic.isCompatible(def, weaponId, weaponType, weaponTags);
            SlotCandidate cand = new SlotCandidate(i, iconId, ok);
            if (ok) compatibleList.add(cand);
            else incompatibleList.add(cand);
        }
        compatibleList.addAll(incompatibleList);
        return compatibleList;
    }

    private static void installCharm(GunRefitScreen screen, int gunSlot, ResourceLocation charmId) {
        Minecraft mc = Minecraft.getInstance();
        CharmTransform preset = null;
        CharmDefinition def = CharmCatalog.get(charmId);
        if (def != null && mc.player != null) {
            ItemStack gun = mc.player.getInventory().getItem(gunSlot);
            String skinId = "";
            try {
                String key = GunSkinCatalog.nbtKeyOfGun(gun);
                if (gun.getTag() != null && gun.getTag().contains(key)) {
                    skinId = gun.getTag().getString(key);
                }
            } catch (Throwable ignored) {
            }
            preset = CharmPresetStore.getPreset(SkinWeapon.id(gun), skinId, def.mountType());
        }
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(gunSlot, charmId.toString(), preset));
        screen.resize(mc, screen.width, screen.height);
        refresh(screen);
    }

    private static void installExternalCharm(GunRefitScreen screen, int gunSlot, int sourceInvSlot) {
        Minecraft mc = Minecraft.getInstance();
        CharmTransform preset = null;
        if (mc.player != null) {
            ItemStack gun = mc.player.getInventory().getItem(gunSlot);
            String skinId = "";
            try {
                String key = GunSkinCatalog.nbtKeyOfGun(gun);
                if (gun.getTag() != null && gun.getTag().contains(key)) {
                    skinId = gun.getTag().getString(key);
                }
            } catch (Throwable ignored) {
            }
            preset = CharmPresetStore.getPreset(SkinWeapon.id(gun), skinId, CharmDefinition.MOUNT_PENDANT);
        }
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(gunSlot, "", preset, sourceInvSlot));
        screen.resize(mc, screen.width, screen.height);
        refresh(screen);
    }

    private static void uninstallCharm(GunRefitScreen screen, int gunSlot) {
        GunSkinNetwork.CHANNEL.sendToServer(new ManageGunCharmC2SPacket(gunSlot, ""));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    private static void installKillFx(GunRefitScreen screen, int gunSlot, ResourceLocation killFxId) {
        GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillFxC2SPacket(gunSlot, killFxId.toString()));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    private static void uninstallKillFx(GunRefitScreen screen, int gunSlot) {
        GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillFxC2SPacket(gunSlot, ""));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    private static void installKillIcon(GunRefitScreen screen, int gunSlot, ResourceLocation killIconId) {
        GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillIconC2SPacket(gunSlot, killIconId.toString()));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    private static void uninstallKillIcon(GunRefitScreen screen, int gunSlot) {
        GunSkinNetwork.CHANNEL.sendToServer(new ManageWeaponKillIconC2SPacket(gunSlot, ""));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    public static List<SkinCandidate> matchingSkinCandidates(
            Inventory inv,
            @Nullable ResourceLocation weaponId,
            @Nullable GunSkinCatalog.Info info,
            boolean liberated
    ) {
        return matchingSkinCandidates(inv, weaponId, info, liberated, false);
    }

    public static List<SkinCandidate> matchingSkinCandidates(
            Inventory inv,
            @Nullable ResourceLocation weaponId,
            @Nullable GunSkinCatalog.Info info,
            boolean liberated,
            boolean strictDeclaredOnly
    ) {
        if (weaponId == null) return List.of();
        GunSkinCatalog.Info resolved = info != null ? info : GunSkinCatalog.ofGun(weaponId);
        if (liberated) {
            if (resolved == null || resolved.ids.size() <= 1) return List.of();
            List<SkinCandidate> out = new ArrayList<>(resolved.ids.size() - 1);
            for (int i = 1; i < resolved.ids.size(); i++) {
                String skinId = resolved.ids.get(i);
                if (skinId == null || skinId.isEmpty()) continue;
                out.add(new SkinCandidate(-1, skinId, SkinCardItem.create(weaponId, skinId, 1)));
            }
            return out;
        }
        record OrderedCard(int slot, int skinOrder, String skinId) {}
        List<OrderedCard> ordered = new ArrayList<>();
        String defaultSkin = (resolved != null && !resolved.ids.isEmpty()) ? resolved.ids.get(0) : "";
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack card = inv.getItem(i);
            if (!(card.getItem() instanceof SkinCardItem)) continue;
            if (!com.example.taczmeshloader.item.SkinWeapon.matchesWeaponOrModePartner(SkinCardItem.gunId(card), weaponId)) continue;
            String skin = SkinCardItem.skinId(card);
            if (skin.isEmpty()) continue;
            int idx = resolved != null ? resolved.ids.indexOf(skin) : -1;
            if (strictDeclaredOnly && (idx < 0 || skin.equals(defaultSkin))) continue;
            ordered.add(new OrderedCard(i, idx >= 0 ? idx : Integer.MAX_VALUE, skin));
        }
        ordered.sort((a, b) -> {
            int cmp = Integer.compare(a.skinOrder(), b.skinOrder());
            return cmp != 0 ? cmp : Integer.compare(a.slot(), b.slot());
        });
        List<SkinCandidate> out = new ArrayList<>(ordered.size());
        for (OrderedCard c : ordered) {
            out.add(new SkinCandidate(c.slot(), c.skinId(), null));
        }
        return out;
    }

    private static void install(GunRefitScreen screen, Inventory inv, int gunSlot, int cardSlot, String nbtKey) {
        ItemStack card = inv.getItem(cardSlot);
        if (!(card.getItem() instanceof SkinCardItem)) return;
        // 服务端才写 NBT 并消耗卡；客户端只发消息（与 TaCZ 安装配件同一条路线）
        GunSkinNetwork.CHANNEL.sendToServer(
                new SetGunSkinMessage(gunSlot, nbtKey, SkinCardItem.skinId(card), cardSlot));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);   // init() 是 protected
        refresh(screen);
    }

    private static void installVirtualSkin(GunRefitScreen screen, int gunSlot, String nbtKey, String skinId) {
        if (skinId == null || skinId.isEmpty()) return;
        GunSkinNetwork.CHANNEL.sendToServer(new SetGunSkinMessage(gunSlot, nbtKey, skinId, -1));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    private static void uninstall(GunRefitScreen screen, int gunSlot, GunSkinCatalog.Info info) {
        // cardSlot = -1：只改皮肤、不消耗任何卡
        GunSkinNetwork.CHANNEL.sendToServer(new SetGunSkinMessage(gunSlot, info.nbtKey, info.ids.get(0)));
        screen.resize(Minecraft.getInstance(), screen.width, screen.height);
        refresh(screen);
    }

    /** TaCZ 类型行里占位的类型个数（NONE 不占位，与 GunRefitScreen#addAttachmentTypeButtons 一致）。 */
    private static int typeSlotCount() {
        int n = 0;
        for (AttachmentType type : AttachmentType.values()) {
            if (type != AttachmentType.NONE) n++;
        }
        return n;
    }
}
