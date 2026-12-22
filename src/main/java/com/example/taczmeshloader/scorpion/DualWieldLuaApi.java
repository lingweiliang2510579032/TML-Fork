package com.example.taczmeshloader.scorpion;

/**
 * Controlled Lua API surface mixed into TaCZ's ModernKineticGunScriptAPI for dual-control guns.
 * All mutating methods are strictly gated by {@code script_param.tml_dual_control.external_ammo_hooks.lua_ammo_api}.
 */
public interface DualWieldLuaApi {
    boolean tmlIsDualManaged();

    String tmlGetDualMode();

    int tmlGetDualAmmo(String side);

    int tmlGetDualCapacity(String side);

    boolean tmlIsDualReloading(String side);

    int tmlRefundDualAmmo(String target, int amount);

    double tmlGetDualRpmScale();

    double tmlGetDualReloadTimeScale();

    boolean tmlSetDualReloadTimeScale(double scale);

    boolean tmlAdvanceDualReload(long bonusMs);
}
