package com.example.taczmeshloader.client.audio;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Locale;

/**
 * 纯逻辑第一人称武器与近战动作音效防重叠状态机（无 Minecraft / OpenAL 类依赖，可直接无头单测）。
 * <p>
 * 职责边界：
 * 1. 仅纳管本机玩家第一人称武器动作类音效（切入、收起、换弹、检视、拉栓、变形、近战挥砍及其他非射击动画音效）；
 * 2. 严格豁免一切开火枪声（含动画轨枪声尾音）、消音枪声、空仓挂机击针、快慢机切换、命中反馈、击杀反馈、爆炸及网络广播音；
 * 3. 在切槽/主手武器身份变更、本机实际开火、同武器新动作或近战快速连击时毫秒级掐断旧动作残响，同时保护单次动画内多关键帧拟音与混合层音效不被自杀。
 */
public final class WeaponAudioStateMachine {

    /** 活跃动作音效追踪队列容量上限，防止极端情况下句柄堆积。 */
    public static final int MAX_TRACKED_SOUNDS = 32;

    /** 同动作跨通道（display.sounds 与动画首帧关键帧）同帧/邻帧共存保护窗口（毫秒）。 */
    private static final long HYBRID_LAYER_GRACE_MS = 60L;

    public enum ActionCategory {
        /** 绝对豁免：开火、消音开火、射击动画尾音、爆炸、命中/击杀反馈、空击、快慢机、网络包音效。 */
        EXEMPT,
        /** 切入 / 拔出武器。 */
        ACTION_DRAW,
        /** 切走 / 收起武器。 */
        ACTION_PUT_AWAY,
        /** 换弹 / 退弹。 */
        ACTION_RELOAD,
        /** 检视武器。 */
        ACTION_INSPECT,
        /** 拉栓 / 上膛。 */
        ACTION_BOLT,
        /** 双形态 / 模式变形切换。 */
        ACTION_MORPH,
        /** 近战挥砍 / 刺刀 / 枪托推击 / 近战技能动作。 */
        ACTION_MELEE,
        /** 其他非射击主动武器动画关键帧音效。 */
        ACTION_OTHER,
        /** 待机 / 行走 / 奔跑等被动动画层拟音（切槽或开火时打断，自身触发时不打断主动动作）。 */
        ACTION_PASSIVE
    }

    public interface SoundHandle {
        boolean isActive();

        void stop();
    }

    private static final class TrackedEntry {
        final SoundHandle handle;
        final ActionCategory category;
        final long animRunId;
        final String animName;
        final String weaponKey;
        final long startedAtMs;

        TrackedEntry(SoundHandle handle, ActionCategory category, long animRunId,
                     String animName, String weaponKey, long startedAtMs) {
            this.handle = handle;
            this.category = category;
            this.animRunId = animRunId;
            this.animName = animName;
            this.weaponKey = weaponKey;
            this.startedAtMs = startedAtMs;
        }
    }

    private final ArrayDeque<TrackedEntry> activeEntries = new ArrayDeque<>();
    private String currentSlotWeaponKey = "";
    private String currentRenderedItemKey = "";

    public int getActiveCount() {
        pruneInactive();
        return activeEntries.size();
    }

    public String getCurrentSlotWeaponKey() {
        return currentSlotWeaponKey;
    }

    /**
     * 清理所有已自然播放完毕或失效的音效句柄。
     */
    public void pruneInactive() {
        Iterator<TrackedEntry> it = activeEntries.iterator();
        while (it.hasNext()) {
            TrackedEntry entry = it.next();
            if (entry.handle == null || !entry.handle.isActive()) {
                it.remove();
            }
        }
    }

    /**
     * 停止并清空全部已追踪的动作音效（用于登出、卸载世界或强制复位）。
     */
    public int reset() {
        int stopped = stopAllTracked();
        currentSlotWeaponKey = "";
        currentRenderedItemKey = "";
        return stopped;
    }

    /**
     * 触发点 ①：快捷栏槽位或主手武器逻辑身份更新（含 KeepingItemRenderer 收枪过渡完成同步）。
     *
     * @param slotWeaponKey   "slotIndex:weaponLogicalId"
     * @param renderedItemKey KeepingItemRenderer 当前实际渲染物品的逻辑标识（可为空字符串）
     * @return 本次被打断停止的活跃动作音效数量
     */
    public int onWeaponContextUpdate(String slotWeaponKey, String renderedItemKey) {
        pruneInactive();
        String normSlot = slotWeaponKey == null ? "" : slotWeaponKey;
        String normRender = renderedItemKey == null ? "" : renderedItemKey;

        if (currentSlotWeaponKey.isEmpty()) {
            currentSlotWeaponKey = normSlot;
            currentRenderedItemKey = normRender;
            return 0;
        }

        if (!normSlot.equals(currentSlotWeaponKey)) {
            currentSlotWeaponKey = normSlot;
            if (!normRender.isEmpty()) {
                currentRenderedItemKey = normRender;
            }
            return stopAllTracked();
        }

        if (!normRender.isEmpty() && !normRender.equals(currentRenderedItemKey)) {
            currentRenderedItemKey = normRender;
            // KeepingItemRenderer 完成了旧武器的 put_away 过渡并真正切到新槽位物品（如空手或原版方块）
            return stopPutAwayAndForeignWeaponSounds(normSlot);
        }
        return 0;
    }

    /**
     * 触发点 ②：本机玩家实际执行开火（切断残余检视/换弹/切枪/拉栓等动作音，绝不触碰豁免枪声）。
     */
    public int onLocalPlayerFire() {
        pruneInactive();
        return stopAllTracked();
    }

    /**
     * 触发点 ③（前置通知）：显式 display.sounds 动作入口在播放前触发（即便该武器对应 display SoundData 为空也能立即切断旧动作音）。
     */
    public int onDirectActionTriggered(ActionCategory category, long nowMs) {
        pruneInactive();
        if (category == null || category == ActionCategory.EXEMPT || category == ActionCategory.ACTION_PASSIVE) {
            return 0;
        }
        int stopped = 0;
        Iterator<TrackedEntry> it = activeEntries.iterator();
        while (it.hasNext()) {
            TrackedEntry entry = it.next();
            if (shouldStopForNewAction(entry, null, category, 0L, "", nowMs)) {
                it.remove();
                safeStop(entry.handle);
                stopped++;
            }
        }
        return stopped;
    }

    /**
     * 触发点 ③（音效实例注册）：新音效产生时执行分类过滤、旧动作打断与句柄入队。
     *
     * @param newHandle 新产生的音效句柄
     * @param category  分类结果
     * @param animRunId ObjectAnimationRunner 运行轮次 ID（>0 表示来自特定动画实例单次运行；0 表示来自 display.sounds 直接调用）
     * @param animName  当前动画名（可为 null）
     * @param nowMs     当前毫秒时间戳
     * @return 本次被打断停止的旧动作音效数量
     */
    public int onSoundPlayed(SoundHandle newHandle, ActionCategory category,
                             long animRunId, String animName, long nowMs) {
        pruneInactive();
        String normAnim = normalize(animName);

        if (category == null || category == ActionCategory.EXEMPT) {
            // 若枪包将开火音效放在 shoot/fire 动画关键帧中，开火动画关键帧触发时同样打断残余检视/换弹/切枪音，且自身不入队（保持永久豁免）
            if (!normAnim.isEmpty() && isShootAnimation(normAnim)) {
                return stopAllTracked();
            }
            return 0;
        }

        int stopped = 0;
        if (category != ActionCategory.ACTION_PASSIVE) {
            Iterator<TrackedEntry> it = activeEntries.iterator();
            while (it.hasNext()) {
                TrackedEntry entry = it.next();
                if (shouldStopForNewAction(entry, newHandle, category, animRunId, normAnim, nowMs)) {
                    it.remove();
                    safeStop(entry.handle);
                    stopped++;
                }
            }
        }

        if (newHandle != null && newHandle.isActive()) {
            while (activeEntries.size() >= MAX_TRACKED_SOUNDS) {
                TrackedEntry oldest = activeEntries.pollFirst();
                if (oldest != null && oldest.handle != newHandle) {
                    safeStop(oldest.handle);
                }
            }
            activeEntries.addLast(new TrackedEntry(
                    newHandle, category, animRunId, normAnim, currentSlotWeaponKey, nowMs));
        }
        return stopped;
    }

    private boolean shouldStopForNewAction(TrackedEntry existing, SoundHandle newHandle,
                                           ActionCategory newCategory, long newRunId,
                                           String normNewAnim, long nowMs) {
        if (existing.handle == null) {
            return true;
        }
        if (newHandle != null && existing.handle == newHandle) {
            return false;
        }
        // 不同动作语义：一律立即掐断（例如 draw 打断 put_away，inspect 打断 reload，melee 打断 inspect/draw）
        if (existing.category != newCategory) {
            return true;
        }

        // 相同动作语义下的精细判定：
        // 1. 同一 ObjectAnimationRunner 单次播放内的连续多关键帧（如单次 draw 的 3 段拟音、单次挥砍的双层音效、单次换弹拔匣->插匣->拉栓）严格保留
        if (existing.animRunId > 0L && newRunId > 0L) {
            if (existing.animRunId == newRunId) {
                return false;
            }
            // 分段队列式换弹（reload_intro -> reload_loop -> reload_end）跨段衔接保留前段尾音
            if (newCategory == ActionCategory.ACTION_RELOAD
                    && isReloadContinuationStage(normNewAnim)
                    && !normNewAnim.equals(existing.animName)) {
                return false;
            }
            // 其余不同 runId（如近战连砍 swing_1 -> swing_2 或同轨重置连挥、重复按检视重启）立即掐断旧残响
            return true;
        }

        // 2. 混合声源兼容：同一把武器同一次动作同时配置了 display.sounds（runId=0）与动画轨关键帧（runId>0）
        if (existing.animRunId == 0L && newRunId > 0L) {
            if (existing.weaponKey.equals(currentSlotWeaponKey)) {
                return false;
            }
            return true;
        }
        if (existing.animRunId > 0L && newRunId == 0L) {
            long ageMs = Math.max(0L, nowMs - existing.startedAtMs);
            if (existing.weaponKey.equals(currentSlotWeaponKey) && ageMs <= HYBRID_LAYER_GRACE_MS) {
                return false;
            }
            return true;
        }

        // 3. 两次直接调用 display.sounds（existing.animRunId == 0 && newRunId == 0）：新动作覆盖旧动作
        return true;
    }

    private int stopAllTracked() {
        int count = 0;
        while (!activeEntries.isEmpty()) {
            TrackedEntry entry = activeEntries.pollFirst();
            if (entry != null && entry.handle != null && entry.handle.isActive()) {
                safeStop(entry.handle);
                count++;
            }
        }
        return count;
    }

    private int stopPutAwayAndForeignWeaponSounds(String activeSlotKey) {
        int count = 0;
        Iterator<TrackedEntry> it = activeEntries.iterator();
        while (it.hasNext()) {
            TrackedEntry entry = it.next();
            if (entry.category == ActionCategory.ACTION_PUT_AWAY
                    || (!entry.weaponKey.isEmpty() && !entry.weaponKey.equals(activeSlotKey))) {
                it.remove();
                if (entry.handle != null && entry.handle.isActive()) {
                    safeStop(entry.handle);
                    count++;
                }
            }
        }
        return count;
    }

    private static void safeStop(SoundHandle handle) {
        if (handle != null) {
            handle.stop();
        }
    }

    /**
     * 综合显式调用上下文、当前动画轨名称与音频资源路径判定音效动作分类。
     */
    public static ActionCategory classify(ActionCategory explicitCategory,
                                          String animationName,
                                          String soundId,
                                          boolean inNetworkMessage) {
        if (inNetworkMessage) {
            return ActionCategory.EXEMPT;
        }
        if (explicitCategory != null) {
            return explicitCategory;
        }

        String anim = normalize(animationName);
        String soundPath = extractResourcePath(soundId);
        String soundLeaf = extractLeafName(soundPath);

        // 无论挂在何种轨道上，命中反馈、击杀反馈、爆炸、空击与快慢机切换一律绝对豁免
        if (isStrictlyExemptFeedbackOrExplosion(soundLeaf)) {
            return ActionCategory.EXEMPT;
        }

        if (!anim.isEmpty()) {
            if (isShootAnimation(anim)) {
                return ActionCategory.EXEMPT;
            }
            ActionCategory byAnim = matchCategoryTokens(anim, true);
            if (byAnim != null) {
                return byAnim;
            }
            if (isExemptCombatSound(soundLeaf, soundPath)) {
                return ActionCategory.EXEMPT;
            }
            ActionCategory bySound = matchCategoryTokens(soundPath, false);
            return bySound != null ? bySound : ActionCategory.ACTION_OTHER;
        }

        // 无动画轨上下文时：优先豁免开火/战斗音效，仅在路径明确命中动作词元时归入动作类，避免误伤瞄具变倍/锁定提示音
        if (isExemptCombatSound(soundLeaf, soundPath)) {
            return ActionCategory.EXEMPT;
        }
        ActionCategory bySound = matchCategoryTokens(soundPath, false);
        return bySound != null ? bySound : ActionCategory.EXEMPT;
    }

    public static boolean isShootAnimation(String normAnim) {
        if (normAnim == null || normAnim.isEmpty()) {
            return false;
        }
        if (normAnim.contains("fire_select") || normAnim.contains("fire_mode")) {
            return false;
        }
        return hasToken(normAnim, "shoot")
                || hasToken(normAnim, "fire")
                || hasToken(normAnim, "shot")
                || hasToken(normAnim, "recoil")
                || normAnim.startsWith("shoot")
                || normAnim.startsWith("fire");
    }

    private static boolean isReloadContinuationStage(String normAnim) {
        if (normAnim == null || normAnim.isEmpty()) {
            return false;
        }
        return hasToken(normAnim, "loop")
                || hasToken(normAnim, "insert")
                || hasToken(normAnim, "end")
                || hasToken(normAnim, "finish")
                || hasToken(normAnim, "outro");
    }

    private static boolean isStrictlyExemptFeedbackOrExplosion(String leaf) {
        if (leaf.isEmpty()) {
            return false;
        }
        return leaf.contains("head_hit")
                || leaf.contains("flesh_hit")
                || leaf.contains("dry_fire")
                || leaf.contains("dryfire")
                || leaf.contains("fire_select")
                || hasToken(leaf, "kill")
                || hasToken(leaf, "explode")
                || hasToken(leaf, "explosion")
                || hasToken(leaf, "exp")
                || hasToken(leaf, "ricochet")
                || hasToken(leaf, "whizz");
    }

    private static boolean isExemptCombatSound(String leaf, String fullPath) {
        if (leaf.isEmpty()) {
            return false;
        }
        if (isStrictlyExemptFeedbackOrExplosion(leaf)) {
            return true;
        }
        return hasToken(leaf, "shoot")
                || hasToken(leaf, "silence")
                || hasToken(leaf, "silenced")
                || hasToken(leaf, "fire")
                || hasToken(leaf, "shot")
                || hasToken(leaf, "impact")
                || hasToken(leaf, "hit")
                || hasToken(leaf, "casing")
                || hasToken(leaf, "shell")
                || hasToken(leaf, "bounce")
                || leaf.startsWith("shoot")
                || leaf.startsWith("silence")
                || hasToken(fullPath, "shoot_3p")
                || hasToken(fullPath, "silence_3p");
    }

    private static ActionCategory matchCategoryTokens(String text, boolean includePassive) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        if (text.contains("put_away") || text.contains("putaway")
                || hasToken(text, "holster") || hasToken(text, "unequip") || hasToken(text, "stow")) {
            return ActionCategory.ACTION_PUT_AWAY;
        }
        if (hasToken(text, "inspect") || text.contains("look_at")) {
            return ActionCategory.ACTION_INSPECT;
        }
        if (hasToken(text, "reload") || hasToken(text, "unload")
                || text.contains("mag_out") || text.contains("mag_in")
                || text.contains("clip_out") || text.contains("clip_in")
                || text.contains("shell_insert") || text.contains("insert_shell")) {
            return ActionCategory.ACTION_RELOAD;
        }
        if (hasToken(text, "bolt") || hasToken(text, "blot")
                || hasToken(text, "chamber") || hasToken(text, "pump")
                || hasToken(text, "cock") || hasToken(text, "lever")) {
            return ActionCategory.ACTION_BOLT;
        }
        if (hasToken(text, "morph") || hasToken(text, "transform")
                || text.contains("switch_mode") || text.contains("mode_switch")
                || text.contains("change_a_to_b") || text.contains("change_b_to_a")
                || text.contains("switch_to")) {
            return ActionCategory.ACTION_MORPH;
        }
        if (hasToken(text, "melee") || hasToken(text, "swing")
                || hasToken(text, "attack") || hasToken(text, "slash")
                || hasToken(text, "stab") || hasToken(text, "combo")
                || hasToken(text, "bayonet") || hasToken(text, "stock")
                || hasToken(text, "bash") || hasToken(text, "shove")
                || hasToken(text, "skill")
                || text.contains("short_attack") || text.contains("great_attack")
                || text.contains("heavy_attack") || text.contains("light_attack")) {
            return ActionCategory.ACTION_MELEE;
        }
        if (hasToken(text, "draw") || hasToken(text, "equip")
                || hasToken(text, "deploy") || text.contains("take_out")
                || hasToken(text, "unholster") || hasToken(text, "pullout")
                || hasToken(text, "unsheath") || text.contains("first_raise")
                || hasToken(text, "raise") || hasToken(text, "ready")) {
            return ActionCategory.ACTION_DRAW;
        }
        if (includePassive && (hasToken(text, "idle") || hasToken(text, "walk")
                || hasToken(text, "run") || hasToken(text, "sprint")
                || hasToken(text, "aim") || hasToken(text, "ads"))) {
            return ActionCategory.ACTION_PASSIVE;
        }
        return null;
    }

    static boolean hasToken(String s, String token) {
        int idx = 0;
        int tLen = token.length();
        int sLen = s.length();
        while ((idx = s.indexOf(token, idx)) >= 0) {
            boolean leftBoundary = (idx == 0) || !isAlphaOnly(s.charAt(idx - 1));
            int end = idx + tLen;
            boolean rightBoundary = (end == sLen) || !isAlphaOnly(s.charAt(end));
            if (leftBoundary && rightBoundary) {
                return true;
            }
            idx = idx + 1;
        }
        return false;
    }

    private static boolean isAlphaOnly(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String extractResourcePath(String soundId) {
        if (soundId == null || soundId.isEmpty()) {
            return "";
        }
        String lower = soundId.trim().toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        return colon >= 0 ? lower.substring(colon + 1) : lower;
    }

    private static String extractLeafName(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('.'));
        return slash >= 0 ? path.substring(slash + 1) : path;
    }
}
