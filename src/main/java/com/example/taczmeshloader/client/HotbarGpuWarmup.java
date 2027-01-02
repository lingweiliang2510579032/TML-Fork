package com.example.taczmeshloader.client;

import com.example.taczmeshloader.charm.CharmCatalog;
import com.example.taczmeshloader.charm.CharmDefinition;
import com.example.taczmeshloader.charm.CharmRenderer;
import com.example.taczmeshloader.charm.WeaponCharmItem;
import com.example.taczmeshloader.core.PolyMeshModel;
import com.example.taczmeshloader.item.SkinWeapon;
import com.example.taczmeshloader.killfx.KillFxDefinition;
import com.example.taczmeshloader.killfx.KillFxRegistry;
import com.example.taczmeshloader.killicon.KillIconDefinition;
import com.example.taczmeshloader.killicon.KillIconRegistry;
import com.example.taczmeshloader.nzmrender.NativeGunModel;
import com.example.taczmeshloader.render.OculusStateGuard;
import com.example.taczmeshloader.tacz.TaczPolyMeshAttachmentModel;
import com.example.taczmeshloader.tacz.TaczPolyMeshGunModel;
import com.example.taczmeshloader.util.TmlDebug;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tacz.guns.api.DefaultAssets;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.model.BedrockAttachmentModel;
import com.tacz.guns.client.model.BedrockGunModel;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.index.ClientAttachmentIndex;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Eliminates 180-250ms first-switch hitches by watching hotbar slots {@code 0..8} + offhand on
 * world login, resource/shader reload, and inventory changes:
 * <ol>
 *   <li>Promotes all weapon, skin, bone, linefx, dissolve, surface, FX, attachment, charm,
 *       {@code TmlKillFxId}, and {@code TmlKillIconId} textures into
 *       {@link TmlAsyncTexturePreloader#enqueuePriority}.</li>
 *   <li>Incrementally pre-resolves LRTactical melee/throwable displays, charm 3D models, and
 *       {@link PolyMeshModel#preuploadVboStep} GPU VBOs on the render thread under a strict
 *       {@code 1.5 ms/frame} budget.</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
@Mod.EventBusSubscriber(modid = "taczmeshloader", value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class HotbarGpuWarmup {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final int HOTBAR_COUNT = 9;
    private static final int OFFHAND_SLOT = 9;
    private static final int TOTAL_TRACKED_SLOTS = 10;
    private static final long RENDER_WARMUP_BUDGET_NS = 1_500_000L;

    private static final long[] SLOT_SIGNATURES = new long[TOTAL_TRACKED_SLOTS];
    private static final Deque<GpuWarmTask> GPU_QUEUE = new ArrayDeque<>();
    private static final Set<PolyMeshModel> QUEUED_MODELS = Collections.newSetFromMap(new IdentityHashMap<>());

    private static boolean forceRescan = true;
    private static int lastResourceManagerHash = 0;
    private static int lastPipelineVersion = Integer.MIN_VALUE;

    private static final java.lang.invoke.MethodHandle SHELL_TEX_MH = resolveShellTextureGetter();

    private static java.lang.invoke.MethodHandle resolveShellTextureGetter() {
        try {
            return java.lang.invoke.MethodHandles.publicLookup().findVirtual(
                    GunDisplayInstance.class, "getShellTextureLocation",
                    java.lang.invoke.MethodType.methodType(ResourceLocation.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static ResourceLocation getShellTextureCompat(@Nullable GunDisplayInstance display) {
        if (SHELL_TEX_MH == null || display == null) return null;
        try {
            return (ResourceLocation) SHELL_TEX_MH.invokeExact(display);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private HotbarGpuWarmup() {}

    @SubscribeEvent
    public static void onPlayerLogin(ClientPlayerNetworkEvent.LoggingIn event) {
        resetAndRescan();
    }

    @SubscribeEvent
    public static void onPlayerLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetState();
    }

    public static void resetAndRescan() {
        resetState();
        forceRescan = true;
    }

    private static void resetState() {
        for (int i = 0; i < TOTAL_TRACKED_SLOTS; i++) {
            SLOT_SIGNATURES[i] = 0L;
        }
        GPU_QUEUE.clear();
        QUEUED_MODELS.clear();
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.player == null) return;
        ResourceManager rm = mc.getResourceManager();
        if (rm == null) return;

        int rmHash = System.identityHashCode(rm);
        int pipeVer = OculusStateGuard.pipelineVersion();
        if (rmHash != lastResourceManagerHash || pipeVer != lastPipelineVersion) {
            lastResourceManagerHash = rmHash;
            lastPipelineVersion = pipeVer;
            resetAndRescan();
        }

        LocalPlayer player = mc.player;
        Inventory inv = player.getInventory();
        int selected = Math.max(0, Math.min(HOTBAR_COUNT - 1, inv.selected));
        int[] visitOrder = buildPrioritySlotOrder(selected);

        Map<ResourceLocation, Boolean> priorityTextures = null;
        boolean lrtLoaded = isLrTacticalLoaded();

        for (int idx = 0; idx < visitOrder.length; idx++) {
            int slot = visitOrder[idx];
            ItemStack stack = (slot == OFFHAND_SLOT) ? player.getOffhandItem() : inv.getItem(slot);
            long sig = computeVisualSignature(stack);
            if (!forceRescan && SLOT_SIGNATURES[slot] == sig) {
                continue;
            }
            SLOT_SIGNATURES[slot] = sig;
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            if (priorityTextures == null) {
                priorityTextures = new LinkedHashMap<>();
            }
            collectSlotWarmup(stack, rm, priorityTextures, lrtLoaded);
        }
        forceRescan = false;

        if (priorityTextures != null && !priorityTextures.isEmpty()) {
            TmlAsyncTexturePreloader.enqueuePriority(rm, priorityTextures);
            if (TmlDebug.ENABLED) {
                LOG.info("[HotbarWarmup] Promoted {} priority textures, {} GPU warmup tasks queued",
                        priorityTextures.size(), GPU_QUEUE.size());
            }
        }
    }

    @SubscribeEvent
    public static void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || GPU_QUEUE.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null || mc.getResourceManager() == null) return;

        long deadline = System.nanoTime() + RENDER_WARMUP_BUDGET_NS;
        ResourceManager rm = mc.getResourceManager();

        while (!GPU_QUEUE.isEmpty() && System.nanoTime() < deadline) {
            GpuWarmTask head = GPU_QUEUE.peekFirst();
            if (head == null) break;
            if (head.step(rm, deadline)) {
                GPU_QUEUE.pollFirst();
            } else {
                // Task yielded mid-progress because frame budget expired; resume next frame.
                break;
            }
        }
    }

    private static int[] buildPrioritySlotOrder(int selected) {
        return new int[]{
                selected,
                OFFHAND_SLOT,
                (selected + 1) % HOTBAR_COUNT,
                (selected + HOTBAR_COUNT - 1) % HOTBAR_COUNT,
                (selected + 2) % HOTBAR_COUNT,
                (selected + HOTBAR_COUNT - 2) % HOTBAR_COUNT,
                (selected + 3) % HOTBAR_COUNT,
                (selected + HOTBAR_COUNT - 3) % HOTBAR_COUNT,
                (selected + 4) % HOTBAR_COUNT,
                (selected + 5) % HOTBAR_COUNT
        };
    }

    /**
     * Hashes only visual/model-affecting attributes (item, weaponId, skin, attachments, charm, killfx, killicon)
     * so firing bullets or ammo count ticks never trigger false rescans during combat.
     */
    private static long computeVisualSignature(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) return -1L;
        long h = 1469598103934665603L;
        h = mix(h, System.identityHashCode(stack.getItem()));

        IGun iGun = IGun.getIGunOrNull(stack);
        if (iGun != null) {
            h = mix(h, Objects.hashCode(iGun.getGunId(stack)));
            h = mix(h, Objects.hashCode(iGun.getGunDisplayId(stack)));
            for (AttachmentType type : AttachmentType.values()) {
                if (type == AttachmentType.NONE) continue;
                h = mix(h, Objects.hashCode(iGun.getAttachmentId(stack, type)));
            }
        } else {
            h = mix(h, Objects.hashCode(SkinWeapon.id(stack)));
        }

        CompoundTag tag = stack.getTag();
        if (tag != null) {
            h = mix(h, Objects.hashCode(tag.getString("MeshSkin")));
            h = mix(h, Objects.hashCode(WeaponCharmItem.rawGunCharmId(stack)));
            if (tag.contains(KillFxRegistry.NBT_KILLFX_OVERRIDE)) {
                h = mix(h, Objects.hashCode(tag.getString(KillFxRegistry.NBT_KILLFX_OVERRIDE)));
            }
            if (tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)) {
                h = mix(h, Objects.hashCode(tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE)));
            }
        }
        return h == 0L ? 1L : h;
    }

    private static long mix(long h, int val) {
        return (h ^ val) * 1099511628211L;
    }

    private static void collectSlotWarmup(
            ItemStack stack,
            ResourceManager rm,
            Map<ResourceLocation, Boolean> priorityTextures,
            boolean lrtLoaded
    ) {
        // 1. Geo-associated textures pre-indexed by MeshTextureWarmup (skins, linefx, dissolve, surface, fx, bone overrides)
        ResourceLocation geoId = GunSkinCatalog.geoOfStack(stack);
        if (geoId != null) {
            addGeoTextures(geoId, priorityTextures);
        }

        // 2. TaCZ Gun + LOD + Equipped Attachments
        IGun iGun = IGun.getIGunOrNull(stack);
        if (iGun != null) {
            collectTaczGunWarmup(stack, iGun, priorityTextures);
        } else if (lrtLoaded) {
            // 3. LRTactical Melee / Throwable / Consumable lazy display + PolyMesh VBOs
            ItemStack copy = stack.copy();
            GPU_QUEUE.addLast(new LrtResolveTask(copy));
        }

        // 4. Equipped Weapon Charm
        String rawCharmId = WeaponCharmItem.rawGunCharmId(stack);
        if (rawCharmId != null && !rawCharmId.isBlank()) {
            CharmDefinition charmDef = CharmCatalog.get(ResourceLocation.tryParse(rawCharmId));
            if (charmDef != null) {
                addTexture(priorityTextures, charmDef.texture(), true);
                addTexture(priorityTextures, charmDef.emissiveTexture(), false);
                addTexture(priorityTextures, charmDef.icon(), false);
                if (charmDef.model() != null) {
                    addGeoTextures(charmDef.model(), priorityTextures);
                }
                GPU_QUEUE.addLast(new CharmResolveTask(charmDef));
            }
        }

        // 5. Equipped KillFX & KillIcon textures
        collectKillCosmeticsWarmup(stack, priorityTextures);
    }

    private static void collectTaczGunWarmup(
            ItemStack stack,
            IGun iGun,
            Map<ResourceLocation, Boolean> priorityTextures
    ) {
        try {
            GunDisplayInstance display = TimelessAPI.getGunDisplay(stack).orElse(null);
            if (display != null) {
                BedrockGunModel gunModel = display.getGunModel();
                boolean isTmlGunModel = (gunModel instanceof NativeGunModel) || (gunModel instanceof TaczPolyMeshGunModel);
                if (isTmlGunModel) {
                    addTexture(priorityTextures, display.getModelTexture(), true);
                    addTexture(priorityTextures, display.getHUDTexture(), false);
                    addTexture(priorityTextures, display.getHudEmptyTexture(), false);
                    addTexture(priorityTextures, display.getSlotTexture(), false);
                    addTexture(priorityTextures, getShellTextureCompat(display), false);
                }
                if (gunModel instanceof NativeGunModel nativeGun) {
                    nativeGun.collectWarmupTextures(stack, priorityTextures);
                } else if (gunModel instanceof TaczPolyMeshGunModel polyGun) {
                    polyGun.collectWarmupTextures(priorityTextures);
                    if (polyGun.sourceGeo() != null) {
                        addGeoTextures(polyGun.sourceGeo(), priorityTextures);
                    }
                    enqueueModelVbo(polyGun.getPolyMeshModel());
                }

                Pair<BedrockGunModel, ResourceLocation> lod = display.getLodModel();
                if (lod != null && lod.getLeft() instanceof TaczPolyMeshGunModel lodPolyGun) {
                    addTexture(priorityTextures, lod.getRight(), true);
                    lodPolyGun.collectWarmupTextures(priorityTextures);
                    if (lodPolyGun.sourceGeo() != null) {
                        addGeoTextures(lodPolyGun.sourceGeo(), priorityTextures);
                    }
                    enqueueModelVbo(lodPolyGun.getPolyMeshModel());
                }
            }
        } catch (Throwable ignored) {
        }

        for (AttachmentType type : AttachmentType.values()) {
            if (type == AttachmentType.NONE) continue;
            collectSingleAttachmentWarmup(iGun.getAttachmentId(stack, type), priorityTextures);
            collectSingleAttachmentWarmup(iGun.getBuiltInAttachmentId(stack, type), priorityTextures);
        }

        // Pre-warm linked mode-switch & PVE/PVP partner gun displays/VBOs so first press of G / Side Button has zero hitch
        collectLinkedModePartnerWarmup(stack, iGun, priorityTextures);
    }

    private static void collectLinkedModePartnerWarmup(
            ItemStack baseStack,
            IGun iGun,
            Map<ResourceLocation, Boolean> priorityTextures
    ) {
        ResourceLocation rootId = iGun.getGunId(baseStack);
        if (rootId == null) return;
        Set<ResourceLocation> visited = new java.util.HashSet<>();
        Deque<ResourceLocation> queue = new ArrayDeque<>();
        visited.add(rootId);
        queue.add(rootId);
        while (!queue.isEmpty() && visited.size() <= 8) {
            ResourceLocation cur = queue.poll();
            com.example.taczmeshloader.gunext.GunExtConfig cfg =
                    com.example.taczmeshloader.gunext.GunExtConfig.ofGunId(cur);
            if (cfg == null) continue;
            ResourceLocation[] edges = new ResourceLocation[]{
                    cfg.modeSwitch != null ? cfg.modeSwitch.nextId : null,
                    cfg.pvePvpSwitch != null ? cfg.pvePvpSwitch.nextId : null
            };
            for (ResourceLocation nextId : edges) {
                if (nextId == null || !visited.add(nextId)) continue;
                queue.add(nextId);
                try {
                    ItemStack partnerStack = baseStack.copy();
                    iGun.setGunId(partnerStack, nextId);
                    ResourceLocation partnerGeo = GunSkinCatalog.geoOfStack(partnerStack);
                    if (partnerGeo != null) {
                        addGeoTextures(partnerGeo, priorityTextures);
                    }
                    GunDisplayInstance display = TimelessAPI.getGunDisplay(partnerStack).orElse(null);
                    if (display != null) {
                        BedrockGunModel gunModel = display.getGunModel();
                        boolean isTmlGunModel = (gunModel instanceof NativeGunModel) || (gunModel instanceof TaczPolyMeshGunModel);
                        if (isTmlGunModel) {
                            addTexture(priorityTextures, display.getModelTexture(), true);
                            addTexture(priorityTextures, display.getHUDTexture(), false);
                            addTexture(priorityTextures, display.getHudEmptyTexture(), false);
                            addTexture(priorityTextures, display.getSlotTexture(), false);
                            addTexture(priorityTextures, getShellTextureCompat(display), false);
                        }
                        if (gunModel instanceof NativeGunModel nativeGun) {
                            nativeGun.collectWarmupTextures(partnerStack, priorityTextures);
                        } else if (gunModel instanceof TaczPolyMeshGunModel polyGun) {
                            polyGun.collectWarmupTextures(priorityTextures);
                            if (polyGun.sourceGeo() != null) {
                                addGeoTextures(polyGun.sourceGeo(), priorityTextures);
                            }
                            enqueueModelVbo(polyGun.getPolyMeshModel());
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void collectSingleAttachmentWarmup(
            @Nullable ResourceLocation attId,
            Map<ResourceLocation, Boolean> priorityTextures
    ) {
        if (attId == null || DefaultAssets.isEmptyAttachmentId(attId)) return;
        try {
            ClientAttachmentIndex index = TimelessAPI.getClientAttachmentIndex(attId).orElse(null);
            if (index == null) return;
            BedrockAttachmentModel model = index.getAttachmentModel();
            if (model instanceof TaczPolyMeshAttachmentModel polyAtt) {
                addTexture(priorityTextures, index.getModelTexture(), true);
                polyAtt.collectWarmupTextures(priorityTextures);
                enqueueModelVbo(polyAtt.getPolyMeshModel());
            }
            Pair<BedrockAttachmentModel, ResourceLocation> lod = index.getLodModel();
            if (lod != null && lod.getLeft() instanceof TaczPolyMeshAttachmentModel lodPolyAtt) {
                addTexture(priorityTextures, lod.getRight(), true);
                lodPolyAtt.collectWarmupTextures(priorityTextures);
                enqueueModelVbo(lodPolyAtt.getPolyMeshModel());
            }
        } catch (Throwable ignored) {
        }
    }

    private static void collectKillCosmeticsWarmup(
            ItemStack stack,
            Map<ResourceLocation, Boolean> priorityTextures
    ) {
        CompoundTag tag = stack.getTag();
        if (tag == null) return;

        if (tag.contains(KillFxRegistry.NBT_KILLFX_OVERRIDE)) {
            ResourceLocation fxId = ResourceLocation.tryParse(tag.getString(KillFxRegistry.NBT_KILLFX_OVERRIDE).trim());
            KillFxDefinition def = KillFxRegistry.getDefinition(fxId);
            if (def != null) {
                addTexture(priorityTextures, def.icon, false);
                if (def.summonModel != null) {
                    addTexture(priorityTextures, def.summonModel.texture, true);
                    addTexture(priorityTextures, def.summonModel.emissiveTexture, false);
                    addGeoTextures(def.summonModel.geo, priorityTextures);
                }
                if (def.hudBanner != null) {
                    addTexture(priorityTextures, def.hudBanner.texture, false);
                }
                for (KillFxDefinition.VariantOverride v : def.variants.values()) {
                    addTexture(priorityTextures, v.texture, true);
                    addTexture(priorityTextures, v.emissiveTexture, false);
                    addTexture(priorityTextures, v.hudBannerTexture, false);
                }
                for (JsonObject emitter : def.rawEmitters) {
                    collectEmitterTextures(emitter, priorityTextures);
                }
            }
        }

        if (tag.contains(KillIconRegistry.NBT_KILLICON_OVERRIDE)) {
            ResourceLocation iconId = ResourceLocation.tryParse(tag.getString(KillIconRegistry.NBT_KILLICON_OVERRIDE).trim());
            KillIconDefinition def = KillIconRegistry.getDefinition(iconId);
            if (def != null) {
                addTexture(priorityTextures, def.icon, false);
                addTexture(priorityTextures, def.texture, false);
                addTexture(priorityTextures, def.headshotTexture, false);
                for (ResourceLocation st : def.streakTextures.values()) {
                    addTexture(priorityTextures, st, false);
                }
                for (KillIconDefinition.VariantOverride v : def.variants.values()) {
                    addTexture(priorityTextures, v.texture, false);
                    addTexture(priorityTextures, v.headshotTexture, false);
                }
            }
        }
    }

    private static void collectEmitterTextures(JsonObject obj, Map<ResourceLocation, Boolean> out) {
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            JsonElement val = e.getValue();
            if (val == null) continue;
            if (val.isJsonPrimitive() && val.getAsJsonPrimitive().isString()) {
                String k = e.getKey();
                if (k.contains("texture") || k.equals("sprite")) {
                    ResourceLocation rl = normalizeTextureLocation(val.getAsString());
                    addTexture(out, rl, false);
                }
            } else if (val.isJsonObject()) {
                collectEmitterTextures(val.getAsJsonObject(), out);
            }
        }
    }

    @Nullable
    private static ResourceLocation normalizeTextureLocation(@Nullable String raw) {
        if (raw == null || raw.isBlank() || raw.indexOf(':') < 0) return null;
        ResourceLocation rl = ResourceLocation.tryParse(raw.trim());
        if (rl == null) return null;
        String p = rl.getPath();
        if (!p.startsWith("textures/")) p = "textures/" + p;
        if (!TmlNativeImageIO.hasImageExtension(p)) p = p + ".png";
        return new ResourceLocation(rl.getNamespace(), p);
    }

    private static void addGeoTextures(@Nullable ResourceLocation geoId, Map<ResourceLocation, Boolean> out) {
        if (geoId == null || !TmlPackOwnership.isOwnedNamespace(geoId.getNamespace())) return;
        for (ResourceLocation tex : MeshTextureWarmup.getTexturesForGeo(geoId)) {
            addTexture(out, tex, MeshTextureWarmup.hasKnownPbr(tex));
        }
    }

    private static void addTexture(
            Map<ResourceLocation, Boolean> out,
            @Nullable ResourceLocation tex,
            boolean checkPbr
    ) {
        if (tex == null || !TmlPackOwnership.isOwnedTexture(tex)) return;
        boolean pbr = checkPbr && MeshTextureWarmup.hasKnownPbr(tex);
        out.merge(tex, pbr, (a, b) -> a || b);
    }

    private static void enqueueModelVbo(@Nullable PolyMeshModel model) {
        if (model == null || model.isAllVboUploaded()) return;
        if (QUEUED_MODELS.add(model)) {
            GPU_QUEUE.addLast(new ModelVboTask(model));
        }
    }

    private static boolean isLrTacticalLoaded() {
        try {
            return ModList.get() != null && ModList.get().isLoaded("lrtactical");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private interface GpuWarmTask {
        /** @return {@code true} when task is complete; {@code false} if time budget expired and more work remains. */
        boolean step(ResourceManager rm, long deadlineNs);
    }

    private static final class ModelVboTask implements GpuWarmTask {
        private final PolyMeshModel model;
        private int cursor = 0;

        ModelVboTask(PolyMeshModel model) {
            this.model = model;
        }

        @Override
        public boolean step(ResourceManager rm, long deadlineNs) {
            if (model.isAllVboUploaded()) {
                QUEUED_MODELS.remove(model);
                return true;
            }
            int next = model.preuploadVboStep(cursor, deadlineNs);
            if (next < 0) {
                QUEUED_MODELS.remove(model);
                return true;
            }
            this.cursor = next;
            return false;
        }
    }

    private static final class CharmResolveTask implements GpuWarmTask {
        private final CharmDefinition def;

        CharmResolveTask(CharmDefinition def) {
            this.def = def;
        }

        @Override
        public boolean step(ResourceManager rm, long deadlineNs) {
            PolyMeshModel model = CharmRenderer.prewarmAssetModel(def);
            enqueueModelVbo(model);
            return true;
        }
    }

    private static final class LrtResolveTask implements GpuWarmTask {
        private final ItemStack stack;

        LrtResolveTask(ItemStack stack) {
            this.stack = stack;
        }

        @Override
        public boolean step(ResourceManager rm, long deadlineNs) {
            Map<ResourceLocation, Boolean> discoveredTextures = new LinkedHashMap<>();
            List<PolyMeshModel> models = new ArrayList<>(4);
            LrWarmupBridge.resolveItemAssets(stack, discoveredTextures, models);
            if (!discoveredTextures.isEmpty()) {
                TmlAsyncTexturePreloader.enqueuePriority(rm, discoveredTextures);
            }
            for (PolyMeshModel m : models) {
                enqueueModelVbo(m);
            }
            return true;
        }
    }

    /**
     * Isolated bridge class so JVM classloading never links {@code me.xjqsh.lrtactical.*}
     * when LRTactical is not installed.
     */
    private static final class LrWarmupBridge {
        private LrWarmupBridge() {}

        static void resolveItemAssets(
                ItemStack stack,
                Map<ResourceLocation, Boolean> outTextures,
                List<PolyMeshModel> outModels
        ) {
            try {
                var meleeDisp = me.xjqsh.lrtactical.api.LrTacticalAPI.getMeleeDisplay(stack).orElse(null);
                if (meleeDisp != null) {
                    if (meleeDisp.getModel() instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel lrModel
                            && lrModel.hasPolyMesh()) {
                        addTexture(outTextures, meleeDisp.getTexture(), true);
                        addTexture(outTextures, meleeDisp.getSlotTexture(), false);
                        lrModel.collectWarmupTextures(outTextures);
                        lrModel.collectPolyMeshModelsForWarmup(outModels);
                    }
                    return;
                }

                var throwDisp = me.xjqsh.lrtactical.api.LrTacticalAPI.getThrowableDisplay(stack).orElse(null);
                if (throwDisp != null) {
                    if (throwDisp.getModel() instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel lrModel
                            && lrModel.hasPolyMesh()) {
                        addTexture(outTextures, throwDisp.getTexture(), true);
                        addTexture(outTextures, throwDisp.getSlotTexture(), false);
                        lrModel.collectWarmupTextures(outTextures);
                        lrModel.collectPolyMeshModelsForWarmup(outModels);
                    }
                    return;
                }

                var consDisp = me.xjqsh.lrtactical.api.LrTacticalAPI.getConsumableDisplay(stack).orElse(null);
                if (consDisp != null) {
                    if (consDisp.getModel() instanceof com.example.taczmeshloader.lrtactical.LrPolyMeshModel lrModel
                            && lrModel.hasPolyMesh()) {
                        addTexture(outTextures, consDisp.getTexture(), true);
                        addTexture(outTextures, consDisp.getSlotTexture(), false);
                        lrModel.collectWarmupTextures(outTextures);
                        lrModel.collectPolyMeshModelsForWarmup(outModels);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
