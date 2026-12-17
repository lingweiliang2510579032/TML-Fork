package com.example.taczmeshloader.client;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Principle-0 universal filter preventing GeckoLib's global resource reload scanner from parsing
 * TaCZ gunpack / TML Bedrock {@code geo/*.geo.json} and {@code animations/*.animation.json} files.
 *
 * <p>GeckoLib's {@code PolyMesh} deserializer fails on Bedrock triangle-mesh array layouts.
 * Detection uses pack provenance ({@code "tacz_resources"}, TaCZ package classes, or
 * {@code gunpack.meta.json} root descriptor) with zero hardcoded namespaces or pack IDs.</p>
 */
public final class GeckoLibResourceFilter {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TACZ_PACK_ID = "tacz_resources";
    private static final String TACZ_PACKAGE_PREFIX = "com.tacz.guns.";
    private static final String GUNPACK_META = "gunpack.meta.json";

    private GeckoLibResourceFilter() {}

    /**
     * Wraps a {@link ResourceManager} so any GeckoLib 4.x reload scanner skips TaCZ/TML
     * gunpack resources without depending on synthetic lambda method names.
     */
    @Nullable
    public static ResourceManager wrapResourceManager(@Nullable ResourceManager delegate) {
        if (delegate == null) {
            return null;
        }
        return new FilteringResourceManager(delegate);
    }

    /**
     * Filters TaCZ/gunpack resource entries from stacked resource listings.
     * Returns {@code raw} unchanged when nothing is skipped.
     */
    @Nullable
    public static Map<ResourceLocation, List<Resource>> filterTaczResourceStacks(
            @Nullable String type,
            @Nullable Map<ResourceLocation, List<Resource>> raw
    ) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        Map<PackResources, Boolean> packCache = new IdentityHashMap<>();
        int skipped = 0;
        for (List<Resource> stack : raw.values()) {
            if (stack == null) continue;
            for (Resource res : stack) {
                if (isTaczOrGunpackResource(res, packCache)) {
                    skipped++;
                }
            }
        }
        if (skipped == 0) {
            return raw;
        }
        Map<ResourceLocation, List<Resource>> filtered = new LinkedHashMap<>(raw.size());
        for (Map.Entry<ResourceLocation, List<Resource>> entry : raw.entrySet()) {
            List<Resource> stack = entry.getValue();
            if (stack == null || stack.isEmpty()) continue;
            List<Resource> kept = new ArrayList<>(stack.size());
            for (Resource res : stack) {
                if (!isTaczOrGunpackResource(res, packCache)) {
                    kept.add(res);
                }
            }
            if (!kept.isEmpty()) {
                filtered.put(entry.getKey(), kept);
            }
        }
        LOGGER.info("[TML GeckoLibCompat] Skipped {} stacked TaCZ/TML '{}' resource(s) from GeckoLib scan",
                skipped, type != null ? type : "unknown");
        return filtered;
    }

    private static final class FilteringResourceManager implements ResourceManager {
        private final ResourceManager delegate;

        FilteringResourceManager(ResourceManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public Set<String> getNamespaces() {
            return delegate.getNamespaces();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            return delegate.getResource(location);
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation location) {
            return delegate.getResourceStack(location);
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(String path, Predicate<ResourceLocation> filter) {
            return filterTaczResources(path, delegate.listResources(path, filter));
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(String path, Predicate<ResourceLocation> filter) {
            return filterTaczResourceStacks(path, delegate.listResourceStacks(path, filter));
        }

        @Override
        public Stream<PackResources> listPacks() {
            return delegate.listPacks();
        }
    }

    /**
     * Filters out resources originating from TaCZ gunpacks or packs carrying {@code gunpack.meta.json}.
     * Returns {@code raw} unchanged when nothing is skipped so callers incur zero copy overhead.
     */
    @Nullable
    public static Map<ResourceLocation, Resource> filterTaczResources(
            @Nullable String type,
            @Nullable Map<ResourceLocation, Resource> raw
    ) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        Map<PackResources, Boolean> packCache = new IdentityHashMap<>();
        int skipped = 0;
        for (Resource res : raw.values()) {
            if (isTaczOrGunpackResource(res, packCache)) {
                skipped++;
            }
        }
        if (skipped == 0) {
            return raw;
        }
        Map<ResourceLocation, Resource> filtered = new LinkedHashMap<>(Math.max(16, raw.size() - skipped));
        for (Map.Entry<ResourceLocation, Resource> entry : raw.entrySet()) {
            if (!isTaczOrGunpackResource(entry.getValue(), packCache)) {
                filtered.put(entry.getKey(), entry.getValue());
            }
        }
        LOGGER.info("[TML GeckoLibCompat] Skipped {} TaCZ/TML '{}' resource(s) from GeckoLib scan",
                skipped, type != null ? type : "unknown");
        return filtered;
    }

    /**
     * Checks whether a single {@link Resource} belongs to TaCZ's gunpack loader or a pack
     * declaring {@code gunpack.meta.json}, caching per {@link PackResources} identity.
     */
    public static boolean isTaczOrGunpackResource(
            @Nullable Resource res,
            Map<PackResources, Boolean> packCache
    ) {
        if (res == null) {
            return false;
        }
        if (TACZ_PACK_ID.equals(res.sourcePackId())) {
            return true;
        }
        PackResources source;
        try {
            source = res.source();
        } catch (Throwable ignored) {
            return false;
        }
        if (source == null) {
            return false;
        }
        Boolean cached = packCache.get(source);
        if (cached != null) {
            return cached;
        }
        boolean matched = TACZ_PACK_ID.equals(safePackId(source))
                || source.getClass().getName().startsWith(TACZ_PACKAGE_PREFIX)
                || safeHasRootResource(source, GUNPACK_META);
        packCache.put(source, matched);
        return matched;
    }

    @Nullable
    private static String safePackId(PackResources source) {
        try {
            return source.packId();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean safeHasRootResource(PackResources source, String rootEntry) {
        try {
            return source.getRootResource(rootEntry) != null;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
