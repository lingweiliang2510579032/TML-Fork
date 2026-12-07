package com.example.taczmeshloader.nzmrender.particle;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Immutable, CPU-only snapshot of vertices [x,y,z,u,v,nx,ny,nz] and triangle indices. */
public final class NativeParticleMesh {
    private static final int STRIDE = 8;
    private final float[] vertices;
    private final int[] triangles;
    private volatile ShatterLayout shatterLayout;

    private record QPos(int x, int y, int z) implements Comparable<QPos> {
        @Override
        public int compareTo(QPos o) {
            int cx = Integer.compare(x, o.x);
            if (cx != 0) return cx;
            int cy = Integer.compare(y, o.y);
            return cy != 0 ? cy : Integer.compare(z, o.z);
        }
    }

    private record QEdge(QPos a, QPos b) {
        static QEdge ordered(QPos p1, QPos p2) {
            return p1.compareTo(p2) <= 0 ? new QEdge(p1, p2) : new QEdge(p2, p1);
        }
    }

    private record ShatterPiece(int startTri, int triCount, float cx, float cy, float cz,
                                float rx, float ry, float radialNorm, float hash01,
                                float ax, float ay, float az) {}

    private record ShatterLayout(int[] orderedTriangles, ShatterPiece[] pieces, float[] vertexBevel) {}

    private NativeParticleMesh(float[] vertices, int[] triangles) {
        this.vertices = vertices;
        this.triangles = triangles;
    }

    /**
     * Decode once at the owner's resource boundary. No JSON or caller-owned arrays are retained.
     * Additional vertex components and face metadata after the first three indices are ignored.
     * Missing/non-array fields mean empty arrays, matching the original array helper.
     * Malformed rows/indices fail compilation; the owner decides its existing failure policy.
     * No schema, unit conversion, winding repair, finite-value filter or material policy is applied.
     */
    public static NativeParticleMesh compile(JsonObject mesh) {
        JsonArray sourceVertices = array(mesh, "vertices");
        JsonArray sourceTriangles = array(mesh, "triangles");
        float[] vertices = new float[Math.multiplyExact(sourceVertices.size(), STRIDE)];
        int[] triangles = new int[Math.multiplyExact(sourceTriangles.size(), 3)];
        for (int i = 0; i < sourceVertices.size(); i++) {
            JsonArray row = sourceVertices.get(i).getAsJsonArray();
            for (int j = 0; j < STRIDE; j++) {
                // Deliberately direct: getAsDouble() followed by a cast can double-round.
                vertices[i * STRIDE + j] = row.get(j).getAsFloat();
            }
        }
        for (int i = 0; i < sourceTriangles.size(); i++) {
            JsonArray face = sourceTriangles.get(i).getAsJsonArray();
            for (int j = 0; j < 3; j++) {
                int index = face.get(j).getAsInt();
                if (index < 0 || index >= sourceVertices.size()) {
                    throw new IllegalArgumentException("Triangle index outside vertex array: " + index);
                }
                triangles[i * 3 + j] = index;
            }
        }
        return new NativeParticleMesh(vertices, triangles);
    }

    public int shatterPieceCount() {
        return getOrBuildLayout().pieces.length;
    }

    public int shatterTriangleCount() {
        return getOrBuildLayout().orderedTriangles.length / 3;
    }

    /**
     * Groups triangles into solid 3D shards by shared quantized 3D edges rather than raw vertex
     * indices so split hard-bevel/UV seams remain attached to their parent 3D glass slab.
     */
    private ShatterLayout getOrBuildLayout() {
        ShatterLayout cached = shatterLayout;
        if (cached != null) return cached;
        int vertCount = vertices.length / STRIDE;
        int triCount = triangles.length / 3;
        if (vertCount == 0 || triCount == 0) {
            ShatterLayout empty = new ShatterLayout(triangles, new ShatterPiece[0], new float[vertCount]);
            shatterLayout = empty;
            return empty;
        }

        float[] vertexBevel = new float[vertCount];
        QPos[] qPos = new QPos[vertCount];
        for (int i = 0; i < vertCount; i++) {
            int off = i * STRIDE;
            qPos[i] = new QPos(
                    Math.round(vertices[off] * 10.0f),
                    Math.round(vertices[off + 1] * 10.0f),
                    Math.round(vertices[off + 2] * 10.0f)
            );
            vertexBevel[i] = clamp(1.0f - Math.abs(vertices[off + 7]));
        }

        int[] parent = new int[triCount];
        for (int fi = 0; fi < triCount; fi++) parent[fi] = fi;
        Map<QEdge, Integer> edgeOwner = new HashMap<>(triCount * 2);
        for (int fi = 0; fi < triCount; fi++) {
            int f = fi * 3;
            QPos p0 = qPos[triangles[f]];
            QPos p1 = qPos[triangles[f + 1]];
            QPos p2 = qPos[triangles[f + 2]];
            unionEdge(parent, edgeOwner, fi, QEdge.ordered(p0, p1));
            unionEdge(parent, edgeOwner, fi, QEdge.ordered(p1, p2));
            unionEdge(parent, edgeOwner, fi, QEdge.ordered(p2, p0));
        }

        Map<Integer, List<Integer>> grouped = new LinkedHashMap<>();
        for (int fi = 0; fi < triCount; fi++) {
            int root = findRoot(parent, fi);
            grouped.computeIfAbsent(root, k -> new ArrayList<>()).add(fi * 3);
        }

        float maxR = 1e-3f;
        float[][] centroids = new float[grouped.size()][3];
        int idx = 0;
        for (var entry : grouped.entrySet()) {
            double sx = 0, sy = 0, sz = 0;
            int n = 0;
            for (int f : entry.getValue()) {
                for (int k = 0; k < 3; k++) {
                    int off = triangles[f + k] * STRIDE;
                    sx += vertices[off];
                    sy += vertices[off + 1];
                    sz += vertices[off + 2];
                    n++;
                }
            }
            float cx = (float) (sx / n), cy = (float) (sy / n), cz = (float) (sz / n);
            centroids[idx++] = new float[]{cx, cy, cz};
            float r = (float) Math.hypot(cx, cy);
            if (r > maxR) maxR = r;
        }

        int[] reordered = new int[triangles.length];
        ShatterPiece[] built = new ShatterPiece[grouped.size()];
        int write = 0;
        idx = 0;
        for (var entry : grouped.entrySet()) {
            List<Integer> faces = entry.getValue();
            int startTri = write;
            for (int f : faces) {
                reordered[write++] = triangles[f];
                reordered[write++] = triangles[f + 1];
                reordered[write++] = triangles[f + 2];
            }
            float cx = centroids[idx][0], cy = centroids[idx][1], cz = centroids[idx][2];
            float dist = (float) Math.hypot(cx, cy);
            float rx = dist > 1e-3f ? cx / dist : (float) Math.cos(idx * 2.39996);
            float ry = dist > 1e-3f ? cy / dist : (float) Math.sin(idx * 2.39996);
            long h = (idx + 1L) * 0x9E3779B97F4A7C15L;
            h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
            h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
            h ^= (h >>> 31);
            float hash01 = ((h & 0xFFFFL) / 65535.0f);
            float ax = ((h >>> 16) & 0xFF) / 127.5f - 1.0f;
            float ay = ((h >>> 24) & 0xFF) / 127.5f - 1.0f;
            float az = ((h >>> 32) & 0xFF) / 127.5f - 1.0f;
            float alen = (float) Math.sqrt(ax * ax + ay * ay + az * az);
            if (alen < 1e-3f) { ax = 0.6f; ay = 0.8f; az = 0.0f; }
            else { ax /= alen; ay /= alen; az /= alen; }
            built[idx++] = new ShatterPiece(startTri, faces.size() * 3, cx, cy, cz, rx, ry, clamp(dist / maxR), hash01, ax, ay, az);
        }
        ShatterLayout layout = new ShatterLayout(reordered, built, vertexBevel);
        shatterLayout = layout;
        return layout;
    }

    private static void unionEdge(int[] parent, Map<QEdge, Integer> edgeOwner, int fi, QEdge edge) {
        Integer prev = edgeOwner.putIfAbsent(edge, fi);
        if (prev != null) {
            int ra = findRoot(parent, fi);
            int rb = findRoot(parent, prev);
            if (ra != rb) parent[rb] = ra;
        }
    }

    private static int findRoot(int[] parent, int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    /** Overload preserving original 17-parameter signature for non-refract callers. */
    public void drawShattered(Matrix4f transform, VertexConsumer out,
                              float normalizedAge, float lifetime,
                              float burstScale, float slowMoSpeed, float exitSpeed,
                              float cameraDrift, float spinRate,
                              float red, float green, float blue, float alpha,
                              int overlayLow, int overlayHigh, int lightLow, int lightHigh) {
        drawShattered(transform, out, normalizedAge, lifetime,
                burstScale, slowMoSpeed, exitSpeed, cameraDrift, spinRate,
                red, green, blue, alpha, overlayLow, overlayHigh, lightLow, lightHigh,
                1.0f, false);
    }

    /**
     * Draws connected 3D shard components with 3-phase bullet-time shatter kinematics,
     * optional glass thickness extrusion, back-to-front sorting, and refractive bevel packing.
     */
    public void drawShattered(Matrix4f transform, VertexConsumer out,
                              float normalizedAge, float lifetime,
                              float burstScale, float slowMoSpeed, float exitSpeed,
                              float cameraDrift, float spinRate,
                              float red, float green, float blue, float alpha,
                              int overlayLow, int overlayHigh, int lightLow, int lightHigh,
                              float thicknessScale, boolean screenRefract) {
        ShatterLayout layout = getOrBuildLayout();
        ShatterPiece[] pieces = layout.pieces;
        int[] ordered = layout.orderedTriangles;
        if (pieces.length == 0) return;

        float t = clamp(normalizedAge);
        float p1 = burstScale * (1.0f - (1.0f - Math.min(t / 0.13f, 1.0f)) * (1.0f - Math.min(t / 0.13f, 1.0f)));
        float p2 = t > 0.13f ? slowMoSpeed * (Math.min(t, 0.60f) - 0.13f) / 0.47f : 0.0f;
        float p3 = t > 0.60f ? exitSpeed * (float) Math.pow((t - 0.60f) / 0.40f, 2.05) : 0.0f;
        float totalProg = p1 + p2 + p3;
        float centerOpen = (float) Math.sin(Math.min(t / 0.18f, 1.0f) * (Math.PI * 0.5));
        float camPhase = t > 0.56f ? (float) Math.pow((t - 0.56f) / 0.44f, 1.95) : 0.0f;

        boolean hasNormalXform = Math.abs(transform.determinant3x3()) > 1e-12f;
        Matrix3f normalTransform = transform.normal(new Matrix3f());
        Vector3f normal = new Vector3f();
        Quaternionf qSpin = new Quaternionf();
        Vector3f localPos = new Vector3f();
        Vector3f viewCenter = new Vector3f();
        float[] triPosX = new float[3], triPosY = new float[3], triPosZ = new float[3];
        float[] triNormX = new float[3], triNormY = new float[3], triNormZ = new float[3];
        int[] triVert = new int[3];
        float baseR = clamp(red), baseG = clamp(green), baseB = clamp(blue), baseA = clamp(alpha);
        float thick = Math.max(0.25f, thicknessScale);

        int count = pieces.length;
        float[] pieceDx = new float[count];
        float[] pieceDy = new float[count];
        float[] pieceDz = new float[count];
        float[] pieceAngle = new float[count];
        float[] pieceViewZ = new float[count];
        Integer[] drawOrder = new Integer[count];
        for (int i = 0; i < count; i++) {
            ShatterPiece piece = pieces[i];
            float h = piece.hash01;
            float rn = piece.radialNorm;
            pieceAngle[i] = (totalProg * 1.45f + t * lifetime * spinRate * 0.24f) * (0.55f + 0.9f * h);
            float radialPush = totalProg * (24.0f + 58.0f * rn) * (0.82f + 0.36f * h) + centerOpen * (1.0f - rn) * 14.0f;
            pieceDx[i] = piece.rx * radialPush;
            pieceDy[i] = piece.ry * radialPush;
            pieceDz[i] = cameraDrift * (0.45f + 0.75f * rn) * camPhase + (h - 0.5f) * 8.0f * totalProg;
            if (screenRefract) {
                viewCenter.set(piece.cx + pieceDx[i], piece.cy + pieceDy[i], piece.cz + pieceDz[i]);
                transform.transformPosition(viewCenter);
                pieceViewZ[i] = viewCenter.z;
            }
            drawOrder[i] = i;
        }
        if (screenRefract && count > 1) {
            Arrays.sort(drawOrder, (a, b) -> Float.compare(pieceViewZ[a], pieceViewZ[b]));
        }

        for (int ordIdx = 0; ordIdx < count; ordIdx++) {
            int i = drawOrder[ordIdx];
            if (screenRefract && pieceViewZ[i] > -0.08f) continue;
            ShatterPiece piece = pieces[i];
            float h = piece.hash01;
            qSpin.fromAxisAngleRad(piece.ax, piece.ay, piece.az, pieceAngle[i]);
            float dx = pieceDx[i], dy = pieceDy[i], dz = pieceDz[i];

            normal.set(vertices[ordered[piece.startTri] * STRIDE + 5],
                    vertices[ordered[piece.startTri] * STRIDE + 6],
                    vertices[ordered[piece.startTri] * STRIDE + 7]);
            normal.rotate(qSpin);
            float glint = (float) Math.pow(Math.max(0.0f, Math.abs(normal.x * 0.42f + normal.y * 0.36f + normal.z * 0.83f)), 2.0);
            float tintMix = (screenRefract ? 0.28f : 0.42f) * glint;
            float pr, pg, pb;
            if (h < 0.42f) {
                pr = baseR * (1.0f - tintMix) + 1.00f * tintMix;
                pg = baseG * (1.0f - tintMix) + 0.42f * tintMix;
                pb = baseB * (1.0f - tintMix) + 0.70f * tintMix;
            } else if (h < 0.76f) {
                pr = baseR * (1.0f - tintMix) + 0.64f * tintMix;
                pg = baseG * (1.0f - tintMix) + 0.86f * tintMix;
                pb = baseB * (1.0f - tintMix) + 1.00f * tintMix;
            } else {
                pr = baseR * (1.0f - tintMix) + 1.00f * tintMix;
                pg = baseG * (1.0f - tintMix) + 0.92f * tintMix;
                pb = baseB * (1.0f - tintMix) + 0.98f * tintMix;
            }
            float cr = clamp(pr), cg = clamp(pg), cb = clamp(pb);
            int pOvHigh = screenRefract ? Math.round(h * 1000.0f) : overlayHigh;
            int pUv2Low = screenRefract ? Math.round(clamp(piece.rx * 0.5f + 0.5f) * 1000.0f) : lightLow;
            int pUv2High = screenRefract ? Math.round(clamp(piece.ry * 0.5f + 0.5f) * 1000.0f) : lightHigh;

            int endTri = piece.startTri + piece.triCount;
            for (int face = piece.startTri; face < endTri; face += 3) {
                for (int k = 0; k < 3; k++) {
                    int vIdx = ordered[face + k];
                    triVert[k] = vIdx;
                    int offset = vIdx * STRIDE;
                    localPos.set(
                            vertices[offset] - piece.cx,
                            vertices[offset + 1] - piece.cy,
                            (vertices[offset + 2] - piece.cz) * thick);
                    localPos.rotate(qSpin);
                    localPos.add(piece.cx + dx, piece.cy + dy, piece.cz + dz);
                    transform.transformPosition(localPos);
                    triPosX[k] = localPos.x;
                    triPosY[k] = localPos.y;
                    triPosZ[k] = localPos.z;

                    normal.set(vertices[offset + 5], vertices[offset + 6], vertices[offset + 7]);
                    normal.rotate(qSpin);
                    if (hasNormalXform) {
                        normal.mul(normalTransform);
                        if (normal.lengthSquared() > 0) normal.normalize();
                    } else {
                        normal.zero();
                    }
                    triNormX[k] = normal.x;
                    triNormY[k] = normal.y;
                    triNormZ[k] = normal.z;
                }
                if (screenRefract) {
                    float cx = (triPosX[0] + triPosX[1] + triPosX[2]) / 3.0f;
                    float cy = (triPosY[0] + triPosY[1] + triPosY[2]) / 3.0f;
                    float cz = (triPosZ[0] + triPosZ[1] + triPosZ[2]) / 3.0f;
                    float nx = (triNormX[0] + triNormX[1] + triNormX[2]) / 3.0f;
                    float ny = (triNormY[0] + triNormY[1] + triNormY[2]) / 3.0f;
                    float nz = (triNormZ[0] + triNormZ[1] + triNormZ[2]) / 3.0f;
                    float len = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
                    float nLenSq = nx * nx + ny * ny + nz * nz;
                    if (nLenSq > 1e-6f && len > 1e-5f) {
                        float facing = (nx * (-cx) + ny * (-cy) + nz * (-cz)) / (len * (float) Math.sqrt(nLenSq));
                        if (facing < -0.12f) continue;
                    }
                }
                for (int corner = 0; corner < 4; corner++) {
                    int k = Math.min(corner, 2);
                    int vIdx = triVert[k];
                    int offset = vIdx * STRIDE;
                    int ovLow = screenRefract ? Math.round(layout.vertexBevel[vIdx] * 1000.0f) : overlayLow;
                    out.vertex(triPosX[k], triPosY[k], triPosZ[k])
                        .color(cr, cg, cb, baseA).uv(vertices[offset + 3], vertices[offset + 4])
                        .overlayCoords(ovLow, pOvHigh).uv2(pUv2Low, pUv2High)
                        .normal(triNormX[k], triNormY[k], triNormZ[k]).endVertex();
                }
            }
        }
    }

    /**
     * The caller supplies its source-to-view transform and existing Consumer.
     * Preserves full Consumer dispatch, including decorators; no direct buffer/bulk path.
     * Scratch belongs to this call, so cached geometry can be shared across draws/owners.
     */
    public void draw(Matrix4f transform, VertexConsumer out,
                     float red, float green, float blue, float alpha,
                     int overlayLow, int overlayHigh, int lightLow, int lightHigh) {
        Matrix3f normalTransform = transform.normal(new Matrix3f());
        Vector3f normal = new Vector3f();
        float r = clamp(red), g = clamp(green), b = clamp(blue), a = clamp(alpha);
        for (int face = 0; face < triangles.length; face += 3) {
            for (int corner = 0; corner < 4; corner++) {
                int offset = triangles[face + Math.min(corner, 2)] * STRIDE;
                normal.set(vertices[offset + 5], vertices[offset + 6], vertices[offset + 7]);
                if (Math.abs(transform.determinant3x3()) > 1e-12f) {
                    normal.mul(normalTransform);
                    if (normal.lengthSquared() > 0) normal.normalize();
                } else {
                    normal.zero();
                }
                out.vertex(transform, vertices[offset], vertices[offset + 1], vertices[offset + 2])
                    .color(r, g, b, a).uv(vertices[offset + 3], vertices[offset + 4])
                    .overlayCoords(overlayLow, overlayHigh).uv2(lightLow, lightHigh)
                    .normal(normal.x, normal.y, normal.z).endVertex();
            }
        }
    }

    private static JsonArray array(JsonObject mesh, String key) {
        return mesh != null && mesh.has(key) && mesh.get(key).isJsonArray()
            ? mesh.getAsJsonArray(key) : new JsonArray();
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }
}
