package com.example.taczmeshloader.charm;

import com.example.taczmeshloader.render.MeshyBuffers;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Client-side 3D extruded mesh renderer for Brainlayers perler bead artworks.
 *
 * <p>Generates face-culled flat vertex arrays cached in a bounded LRU map and renders them via
 * {@link RenderType#entityCutoutNoCull(ResourceLocation)} over a solid white texture with full
 * per-face normals, lightmap coordinates, and vertex colors so artworks remain fully compatible
 * with Oculus/Iris shaderpacks and incur zero per-frame allocations.</p>
 */
@OnlyIn(Dist.CLIENT)
public final class BrainlayersBeadClient {

    private static final ResourceLocation WHITE_TEX =
            ResourceLocation.tryBuild("taczmeshloader", "textures/fx/procedural_white.png");
    private static final int MAX_MESH_CACHE_ENTRIES = 32;
    private static final float TARGET_MAX_EXTENT = 0.16f;
    private static final float HALF_DEPTH_RATIO = 0.03125f; // matches Brainlayers BeadArtworkGeometry.HALF_DEPTH
    private static final float MIN_HALF_DEPTH = 0.0045f;
    private static final float RING_DROP = 0.016f;
    private static final int RING_COLOR_ARGB = 0xFFB8BEC7;

    private static final Map<MeshKey, BeadMesh> MESH_CACHE =
            Collections.synchronizedMap(new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<MeshKey, BeadMesh> eldest) {
                    return size() > MAX_MESH_CACHE_ENTRIES;
                }
            });

    private record MeshKey(int width, int height, int contentHash) {}

    /** Pre-baked quad list (4 vertices per quad). */
    public static final class BeadMesh {
        public final float[] positions; // length = quadCount * 12
        public final float[] normals;   // length = quadCount * 3 (1 normal per quad)
        public final int[] colors;      // length = quadCount (ARGB)
        public final int quadCount;

        BeadMesh(float[] positions, float[] normals, int[] colors, int quadCount) {
            this.positions = positions;
            this.normals = normals;
            this.colors = colors;
            this.quadCount = quadCount;
        }
    }

    private BrainlayersBeadClient() {}

    public static void clearCaches() {
        MESH_CACHE.clear();
    }

    public static void render(
            BrainlayersCharmCompat.BeadGrid grid,
            PoseStack poseStack,
            MultiBufferSource.BufferSource buffers,
            int light,
            int overlay
    ) {
        if (grid == null || poseStack == null || buffers == null || WHITE_TEX == null) {
            return;
        }
        BeadMesh mesh = getOrBuildMesh(grid);
        if (mesh.quadCount <= 0) {
            return;
        }
        RenderType rt = RenderType.entityCutoutNoCull(WHITE_TEX);
        VertexConsumer vc = buffers.getBuffer(rt);
        PoseStack.Pose pose = poseStack.last();
        Matrix4f mat = pose.pose();
        Matrix3f nrm = pose.normal();

        float[] pos = mesh.positions;
        float[] n = mesh.normals;
        int[] cols = mesh.colors;
        int count = mesh.quadCount;

        for (int q = 0; q < count; q++) {
            int argb = cols[q];
            int r = (argb >>> 16) & 0xFF;
            int g = (argb >>> 8) & 0xFF;
            int b = argb & 0xFF;
            int ni = q * 3;
            float nx = n[ni];
            float ny = n[ni + 1];
            float nz = n[ni + 2];
            int pi = q * 12;

            vc.vertex(mat, pos[pi], pos[pi + 1], pos[pi + 2])
                    .color(r, g, b, 255).uv(0.5f, 0.5f).overlayCoords(overlay).uv2(light).normal(nrm, nx, ny, nz).endVertex();
            vc.vertex(mat, pos[pi + 3], pos[pi + 4], pos[pi + 5])
                    .color(r, g, b, 255).uv(0.5f, 0.5f).overlayCoords(overlay).uv2(light).normal(nrm, nx, ny, nz).endVertex();
            vc.vertex(mat, pos[pi + 6], pos[pi + 7], pos[pi + 8])
                    .color(r, g, b, 255).uv(0.5f, 0.5f).overlayCoords(overlay).uv2(light).normal(nrm, nx, ny, nz).endVertex();
            vc.vertex(mat, pos[pi + 9], pos[pi + 10], pos[pi + 11])
                    .color(r, g, b, 255).uv(0.5f, 0.5f).overlayCoords(overlay).uv2(light).normal(nrm, nx, ny, nz).endVertex();
        }
        if (!MeshyBuffers.endOculusBatch(buffers)) {
            buffers.endBatch(rt);
        }
    }

    public static BeadMesh getOrBuildMesh(BrainlayersCharmCompat.BeadGrid grid) {
        MeshKey key = new MeshKey(grid.width(), grid.height(), grid.contentHash());
        BeadMesh cached = MESH_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        BeadMesh built = buildMesh(grid.width(), grid.height(), grid.argbPixels());
        MESH_CACHE.put(key, built);
        return built;
    }

    /**
     * Pure CPU face-culled 3D extrusion builder (safe to call from headless unit tests).
     * In TaCZ charm bone space, {@code +Y} points downward from the mount ring at {@code (0, 0, 0)}.
     */
    public static BeadMesh buildMesh(int width, int height, int[] argbPixels) {
        if (width <= 0 || height <= 0 || argbPixels == null || argbPixels.length != width * height) {
            return new BeadMesh(new float[0], new float[0], new int[0], 0);
        }
        int maxDim = Math.max(width, height);
        float cell = TARGET_MAX_EXTENT / maxDim;
        float halfW = (width * cell) * 0.5f;
        float halfZ = Math.max(MIN_HALF_DEPTH, TARGET_MAX_EXTENT * HALF_DEPTH_RATIO);

        // First pass: count exposed quads and find top-row midpoint for jump ring.
        int quadTotal = 0;
        int topMinX = width;
        int topMaxX = -1;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                if (!isOpaque(argbPixels, width, height, x, y)) continue;
                if (y == 0) {
                    if (x < topMinX) topMinX = x;
                    if (x > topMaxX) topMaxX = x;
                }
                quadTotal += 2; // front + back
                if (!isOpaque(argbPixels, width, height, x - 1, y)) quadTotal++;
                if (!isOpaque(argbPixels, width, height, x + 1, y)) quadTotal++;
                if (!isOpaque(argbPixels, width, height, x, y - 1)) quadTotal++;
                if (!isOpaque(argbPixels, width, height, x, y + 1)) quadTotal++;
            }
        }
        if (quadTotal == 0) {
            return new BeadMesh(new float[0], new float[0], new int[0], 0);
        }

        boolean addRing = topMaxX >= topMinX;
        if (addRing) {
            quadTotal += 18; // 3 thin struts (left, right, top bar) * 6 faces each
        }

        float[] pos = new float[quadTotal * 12];
        float[] nrm = new float[quadTotal * 3];
        int[] cols = new int[quadTotal];
        int[] cursor = {0};

        // Shift artwork horizontally so top-row anchor sits directly underneath (0, 0, 0).
        float ringCenterPx = addRing ? ((topMinX + topMaxX + 1) * 0.5f) : (width * 0.5f);
        float shiftX = (ringCenterPx - width * 0.5f) * cell;

        for (int y = 0; y < height; y++) {
            float y0 = RING_DROP + y * cell;
            float y1 = y0 + cell;
            for (int x = 0; x < width; x++) {
                int argb = argbPixels[y * width + x];
                if ((argb >>> 24) == 0) continue;

                // Looking at +Z face with +Y down: +X points left, so col 0 sits on +halfW side.
                float xHigh = halfW - x * cell + shiftX;
                float xLow = xHigh - cell;

                // Front (+Z)
                emitQuad(pos, nrm, cols, cursor, argb, 0f, 0f, 1f,
                        xLow, y0, halfZ, xHigh, y0, halfZ, xHigh, y1, halfZ, xLow, y1, halfZ);
                // Back (-Z)
                emitQuad(pos, nrm, cols, cursor, argb, 0f, 0f, -1f,
                        xHigh, y0, -halfZ, xLow, y0, -halfZ, xLow, y1, -halfZ, xHigh, y1, -halfZ);
                // Left edge in grid (x - 1 -> +X face)
                if (!isOpaque(argbPixels, width, height, x - 1, y)) {
                    emitQuad(pos, nrm, cols, cursor, argb, 1f, 0f, 0f,
                            xHigh, y0, halfZ, xHigh, y0, -halfZ, xHigh, y1, -halfZ, xHigh, y1, halfZ);
                }
                // Right edge in grid (x + 1 -> -X face)
                if (!isOpaque(argbPixels, width, height, x + 1, y)) {
                    emitQuad(pos, nrm, cols, cursor, argb, -1f, 0f, 0f,
                            xLow, y0, -halfZ, xLow, y0, halfZ, xLow, y1, halfZ, xLow, y1, -halfZ);
                }
                // Top edge in grid (y - 1 -> -Y face)
                if (!isOpaque(argbPixels, width, height, x, y - 1)) {
                    emitQuad(pos, nrm, cols, cursor, argb, 0f, -1f, 0f,
                            xLow, y0, -halfZ, xHigh, y0, -halfZ, xHigh, y0, halfZ, xLow, y0, halfZ);
                }
                // Bottom edge in grid (y + 1 -> +Y face)
                if (!isOpaque(argbPixels, width, height, x, y + 1)) {
                    emitQuad(pos, nrm, cols, cursor, argb, 0f, 1f, 0f,
                            xLow, y1, halfZ, xHigh, y1, halfZ, xHigh, y1, -halfZ, xLow, y1, -halfZ);
                }
            }
        }

        if (addRing) {
            float t = 0.0032f;
            float rw = 0.009f;
            float yTop = -0.003f;
            float yBot = RING_DROP + Math.min(cell * 0.5f, 0.004f);
            // Left post, right post, top cross-bar
            emitBox(pos, nrm, cols, cursor, RING_COLOR_ARGB, -rw, yTop, -t, -rw + t * 1.4f, yBot, t);
            emitBox(pos, nrm, cols, cursor, RING_COLOR_ARGB, rw - t * 1.4f, yTop, -t, rw, yBot, t);
            emitBox(pos, nrm, cols, cursor, RING_COLOR_ARGB, -rw, yTop, -t, rw, yTop + t * 1.4f, t);
        }

        return new BeadMesh(pos, nrm, cols, cursor[0]);
    }

    private static boolean isOpaque(int[] argb, int w, int h, int x, int y) {
        if (x < 0 || y < 0 || x >= w || y >= h) return false;
        return (argb[y * w + x] >>> 24) != 0;
    }

    private static void emitBox(
            float[] pos, float[] nrm, int[] cols, int[] cursor, int argb,
            float x0, float y0, float z0, float x1, float y1, float z1
    ) {
        emitQuad(pos, nrm, cols, cursor, argb, 0f, 0f, 1f, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1);
        emitQuad(pos, nrm, cols, cursor, argb, 0f, 0f, -1f, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0);
        emitQuad(pos, nrm, cols, cursor, argb, 1f, 0f, 0f, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1);
        emitQuad(pos, nrm, cols, cursor, argb, -1f, 0f, 0f, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0);
        emitQuad(pos, nrm, cols, cursor, argb, 0f, -1f, 0f, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1);
        emitQuad(pos, nrm, cols, cursor, argb, 0f, 1f, 0f, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0);
    }

    private static void emitQuad(
            float[] pos, float[] nrm, int[] cols, int[] cursor, int argb,
            float nx, float ny, float nz,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3
    ) {
        int q = cursor[0]++;
        int pi = q * 12;
        pos[pi] = x0;      pos[pi + 1] = y0;  pos[pi + 2] = z0;
        pos[pi + 3] = x1;  pos[pi + 4] = y1;  pos[pi + 5] = z1;
        pos[pi + 6] = x2;  pos[pi + 7] = y2;  pos[pi + 8] = z2;
        pos[pi + 9] = x3;  pos[pi + 10] = y3; pos[pi + 11] = z3;
        int ni = q * 3;
        nrm[ni] = nx;
        nrm[ni + 1] = ny;
        nrm[ni + 2] = nz;
        cols[q] = argb;
    }

    /** Utility returning whether an icon stack is safe to render via {@code GuiGraphics#renderItem}. */
    public static boolean isRenderableItem(@Nullable BrainlayersCharmCompat.BeadGrid grid) {
        return grid != null && grid.width() > 0 && grid.height() > 0;
    }
}
