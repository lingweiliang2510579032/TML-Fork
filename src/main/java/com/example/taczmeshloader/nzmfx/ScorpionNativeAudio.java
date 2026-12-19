package com.example.taczmeshloader.nzmfx;

import com.google.gson.*;
import com.example.taczmeshloader.scorpion.ScorpionState;
import com.example.taczmeshloader.scorpion.client.ScorpionClientView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import java.io.BufferedReader;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.Util;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.player.Player;
import static com.example.taczmeshloader.nzmfx.ScorpionAudioGraph.*;

/** Source media playback and source animation-notify scheduling; touches no shared gun sounds. */
final class ScorpionNativeAudio implements ScorpionAudioGraph.Sink {
    private record Pending(String media,double gain,double pitch,long due,double duration,String scope) {}
    private record Playing(SoundInstance sound,String scope,long ends) {}
    private final PriorityQueue<Pending> queue=new PriorityQueue<>(Comparator.comparingLong(Pending::due));
    private final List<Playing> playing=new ArrayList<>();
    private final ScorpionSourceTimeline timeline=new ScorpionSourceTimeline();
    private static final JsonObject EMPTY_DATA = new JsonObject();
    private static final Object PRELOAD_LOCK = new Object();
    private static final AtomicInteger PRELOAD_GEN = new AtomicInteger();
    private JsonObject data;
    private static volatile JsonObject sharedData;
    private static volatile ResourceLocation sharedSource;
    private static volatile NativeAudioRouting sharedRouting;
    private static volatile Map<ResourceLocation, Boolean> sharedTextures = Map.of();
    private static CompletableFuture<Map<ResourceLocation, Boolean>> inFlightPreload;
    private static ResourceLocation inFlightSource;
    private static String inFlightNamespace;
    private static int inFlightGen = -1;
    private NativeAudioRouting routing;
    private final Player owner;
    private long missingPerspective,resourceFailures;
    ScorpionNativeAudio(){this(null);}
    ScorpionNativeAudio(Player owner){this.owner=owner;}
    private ScorpionAudioGraph graph;
    private ScorpionLegacyShotgun legacyShotgun;
    private final class ReloadTrack {
        private final String scope;
        private long key = -1, localStart = -1, length = 1;
        private String plan = "";
        private JsonObject active = new JsonObject();
        ReloadTrack(String scope) { this.scope = scope; }
        void update(boolean activeFlag, long startedAt, long commitAt, long endsAt,
                    long localStartedAt, long localEndsAt, String skinId, String modeName,
                    String targetName, long now) {
            boolean playingNow = activeFlag && endsAt > 0L && now < localEndsAt;
            if (playingNow) {
                if (key != startedAt) {
                    stop(scope);
                    timeline.remove(scope);
                    key = startedAt;
                    localStart = localStartedAt;
                    plan = routing.reload(skinId, modeName, targetName);
                    if (plan.isEmpty()) { resourceFailures++; return; }
                    length = Math.max(1L, endsAt - startedAt);
                    long commit = commitAt - startedAt;
                    active = new JsonObject();
                    active.add(plan, ScorpionReloadPlan.retime(object(object(data, "reloads"), plan), commit, length));
                }
                float seconds = (float) Math.min(length / 1000.0, Math.max(0L, now - localStart) / 1000.0);
                for (ScorpionSourceTimeline.Event event : timeline.advance(active, scope, plan, seconds, localStart, now, 1000, false)) {
                    if (event.source().has("audio")) post(str(event.source(), "audio"), event.at(), scope);
                }
            } else if (timeline.has(scope)) {
                if (localStart > 0L && now >= localStart + length - 80L) {
                    float endSeconds = (float) (length / 1000.0);
                    for (ScorpionSourceTimeline.Event event : timeline.advance(active, scope, plan, endSeconds, localStart, now, 1000, false)) {
                        if (event.source().has("audio")) post(str(event.source(), "audio"), event.at(), scope);
                    }
                } else {
                    stop(scope);
                }
                timeline.remove(scope);
                reset();
            }
        }
        void reset() {
            key = localStart = -1;
            plan = "";
            length = 1;
            active = new JsonObject();
        }
    }
    private final ReloadTrack syncReload = new ReloadTrack("reload");
    private final ReloadTrack leftReload = new ReloadTrack("reload_left");
    private final ReloadTrack rightReload = new ReloadTrack("reload_right");
    private long expired, late, played;
    private long modeUiRevision=-1;
    private long lastShotMs=-10_000L;
    private String lastArmsClip="";
    private long lastArmsStart=-1L;
    private float lastArmsSeconds=0f;

    static Map<ResourceLocation, Boolean> preload(ResourceManager rm, String namespace) {
        if (rm == null || namespace == null || namespace.isBlank()) return Map.of();
        CompletableFuture<Map<ResourceLocation, Boolean>> joinTarget = null;
        CompletableFuture<Map<ResourceLocation, Boolean>> promise = null;
        int myGen;
        synchronized (PRELOAD_LOCK) {
            myGen = PRELOAD_GEN.get();
            if (sharedData != null && sharedSource != null && sharedRouting != null
                    && namespace.equals(sharedSource.getNamespace())) {
                return sharedTextures;
            }
            if (inFlightPreload != null && inFlightGen == myGen
                    && (namespace.equals(inFlightNamespace)
                    || (inFlightSource != null && namespace.equals(inFlightSource.getNamespace())))) {
                joinTarget = inFlightPreload;
            } else {
                promise = new CompletableFuture<>();
                inFlightPreload = promise;
                inFlightNamespace = namespace;
                inFlightSource = null;
                inFlightGen = myGen;
            }
        }
        if (joinTarget != null) {
            try { return joinTarget.join(); }
            catch (Exception ignored) { return Map.of(); }
        }
        Map<ResourceLocation, Boolean> result = Map.of();
        try {
            var found = rm.listResources("nativefx", id -> id.getNamespace().equals(namespace) && id.getPath().endsWith(".json"));
            for (var entry : found.entrySet()) {
                Map<ResourceLocation, Boolean> candidate = parseAndPublish(rm, entry.getKey(), entry.getValue(), myGen);
                if (candidate != null) {
                    result = candidate;
                    break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            promise.complete(result);
            synchronized (PRELOAD_LOCK) {
                if (inFlightPreload == promise) {
                    inFlightPreload = null;
                    inFlightNamespace = null;
                    inFlightSource = null;
                    inFlightGen = -1;
                }
            }
        }
        return result;
    }

    static Map<ResourceLocation, Boolean> preloadSource(ResourceManager rm, ResourceLocation source) {
        if (rm == null || source == null) return Map.of();
        CompletableFuture<Map<ResourceLocation, Boolean>> joinTarget = null;
        CompletableFuture<Map<ResourceLocation, Boolean>> promise = null;
        int myGen;
        synchronized (PRELOAD_LOCK) {
            myGen = PRELOAD_GEN.get();
            if (sharedData != null && source.equals(sharedSource) && sharedRouting != null) {
                return sharedTextures;
            }
            if (inFlightPreload != null && inFlightGen == myGen
                    && (source.equals(inFlightSource) || source.getNamespace().equals(inFlightNamespace))) {
                joinTarget = inFlightPreload;
            } else {
                promise = new CompletableFuture<>();
                inFlightPreload = promise;
                inFlightSource = source;
                inFlightNamespace = source.getNamespace();
                inFlightGen = myGen;
            }
        }
        if (joinTarget != null) {
            try { return joinTarget.join(); }
            catch (Exception ignored) { return Map.of(); }
        }
        Map<ResourceLocation, Boolean> result = Map.of();
        try {
            var res = rm.getResource(source);
            if (res.isPresent()) {
                Map<ResourceLocation, Boolean> candidate = parseAndPublish(rm, source, res.get(), myGen);
                if (candidate != null) result = candidate;
            }
        } catch (Exception ignored) {
        } finally {
            promise.complete(result);
            synchronized (PRELOAD_LOCK) {
                if (inFlightPreload == promise) {
                    inFlightPreload = null;
                    inFlightNamespace = null;
                    inFlightSource = null;
                    inFlightGen = -1;
                }
            }
        }
        return result;
    }

    private static void ensureAsyncPreload(ResourceManager rm, ResourceLocation source) {
        if (rm == null || source == null) return;
        CompletableFuture<Map<ResourceLocation, Boolean>> promise;
        int myGen;
        synchronized (PRELOAD_LOCK) {
            myGen = PRELOAD_GEN.get();
            if (sharedData != null && source.equals(sharedSource) && sharedRouting != null) return;
            if (inFlightPreload != null && inFlightGen == myGen
                    && (source.equals(inFlightSource) || source.getNamespace().equals(inFlightNamespace))) {
                return;
            }
            promise = new CompletableFuture<>();
            inFlightPreload = promise;
            inFlightSource = source;
            inFlightNamespace = source.getNamespace();
            inFlightGen = myGen;
        }
        CompletableFuture.runAsync(() -> {
            Map<ResourceLocation, Boolean> result = Map.of();
            try {
                var res = rm.getResource(source);
                if (res.isPresent()) {
                    Map<ResourceLocation, Boolean> candidate = parseAndPublish(rm, source, res.get(), myGen);
                    if (candidate != null) {
                        result = candidate;
                        if (!result.isEmpty()) {
                            com.example.taczmeshloader.client.TmlAsyncTexturePreloader.enqueue(rm, result);
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                promise.complete(result);
                synchronized (PRELOAD_LOCK) {
                    if (inFlightPreload == promise) {
                        inFlightPreload = null;
                        inFlightNamespace = null;
                        inFlightSource = null;
                        inFlightGen = -1;
                    }
                }
            }
        }, Util.backgroundExecutor());
    }

    private static Map<ResourceLocation, Boolean> parseAndPublish(
            ResourceManager rm,
            ResourceLocation source,
            net.minecraft.server.packs.resources.Resource resource,
            int expectedGen
    ) {
        try (var reader = new BufferedReader(resource.openAsReader(), 65536)) {
            JsonObject loaded = JsonParser.parseReader(reader).getAsJsonObject();
            if (!loaded.has("audio_routing")) return null;
            NativeAudioRouting nextAudio = NativeAudioRouting.read(loaded);
            ExGunFxProfile.reload(rm);
            ScorpionNativeParticles.precompileAsync(loaded);

            Map<ResourceLocation, Boolean> textures = new LinkedHashMap<>();
            for (var matEntry : object(loaded, "materials").entrySet()) {
                if (!matEntry.getValue().isJsonObject()) continue;
                String tex = str(matEntry.getValue().getAsJsonObject(), "texture");
                if (!tex.isEmpty()) {
                    ResourceLocation rl = ResourceLocation.tryParse(tex);
                    if (rl != null) textures.put(rl, Boolean.FALSE);
                }
            }
            ExGunFxProfile fx = ExGunFxProfile.get();
            if (fx.lineDissolveTexture() != null) textures.put(fx.lineDissolveTexture(), Boolean.FALSE);
            if (fx.lineBaseTexture() != null) textures.put(fx.lineBaseTexture(), Boolean.FALSE);
            if (fx.lineAlphaMaskB() != null) textures.put(fx.lineAlphaMaskB(), Boolean.FALSE);
            if (fx.lineAlphaMaskA() != null) textures.put(fx.lineAlphaMaskA(), Boolean.FALSE);

            Map<ResourceLocation, Boolean> immutableTextures = Map.copyOf(textures);
            if (PRELOAD_GEN.get() == expectedGen) {
                sharedRouting = nextAudio;
                sharedSource = source;
                sharedTextures = immutableTextures;
                sharedData = loaded;
            }
            return immutableTextures;
        } catch (Exception ignored) {
            return null;
        }
    }

    JsonObject data() {
        if(data==null) {
            try {
                ResourceLocation source=NativeRuntimeSource.current(owner);
                if(source==null){resourceFailures++;return EMPTY_DATA;}
                JsonObject cached = sharedData;
                NativeAudioRouting cachedRouting = sharedRouting;
                if(cached==null||!source.equals(sharedSource)||cachedRouting==null) {
                    Minecraft mc = Minecraft.getInstance();
                    ResourceManager rm = mc == null ? null : mc.getResourceManager();
                    if (mc != null && mc.isSameThread()) {
                        ensureAsyncPreload(rm, source);
                        return EMPTY_DATA;
                    }
                    preloadSource(rm, source);
                    cached = sharedData;
                    cachedRouting = sharedRouting;
                    if (cached == null || !source.equals(sharedSource) || cachedRouting == null) {
                        resourceFailures++;
                        return EMPTY_DATA;
                    }
                }
                data=cached;routing=cachedRouting;graph=new ScorpionAudioGraph(data,new Random(),this);
                legacyShotgun=new ScorpionLegacyShotgun(new Random(),this);
            } catch(RuntimeException e) { resourceFailures++;return EMPTY_DATA; }
        }
        return data;
    }
    void shot(NzmScorpionFx.Shot shot,ScorpionClientView.View view,long now) {
        if(data().size()==0)return;
        NativeAudioRouting.ShotRoute route=routing.shot(shot.skinId(),shot.mode().name());
        if(route==null){resourceFailures++;return;}
        if(!route.cueBinding().isEmpty()){
            legacyShotgun.post(object(data,route.cueBinding()),shot.firedAtMs(),"fire:"+shot.side(),owner!=null);pump(now);return;
        }
        post(route.event(),shot.firedAtMs(),"fire:"+shot.side());
        if(!route.firstEvent().isEmpty() && shot.firedAtMs()-lastShotMs>250L)
            post(route.firstEvent(),shot.firedAtMs(),"fire:"+shot.side());
        lastShotMs=Math.max(lastShotMs,shot.firedAtMs());
        int ammo=shot.side()==ScorpionState.Side.LEFT?view.leftAmmo():view.rightAmmo();
        if(ammo==0&&!route.emptyEvent().isEmpty())post(route.emptyEvent(),shot.firedAtMs(),"fire:"+shot.side());
        pump(now);
    }
    void update(ScorpionClientView.View view,long now) {
        if(data().size()==0)return;
        long changedRevision=view.snapshot().modeChangedRevision();
        if(modeUiRevision>=0&&changedRevision>modeUiRevision&&owner==null&&!str(data,"mode_switch_ui_event").isEmpty())
            graph.post(str(data,"mode_switch_ui_event"),view.modeChangedAtMs(),"mode-ui");
        modeUiRevision=Math.max(modeUiRevision,changedRevision);
        ScorpionState.Snapshot snap = view.snapshot();
        if (snap.isSyncBothReload()) {
            leftReload.update(false, 0L, 0L, 0L, -1L, -1L, view.reloadSkinId(), view.mode().name(), "LEFT", now);
            rightReload.update(false, 0L, 0L, 0L, -1L, -1L, view.reloadSkinId(), view.mode().name(), "RIGHT", now);
            syncReload.update(true, snap.reloadStartedAt(), snap.reloadCommitAt(), snap.reloadEndsAt(),
                    view.reloadStartedAtMs(), view.reloadEndsAtMs(), view.reloadSkinId(), view.mode().name(), "BOTH", now);
        } else {
            syncReload.update(false, 0L, 0L, 0L, -1L, -1L, view.reloadSkinId(), view.mode().name(), "BOTH", now);
            leftReload.update(snap.leftReloadEndsAt() > 0L, snap.leftReloadStartedAt(), snap.leftReloadCommitAt(), snap.leftReloadEndsAt(),
                    view.leftReloadStartedAtMs(), view.leftReloadEndsAtMs(), view.reloadSkinId(), view.mode().name(), "LEFT", now);
            rightReload.update(snap.rightReloadEndsAt() > 0L, snap.rightReloadStartedAt(), snap.rightReloadCommitAt(), snap.rightReloadEndsAt(),
                    view.rightReloadStartedAtMs(), view.rightReloadEndsAtMs(), view.reloadSkinId(), view.mode().name(), "RIGHT", now);
        }
        // Source animation hooks own switch/inspect/equip notifies; source UI cue has its own authority transition.
        pump(now);
    }
    void animation(ScorpionState.Side side,String clip,float seconds,long start,long now) {
        if(data().size()==0)return;
        if(side==null) {
            if(!clip.equals(lastArmsClip)) {
                boolean equipFinishedToIdle = clip.contains("Idle");
                if(lastArmsClip.contains("Equip") && !equipFinishedToIdle && now-lastArmsStart<950L) {
                    stop("actor:Weapon.Event.BeginDrawOut");
                    stop("animation:arms");
                } else if(lastArmsClip.contains("Inspection") && !clip.contains("Inspection") && lastArmsSeconds<5.8f) {
                    stop("animation:arms");
                }
            }
            lastArmsClip=clip;lastArmsStart=start;lastArmsSeconds=seconds;
        }
        // Authoritative reload scheduling owns shared reload notifies; do not double post them.
        if(routing.suppresses(clip))return;
        timeline("animation:"+(side==null?"arms":side),clip,seconds,start,now,Double.NaN,true);
        pump(now);
    }
    void cancelInspectAudio() {
        stop("animation:arms");
    }
    void actorEvent(String tag,String skin,long start,long now){
        if(data().size()==0)return;
        String event=routing.actor(skin,tag);
        if(!event.isEmpty())post(event,start,"actor:"+tag);
        pump(now);
    }
    void dryFire(ScorpionClientView.View view,ScorpionState.Side side,long start,long now){
        if(data().size()==0)return;
        String event=routing.dryFire(view.skinId());
        if(event.isEmpty()){resourceFailures++;return;}
        // The source GP selects ZZ or JG. A missing JG graph/media is counted; never use ZZ instead.
        post(event,start,"dry:"+side);pump(now);
    }
    private void timeline(String track,String clip,float seconds,long start,long now,double msPerSourceSecond,boolean suppressInitialCatchup) {
        for(ScorpionSourceTimeline.Event event:timeline.advance(object(data,"animations"),track,clip,seconds,start,now,msPerSourceSecond,suppressInitialCatchup))
            if(event.source().has("audio"))post(str(event.source(),"audio"),event.at(),track.equals("reload")?"reload":track);
    }
    private void post(String event,long when,String scope){
        if(owner!=null){
            String routed=ScorpionAudioPerspective.thirdPerson(data,event);
            if(routed==null){missingPerspective++;return;}event=routed;
        }
        graph.post(event,when,scope);
    }
    private void pump(long now) {
        playing.removeIf(p->p.ends<now);
        while(!queue.isEmpty()&&queue.peek().due<=now) {
            Pending p=queue.remove();
            if(now-p.due>=p.duration*1000/Math.max(.001,p.pitch)){expired++;continue;}
            if(now-p.due>50)late++;
            SoundInstance sound=owner!=null?new ScorpionOwnerSound(p.media,p.gain,p.pitch,owner):
                new SimpleSoundInstance(ResourceLocation.parse(p.media),SoundSource.PLAYERS,(float)p.gain,(float)p.pitch,
                RandomSource.create(),false,0,SoundInstance.Attenuation.NONE,0,0,0,true);
            Minecraft.getInstance().getSoundManager().play(sound);playing.add(new Playing(sound,p.scope,now+(long)(p.duration*1000/p.pitch)));played++;
        }
    }
    @Override public void play(String media,double gain,double pitch,long due,double duration,String scope) {
        if(owner!=null){String mapped=str(object(data,"third_person_media"),media);if(mapped.isEmpty()){missingPerspective++;return;}media=mapped;}
        if(Double.isFinite(gain)&&Double.isFinite(pitch)&&pitch>0&&duration>0)queue.add(new Pending(media,gain,pitch,due,duration,scope));
    }
    @Override public void stop(String scope) {
        queue.removeIf(p->p.scope.equals(scope));
        playing.removeIf(p->{if(!p.scope.equals(scope))return false;Minecraft.getInstance().getSoundManager().stop(p.sound);return true;});
    }
    void clear() {
        queue.clear();for(Playing p:playing)Minecraft.getInstance().getSoundManager().stop(p.sound);playing.clear();
        timeline.clear();syncReload.reset();leftReload.reset();rightReload.reset();modeUiRevision=-1;if(graph!=null)graph.reset();
    }
    void reloadResources() {
        clear();
        PRELOAD_GEN.incrementAndGet();
        synchronized (PRELOAD_LOCK) {
            data=null;routing=null;sharedData=null;sharedSource=null;sharedRouting=null;sharedTextures=Map.of();
            inFlightPreload=null;inFlightSource=null;inFlightNamespace=null;inFlightGen=-1;
        }
        graph=null;legacyShotgun=null;
        ScorpionNativeParticles.clearSharedCache();
    }
    static boolean walkEasterSkin(String skin) {return ExGunFxProfile.get().isWalkEasterSkin(skin);}
    long played(){return played;} long expired(){return expired;} long late(){return late;}
    long missing(){return (graph==null?0:graph.missing())+(legacyShotgun==null?0:legacyShotgun.missing())+missingPerspective+resourceFailures;} long unsupported(){return graph==null?0:graph.unsupported();}
}
