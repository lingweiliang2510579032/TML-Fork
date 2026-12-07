package com.example.taczmeshloader.render;

import com.google.gson.JsonObject;
import java.util.Locale;

/** Optional per-weapon visual contract; mouse buttons never identify a physical hand. */
public final class KnifeMarkProfiles {
    public enum Kind { BLADE, CURVED_BLADE, AXE, PIERCE, BLUNT, CLAW }
    public enum Hand { MAIN, RIGHT, LEFT, BOTH, ALTERNATE }
    public record Stroke(Hand hand, double angle, double length, double width, int count,
                         double spacing, double separation, double offsetX, double offsetY) {}
    public record Profile(Kind kind, boolean dual, Stroke[] light, Stroke[] heavy) {
        public Stroke select(boolean strong, int combo) {
            Stroke[] pattern = strong ? heavy : light;
            return pattern[Math.floorMod(combo, pattern.length)];
        }
        public int style() {
            return switch (kind) { case CURVED_BLADE -> 64; case AXE -> 128; case BLUNT, PIERCE -> 255; default -> 0; };
        }
    }
    private KnifeMarkProfiles() {}

    public static Profile defaults(String itemType, boolean dual) {
        Kind kind = switch (itemType) {
            case "curved", "curved_blade" -> Kind.CURVED_BLADE;
            case "axe", "hatchet", "tomahawk" -> Kind.AXE;
            case "hammer", "bat", "baseball_bat" -> Kind.BLUNT;
            case "spear", "rapier" -> Kind.PIERCE;
            case "claw" -> Kind.CLAW;
            default -> Kind.BLADE;
        };
        return defaults(kind, dual);
    }
    private static Profile defaults(Kind kind, boolean dual) {
        double length = switch (kind) { case PIERCE -> .09; case BLUNT -> .24; case AXE -> .34; default -> .48; };
        double width = switch (kind) { case PIERCE -> .09; case BLUNT -> .24; case AXE -> .17; case CLAW -> .07; default -> .115; };
        int count = kind == Kind.CLAW ? 3 : 1;
        Stroke light = new Stroke(dual ? Hand.ALTERNATE : Hand.MAIN, .60, length, width, count, .07, .18, 0, 0);
        Stroke heavy = new Stroke(Hand.MAIN, -.60, length * 1.4, width * 1.25, count, .09, .24, 0, 0);
        return new Profile(kind, dual, new Stroke[]{light}, new Stroke[]{heavy});
    }
    public static Profile parse(JsonObject json, Profile fallback) {
        Kind kind = json.has("type") ? Kind.valueOf(json.get("type").getAsString().toUpperCase(Locale.ROOT)) : fallback.kind;
        boolean dual = json.has("dual") ? json.get("dual").getAsBoolean() : fallback.dual;
        Profile base = defaults(kind, dual);
        return new Profile(kind, dual, pattern(json, "light", base.light[0], dual), pattern(json, "heavy", base.heavy[0], dual));
    }
    private static Stroke[] pattern(JsonObject json, String name, Stroke base, boolean dual) {
        if (!json.has(name)) return new Stroke[]{base};
        var values = json.getAsJsonArray(name);
        if (values.isEmpty() || values.size() > 16) throw new IllegalArgumentException("Attack pattern must contain 1..16 strokes");
        Stroke[] result = new Stroke[values.size()];
        for (int i = 0; i < result.length; i++) {
            JsonObject value = values.get(i).getAsJsonObject();
            Hand hand = value.has("hand") ? Hand.valueOf(value.get("hand").getAsString().toUpperCase(Locale.ROOT)) : base.hand;
            if (!dual && (hand == Hand.BOTH || hand == Hand.ALTERNATE)) throw new IllegalArgumentException("Two-hand pattern requires dual=true");
            double count = number(value, "count", base.count, 1, 3);
            if (count != Math.rint(count)) throw new IllegalArgumentException("count must be an integer");
            result[i] = new Stroke(hand, Math.toRadians(number(value, "angle_degrees", Math.toDegrees(base.angle), -180, 180)),
                    number(value, "length", base.length, .03, 1.5), number(value, "width", base.width, .025, .5),
                    (int) count, number(value, "spacing", base.spacing, 0, .25),
                    number(value, "separation", base.separation, 0, .5),
                    number(value, "offset_x", base.offsetX, -.5, .5), number(value, "offset_y", base.offsetY, -.5, .5));
        }
        return result;
    }
    private static double number(JsonObject json, String key, double fallback, double min, double max) {
        double value = json.has(key) ? json.get(key).getAsDouble() : fallback;
        if (!Double.isFinite(value) || value < min || value > max) throw new IllegalArgumentException("Invalid mark field: " + key);
        return value;
    }
    /** 0 = right, 1 = left; MAIN follows the player's preferred arm. */
    public static int handCount(Stroke stroke) { return stroke.hand == Hand.BOTH ? 2 : 1; }
    public static int hand(Stroke stroke, int combo, boolean leftMain, int index) {
        return switch (stroke.hand) {
            case RIGHT -> 0; case LEFT -> 1; case MAIN -> leftMain ? 1 : 0;
            case BOTH -> index; case ALTERNATE -> Math.floorMod(combo + (leftMain ? 1 : 0), 2);
        };
    }
}
