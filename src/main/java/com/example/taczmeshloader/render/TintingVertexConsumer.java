package com.example.taczmeshloader.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

/**
 * Reusable MC 1.21.1 {@link VertexConsumer} decorator applying per-bone RGBA tinting
 * without allocating per-frame wrappers.
 */
@OnlyIn(Dist.CLIENT)
public final class TintingVertexConsumer implements VertexConsumer {
    private VertexConsumer delegate;
    private float tr = 1f, tg = 1f, tb = 1f, ta = 1f;

    public TintingVertexConsumer reset(VertexConsumer delegate, float r, float g, float b, float a) {
        this.delegate = delegate;
        this.tr = Math.max(0f, Math.min(1f, r));
        this.tg = Math.max(0f, Math.min(1f, g));
        this.tb = Math.max(0f, Math.min(1f, b));
        this.ta = Math.max(0f, Math.min(1f, a));
        return this;
    }

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        delegate.addVertex(x, y, z);
        return this;
    }

    @Override
    public VertexConsumer setColor(int r, int g, int b, int a) {
        int nr = Math.min(255, Math.max(0, Math.round(r * tr)));
        int ng = Math.min(255, Math.max(0, Math.round(g * tg)));
        int nb = Math.min(255, Math.max(0, Math.round(b * tb)));
        int na = Math.min(255, Math.max(0, Math.round(a * ta)));
        delegate.setColor(nr, ng, nb, na);
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        delegate.setUv(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        delegate.setUv1(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        delegate.setUv2(u, v);
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        delegate.setNormal(x, y, z);
        return this;
    }
}
