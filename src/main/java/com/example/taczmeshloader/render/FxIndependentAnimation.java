package com.example.taczmeshloader.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.tacz.guns.api.client.animation.*;
import com.tacz.guns.client.resource.pojo.animation.bedrock.*;
import com.tacz.guns.client.resource.serialize.AnimationKeyframesSerializer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;

/** A bounded, explicitly configured local clip sampled on the owner's persistent FX clock. */
public final class FxIndependentAnimation {
    public final float duration;
    private final Track[] tracks;

    private FxIndependentAnimation(float duration, Track[] tracks) {
        this.duration = duration;
        this.tracks = tracks;
    }

    private record RawChannel(String bone, String channel, ArrayList<Float> times, ArrayList<float[]> values, ArrayList<Boolean> steps) {}

    public static FxIndependentAnimation parse(JsonObject json) {
        JsonObject animations = json.getAsJsonObject("animations");
        if (animations == null || animations.size() != 1)
            throw new IllegalArgumentException("Independent animation requires exactly one clip");
        JsonObject clip = animations.entrySet().iterator().next().getValue().getAsJsonObject();
        float duration = clip.get("animation_length").getAsFloat();
        if (!Float.isFinite(duration) || duration <= 0 || duration > 3600
                || !clip.has("loop") || !clip.get("loop").getAsBoolean())
            throw new IllegalArgumentException("Independent animation requires a finite looping duration");
        boolean clipStep = false;
        if (clip.has("lerp_mode") && clip.get("lerp_mode").isJsonPrimitive()) {
            String lm = clip.get("lerp_mode").getAsString().trim().toLowerCase(Locale.ROOT);
            if ("step".equals(lm)) {
                clipStep = true;
            } else if (!"linear".equals(lm)) {
                throw new IllegalArgumentException("Unsupported independent animation lerp_mode: " + lm);
            }
        }
        JsonObject bones = clip.getAsJsonObject("bones");
        if (bones == null || bones.size() == 0 || bones.size() > 128 || clip.has("sound_effects"))
            throw new IllegalArgumentException("Independent animation bone/sound budget");
        int keys = 0;
        boolean useDirectStep = clipStep;
        ArrayList<RawChannel> rawChannels = new ArrayList<>();
        for (var bone : bones.entrySet()) {
            String boneName = bone.getKey();
            for (var channel : bone.getValue().getAsJsonObject().entrySet()) {
                String chName = channel.getKey();
                if (!chName.equals("position") && !chName.equals("rotation") && !chName.equals("scale"))
                    throw new IllegalArgumentException("Unsupported independent animation channel");
                JsonObject frames = channel.getValue().getAsJsonObject();
                if (frames.size() == 0) throw new IllegalArgumentException("Empty independent animation channel");
                ArrayList<Float> tList = new ArrayList<>(frames.size());
                ArrayList<float[]> vList = new ArrayList<>(frames.size());
                ArrayList<Boolean> stepList = new ArrayList<>(frames.size());
                for (var frame : frames.entrySet()) {
                    float t = Float.parseFloat(frame.getKey());
                    if (!Float.isFinite(t) || t < 0 || t > duration)
                        throw new IllegalArgumentException("Independent animation requires finite key times");
                    JsonElement fv = frame.getValue();
                    boolean keyStep = clipStep;
                    JsonArray vec;
                    if (fv.isJsonArray()) {
                        vec = fv.getAsJsonArray();
                    } else if (fv.isJsonObject()) {
                        JsonObject fo = fv.getAsJsonObject();
                        if (fo.has("lerp_mode") && fo.get("lerp_mode").isJsonPrimitive()) {
                            String lm = fo.get("lerp_mode").getAsString().trim().toLowerCase(Locale.ROOT);
                            if ("step".equals(lm)) {
                                keyStep = true;
                                useDirectStep = true;
                            } else if ("linear".equals(lm)) {
                                keyStep = false;
                            } else {
                                throw new IllegalArgumentException("Unsupported keyframe lerp_mode: " + lm);
                            }
                        }
                        if (fo.has("post") && fo.get("post").isJsonArray()) {
                            vec = fo.getAsJsonArray("post");
                        } else if (fo.has("pre") && fo.get("pre").isJsonArray()) {
                            vec = fo.getAsJsonArray("pre");
                        } else {
                            throw new IllegalArgumentException("Independent animation key object requires post/pre xyz array");
                        }
                        useDirectStep = true;
                    } else {
                        throw new IllegalArgumentException("Independent animation requires finite xyz keys");
                    }
                    if (vec.size() != 3)
                        throw new IllegalArgumentException("Independent animation requires finite xyz keys");
                    float[] xyz = new float[3];
                    for (int a = 0; a < 3; a++) {
                        float v = vec.get(a).getAsFloat();
                        if (!Float.isFinite(v))
                            throw new IllegalArgumentException("Nonfinite independent animation key");
                        xyz[a] = v;
                    }
                    if (++keys > 65536) throw new IllegalArgumentException("Independent animation key budget");
                    tList.add(t);
                    vList.add(xyz);
                    stepList.add(keyStep);
                }
                rawChannels.add(new RawChannel(boneName, chName, tList, vList, stepList));
            }
        }
        ArrayList<Track> tracks = new ArrayList<>();
        if (useDirectStep) {
            for (RawChannel rc : rawChannels) {
                tracks.add(Track.fromRaw(rc.bone, rc.channel, rc.times, rc.values, rc.steps));
            }
            return new FxIndependentAnimation(duration, tracks.toArray(Track[]::new));
        }
        var gson = new GsonBuilder().registerTypeAdapter(AnimationKeyframes.class, new AnimationKeyframesSerializer()).create();
        var file = gson.fromJson(json, BedrockAnimationFile.class);
        var animation = Animations.createAnimationFromBedrock(file).get(0);
        for (var list : animation.getChannels().values()) for (var channel : list) {
            for (var mode : channel.content.lerpModes) {
                String mn = mode.name();
                if (!mn.equals("LINEAR") && !mn.equals("STEP"))
                    throw new IllegalArgumentException("Independent animation requires linear or step channels: " + mode);
            }
            tracks.add(new Track(channel.node, channel.type, channel.content));
        }
        return new FxIndependentAnimation(duration, tracks.toArray(Track[]::new));
    }

    public Binding bind(AnimationListenerSupplier supplier) {
        AnimationListener[] listeners = new AnimationListener[tracks.length];
        for (int i = 0; i < tracks.length; i++) {
            listeners[i] = supplier.supplyListeners(tracks[i].bone, tracks[i].type);
            if (listeners[i] == null) throw new IllegalArgumentException("Missing independent animation bone: " + tracks[i].bone);
        }
        return new Binding(listeners);
    }

    public final class Binding {
        private final AnimationListener[] listeners;
        private final float[] scratch = new float[3];
        private Binding(AnimationListener[] listeners) { this.listeners = listeners; }
        public void apply(double time) {
            if (!Double.isFinite(time) || time < 0) return;
            float phase = (float)(time % duration);
            for (int i = 0; i < tracks.length; i++) {
                tracks[i].sample(phase, scratch);
                listeners[i].update(scratch, false);
            }
        }
    }

    private static final class Track {
        final String bone;
        final ObjectAnimationChannel.ChannelType type;
        final float[] times;
        final float[][] values;
        final boolean[] stepAfter;

        Track(String bone, ObjectAnimationChannel.ChannelType type, AnimationChannelContent content) {
            this.bone = bone;
            this.type = type;
            this.times = content.keyframeTimeS;
            this.values = content.values;
            this.stepAfter = new boolean[times.length];
            for (int i = 0; i < stepAfter.length && i < content.lerpModes.length; i++) {
                stepAfter[i] = content.lerpModes[i].name().equals("STEP");
            }
        }

        private Track(String bone, ObjectAnimationChannel.ChannelType type, float[] times, float[][] values, boolean[] stepAfter) {
            this.bone = bone;
            this.type = type;
            this.times = times;
            this.values = values;
            this.stepAfter = stepAfter;
        }

        static Track fromRaw(String bone, String chName, ArrayList<Float> tList, ArrayList<float[]> vList, ArrayList<Boolean> stepList) {
            int n = tList.size();
            Integer[] idx = new Integer[n];
            for (int i = 0; i < n; i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> Float.compare(tList.get(a), tList.get(b)));
            float[] times = new float[n];
            float[][] values = new float[n][3];
            boolean[] stepAfter = new boolean[n];
            ObjectAnimationChannel.ChannelType chType = switch (chName) {
                case "position" -> ObjectAnimationChannel.ChannelType.TRANSLATION;
                case "rotation" -> ObjectAnimationChannel.ChannelType.ROTATION;
                default -> ObjectAnimationChannel.ChannelType.SCALE;
            };
            // Match Bedrock -> TaCZ unit conventions when bypassing Animations.createAnimationFromBedrock:
            // position uses (-x/16, y/16, z/16), rotation uses radians (-x, -y, z), scale unchanged.
            for (int i = 0; i < n; i++) {
                int s = idx[i];
                times[i] = tList.get(s);
                float[] src = vList.get(s);
                if (chType == ObjectAnimationChannel.ChannelType.TRANSLATION) {
                    values[i][0] = -src[0] / 16.0f;
                    values[i][1] = src[1] / 16.0f;
                    values[i][2] = src[2] / 16.0f;
                } else if (chType == ObjectAnimationChannel.ChannelType.ROTATION) {
                    values[i][0] = (float) Math.toRadians(-src[0]);
                    values[i][1] = (float) Math.toRadians(-src[1]);
                    values[i][2] = (float) Math.toRadians(src[2]);
                } else {
                    values[i][0] = src[0];
                    values[i][1] = src[1];
                    values[i][2] = src[2];
                }
                stepAfter[i] = stepList.get(s);
            }
            return new Track(bone, chType, times, values, stepAfter);
        }

        void sample(float time, float[] result) {
            int lo = Arrays.binarySearch(times, time);
            if (lo < 0) lo = Math.max(0, -lo - 2);
            int hi = Math.min(lo + 1, times.length - 1);
            int offset = values[lo].length == 6 ? 3 : 0;
            if (time <= times[lo] || hi == lo || stepAfter[lo]) {
                for (int axis = 0; axis < 3; axis++) result[axis] = values[lo][axis + offset];
                return;
            }
            float alpha = Math.min(1f, (time - times[lo]) / (times[hi] - times[lo]));
            for (int axis = 0; axis < 3; axis++) {
                result[axis] = values[lo][axis + offset] * (1f - alpha) + values[hi][axis] * alpha;
            }
        }
    }
}
