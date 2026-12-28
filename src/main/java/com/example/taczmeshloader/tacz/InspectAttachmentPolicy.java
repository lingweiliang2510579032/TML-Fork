package com.example.taczmeshloader.tacz;

import com.google.gson.JsonObject;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.model.BedrockGunModel;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemDisplayContext;
import java.util.*;

/** Optional presentation-only policy. Values never retain config/model weak keys. */
public final class InspectAttachmentPolicy {
    private record Policy(float from, float to, Set<AttachmentType> types) {}
    private static final Map<GunConfig, Policy> CONFIGS = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<TaczPolyMeshGunModel, Policy> MODELS = Collections.synchronizedMap(new WeakHashMap<>());
    private InspectAttachmentPolicy() {}

    public static void read(GunConfig config, JsonObject root) {
        if (config == null) return;
        CONFIGS.remove(config);
        try {
            if (root == null || !root.has("inspect_hide")) return;
            JsonObject hide = root.getAsJsonObject("inspect_hide");
            if (!hide.has("attachments")) return;
            float from = hide.get("from").getAsFloat(), to = hide.get("to").getAsFloat();
            if (!Float.isFinite(from) || !Float.isFinite(to) || from < 0 || to < from) return;
            Set<AttachmentType> types = EnumSet.noneOf(AttachmentType.class);
            for (var value : hide.getAsJsonArray("attachments")) {
                String name = value.getAsString();
                if ("muzzle".equals(name)) types.add(AttachmentType.MUZZLE);
                else if ("grip".equals(name)) types.add(AttachmentType.GRIP);
                else return; // Unknown policy is fail-visible, never hide extra attachment types.
            }
            if (!types.isEmpty()) CONFIGS.put(config, new Policy(from, to, Set.copyOf(types)));
        } catch (RuntimeException ignored) { /* malformed optional policy remains visible */ }
    }

    public static void bind(TaczPolyMeshGunModel model, GunConfig config) {
        MODELS.remove(model);
        if (config != null) {
            Policy policy = CONFIGS.get(config);
            if (policy != null) MODELS.put(model, policy);
        }
    }

    public static boolean hide(BedrockGunModel gun, AttachmentType type, ItemDisplayContext context) {
        try {
            if (!context.firstPerson() || !(gun instanceof TaczPolyMeshGunModel model)) return false;
            Policy policy = MODELS.get(model);
            if (policy == null || !policy.types.contains(type)) return false;
            float time = liveProgress(model, gun.getCurrentGunItem());
            return time >= policy.from && time <= policy.to;
        } catch (RuntimeException | LinkageError ignored) { /* compatibility failures remain visible */ }
        return false;
    }

    public static boolean configured(TaczPolyMeshGunModel model) { return MODELS.containsKey(model); }

    public static float liveProgress(TaczPolyMeshGunModel model, net.minecraft.world.item.ItemStack stack) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return -1f;
            var held = mc.player.getMainHandItem();
            if (held.isEmpty() || stack != held
                    || !com.example.taczmeshloader.client.GunSkinCatalog.modelBelongsTo(model.getSourceGeo(), held)) return -1f;
            var display = TimelessAPI.getGunDisplay(held);
            if (display.isEmpty() || display.get().getAnimationStateMachine() == null) return -1f;
            var controller = display.get().getAnimationStateMachine().getAnimationController();
            if (controller == null) return -1f;
            for (int track = 0; track < 16; track++) {
                var runner = controller.getAnimation(track);
                if (runner != null && runner.getTransitionTo() != null) runner = runner.getTransitionTo();
                if (runner == null || runner.isStopped() || runner.isHolding()) continue;
                String name = runner.getAnimation().name;
                if (!"inspect".equals(name) && !"inspect_empty".equals(name)) continue;
                float time = runner.getProgressNs() / 1e9f;
                if (Float.isFinite(time) && time >= 0f) return time;
            }
        } catch (RuntimeException | LinkageError ignored) { /* compatibility failures remain visible */ }
        return -1f;
    }
}
