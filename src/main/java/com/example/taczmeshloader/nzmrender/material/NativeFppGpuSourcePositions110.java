package com.example.taczmeshloader.nzmrender.material;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Isolated source-only candidate 110. No GL calls, renderer registration, or JVM validation.
 * Call once when constructing a NEW full-triangle GPU mesh, never per draw/frame.
 * data MUST be packed from complete trianglesByMaterial[slot], with the same reverse winding,
 * VBO vertex order and GpuRanges. This method cannot recover triangles omitted upstream.
 */
public final class NativeFppGpuSourcePositions110 {
    private static final int SOURCE_STRIDE = 44;
    private static final int TEXEL_BYTES = 16;

    private NativeFppGpuSourcePositions110() {}

    /**
     * One RGBA32F texel per flat emitted vertex. xyz copy raw Position words at 0/4/8;
     * w is exactly +1.0f and unused by the classification shader. Fresh, owned, native-order,
     * direct, read-only ByteBuffer: position=0, limit=vertexCount*16; no borrowed cursor changes.
     * Typed explicitly to NativeGpuMeshData; no Runtime.* name resolution or float conversion.
     */
    public static ByteBuffer pack(NativeGpuMeshData data) {
        if (data == null) throw new IllegalArgumentException("Null FPP source position data");
        int count = data.vertexCount();
        if (count <= 0 || count % 3 != 0 || count > Integer.MAX_VALUE / SOURCE_STRIDE
                || count > Integer.MAX_VALUE / TEXEL_BYTES) {
            throw new IllegalArgumentException("Invalid FPP flat triangle vertex count");
        }
        ByteBuffer source = data.vertices().order(ByteOrder.nativeOrder());
        if (!source.isDirect() || !source.isReadOnly() || source.position() != 0
                || source.limit() != count * SOURCE_STRIDE) {
            throw new IllegalArgumentException("Unexpected FPP source vertex layout");
        }
        ByteBuffer packed = ByteBuffer.allocateDirect(count * TEXEL_BYTES).order(ByteOrder.nativeOrder());
        for (int vertex = 0; vertex < count; vertex++) {
            int offset = vertex * SOURCE_STRIDE;
            packed.putInt(source.getInt(offset));
            packed.putInt(source.getInt(offset + 4));
            packed.putInt(source.getInt(offset + 8));
            packed.putInt(0x3f800000);
        }
        packed.flip();
        return packed.asReadOnlyBuffer().order(ByteOrder.nativeOrder());
    }
}
