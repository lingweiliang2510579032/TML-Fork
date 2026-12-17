package com.example.taczmeshloader.util;

import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.ModLoadingException;
import net.minecraftforge.fml.ModLoadingStage;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.IModFile;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Detects co-installed upstream TacZ Mesh Loader (or duplicate TML-Fork) jars
 * and prompts the user with an explicit "2-choose-1" resolution message.
 */
public final class TmlUpstreamConflictDetector {

    public static final String TARGET_MOD_ID = "taczmeshloader";

    private static final Logger LOGGER = LogManager.getLogger("TML-Conflict");
    private static final int MAX_MODS_TOML_BYTES = 65536;

    private static final String[] TML_MARKER_CLASSES = {
            "com/example/taczmeshloader/TacZMeshLoaderMod.class",
            "com/example/taczmeshloader/tacz/TaczPolyMeshGunModel.class",
            "com/example/taczmeshloader/core/PolyMesh.class",
            "com/vel/tml/TacZMeshLoaderMod.class"
    };

    private static final String[] FORK_MARKER_CLASSES = {
            "com/example/taczmeshloader/client/TmlPackOwnership.class",
            "com/example/taczmeshloader/killfx/KillFxModule.class"
    };

    private static final Pattern MOD_ID_PATTERN =
            Pattern.compile("^\\s*modId\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern DISPLAY_NAME_PATTERN =
            Pattern.compile("^\\s*displayName\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^\\s*version\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern MODS_TABLE_HEADER =
            Pattern.compile("^\\[\\[\\s*mods\\s*\\]\\](?:\\s*#.*)?$");

    private static final AtomicBoolean EARLY_LOGGED = new AtomicBoolean(false);
    private static volatile ConflictReport cachedReport;

    private TmlUpstreamConflictDetector() {}

    public enum ConflictKind {
        UPSTREAM_ORIGINAL,
        DUPLICATE_FORK
    }

    public record ConflictEntry(
            ConflictKind kind,
            String sourceName,
            String modId,
            String displayName,
            String version
    ) {
        public String kindLabelZh() {
            return kind == ConflictKind.UPSTREAM_ORIGINAL
                    ? "原版 TacZ Mesh Loader（或同源分支文件）"
                    : "重复的 TML-Fork 文件";
        }
    }

    public record ConflictReport(List<ConflictEntry> entries) {
        public ConflictReport {
            entries = entries == null ? List.of() : List.copyOf(entries);
        }

        public boolean hasConflict() {
            return !entries.isEmpty();
        }

        public String formatLogBanner() {
            if (!hasConflict()) return "";
            StringBuilder sb = new StringBuilder();
            sb.append('\n');
            sb.append("================================================================================\n");
            sb.append("[TML-Fork 冲突检测] 检测到原版 TacZ Mesh Loader 或重复的 taczmeshloader 模组文件！\n");
            sb.append("[TML-Fork Conflict] Conflicting upstream TacZMeshLoader or duplicate jar detected!\n");
            sb.append("--------------------------------------------------------------------------------\n");
            for (ConflictEntry entry : entries) {
                sb.append(" - 冲突文件: ").append(nonEmpty(entry.sourceName(), "<unknown>"))
                        .append(" | modId=").append(nonEmpty(entry.modId(), "<unknown>"))
                        .append(" | 名称=").append(nonEmpty(entry.displayName(), "<unknown>"))
                        .append(" | 版本=").append(nonEmpty(entry.version(), "<unknown>"))
                        .append(" | 类型=").append(entry.kindLabelZh())
                        .append('\n');
            }
            sb.append("--------------------------------------------------------------------------------\n");
            sb.append("说明：TML-Fork 是基于原版 TacZ Mesh Loader 的非官方分支改版，保留并集成了原版基础模型加载功能。\n");
            sb.append("解决方法（两者无法同时安装，请按需二选一 / Both cannot coexist, please keep only ONE jar）：\n");
            sb.append("  1. 使用原版 TacZ Mesh Loader：移除 TML-Fork 文件，保留原版。\n");
            sb.append("  2. 使用 TML-Fork 分支版：移除原版或另一个冲突文件，保留 TML-Fork。\n");
            sb.append("================================================================================");
            return sb.toString();
        }

        /**
         * Formats a concise error screen message without {@code '}, {@code &#123;}, or {@code &#125;}
         * because Forge's {@code ForgeI18n.parseMessage} runs {@code java.text.MessageFormat} on it.
         */
        public String formatScreenMessage() {
            if (!hasConflict()) return "";
            StringBuilder files = new StringBuilder();
            for (int i = 0; i < entries.size(); i++) {
                ConflictEntry entry = entries.get(i);
                if (i > 0) files.append(", ");
                files.append(sanitizeForMessageFormat(nonEmpty(entry.sourceName(), "unknown.jar")));
                if (entry.version() != null && !entry.version().isEmpty()) {
                    files.append(" (v").append(sanitizeForMessageFormat(entry.version())).append(")");
                }
            }
            return "检测到 TML-Fork 与原版 TacZ Mesh Loader（或重复的 taczmeshloader 文件）同时存在：\n"
                    + "冲突文件：" + files + "\n"
                    + "说明：TML-Fork 是基于原版 TacZ Mesh Loader 的非官方分支改版，保留并集成了原版基础加载功能。\n"
                    + "两者无法同时安装，请按需二选一（仅保留其中一个 JAR）：\n"
                    + "1) 使用原版 TacZ Mesh Loader（移除 TML-Fork）\n"
                    + "2) 使用 TML-Fork 分支版（移除原版或另一个冲突文件）\n"
                    + "TML-Fork is an unofficial fork of TacZ Mesh Loader with base loader compatibility. Both cannot be installed together; please keep only one jar.";
        }
    }

    /**
     * Stateless pure-JDK scanner for a {@code mods} directory. Safe to call outside Forge.
     */
    public static ConflictReport scanDirectory(@Nullable Path modsDir, @Nullable Path selfJarPath) {
        if (modsDir == null || !Files.isDirectory(modsDir)) {
            return new ConflictReport(Collections.emptyList());
        }
        List<ConflictEntry> found = new ArrayList<>();
        try (Stream<Path> stream = Files.list(modsDir)) {
            List<Path> jars = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"))
                    .sorted((a, b) -> a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString()))
                    .toList();
            for (Path jarPath : jars) {
                if (isSamePath(jarPath, selfJarPath)) continue;
                try {
                    ConflictEntry entry = inspectJar(jarPath);
                    if (entry != null) {
                        found.add(entry);
                    }
                } catch (Throwable ignored) {
                    // Ignore unreadable or unrelated zip/jar archives.
                }
            }
        } catch (IOException ignored) {
            return new ConflictReport(Collections.emptyList());
        }
        return new ConflictReport(found);
    }

    @Nullable
    private static ConflictEntry inspectJar(Path jarPath) throws IOException {
        try (ZipFile zip = new ZipFile(jarPath.toFile(), StandardCharsets.UTF_8)) {
            boolean hasTmlClasses = false;
            for (String marker : TML_MARKER_CLASSES) {
                if (zip.getEntry(marker) != null) {
                    hasTmlClasses = true;
                    break;
                }
            }

            ModsTomlMeta meta = readModsTomlMeta(zip);
            boolean declaresSameModId = meta != null && TARGET_MOD_ID.equalsIgnoreCase(meta.modId);
            if (!hasTmlClasses && !declaresSameModId) {
                return null;
            }

            boolean isFork = false;
            for (String marker : FORK_MARKER_CLASSES) {
                if (zip.getEntry(marker) != null) {
                    isFork = true;
                    break;
                }
            }
            if (!isFork && meta != null && meta.displayName != null
                    && meta.displayName.toLowerCase(Locale.ROOT).contains("tml-fork")) {
                isFork = true;
            }

            return new ConflictEntry(
                    isFork ? ConflictKind.DUPLICATE_FORK : ConflictKind.UPSTREAM_ORIGINAL,
                    jarPath.getFileName().toString(),
                    meta != null ? meta.modId : "",
                    meta != null ? meta.displayName : "",
                    meta != null ? meta.version : ""
            );
        }
    }

    @Nullable
    private static ModsTomlMeta readModsTomlMeta(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry("META-INF/mods.toml");
        if (entry == null || entry.isDirectory()) return null;
        byte[] raw;
        try (InputStream in = zip.getInputStream(entry)) {
            raw = in.readNBytes(MAX_MODS_TOML_BYTES);
        }
        String text = new String(raw, StandardCharsets.UTF_8);
        return parseModsTomlSection(text);
    }

    private static ModsTomlMeta parseModsTomlSection(String text) {
        String modId = "";
        String displayName = "";
        String version = "";
        boolean inModsSection = false;
        boolean inTripleSingle = false;
        boolean inTripleDouble = false;

        String[] lines = text.split("\\R");
        for (String line : lines) {
            if (inTripleSingle) {
                if (line.contains("'''")) inTripleSingle = false;
                continue;
            }
            if (inTripleDouble) {
                if (line.contains("\"\"\"")) inTripleDouble = false;
                continue;
            }
            if (line.contains("'''") && countOccurrences(line, "'''") == 1) {
                inTripleSingle = true;
                continue;
            }
            if (line.contains("\"\"\"") && countOccurrences(line, "\"\"\"") == 1) {
                inTripleDouble = true;
                continue;
            }

            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;

            if (trimmed.startsWith("[")) {
                inModsSection = MODS_TABLE_HEADER.matcher(trimmed).matches();
                continue;
            }
            if (!inModsSection) continue;

            if (modId.isEmpty()) {
                Matcher m = MOD_ID_PATTERN.matcher(line);
                if (m.find()) modId = m.group(1).trim();
            }
            if (displayName.isEmpty()) {
                Matcher m = DISPLAY_NAME_PATTERN.matcher(line);
                if (m.find()) displayName = m.group(1).trim();
            }
            if (version.isEmpty()) {
                Matcher m = VERSION_PATTERN.matcher(line);
                if (m.find()) version = m.group(1).trim();
            }
        }
        return new ModsTomlMeta(modId, displayName, version);
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
    }

    private record ModsTomlMeta(String modId, String displayName, String version) {}

    public static ConflictReport detectRuntime() {
        ConflictReport existing = cachedReport;
        if (existing != null) return existing;
        ConflictReport computed = ForgeRuntime.detect();
        cachedReport = computed;
        return computed;
    }

    /** Called during Mixin config loading; logs an explicit 2-choose-1 banner without touching ModList. */
    public static void checkEarlyInMixinPlugin() {
        try {
            ConflictReport report = detectRuntime();
            if (report.hasConflict() && EARLY_LOGGED.compareAndSet(false, true)) {
                LOGGER.error(report.formatLogBanner());
            }
        } catch (Throwable ignored) {
            // Never break early bootstrap if FML state is unavailable.
        }
    }

    /** Called at the start of {@code TacZMeshLoaderMod} construction to log and abort cleanly on conflict. */
    public static void checkAndFailOnConstruct() {
        ConflictReport report = detectRuntime();
        if (!report.hasConflict()) return;
        LOGGER.error(report.formatLogBanner());
        ForgeRuntime.throwConstructConflict(report);
    }

    /**
     * Returns the current mod version string safely, or {@code fallback} outside Forge.
     */
    public static String getSelfVersionSafe(String fallback) {
        try {
            return ForgeRuntime.readSelfVersion(fallback);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    static boolean isSamePath(@Nullable Path a, @Nullable Path b) {
        if (a == null || b == null) return false;
        try {
            if (Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b)) {
                return true;
            }
        } catch (IOException ignored) {
        }
        String normA = a.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT);
        String normB = b.toAbsolutePath().normalize().toString().toLowerCase(Locale.ROOT);
        if (normA.equals(normB)) return true;
        Path nameA = a.getFileName();
        Path nameB = b.getFileName();
        return nameA != null && nameB != null
                && nameA.toString().equalsIgnoreCase(nameB.toString())
                && normA.equals(normB);
    }

    private static String nonEmpty(@Nullable String s, String fallback) {
        return (s == null || s.isEmpty()) ? fallback : s;
    }

    private static String sanitizeForMessageFormat(String input) {
        return input.replace('\'', ' ')
                .replace('{', '(')
                .replace('}', ')');
    }

    /**
     * Isolated Forge/FML runtime holder so pure-JDK callers (like offline tests of {@link #scanDirectory})
     * never load Forge classes.
     */
    private static final class ForgeRuntime {
        private ForgeRuntime() {}

        static ConflictReport detect() {
            Map<String, ConflictEntry> byName = new LinkedHashMap<>();
            Path selfPath = resolveSelfPath();

            try {
                LoadingModList loadingMods = LoadingModList.get();
                if (loadingMods != null) {
                    for (ModFileInfo info : loadingMods.getModFiles()) {
                        IModFile modFile = info != null ? info.getFile() : null;
                        if (modFile == null) continue;
                        if (isSamePath(modFile.getFilePath(), selfPath)) continue;

                        boolean hasTmlClasses = hasAnyResource(modFile, TML_MARKER_CLASSES);
                        IModInfo firstMod = info.getMods().isEmpty() ? null : info.getMods().get(0);
                        boolean declaresSameModId = info.getMods().stream()
                                .anyMatch(m -> TARGET_MOD_ID.equalsIgnoreCase(m.getModId()));

                        if (!hasTmlClasses && !declaresSameModId) continue;

                        String displayName = firstMod != null ? nonEmpty(firstMod.getDisplayName(), "") : "";
                        boolean isFork = hasAnyResource(modFile, FORK_MARKER_CLASSES)
                                || displayName.toLowerCase(Locale.ROOT).contains("tml-fork");

                        String fileName = modFile.getFileName();
                        if ((fileName == null || fileName.isEmpty()) && modFile.getFilePath() != null) {
                            fileName = modFile.getFilePath().getFileName().toString();
                        }
                        String key = nonEmpty(fileName, modFile.toString()).toLowerCase(Locale.ROOT);
                        byName.putIfAbsent(key, new ConflictEntry(
                                isFork ? ConflictKind.DUPLICATE_FORK : ConflictKind.UPSTREAM_ORIGINAL,
                                nonEmpty(fileName, "<unknown>"),
                                firstMod != null ? nonEmpty(firstMod.getModId(), "") : "",
                                displayName,
                                firstMod != null && firstMod.getVersion() != null
                                        ? firstMod.getVersion().toString() : ""
                        ));
                    }
                }
            } catch (Throwable ignored) {
                // LoadingModList unavailable or incomplete; fall back to disk scan below.
            }

            try {
                Path modsDir = FMLPaths.MODSDIR.get();
                ConflictReport diskReport = scanDirectory(modsDir, selfPath);
                for (ConflictEntry entry : diskReport.entries()) {
                    String key = nonEmpty(entry.sourceName(), "").toLowerCase(Locale.ROOT);
                    byName.putIfAbsent(key, entry);
                }
            } catch (Throwable ignored) {
            }

            return new ConflictReport(new ArrayList<>(byName.values()));
        }

        private static boolean hasAnyResource(IModFile modFile, String[] paths) {
            for (String p : paths) {
                try {
                    Path res = modFile.findResource(p);
                    if (res != null && Files.exists(res)) return true;
                } catch (Throwable ignored) {
                }
            }
            return false;
        }

        @Nullable
        private static Path resolveSelfPath() {
            try {
                LoadingModList loadingMods = LoadingModList.get();
                if (loadingMods != null) {
                    ModFileInfo selfFile = loadingMods.getModFileById(TARGET_MOD_ID);
                    if (selfFile != null && selfFile.getFile() != null) {
                        Path p = selfFile.getFile().getFilePath();
                        if (p != null) return p;
                    }
                }
            } catch (Throwable ignored) {
            }
            try {
                var cs = TmlUpstreamConflictDetector.class.getProtectionDomain().getCodeSource();
                URL loc = cs != null ? cs.getLocation() : null;
                if (loc != null && "file".equalsIgnoreCase(loc.getProtocol())) {
                    return Paths.get(URI.create(loc.toString()));
                }
            } catch (Throwable ignored) {
            }
            return null;
        }

        static void throwConstructConflict(ConflictReport report) {
            IModInfo selfInfo = null;
            try {
                var active = ModLoadingContext.get().getActiveContainer();
                if (active != null) selfInfo = active.getModInfo();
            } catch (Throwable ignored) {
            }
            throw new ModLoadingException(
                    selfInfo,
                    ModLoadingStage.CONSTRUCT,
                    report.formatScreenMessage(),
                    null
            );
        }

        static String readSelfVersion(String fallback) {
            var active = ModLoadingContext.get().getActiveContainer();
            if (active != null && active.getModInfo() != null && active.getModInfo().getVersion() != null) {
                return active.getModInfo().getVersion().toString();
            }
            return fallback;
        }
    }
}
