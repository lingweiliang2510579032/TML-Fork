package com.example.taczmeshloader.network;

import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.gun.FireMode;
import com.tacz.guns.entity.shooter.ShooterDataHolder;
import net.minecraft.world.item.ItemStack;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

/** Opt-in gunpack contract. No gun names or persistent item tags. */
public final class SecondaryFirePolicy {
    public static final String SCOPE_KEY = "__tml_secondary_fire";
    private SecondaryFirePolicy() {}
    public static LuaValue parameters(ItemStack stack) {
        if (!(stack.getItem() instanceof IGun gun)) return LuaValue.NIL;
        return TimelessAPI.getCommonGunIndex(gun.getGunId(stack))
            .map(index -> (LuaValue)index.getScriptParam()).orElse(LuaValue.NIL);
    }
    public static boolean disableAds(ItemStack stack) {
        LuaValue p=parameters(stack);
        return p!=null && p.istable() && p.get("disable_ads").toboolean();
    }
    public static boolean hipAutoShoot(ItemStack stack) {
        LuaValue p=parameters(stack);
        return p!=null && p.istable() && p.get("hip_auto_shoot").toboolean();
    }
    /**
     * Opt-in seconds into the {@code draw} animation at which a {@code manual_action} gun's draw
     * bolt-pull chambers a round ({@code script_param.draw_bolt_feed_time}). Negative disables.
     */
    public static double drawBoltFeedTime(ItemStack stack) {
        LuaValue p=parameters(stack);
        if (p==null || !p.istable()) return -1.0;
        LuaValue v=p.get("draw_bolt_feed_time");
        if (!v.isnumber()) return -1.0;
        double seconds=v.todouble();
        return Double.isFinite(seconds) && seconds>=0.0 ? seconds : -1.0;
    }
    public static int count(ItemStack stack) {
        LuaValue p=parameters(stack);
        if (p==null || !p.istable() || !(stack.getItem() instanceof IGun gun)
            || gun.getFireMode(stack)!=FireMode.SEMI) return 0;
        return Math.max(0,Math.min(4,p.get("secondary_fire_count").optint(0)));
    }
    /** Preserve an existing script cache and restore even when validation/script throws. */
    public static void inServerScope(ShooterDataHolder holder, Runnable action) {
        LuaValue original=holder.scriptData;
        LuaValue cache=original!=null && original.istable() ? original : new LuaTable();
        LuaValue previous=cache.get(SCOPE_KEY);
        holder.scriptData=cache;
        cache.set(SCOPE_KEY,LuaValue.TRUE);
        try { action.run(); }
        finally { cache.set(SCOPE_KEY,previous); holder.scriptData=original; }
    }
}
