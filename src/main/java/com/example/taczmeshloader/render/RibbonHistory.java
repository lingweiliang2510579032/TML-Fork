package com.example.taczmeshloader.render;

/** Bounded world-space historical strip. No Minecraft/GL dependencies. */
public final class RibbonHistory {

    public enum UvMode {
        DISTANCE,
        LIFETIME,
        FRACTION
    }

    public record Options(UvMode uvMode, double uvTile, double uvScrollU,
                          double taperHead, double taperTail, boolean useTrailFraction) {
        public static final Options DEFAULT = new Options(UvMode.DISTANCE, 1.0, 0.0, 0.0, 0.0, false);

        public Options {
            if (uvMode == null) uvMode = UvMode.DISTANCE;
            if (!Double.isFinite(uvTile) || uvTile <= 0.0) uvTile = 1.0;
            if (!Double.isFinite(uvScrollU)) uvScrollU = 0.0;
            taperHead = Double.isFinite(taperHead) ? Math.max(0.0, Math.min(0.49, taperHead)) : 0.0;
            taperTail = Double.isFinite(taperTail) ? Math.max(0.0, Math.min(0.49, taperTail)) : 0.0;
        }
    }

    public record Config(double sourceUnit, double unitScalarUE, double spawnPerUnit,
                         double lifeSeconds, double widthUE, double tileDistanceUE,
                         double maxFrameDistanceUE, double tessellationStepUE, double tangentScalar,
                         int maxTessellation, boolean tangentDiffScale, int maxPoints, int maxSamplesPerStep,
                         int maxVertices, boolean spawnInitial, boolean killOnDeactivate) {
        public Config {
            if (!positive(sourceUnit) || !positive(unitScalarUE) || (spawnPerUnit != 1.0 && spawnPerUnit != 0.0)
                    || !positive(lifeSeconds) || !positive(widthUE) || !positive(tileDistanceUE)
                    || !Double.isFinite(maxFrameDistanceUE) || maxFrameDistanceUE < 0
                    || !positive(tessellationStepUE) || !Double.isFinite(tangentScalar) || tangentScalar < 0
                    || maxTessellation < 1 || maxTessellation > 64 || maxPoints < 2 || maxPoints > 4096 || maxSamplesPerStep < 1
                    || maxSamplesPerStep > maxPoints || maxVertices < 4 || maxVertices > 65536) {
                throw new IllegalArgumentException("Unsupported ribbon config; all units/options explicit, density=0(rate)/1(distance) only");
            }
        }
    }

    @FunctionalInterface
    public interface VertexSink {
        void vertex(double x, double y, double z, double u, double v, double normalizedAge);

        default void vertex(double x, double y, double z, double u, double v,
                            double normalizedAge, double trailFraction, double endFade) {
            vertex(x, y, z, u, v, normalizedAge);
        }

        default double widthScale(double normalizedAge) {
            return 1;
        }

        default double widthScale(double normalizedAge, double trailFraction, double endFade) {
            return widthScale(normalizedAge) * endFade;
        }

        default void point(int a, int b, double amount) {}
    }

    @FunctionalInterface
    public interface BirthSink {
        void born(int slot, double time);
    }

    private final BirthSink birthSink;
    private final Config cfg;
    private final Options options;
    private final double[] x, y, z, born, path, tx, ty, tz, ux, uy, uz;
    private final int[] spawnCount, gA, gB;
    private final double[] gMix;
    private final double[] gx, gy, gz, gu, ga, gpath, gsideX, gsideY, gsideZ;
    private int head, size;
    private boolean active = true, seeded;
    private double previousX, previousY, previousZ, previousTime, leftover, distanceUE;
    private double previousVX, previousVY, previousVZ;
    private long droppedSteps, evicted;

    public RibbonHistory(Config cfg) {
        this(cfg, null, Options.DEFAULT);
    }

    public RibbonHistory(Config cfg, BirthSink birthSink) {
        this(cfg, birthSink, Options.DEFAULT);
    }

    public RibbonHistory(Config cfg, BirthSink birthSink, Options options) {
        this.cfg = cfg;
        this.birthSink = birthSink;
        this.options = options == null ? Options.DEFAULT : options;
        x = new double[cfg.maxPoints];
        y = new double[cfg.maxPoints];
        z = new double[cfg.maxPoints];
        born = new double[cfg.maxPoints];
        path = new double[cfg.maxPoints];
        tx = new double[cfg.maxPoints];
        ty = new double[cfg.maxPoints];
        tz = new double[cfg.maxPoints];
        spawnCount = new int[cfg.maxPoints];
        ux = new double[cfg.maxPoints];
        uy = new double[cfg.maxPoints];
        uz = new double[cfg.maxPoints];
        int points = cfg.maxVertices / 4 + 1;
        gA = new int[points];
        gB = new int[points];
        gMix = new double[points];
        gx = new double[points];
        gy = new double[points];
        gz = new double[points];
        gu = new double[points];
        ga = new double[points];
        gpath = new double[points];
        gsideX = new double[points];
        gsideY = new double[points];
        gsideZ = new double[points];
    }

    private static boolean positive(double d) {
        return Double.isFinite(d) && d > 0;
    }

    public int size() { return size; }
    public long droppedSteps() { return droppedSteps; }
    public long evictedPoints() { return evicted; }
    public boolean active() { return active; }

    public void clear() {
        head = 0;
        size = 0;
        seeded = false;
        leftover = 0;
        distanceUE = 0;
    }

    public void stop() {
        active = false;
        if (cfg.killOnDeactivate) clear();
    }

    public void finish() { active = false; }

    public void resume() { active = true; }

    public void expire(double time) {
        while (size > 0 && time - born[head] >= cfg.lifeSeconds) {
            head = (head + 1) % x.length;
            size--;
        }
    }

    private void add(double px, double py, double pz, double time, double travel) {
        if (size == x.length) {
            head = (head + 1) % x.length;
            size--;
            evicted++;
        }
        int i = (head + size) % x.length;
        if (size > 0) {
            int prev = (head + size - 1) % x.length;
            double dx = px - x[prev], dy = py - y[prev], dz = pz - z[prev];
            travel = path[prev] + Math.sqrt(dx * dx + dy * dy + dz * dz) / cfg.sourceUnit;
        } else {
            travel = 0;
        }
        x[i] = px;
        y[i] = py;
        z[i] = pz;
        born[i] = time;
        path[i] = travel;
        spawnCount[i] = 1;
        if (birthSink != null) birthSink.born(i, time);
        size++;
    }

    /** Scheduled rate birth: stationary sources also produce points, bounded by the same ring. */
    public void append(double time, double px, double py, double pz) {
        if (!Double.isFinite(time) || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)) {
            throw new IllegalArgumentException("Non-finite ribbon birth");
        }
        if (!active) return;
        if (size > 0 && time < born[(head + size - 1) % x.length]) {
            throw new IllegalArgumentException("Ribbon births must be ordered");
        }
        expire(time);
        add(px, py, pz, time, 0);
    }

    /** Inputs are finite world positions. One sample per strictly increasing animation/frame time. */
    public void sample(double time, double px, double py, double pz) {
        if (cfg.spawnPerUnit == 0) throw new IllegalStateException("Rate ribbons require scheduled append");
        double dt = seeded ? time - previousTime : 0;
        sample(time, px, py, pz, dt > 0 ? (px - previousX) / dt : 0, dt > 0 ? (py - previousY) / dt : 0, dt > 0 ? (pz - previousZ) / dt : 0);
    }

    /** Caller may supply authoritative source world velocity instead of finite-difference sensor. */
    public void sample(double time, double px, double py, double pz, double vx, double vy, double vz) {
        if (!Double.isFinite(time) || !Double.isFinite(px) || !Double.isFinite(py) || !Double.isFinite(pz)
                || !Double.isFinite(vx) || !Double.isFinite(vy) || !Double.isFinite(vz)) {
            throw new IllegalArgumentException("Non-finite ribbon source");
        }
        expire(time);
        if (!active) return;
        if (seeded && time < previousTime) clear();
        if (!seeded) {
            previousX = px;
            previousY = py;
            previousZ = pz;
            previousTime = time;
            seeded = true;
            previousVX = vx;
            previousVY = vy;
            previousVZ = vz;
            if (cfg.spawnInitial && size == 0) {
                add(px, py, pz, time, 0);
            }
            return;
        }
        if (time == previousTime) return;
        double dx = px - previousX, dy = py - previousY, dz = pz - previousZ;
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz) / cfg.sourceUnit;
        double total = distance + leftover;
        double count = Math.floor(total / cfg.unitScalarUE);
        if (cfg.spawnInitial && size == 0 && distance > 0 && count < 1) count = 1;
        if (!Double.isFinite(distance) || (cfg.maxFrameDistanceUE > 0 && distance > cfg.maxFrameDistanceUE)) {
            // Teleport guard: clear discontinuous trail cleanly.
            clear();
            droppedSteps++;
            seeded = true;
        } else if (distance > 0 && count >= 1) {
            // Smoothly Hermite-subdivide inter-frame distance spikes instead of discarding the ribbon.
            int n = (int) Math.min(cfg.maxSamplesPerStep, count);
            double dt = time - previousTime;
            for (int j = 0; j < n; j++) {
                double f = (double) (j + 1) / n;
                add(hermite(previousX, previousVX * dt, px, vx * dt, f),
                        hermite(previousY, previousVY * dt, py, vy * dt, f),
                        hermite(previousZ, previousVZ * dt, pz, vz * dt, f), previousTime + dt * f, 0);
                spawnCount[(head + size - 1) % x.length] = n;
            }
            leftover = count > cfg.maxSamplesPerStep ? 0.0 : Math.max(0, total - n * cfg.unitScalarUE);
            distanceUE += distance;
        }
        previousX = px;
        previousY = py;
        previousZ = pz;
        previousTime = time;
        previousVX = vx;
        previousVY = vy;
        previousVZ = vz;
        expire(time);
    }

    public int capacity() { return x.length; }
    public double lifeSeconds() { return cfg.lifeSeconds; }

    private void tangents() {
        for (int k = 0; k < size; k++) {
            int i = (head + k) % x.length;
            int a = (head + Math.max(0, k - 1)) % x.length;
            int b = (head + Math.min(size - 1, k + 1)) % x.length;
            double span = born[b] - born[a];
            if (span == 0) span = 0.0032;
            double own = k == 0 ? born[b] - born[i] : born[i] - born[a];
            double scale = own / Math.abs(span) / Math.max(1, spawnCount[i]);
            tx[i] = (x[b] - x[a]) * scale;
            ty[i] = (y[b] - y[a]) * scale;
            tz[i] = (z[b] - z[a]) * scale;
        }
    }

    public static int tessellation(double distanceUE, double dot, double step, double scalar, boolean scale, int limit) {
        double check = (Math.max(-1, Math.min(1, dot)) - 1) * -0.5;
        double dist = distanceUE / step;
        if (scale && check < 0.5) dist *= 2 * Math.max(0, Math.min(0.5, check));
        return Math.max(1, Math.min(limit, (int) dist + (int) (check * scalar)));
    }

    public static double hermite(double p0, double t0, double p1, double t1, double t) {
        double t2 = t * t, t3 = t2 * t;
        return (2 * t3 - 3 * t2 + 1) * p0 + (t3 - 2 * t2 + t) * t0 + (-2 * t3 + 3 * t2) * p1 + (t3 - t2) * t1;
    }

    /** True connected Hermite strip, camera-relative output; bounded scratch allocated once. */
    public int emit(double time, double camX, double camY, double camZ,
                    double fallbackSideX, double fallbackSideY, double fallbackSideZ,
                    int vertexBudget, VertexSink sink) {
        expire(time);
        int budget = Math.min(vertexBudget, cfg.maxVertices);
        if (size < 2 || budget < 4) return 0;
        tangents();

        double prevUx = fallbackSideX, prevUy = fallbackSideY, prevUz = fallbackSideZ;
        boolean hasPrevSide = false;
        for (int k = 0; k < size; k++) {
            int i = (head + k) % x.length;
            double tl = Math.sqrt(tx[i] * tx[i] + ty[i] * ty[i] + tz[i] * tz[i]);
            double vx = x[i] - camX, vy = y[i] - camY, vz = z[i] - camZ;
            double vl = Math.sqrt(vx * vx + vy * vy + vz * vz);
            double scale = tl * vl;
            if (scale > 1e-24) {
                ux[i] = (ty[i] * vz - tz[i] * vy) / scale;
                uy[i] = (tz[i] * vx - tx[i] * vz) / scale;
                uz[i] = (tx[i] * vy - ty[i] * vx) / scale;
            } else {
                ux[i] = uy[i] = uz[i] = 0;
            }
            if (ux[i] * ux[i] + uy[i] * uy[i] + uz[i] * uz[i] < 1e-12) {
                ux[i] = prevUx;
                uy[i] = prevUy;
                uz[i] = prevUz;
            } else if (hasPrevSide && ux[i] * prevUx + uy[i] * prevUy + uz[i] * prevUz < -0.95) {
                // Keep side orientation consistent if tangent momentarily folds near view axis.
                ux[i] = -ux[i];
                uy[i] = -uy[i];
                uz[i] = -uz[i];
            }
            prevUx = ux[i];
            prevUy = uy[i];
            prevUz = uz[i];
            hasPrevSide = true;
        }

        int points = 0, limit = Math.min(gx.length, budget / 4 + 1);
        for (int k = 0; k < size - 1 && points < limit; k++) {
            int a = (head + k) % x.length, b = (head + k + 1) % x.length;
            double al = Math.sqrt(tx[a] * tx[a] + ty[a] * ty[a] + tz[a] * tz[a]);
            double bl = Math.sqrt(tx[b] * tx[b] + ty[b] * ty[b] + tz[b] * tz[b]);
            double dot = al * bl > 1e-24 ? (tx[a] * tx[b] + ty[a] * ty[b] + tz[a] * tz[b]) / (al * bl) : 1;
            double dx = x[b] - x[a], dy = y[b] - y[a], dz = z[b] - z[a];
            double segLenUE = Math.sqrt(dx * dx + dy * dy + dz * dz) / cfg.sourceUnit;
            int n = tessellation(segLenUE, dot, cfg.tessellationStepUE,
                    cfg.tangentScalar, cfg.tangentDiffScale, cfg.maxTessellation);
            for (int j = k == 0 ? 0 : 1; j <= n && points < limit; j++) {
                double t = (double) j / n;
                gA[points] = a;
                gB[points] = b;
                gMix[points] = t;
                gx[points] = hermite(x[a], tx[a], x[b], tx[b], t) - camX;
                gy[points] = hermite(y[a], ty[a], y[b], ty[b], t) - camY;
                gz[points] = hermite(z[a], tz[a], z[b], tz[b], t) - camZ;
                gpath[points] = path[a] + (path[b] - path[a]) * t;
                ga[points] = Math.max(0, Math.min(1, (time - (born[a] + (born[b] - born[a]) * t)) / cfg.lifeSeconds));
                gsideX[points] = ux[a] + (ux[b] - ux[a]) * t;
                gsideY[points] = uy[a] + (uy[b] - uy[a]) * t;
                gsideZ[points] = uz[a] + (uz[b] - uz[a]) * t;
                points++;
            }
        }
        if (points < 2) return 0;

        for (int k = 0; k < points; k++) {
            double trailFraction = 1.0 - (double) k / (points - 1); // 0 at newest head, 1 at oldest tail
            double uCoord = switch (options.uvMode) {
                case DISTANCE -> gpath[k] / cfg.tileDistanceUE * options.uvTile + time * options.uvScrollU;
                case LIFETIME -> ga[k] * options.uvTile + time * options.uvScrollU;
                case FRACTION -> trailFraction * options.uvTile + time * options.uvScrollU;
            };
            gu[k] = uCoord;
        }

        int emitted = 0;
        for (int k = 1; k < points; k++) {
            if ((gsideX[k] == 0 && gsideY[k] == 0 && gsideZ[k] == 0)
                    || (gsideX[k - 1] == 0 && gsideY[k - 1] == 0 && gsideZ[k - 1] == 0)) continue;
            double fracPrev = 1.0 - (double) (k - 1) / (points - 1);
            double fracCur = 1.0 - (double) k / (points - 1);
            double fadePrev = endpointFade(fracPrev);
            double fadeCur = endpointFade(fracCur);
            edge(k - 1, -1, 0, fracPrev, fadePrev, sink);
            edge(k - 1, 1, 1, fracPrev, fadePrev, sink);
            edge(k, 1, 1, fracCur, fadeCur, sink);
            edge(k, -1, 0, fracCur, fadeCur, sink);
            emitted += 4;
        }
        return emitted;
    }

    private double endpointFade(double trailFraction) {
        double fade = 1.0;
        if (options.taperHead > 1e-6 && trailFraction < options.taperHead) {
            fade *= Math.max(0.0, Math.min(1.0, trailFraction / options.taperHead));
        }
        double fromTail = 1.0 - trailFraction;
        if (options.taperTail > 1e-6 && fromTail < options.taperTail) {
            fade *= Math.max(0.0, Math.min(1.0, fromTail / options.taperTail));
        }
        return fade;
    }

    private void edge(int k, int sign, int v, double trailFraction, double endFade, VertexSink sink) {
        sink.point(gA[k], gB[k], gMix[k]);
        double curveT = options.useTrailFraction ? trailFraction : ga[k];
        double w = cfg.widthUE * cfg.sourceUnit * sign * sink.widthScale(curveT, trailFraction, endFade);
        sink.vertex(gx[k] + gsideX[k] * w, gy[k] + gsideY[k] * w, gz[k] + gsideZ[k] * w,
                gu[k], v, curveT, trailFraction, endFade);
    }
}
