package com.example.taczmeshloader.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * TML のクライアント設定（config/taczmeshloader-client.properties）。
 *
 * <p>Forge 1.20.1 版は Forge の設定機能（toml）を使うが、このプラットフォームでは
 * 追加の前提 MOD を増やさないよう、シンプルな properties 形式のファイルを自前で読む。
 * ゲームを起動したままファイルを書き換えて保存すると、1 秒以内に自動で読み直す。</p>
 */
public final class TmlClientConfig {

    /** Accelerated Rendering（AR）使用時のメッシュの描き方 */
    public enum ArMode {
        /** メッシュの形を AR に保存して描く（最も軽い） */
        MESH,
        /** メッシュ銃では AR を止める（以前の方式） */
        OFF
    }

    private static final Logger LOGGER = LogManager.getLogger("TacZMeshLoader");
    private static final Path FILE = Paths.get("config", "taczmeshloader-client.properties");

    // ---- 標準値（Forge 1.20.1 版と同じ。シェーダー使用時も AR で描き、メッシュの影は描かない） ----
    private static volatile ArMode arMode = ArMode.MESH;
    private static volatile ArMode arModeWithShaders = ArMode.MESH;
    private static volatile boolean arForScopes = false;
    private static volatile boolean renderMeshShadows = false;
    private static volatile boolean debugStats = true;
    private static volatile boolean starflowEnabled = true;
    private static volatile float knifeMarkDurationSeconds = 12.0f;
    private static volatile boolean aimCycleZoom = false;

    private static long lastCheck = 0L;
    private static long lastModified = Long.MIN_VALUE;

    private static ArMode lastLogged = null;
    private static Boolean lastShader = null;

    private TmlClientConfig() {}

    /** 1 秒に 1 回だけ、ファイルが変わっていたら読み直す（描画スレッドから呼ばれる） */
    private static void refresh() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 1000L) return;
        lastCheck = now;
        try {
            if (!Files.exists(FILE)) {
                writeDefaults();
            }
            long modified = Files.getLastModifiedTime(FILE).toMillis();
            if (modified == lastModified) return;
            lastModified = modified;

            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
                p.load(r);
            }
            arMode = parseMode(p.getProperty("arMode"), ArMode.MESH);
            arModeWithShaders = parseMode(p.getProperty("arModeWithShaders"), ArMode.MESH);
            arForScopes = parseBool(p.getProperty("arForScopes"), false);
            renderMeshShadows = parseBool(p.getProperty("renderMeshShadows"), false);
            debugStats = parseBool(p.getProperty("debugStats"), true);
            starflowEnabled = parseBool(p.getProperty("starflowEnabled"), true);
            knifeMarkDurationSeconds = parseFloat(p.getProperty("knifeMarkDurationSeconds"), 12.0f, 0.0f, 60.0f);
            aimCycleZoom = parseBool(p.getProperty("aimCycleZoom"), false);
            LOGGER.info("[TacZMeshLoader] Config loaded: arMode={} arModeWithShaders={} arForScopes={} renderMeshShadows={} debugStats={} starflowEnabled={} knifeMarkDurationSeconds={} aimCycleZoom={}",
                    arMode, arModeWithShaders, arForScopes, renderMeshShadows, debugStats, starflowEnabled, knifeMarkDurationSeconds, aimCycleZoom);
        } catch (Throwable t) {
            LOGGER.warn("[TacZMeshLoader] Failed to read {}: {}", FILE, t.toString());
        }
    }

    private static void writeDefaults() throws Exception {
        Files.createDirectories(FILE.getParent());
        String text = String.join("\n",
                "# TacZ Mesh Loader client settings. Changes are applied while the game is running.",
                "#",
                "# How mesh guns are drawn when Accelerated Rendering is installed (no shader pack).",
                "# MESH = cache the mesh in AR (fastest), OFF = do not use AR for mesh guns (old behavior).",
                "arMode=MESH",
                "# Same as arMode, but used while a shader pack is active.",
                "# MESH is safe as long as renderMeshShadows is false (mesh shadows can draw broken black spikes).",
                "arModeWithShaders=MESH",
                "# Also use AR for scopes and sights in first person (false = old stencil path; the gun itself still uses AR).",
                "arForScopes=false",
                "# Whether mesh parts cast shadows while a shader pack is active.",
                "renderMeshShadows=false",
                "# Write rendering statistics of mesh guns to latest.log every 5 seconds.",
                "debugStats=true",
                "# Render scrolling starflow overlays on supported weapon/scope skins.",
                "starflowEnabled=true",
                "# Lifetime (seconds) of melee impact marks on world surfaces (0 = disabled).",
                "knifeMarkDurationSeconds=12.0",
                "# Cycle scope zoom on aim key in toggle-aim mode.",
                "aimCycleZoom=false",
                "");
        try (Writer w = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8)) {
            w.write(text);
        }
    }

    private static ArMode parseMode(String v, ArMode def) {
        if (v == null) return def;
        try {
            return ArMode.valueOf(v.trim().replace("\"", "").toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return def;
        }
    }

    private static boolean parseBool(String v, boolean def) {
        if (v == null) return def;
        String s = v.trim().replace("\"", "").toLowerCase(java.util.Locale.ROOT);
        if (s.equals("true")) return true;
        if (s.equals("false")) return false;
        return def;
    }

    private static float parseFloat(String v, float def, float min, float max) {
        if (v == null) return def;
        try {
            float f = Float.parseFloat(v.trim().replace("\"", ""));
            if (!Float.isFinite(f)) return def;
            return Math.max(min, Math.min(max, f));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static boolean starflowEnabled() {
        refresh();
        return starflowEnabled;
    }

    public static float knifeMarkDurationSeconds() {
        refresh();
        return knifeMarkDurationSeconds;
    }

    public static boolean aimCycleZoomEnabled() {
        refresh();
        return aimCycleZoom;
    }

    /** シェーダーの影の描画中で、かつメッシュの影を描かない設定なら true */
    public static boolean skipMeshInThisShadowPass() {
        refresh();
        if (renderMeshShadows) return false;
        return com.example.taczmeshloader.render.RenderStats.pass() == 1;
    }

    /** 一人称のスコープ・サイトも AR で描くか */
    public static boolean arForScopes() {
        refresh();
        return arForScopes;
    }

    /** 計測ログを出すか */
    public static boolean debugStats() {
        refresh();
        return debugStats;
    }

    /** 今の状況（シェーダーの有無）に応じた AR の描き方 */
    public static ArMode currentArMode() {
        refresh();
        boolean shader;
        try {
            shader = com.tacz.guns.compat.iris.IrisCompat.isUsingRenderPack();
        } catch (Throwable t) {
            shader = false;
        }
        ArMode mode = shader ? arModeWithShaders : arMode;
        if (mode != lastLogged || lastShader == null || lastShader != shader) {
            lastLogged = mode;
            lastShader = shader;
            LOGGER.info("[TacZMeshLoader] AR mode = {} (shader pack active = {})", mode, shader);
        }
        return mode;
    }
}
