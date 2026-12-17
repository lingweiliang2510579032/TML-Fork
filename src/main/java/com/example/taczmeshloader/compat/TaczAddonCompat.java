package com.example.taczmeshloader.compat;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.FMLEnvironment;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Zero-hard-dependency soft compatibility bridge for TaCZ Addon ({@code taczaddon}).
 * Reads the {@code liberateAttachment} game rule on the server and its synced mirror
 * on the client without importing any client-only or {@code com.mafuyu404.*} classes.
 */
public final class TaczAddonCompat {

    public static final String MOD_ID = "taczaddon";

    private static final String CLIENT_CONFIG_CLASS = "com.mafuyu404.taczaddon.client.config.ClientSyncedConfig";
    private static final String CLIENT_CONFIG_METHOD = "liberateAttachment";

    private static final String SERVER_SERVICE_CLASS = "com.mafuyu404.taczaddon.refit.LiberateAttachmentService";
    private static final String SERVER_SERVICE_METHOD = "isEnabled";

    private static final String RULE_REGISTRY_CLASS = "com.mafuyu404.taczaddon.rule.RuleRegistry";
    private static final String RULE_FIELD_NAME = "LIBERATE_ATTACHMENT";

    private static volatile @Nullable Boolean testOverride = null;

    private static volatile boolean clientResolved = false;
    private static volatile @Nullable MethodHandle clientLiberateHandle = null;

    private static volatile boolean serverResolved = false;
    private static volatile @Nullable MethodHandle serverEnabledHandle = null;
    private static volatile @Nullable GameRules.Key<GameRules.BooleanValue> serverRuleKey = null;

    private TaczAddonCompat() {}

    public static void setTestOverride(@Nullable Boolean override) {
        testOverride = override;
    }

    public static boolean isLoaded() {
        try {
            ModList list = ModList.get();
            return list != null && list.isLoaded(MOD_ID);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isLiberateAttachmentClient() {
        Boolean override = testOverride;
        if (override != null) {
            return override;
        }
        try {
            if (FMLEnvironment.dist != Dist.CLIENT || !isLoaded()) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }
        return readClientConfigDirect();
    }

    public static boolean isLiberateAttachmentServer(@Nullable ServerPlayer player) {
        Boolean override = testOverride;
        if (override != null) {
            return override;
        }
        if (player == null || !isLoaded()) {
            return false;
        }
        return readServerStateDirect(player);
    }

    /** Direct reflection read for client synced config; guarded by {@link #isLiberateAttachmentClient()} in production. */
    static boolean readClientConfigDirect() {
        MethodHandle mh = resolveClientHandle();
        if (mh == null) {
            return false;
        }
        try {
            return (boolean) mh.invokeExact();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Direct reflection read for server state; guarded by {@link #isLiberateAttachmentServer(ServerPlayer)} in production. */
    static boolean readServerStateDirect(@Nullable ServerPlayer player) {
        if (player == null) {
            return false;
        }
        ensureServerResolved();
        MethodHandle mh = serverEnabledHandle;
        if (mh != null) {
            try {
                return (boolean) mh.invokeExact(player);
            } catch (Throwable ignored) {
                return false;
            }
        }
        GameRules.Key<GameRules.BooleanValue> key = serverRuleKey;
        if (key != null) {
            try {
                return player.level().getGameRules().getBoolean(key);
            } catch (Throwable ignored) {
                return false;
            }
        }
        return false;
    }

    /** Resolves {@code ClientSyncedConfig#liberateAttachment()} via reflection once. */
    @Nullable
    static MethodHandle resolveClientHandle() {
        if (!clientResolved) {
            synchronized (TaczAddonCompat.class) {
                if (!clientResolved) {
                    MethodHandle resolved = null;
                    try {
                        Class<?> cls = Class.forName(CLIENT_CONFIG_CLASS, false, TaczAddonCompat.class.getClassLoader());
                        resolved = MethodHandles.publicLookup().findStatic(
                                cls,
                                CLIENT_CONFIG_METHOD,
                                MethodType.methodType(boolean.class)
                        );
                    } catch (Throwable ignored) {
                        resolved = null;
                    }
                    clientLiberateHandle = resolved;
                    clientResolved = true;
                }
            }
        }
        return clientLiberateHandle;
    }

    /** Resolves server service method handle first, falling back to {@code RuleRegistry.LIBERATE_ATTACHMENT}. */
    static void ensureServerResolved() {
        if (!serverResolved) {
            synchronized (TaczAddonCompat.class) {
                if (!serverResolved) {
                    MethodHandle enabledMh = null;
                    GameRules.Key<GameRules.BooleanValue> ruleKey = null;
                    ClassLoader cl = TaczAddonCompat.class.getClassLoader();
                    try {
                        Class<?> svcCls = Class.forName(SERVER_SERVICE_CLASS, false, cl);
                        enabledMh = MethodHandles.publicLookup().findStatic(
                                svcCls,
                                SERVER_SERVICE_METHOD,
                                MethodType.methodType(boolean.class, ServerPlayer.class)
                        );
                    } catch (Throwable ignored) {
                        enabledMh = null;
                    }
                    if (enabledMh == null) {
                        ruleKey = resolveServerRuleKey();
                    }
                    serverEnabledHandle = enabledMh;
                    serverRuleKey = ruleKey;
                    serverResolved = true;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    @Nullable
    static GameRules.Key<GameRules.BooleanValue> resolveServerRuleKey() {
        try {
            Class<?> regCls = Class.forName(RULE_REGISTRY_CLASS, false, TaczAddonCompat.class.getClassLoader());
            Field field = regCls.getField(RULE_FIELD_NAME);
            Object val = field.get(null);
            if (val instanceof GameRules.Key<?>) {
                return (GameRules.Key<GameRules.BooleanValue>) val;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
