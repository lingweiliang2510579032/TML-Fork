package com.example.taczmeshloader.client;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.fml.loading.FMLPaths;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Principle-0 data/structure-driven registry identifying namespaces and resources owned by
 * TML-Fork packs so third-party TaCZ cube packs and third-party vanilla-TML mesh packs are
 * isolated from TML-Fork's invasive preload, quality-scaling, and auto-upgrade pipelines.
 *
 * <p><b>Side safety:</b> Dual-side safe; must NOT reference {@code net.minecraft.client.*}
 * or {@code @OnlyIn(Dist.CLIENT)}.</p>
 */
public final class TmlPackOwnership {

    private static final Logger LOG = LogManager.getLogger("MeshyLoader");
    private static final Pattern VALID_NAMESPACE = Pattern.compile("^[a-z0-9_.-]+$");

    /**
     * Built-in and third-party mod namespaces that must NEVER be globally claimed as a TML-Fork
     * pack namespace (even if a pack places an individual file under them).
     */
    private static final Set<String> PROTECTED_NAMESPACES = Set.of(
            "minecraft",
            "realms",
            "forge",
            "tacz",
            "lrtactical",
            "oculus",
            "iris",
            "embeddium",
            "geckolib",
            "acceleratedrendering",
            "immediatelyfast",
            "modernfix",
            "entity_texture_features"
    );

    private static volatile Set<String> diskOwnedNamespaces = Collections.emptySet();
    private static volatile Set<String> resourceOwnedNamespaces = Collections.emptySet();
    private static final Set<String> RUNTIME_OWNED_NAMESPACES =
            java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Set<ResourceLocation> EXPLICIT_OWNED_RESOURCES =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static volatile boolean diskScanned = false;
    private static volatile String lastSummaryKey = "";

    private TmlPackOwnership() {}

    public static boolean isProtectedNamespace(@Nullable String ns) {
        return ns == null || ns.isBlank() || PROTECTED_NAMESPACES.contains(ns);
    }

    private static boolean isValidClaimableNamespace(@Nullable String ns) {
        return ns != null
                && !ns.isBlank()
                && !PROTECTED_NAMESPACES.contains(ns)
                && VALID_NAMESPACE.matcher(ns).matches();
    }

    /**
     * Scans {@code taczDir} via {@link TmlGunpackScanner} and atomically updates the set of
     * disk-verified TML-Fork namespaces.
     */
    public static void refreshFromDisk(@Nullable Path taczDir) {
        if (taczDir == null) {
            diskOwnedNamespaces = Collections.emptySet();
            diskScanned = true;
            return;
        }
        TmlGunpackScanner.DirectorySnapshot snapshot = TmlGunpackScanner.scanDirectory(taczDir);
        Set<String> owned = new LinkedHashSet<>();
        int verifiedPacks = 0;
        int isolatedPacks = 0;
        for (TmlGunpackScanner.PackSnapshot pack : snapshot.packsByName) {
            if (pack.isTmlForkPack) {
                verifiedPacks++;
                for (String ns : pack.assetNamespaces) {
                    if (isValidClaimableNamespace(ns)) {
                        owned.add(ns);
                    }
                }
                if (isValidClaimableNamespace(pack.metaNamespace)) {
                    owned.add(pack.metaNamespace);
                }
            } else {
                isolatedPacks++;
            }
        }
        Set<String> frozen = owned.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(owned);
        diskOwnedNamespaces = frozen;
        diskScanned = true;

        String summaryKey = verifiedPacks + "|" + frozen.size() + "|" + isolatedPacks + "|" + frozen;
        if (!summaryKey.equals(lastSummaryKey)) {
            lastSummaryKey = summaryKey;
            LOG.info("[TML Ownership] Verified {} TML-Fork pack(s) ({} namespace(s)); isolated {} non-TML-Fork pack(s)",
                    verifiedPacks, frozen.size(), isolatedPacks);
        }
    }

    /** Lazy one-shot disk scan using Forge's game directory when available. */
    public static void ensureDiskScanned() {
        if (diskScanned) return;
        synchronized (TmlPackOwnership.class) {
            if (diskScanned) return;
            Path taczDir = resolveDefaultTaczDirSafe();
            if (taczDir != null) {
                refreshFromDisk(taczDir);
            } else {
                diskScanned = true;
            }
        }
    }

    @Nullable
    public static Path resolveDefaultTaczDirSafe() {
        try {
            Path gameDir = FMLPaths.GAMEDIR.get();
            return gameDir == null ? null : gameDir.resolve("tacz");
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Replaces additional TML-Fork namespaces discovered via {@code ResourceManager}. */
    public static void replaceResourceOwnedNamespaces(@Nullable Set<String> namespaces) {
        if (namespaces == null || namespaces.isEmpty()) {
            resourceOwnedNamespaces = Collections.emptySet();
            return;
        }
        Set<String> filtered = new LinkedHashSet<>();
        for (String ns : namespaces) {
            if (isValidClaimableNamespace(ns)) {
                filtered.add(ns);
            }
        }
        resourceOwnedNamespaces = filtered.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(filtered);
    }

    /** Registers a non-protected namespace discovered at runtime via TML-Fork geo/rig features. */
    public static void registerRuntimeOwnedNamespace(@Nullable String ns) {
        if (isValidClaimableNamespace(ns)) {
            RUNTIME_OWNED_NAMESPACES.add(ns);
        }
    }

    /** Registers an individual resource location (e.g. from explicit {@code tml_texture_preload}). */
    public static void registerOwnedResource(@Nullable ResourceLocation loc) {
        if (loc == null) return;
        EXPLICIT_OWNED_RESOURCES.add(loc);
    }

    /** Resets all ownership state (intended exclusively for automated tests). */
    public static void clearForTests() {
        diskOwnedNamespaces = Collections.emptySet();
        resourceOwnedNamespaces = Collections.emptySet();
        RUNTIME_OWNED_NAMESPACES.clear();
        EXPLICIT_OWNED_RESOURCES.clear();
        diskScanned = false;
        lastSummaryKey = "";
    }

    /** Returns true only when {@code ns} is non-protected and verified as a TML-Fork namespace. */
    public static boolean isOwnedNamespace(@Nullable String ns) {
        if (isProtectedNamespace(ns)) return false;
        ensureDiskScanned();
        return diskOwnedNamespaces.contains(ns)
                || resourceOwnedNamespaces.contains(ns)
                || RUNTIME_OWNED_NAMESPACES.contains(ns);
    }

    /** Returns true when {@code loc} belongs to an owned TML-Fork namespace or explicit allowlist. */
    public static boolean isOwnedLocation(@Nullable ResourceLocation loc) {
        if (loc == null) return false;
        if (EXPLICIT_OWNED_RESOURCES.contains(loc)) return true;
        return isOwnedNamespace(loc.getNamespace());
    }

    /** Returns true only for textures owned by verified TML-Fork packs/preloads. */
    public static boolean isOwnedTexture(@Nullable ResourceLocation loc) {
        return isOwnedLocation(loc);
    }

    /** Snapshot of all currently owned namespaces (immutable copy). */
    public static Set<String> snapshotOwnedNamespaces() {
        ensureDiskScanned();
        Set<String> union = new LinkedHashSet<>(diskOwnedNamespaces);
        union.addAll(resourceOwnedNamespaces);
        union.addAll(RUNTIME_OWNED_NAMESPACES);
        return Collections.unmodifiableSet(union);
    }
}
