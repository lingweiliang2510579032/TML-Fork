package com.example.taczmeshloader.nzmrender.material;

/** UE source/rest centimetres, before skinning/display transforms. ActorX callers must undo Y mirroring. */
public record SourceBounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
    public SourceBounds {
        if (!Float.isFinite(minX) || !Float.isFinite(minY) || !Float.isFinite(minZ)
                || !Float.isFinite(maxX) || !Float.isFinite(maxY) || !Float.isFinite(maxZ)
                || maxX < minX || maxY < minY || maxZ < minZ) {
            throw new IllegalArgumentException("Invalid NZM source bounds");
        }
    }
    public static SourceBounds of(float[][] restPositions) {
        if (restPositions.length == 0) throw new IllegalArgumentException("Empty NZM rest positions");
        float ax=Float.POSITIVE_INFINITY, ay=ax, az=ax, bx=-ax, by=-ax, bz=-ax;
        for (float[] p : restPositions) {
            if (p.length != 3) throw new IllegalArgumentException("Expected NZM source XYZ");
            ax=Math.min(ax,p[0]); ay=Math.min(ay,p[1]); az=Math.min(az,p[2]);
            bx=Math.max(bx,p[0]); by=Math.max(by,p[1]); bz=Math.max(bz,p[2]);
        }
        return new SourceBounds(ax,ay,az,bx,by,bz);
    }
    public float spanX() { return maxX-minX; }
    public float spanY() { return maxY-minY; }
    public float spanZ() { return maxZ-minZ; }
    public short encodeX(float x) { return encode(x,minX,maxX); }
    public short encodeY(float y) { return encode(y,minY,maxY); }
    public short encodeZ(float z) { return encode(z,minZ,maxZ); }
    public static short encode(float value, float min, float max) {
        if (!Float.isFinite(value) || value < min-1e-4f || value > max+1e-4f)
            throw new IllegalArgumentException("NZM rest coordinate outside source bounds");
        if (max == min) return 0;
        return (short)Math.round(Math.max(0d,Math.min(1d,((double)value-min)/(max-min)))*65535d);
    }
    public static float decode(short bits, float min, float max) {
        return min+(bits & 65535)/65535f*(max-min);
    }
}
