package com.example.taczmeshloader.render;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.tacz.guns.api.client.animation.*;
import com.tacz.guns.client.resource.pojo.animation.bedrock.*;
import com.tacz.guns.client.resource.serialize.AnimationKeyframesSerializer;
import java.util.ArrayList;
import java.util.Arrays;

/** A bounded, explicitly configured local clip sampled on the owner's persistent FX clock. */
public final class FxIndependentAnimation {
    public final float duration;
    private final Track[] tracks;

    private FxIndependentAnimation(float duration, Track[] tracks) {
        this.duration = duration;
        this.tracks = tracks;
    }

    public static FxIndependentAnimation parse(JsonObject json) {
        JsonObject animations = json.getAsJsonObject("animations");
        if (animations == null || animations.size() != 1)
            throw new IllegalArgumentException("Independent animation requires exactly one clip");
        JsonObject clip = animations.entrySet().iterator().next().getValue().getAsJsonObject();
        float duration = clip.get("animation_length").getAsFloat();
        if (!Float.isFinite(duration) || duration <= 0 || duration > 3600
                || !clip.has("loop") || !clip.get("loop").getAsBoolean())
            throw new IllegalArgumentException("Independent animation requires a finite looping duration");
        JsonObject bones = clip.getAsJsonObject("bones");
        if (bones == null || bones.size() == 0 || bones.size() > 128 || clip.has("sound_effects"))
            throw new IllegalArgumentException("Independent animation bone/sound budget");
        int keys = 0;
        for (var bone : bones.entrySet()) for (var channel : bone.getValue().getAsJsonObject().entrySet()) {
            if (!channel.getKey().equals("position") && !channel.getKey().equals("rotation") && !channel.getKey().equals("scale"))
                throw new IllegalArgumentException("Unsupported independent animation channel");
            JsonObject frames = channel.getValue().getAsJsonObject();
            if (frames.size() == 0) throw new IllegalArgumentException("Empty independent animation channel");
            for (var frame : frames.entrySet()) {
                float t = Float.parseFloat(frame.getKey());
                if (!Float.isFinite(t) || t < 0 || t > duration || !frame.getValue().isJsonArray()
                        || frame.getValue().getAsJsonArray().size() != 3)
                    throw new IllegalArgumentException("Independent animation requires linear finite xyz keys");
                for (var v : frame.getValue().getAsJsonArray()) if (!Float.isFinite(v.getAsFloat()))
                    throw new IllegalArgumentException("Nonfinite independent animation key");
                if (++keys > 65536) throw new IllegalArgumentException("Independent animation key budget");
            }
        }
        var gson = new GsonBuilder().registerTypeAdapter(AnimationKeyframes.class, new AnimationKeyframesSerializer()).create();
        var file = gson.fromJson(json, BedrockAnimationFile.class);
        var animation = Animations.createAnimationFromBedrock(file).get(0);
        ArrayList<Track> tracks = new ArrayList<>();
        for (var list : animation.getChannels().values()) for (var channel : list) {
            for (var mode : channel.content.lerpModes) if (!mode.name().equals("LINEAR"))
                throw new IllegalArgumentException("Independent animation requires linear channels: " + mode);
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
        Track(String bone, ObjectAnimationChannel.ChannelType type, AnimationChannelContent content) {
            this.bone = bone; this.type = type; times = content.keyframeTimeS; values = content.values;
        }
        void sample(float time, float[] result) {
            int lo = Arrays.binarySearch(times, time);
            if (lo < 0) lo = Math.max(0, -lo - 2);
            int hi = Math.min(lo + 1, times.length - 1);
            float alpha = time <= times[lo] || hi == lo ? 0 : Math.min(1, (time-times[lo])/(times[hi]-times[lo]));
            int offset = values[lo].length == 6 ? 3 : 0;
            for (int axis = 0; axis < 3; axis++) result[axis] = values[lo][axis+offset]*(1-alpha)+values[hi][axis]*alpha;
        }
    }
}
