package com.example.taczmeshloader.util;

/**
 * Central debug and telemetry switches.
 *
 * <ul>
 *   <li>{@code -Dtml.debug=true}: enables verbose diagnostic tracing ({@code [SkinDbg]}, {@code [FxDbg]}, etc.). Default {@code false}.</li>
 *   <li>{@code -Dtml.perf=true|false}: controls periodic 200-frame {@code [Perf]} / {@code [SwitchTiming]} summaries.
 *       Defaults to {@code true} unless explicitly set to {@code false}.</li>
 * </ul>
 */
public final class TmlDebug {
    public static final boolean ENABLED = Boolean.getBoolean("tml.debug");
    public static final boolean PERF = ENABLED || Boolean.parseBoolean(System.getProperty("tml.perf", "true"));

    private TmlDebug() {}
}
