package com.example.taczmeshloader.nzmfx;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Pure, testable executor for the extracted v135 first-person Wwise graph subset. */
public final class ScorpionAudioGraph {
    public interface Sink {
        void play(String media, double gain, double pitch, long due, double duration, String scope);
        void stop(String scope);
    }

    private final JsonObject events, media;
    private final Random random;
    private final Sink sink;
    private final Map<String, ArrayDeque<String>> history = new HashMap<>();
    private final Map<String, Integer> sequences = new HashMap<>();
    private final Map<String, String> switches = new HashMap<>();
    private long unsupported, missing;

    public ScorpionAudioGraph(JsonObject data, Random random, Sink sink) {
        this.events = data.getAsJsonObject("events");
        this.media = data.getAsJsonObject("media");
        this.random = random;
        this.sink = sink;
    }

    public void switchValue(String group, String value) {
        switches.put(group, value);
    }

    public void post(String event, long when, String scope) {
        JsonObject e = object(events, event);
        if (e.size() == 0) {
            missing++;
            return;
        }
        walk(e.getAsJsonObject("nodes"), str(e, "id"), when, scope, new HashSet<>(), 0);
    }

    private void walk(JsonObject nodes, String id, long when, String scope, Set<String> chain, int depth) {
        if (depth > 64 || !chain.add(id)) {
            unsupported++;
            return;
        }
        JsonObject n = object(nodes, id), d = object(n, "Data");
        String type = str(n, "Type");
        switch (type) {
            case "Event" -> {
                for (JsonElement a : array(d, "EventActionIds")) {
                    branch(nodes, a.getAsString(), when, scope, chain, depth);
                }
            }
            case "EventAction" -> {
                String action = str(d, "EventActionType"), target = str(d, "ReferencedId");
                long due = when + (long) property(d, "PropBundle", 15, 0);
                if (action.equals("Play")) {
                    branch(nodes, target, due, scope, chain, depth);
                } else if (action.startsWith("Stop") || action.startsWith("Break")) {
                    sink.stop(scope);
                } else if (action.equals("SetSwitch") || action.equals("SetState")
                        || action.equals("SetGameParameter") || action.equals("ResetPlaylist")) {
                    // Host state/switch routing is managed externally by NativeAudioRouting; compatible no-op.
                } else {
                    unsupported++;
                }
            }
            case "SoundSfxVoice" -> {
                String source = str(object(d, "Source"), "SourceId");
                JsonObject m = object(media, source);
                if (m.size() == 0) {
                    missing++;
                    break;
                }
                double[] params = parameters(nodes, id, new HashSet<>());
                sink.play(str(m, "resource"), Math.pow(10, params[0] / 20), Math.pow(2, params[1] / 1200),
                        when + (long) (params[2] * 1000), number(m, "duration", 0), scope);
            }
            case "RandomSequenceContainer" -> {
                JsonArray list = array(d, "Playlist");
                if (list.size() == 0) {
                    missing++;
                    break;
                }
                String key = id;
                ArrayDeque<String> recent = history.computeIfAbsent(key, k -> new ArrayDeque<>());
                List<JsonObject> choices = new ArrayList<>();
                for (JsonElement el : list) {
                    JsonObject a = el.getAsJsonObject();
                    if (!recent.contains(str(a, "PlayId"))) choices.add(a);
                }
                if (choices.isEmpty()) {
                    for (JsonElement el : list) choices.add(el.getAsJsonObject());
                }
                String selected;
                if (str(d, "Mode").equals("Sequence")) {
                    int i = sequences.getOrDefault(key, 0);
                    selected = str(list.get(i % list.size()).getAsJsonObject(), "PlayId");
                    sequences.put(key, i + 1);
                } else {
                    double total = choices.stream().mapToDouble(a -> number(a, "Weight", 1)).sum();
                    double pick = random.nextDouble() * total;
                    JsonObject choice = choices.get(choices.size() - 1);
                    for (JsonObject a : choices) {
                        pick -= number(a, "Weight", 1);
                        if (pick < 0) {
                            choice = a;
                            break;
                        }
                    }
                    selected = str(choice, "PlayId");
                }
                int avoid = (int) number(d, "AvoidRepeatCount", 0);
                recent.addLast(selected);
                while (recent.size() > Math.min(avoid, list.size() - 1)) recent.removeFirst();
                double loopCount = number(d, "LoopCount", 1);
                String transMode = str(d, "TransitionMode");
                if ((loopCount != 1 && loopCount != 0)
                        || (!transMode.isEmpty() && !transMode.equals("Disabled") && !transMode.equals("TriggerRate") && !transMode.equals("CrossFadeAmp"))) {
                    unsupported++;
                }
                branch(nodes, selected, when, scope, chain, depth);
            }
            case "SwitchContainer" -> {
                String wanted = switches.getOrDefault(str(d, "GroupId"), str(d, "DefaultSwitch"));
                boolean found = false;
                for (JsonElement el : array(d, "SwitchPackages")) {
                    JsonObject a = el.getAsJsonObject();
                    if (str(a, "SwitchId").equals(wanted)) {
                        for (JsonElement child : array(a, "NodeIds")) {
                            branch(nodes, child.getAsString(), when, scope, chain, depth);
                        }
                        found = true;
                        break;
                    }
                }
                if (!found) missing++;
            }
            case "LayerContainer", "ActorMixer" -> {
                for (JsonElement child : array(d, "ChildIds")) {
                    branch(nodes, child.getAsString(), when, scope, chain, depth);
                }
            }
            default -> missing++;
        }
    }

    private void branch(JsonObject nodes, String id, long when, String scope, Set<String> chain, int depth) {
        walk(nodes, id, when, scope, new HashSet<>(chain), depth + 1);
    }

    private double[] parameters(JsonObject nodes, String id, Set<String> seen) {
        if (!seen.add(id)) return new double[3];
        JsonObject n = object(nodes, id), base = object(object(n, "Data"), "BaseParams"), bundle = object(base, "PropBundle");
        double[] p = new double[3];
        String parent = str(base, "DirectParentId");
        if (nodes.has(parent)) p = parameters(nodes, parent, seen);
        // v135: 0=Volume, 6=MakeUpGain, 2=Pitch; aux-send and zero-distance RTPC curves evaluate to base gain in 1P.
        p[0] += property(base, "PropBundle", 0, 0) + property(base, "PropBundle", 6, 0);
        p[1] += property(base, "PropBundle", 2, 0);
        p[2] += property(base, "PropBundle", 59, 0);
        for (JsonElement el : array(bundle, "PropRanges")) {
            JsonObject a = el.getAsJsonObject();
            int prop = (int) number(a, "Id", -1);
            double v = number(a, "Min", 0) + random.nextDouble() * (number(a, "Max", 0) - number(a, "Min", 0));
            if (prop == 0 || prop == 6) p[0] += v;
            else if (prop == 2) p[1] += v;
            else if (prop == 59) p[2] += v;
        }
        return p;
    }

    public long unsupported() {
        return unsupported;
    }

    public long missing() {
        return missing;
    }

    public void reset() {
        history.clear();
        sequences.clear();
        switches.clear();
    }

    static JsonObject object(JsonObject p, String k) {
        return p != null && p.has(k) && p.get(k).isJsonObject() ? p.getAsJsonObject(k) : new JsonObject();
    }

    static JsonArray array(JsonObject p, String k) {
        return p != null && p.has(k) && p.get(k).isJsonArray() ? p.getAsJsonArray(k) : new JsonArray();
    }

    static String str(JsonObject p, String k) {
        return p != null && p.has(k) && p.get(k).isJsonPrimitive() ? p.get(k).getAsString() : "";
    }

    static double number(JsonObject p, String k, double fallback) {
        return p != null && p.has(k) && p.get(k).isJsonPrimitive() && p.get(k).getAsJsonPrimitive().isNumber() ? p.get(k).getAsDouble() : fallback;
    }

    static double property(JsonObject p, String name, int id, double fallback) {
        for (JsonElement el : array(object(p, name), "Props")) {
            JsonObject a = el.getAsJsonObject();
            if ((int) number(a, "Id", -1) == id) return number(a, "Value", fallback);
        }
        return fallback;
    }
}
