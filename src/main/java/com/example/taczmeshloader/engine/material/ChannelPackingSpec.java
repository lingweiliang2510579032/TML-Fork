package com.example.taczmeshloader.engine.material;

import java.util.Locale;

/**
 * Data-driven texture channel packing specification and pluggable dialect adapter interface
 * enabling multiple PBR authoring workflows (ORM, MRA, RAM, AO-M-R-E, packed XY normals) to share
 * a single runtime shader without title-specific branching.
 */
public final class ChannelPackingSpec {
    public enum Channel { R, G, B, A, NONE }

    public enum NormalEncoding { STANDARD_XYZ, PACKED_XY_RECONSTRUCT_Z, PACKED_AG_BC5 }

    /**
     * Pluggable adapter translating external material-pack parameter dialects into the canonical
     * TML-Fork PBR parameter map. Built-in profiles stay strictly generic and title-neutral.
     */
    public interface ShaderPackDialectAdapter {
        String id();
        ChannelPackingSpec defaultPacking();
        boolean prefersLinearHdrOutput();
    }

    public static final ShaderPackDialectAdapter DIALECT_GENERIC_PBR = new ShaderPackDialectAdapter() {
        @Override public String id() { return "generic_pbr"; }
        @Override public ChannelPackingSpec defaultPacking() { return ORM; }
        @Override public boolean prefersLinearHdrOutput() { return false; }
    };

    /** Standard Profile A: R=AO, G=Metallic, B=Roughness, A=Emission/Mask + packed XY normal. */
    public static final ShaderPackDialectAdapter DIALECT_PROFILE_A = new ShaderPackDialectAdapter() {
        @Override public String id() { return "profile_a"; }
        @Override public ChannelPackingSpec defaultPacking() { return AOMRE; }
        @Override public boolean prefersLinearHdrOutput() { return true; }
    };

    /** Reserved Profile B extension slot for future multi-channel metallic/subsurface packs. */
    public static final ShaderPackDialectAdapter DIALECT_PROFILE_B = new ShaderPackDialectAdapter() {
        @Override public String id() { return "profile_b"; }
        @Override public ChannelPackingSpec defaultPacking() { return MRA_PACKED; }
        @Override public boolean prefersLinearHdrOutput() { return true; }
    };

    public static final ChannelPackingSpec ORM = new ChannelPackingSpec(
            Channel.R, Channel.B, Channel.G, Channel.NONE, NormalEncoding.STANDARD_XYZ);
    public static final ChannelPackingSpec MRA_PACKED = new ChannelPackingSpec(
            Channel.B, Channel.R, Channel.G, Channel.A, NormalEncoding.PACKED_XY_RECONSTRUCT_Z);
    public static final ChannelPackingSpec RAM = new ChannelPackingSpec(
            Channel.B, Channel.G, Channel.R, Channel.NONE, NormalEncoding.STANDARD_XYZ);
    public static final ChannelPackingSpec AOMRE = new ChannelPackingSpec(
            Channel.R, Channel.G, Channel.B, Channel.A, NormalEncoding.PACKED_XY_RECONSTRUCT_Z);

    public final Channel ao;
    public final Channel metallic;
    public final Channel roughness;
    public final Channel extraMask;
    public final NormalEncoding normalEncoding;

    public ChannelPackingSpec(Channel ao, Channel metallic, Channel roughness,
                              Channel extraMask, NormalEncoding normalEncoding) {
        this.ao = ao;
        this.metallic = metallic;
        this.roughness = roughness;
        this.extraMask = extraMask;
        this.normalEncoding = normalEncoding;
    }

    public float[] toShaderChannelIndices(float emissiveMaskThreshold) {
        return new float[]{
                indexOf(this.ao),
                indexOf(this.metallic),
                indexOf(this.roughness),
                emissiveMaskThreshold
        };
    }

    public static int indexOf(Channel c) {
        return switch (c) {
            case R -> 0;
            case G -> 1;
            case B -> 2;
            case A -> 3;
            case NONE -> -1;
        };
    }

    public static ShaderPackDialectAdapter resolveDialect(String id) {
        if (id == null || id.isBlank()) return DIALECT_GENERIC_PBR;
        return switch (id.trim().toLowerCase(Locale.ROOT)) {
            case "profile_a" -> DIALECT_PROFILE_A;
            case "profile_b" -> DIALECT_PROFILE_B;
            default -> DIALECT_GENERIC_PBR;
        };
    }

    public static ChannelPackingSpec parsePacking(String name, ChannelPackingSpec fallback) {
        if (name == null || name.isBlank()) return fallback;
        return switch (name.trim().toUpperCase(Locale.ROOT)) {
            case "ORM" -> ORM;
            case "MRA", "MRA_PACKED" -> MRA_PACKED;
            case "RAM" -> RAM;
            case "AOMRE", "AO_M_R_E", "AMRE" -> AOMRE;
            default -> fallback;
        };
    }
}
