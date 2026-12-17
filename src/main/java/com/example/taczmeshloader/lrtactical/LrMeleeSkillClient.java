package com.example.taczmeshloader.lrtactical;

import com.example.taczmeshloader.gunext.client.GunExtWorldVfxRenderer;
import com.example.taczmeshloader.render.KnifeMarks;
import me.xjqsh.lrtactical.api.item.IMeleeWeapon;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side state tracker for data-driven LRTactical melee special skills:
 * zero-NBT energy sync, smooth HUD display, booming animation trigger routing, and shatter burst VFX.
 */
@OnlyIn(Dist.CLIENT)
public final class LrMeleeSkillClient {

    private static final Map<ResourceLocation, Float> ENERGY_BY_ID = new ConcurrentHashMap<>();
    private static float smoothedEnergy = 0f;
    private static float prevSmoothedEnergy = 0f;
    private static ResourceLocation trackedWeaponId = null;
    private static long readyPulseStartMs = 0L;
    private static ResourceLocation suppressNormalHeavyWeapon = null;
    private static long suppressNormalHeavyUntilMs = 0L;

    private LrMeleeSkillClient() {}

    public static void onEnergySync(MeleeSkillNetwork.EnergySyncS2CPacket pkt) {
        if (pkt == null || pkt.weaponId == null) return;
        ENERGY_BY_ID.put(pkt.weaponId, pkt.energy);
        if (pkt.justReady) {
            readyPulseStartMs = System.currentTimeMillis();
        }
    }

    public static void onSkillBurst(MeleeSkillNetwork.SkillBurstS2CPacket pkt) {
        if (pkt == null) return;
        if ("whirlwind_proj".equalsIgnoreCase(pkt.impactStyle)) {
            GunExtWorldVfxRenderer.addWhirlwind(
                    pkt.x, pkt.y, pkt.z,
                    pkt.surfX, pkt.surfY, pkt.surfZ,
                    pkt.radius,
                    pkt.r1, pkt.g1, pkt.b1,
                    pkt.r2, pkt.g2, pkt.b2,
                    pkt.durationTicks
            );
            return;
        }
        if ("radial_ring".equalsIgnoreCase(pkt.impactStyle) && pkt.surfaceFace < 0) {
            GunExtWorldVfxRenderer.addExplosionBurst(
                    pkt.x, pkt.y, pkt.z,
                    pkt.radius,
                    pkt.r1, pkt.g1, pkt.b1
            );
            return;
        }
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(pkt.weaponId);
        MeleeSkillRegistry.WhirlwindSpec wSpec = spec == null ? MeleeSkillRegistry.getWhirlwind(pkt.weaponId) : null;
        ResourceLocation burstTex = spec != null ? spec.vfx.burstTexture
                : (wSpec != null ? wSpec.burstTexture : null);
        ResourceLocation lightTex = spec != null ? spec.vfx.lightningTexture
                : (wSpec != null ? wSpec.lightningTexture : null);

        MeleeSkillVfxRenderer.spawnBurst(
                pkt.x, pkt.y, pkt.z,
                pkt.surfX, pkt.surfY, pkt.surfZ, pkt.surfaceFace,
                pkt.yawRad,
                pkt.radius, pkt.crackRadius, pkt.slashLength, pkt.slashWidth, pkt.impactStyle,
                pkt.r1, pkt.g1, pkt.b1,
                pkt.r2, pkt.g2, pkt.b2,
                pkt.durationTicks, pkt.fissureTicks, pkt.forwardWave,
                burstTex, lightTex
        );

        if (pkt.surfaceFace >= 0 && (pkt.crackRadius > 0.2f || pkt.slashLength > 0.2f)) {
            KnifeMarks.emitSurfaceImpact(pkt.surfX, pkt.surfY, pkt.surfZ, pkt.surfaceFace, pkt.yawRad,
                    pkt.crackRadius, pkt.crackCount,
                    pkt.slashLength, pkt.slashWidth, pkt.impactStyle);
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player != null && mc.level != null && player.getId() != pkt.entityId
                && spec != null && spec.sound != null
                && !"whirlwind_proj".equalsIgnoreCase(pkt.impactStyle)) {
            mc.level.playLocalSound(pkt.x, pkt.y, pkt.z,
                    SoundEvent.createVariableRangeEvent(spec.sound), SoundSource.PLAYERS,
                    1.25f, 1.0f, false);
        }
    }

    public static String resolveAndConsumeBoomingAnim(String originalAnim) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return originalAnim;
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) return originalAnim;
        ResourceLocation id = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(id);
        if (spec == null) return originalAnim;

        float current = readAuthoritativeEnergy(stack, id, spec);
        if (current >= spec.maxEnergy - 0.01f) {
            ENERGY_BY_ID.put(id, 0f);
            smoothedEnergy = 0f;
            prevSmoothedEnergy = 0f;
            suppressNormalHeavyWeapon = id;
            suppressNormalHeavyUntilMs = System.currentTimeMillis() + Math.max(400L, (spec.triggerDelayTicks + 8L) * 50L);
            return "attack_booming";
        }
        return originalAnim;
    }

    public static boolean shouldSuppressNormalHeavyMark(ResourceLocation weaponId) {
        return weaponId != null
                && weaponId.equals(suppressNormalHeavyWeapon)
                && System.currentTimeMillis() <= suppressNormalHeavyUntilMs;
    }

    public static float readAuthoritativeEnergy(ItemStack stack, ResourceLocation id, MeleeSkillRegistry.SkillSpec spec) {
        if (id != null && ENERGY_BY_ID.containsKey(id)) {
            return Math.max(0f, Math.min(spec.maxEnergy, ENERGY_BY_ID.get(id)));
        }
        return 0f;
    }

    public static float getInterpolatedEnergy(ItemStack stack, ResourceLocation id,
                                              MeleeSkillRegistry.SkillSpec spec, float partialTick) {
        if (!id.equals(trackedWeaponId)) {
            float init = readAuthoritativeEnergy(stack, id, spec);
            trackedWeaponId = id;
            smoothedEnergy = init;
            prevSmoothedEnergy = init;
            return init;
        }
        return prevSmoothedEnergy + (smoothedEnergy - prevSmoothedEnergy) * Math.max(0f, Math.min(1f, partialTick));
    }

    public static long getReadyPulseStartMs() {
        return readyPulseStartMs;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) {
            ENERGY_BY_ID.clear();
            trackedWeaponId = null;
            smoothedEnergy = 0f;
            prevSmoothedEnergy = 0f;
            suppressNormalHeavyWeapon = null;
            suppressNormalHeavyUntilMs = 0L;
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty() || !(stack.getItem() instanceof IMeleeWeapon melee)) {
            trackedWeaponId = null;
            return;
        }
        ResourceLocation id = melee.getId(stack);
        MeleeSkillRegistry.SkillSpec spec = MeleeSkillRegistry.get(id);
        if (spec == null) {
            trackedWeaponId = null;
            return;
        }
        float target = readAuthoritativeEnergy(stack, id, spec);
        if (!id.equals(trackedWeaponId)) {
            trackedWeaponId = id;
            smoothedEnergy = target;
            prevSmoothedEnergy = target;
        } else {
            prevSmoothedEnergy = smoothedEnergy;
            if (target < smoothedEnergy - spec.maxEnergy * 0.5f) {
                smoothedEnergy = target;
            } else {
                smoothedEnergy += (target - smoothedEnergy) * 0.45f;
                if (Math.abs(target - smoothedEnergy) < 0.05f) smoothedEnergy = target;
            }
        }
    }
}
