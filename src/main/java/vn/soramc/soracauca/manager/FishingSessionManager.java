package vn.soramc.soracauca.manager;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.*;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Động cơ đấu cá tập trung chạy chung trên 1 scheduler 2-tick (100ms) giúp tối ưu MSPT.
 * v1.3.0:
 * - Kéo theo nhịp 1 giây / 1 click + Đếm ngược thời gian (Countdown) cho cá khủng.
 * - Chống spam click: spam sẽ làm đứt cước ngay ("Ôi thôi đứt cước rồi!").
 * - Hết thời gian: 50% đứt cước / 50% bị cá lôi xuống nước gây dame + dìm + Yếu Đuối + Mù Quáng + Mất Oxy.
 * - Cá phản công cắn & Boss tụ khí sát thương cao, có Global Attack Cooldown và đóng băng timer khi né đòn.
 * - Tương thích Bedrock/PojavLauncher (lọc duplicate packet) & Vulcan Anti-Cheat (giới hạn lực kéo).
 */
public final class FishingSessionManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final RodManager rodManager;
    private final FishManager fishManager;
    private final StatsManager statsManager;

    public static final int MAX_COOP_HELPERS = 5;
    public static final double CROCODILE_MAX_HEALTH = 2000.0;
    public static final int CROCODILE_SKY_TOSS_BLOCKS = 100;

    private final Map<UUID, FishingSession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> helperToOwner = new ConcurrentHashMap<>();
    public static final long CROCODILE_BITE_COOLDOWN_MS = 900L;

    private final Map<UUID, LandBossEncounter> landBosses = new ConcurrentHashMap<>();
    private final Set<UUID> swallowBypassTotem = ConcurrentHashMap.newKeySet();
    private final Set<UUID> inLandBossDamage = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PostTimeoutDrag> postTimeoutDrags = new ConcurrentHashMap<>();
    private final Map<UUID, Long> skillCooldowns = new ConcurrentHashMap<>();

    public static final class LandBossEncounter {
        public final UUID entityId;
        public final UUID ownerId;
        public final String ownerName;
        public final CaughtFish fish;
        public final FishSpecies species;
        public final BossBar bossBar;
        public final Set<UUID> barViewers = ConcurrentHashMap.newKeySet();
        public int ticksAlive = 0;
        public int skyTossCooldownCycles = 85; // ~8.5s đầu trước cú ném đầu tiên
        public int skyTossTelegraphCycles = 0;
        public int swallowCooldownCycles = 150; // ~15s đầu trước cú nuốt chửng đầu tiên
        public int swallowTelegraphCycles = 0;
        public final Map<UUID, Long> lastBiteMs = new ConcurrentHashMap<>();
        public double lastDisplayedHp = -1.0;

        LandBossEncounter(UUID entityId, UUID ownerId, String ownerName, CaughtFish fish, FishSpecies species, BossBar bossBar) {
            this.entityId = entityId;
            this.ownerId = ownerId;
            this.ownerName = ownerName;
            this.fish = fish;
            this.species = species;
            this.bossBar = bossBar;
        }
    }
    private final Set<UUID> showcaseEntities = ConcurrentHashMap.newKeySet();
    private BukkitTask mainTask;

    public enum PullTiming {
        DUPLICATE_IGNORE,
        SPAM,
        VALID
    }

    public enum PullStyle {
        RHYTHM_SINGLE,
        SPAM_FRENZY
    }

    private static final class PostTimeoutDrag {
        final Location waterTarget;
        int remainingCycles;

        PostTimeoutDrag(Location waterTarget, int remainingCycles) {
            this.waterTarget = waterTarget;
            this.remainingCycles = remainingCycles;
        }
    }

    public static final class FishingSession {
        public final UUID playerId;
        public CaughtFish fish;
        public FishSpecies species;
        public final RodTier rod;
        public final String rodUid;
        public final CombatMode mode;
        public final Location anchorLoc;
        public final boolean lava;
        public final BossBar bossBar;
        public LivingEntity visualFish;
        public ItemDisplay starDisplay;

        // Rhythm click / Spam Frenzy & countdown state
        public final PullStyle pullStyle;
        public int requiredClicks;
        public int clicksDone = 0;
        public int spamCombo = 0;
        public int maxCountdownCycles; // 1 cycle = 2 ticks = 0.1s
        public int remainingCycles;
        public long lastPullMillis = 0L;
        long lastSkillMillis = 0L;
        long lastSneakTapMs = 0L;
        public int spamStrikes = 0;
        public int consecutiveGoodPulls = 0;

        public double tension = 0.0; // 0..100
        public int overTensionTicks = 0;
        public int elapsedTicks = 0;

        // Enrage & Skill buffs
        public int enragedTicks = 0;
        public int stunnedTicks = 0;
        public int tensionFreezeTicks = 0;

        // Counter-attacks & Global Attack Cooldown
        public int attackCooldownTicks = 12; // 1.2s grace at session start
        public int biteTelegraphTicks = 0;
        int sonicTelegraphTicks = 0;
        int sonicCooldownTicks = 65;

        // Special monster skill telegraph (BREACH_SLAM / TENTACLE_GRAB / TRIDENT_THROW / DEITY_WRATH)
        public int specialTelegraphTicks = 0;
        public int animationFreezeTicks = 0;
        public String activeSpecial = "NONE";
        int specialCooldownTicks = 35;

        // Mid-fight Abyssal Drag
        public int dragTicks = 0;
        public int dragEscapeClicks = 0;

        // v5.0: 5s silent hotbar grace (50 cycles = 5.0s, KHÔNG hiện timer), Predator Ambush, 3-Phase Boss, Counter & Siphon
        public int unheldRodCycles = 0;
        public int lineWarnCooldown = 0;
        public boolean predatorAmbushed = false;
        public double ambushBonus = 0.0;
        public int bossPhase = 1;
        public long lastVoidTeleportMs = 0L;
        public long lastBoatSmashMs = 0L;
        public int counterStanceCycles = 0;
        public long counterStartMs = 0L;
        public int siphonCycles = 0;

        // v5.1.0 & v5.2.0: Buff mồi, Phù phép, Cường hóa (+0..+10) & Hỗ trợ Co-op câu Boss
        public double baitCatchBonus = 0.0;
        public int baitPullDamage = 0;
        public int enchantLure = 0;
        public int enchantLuck = 0;
        public int upgEasy = 0;
        public int upgBossDmg = 0;
        public int upgRes = 0;
        public final Set<UUID> helpers = ConcurrentHashMap.newKeySet();
        public final Map<UUID, Long> helperLastPull = new ConcurrentHashMap<>();
        public final Map<UUID, Integer> helperSpamCombo = new ConcurrentHashMap<>();

        FishingSession(UUID playerId, CaughtFish fish, FishSpecies species, RodTier rod, String rodUid, CombatMode mode,
                       Location anchorLoc, boolean lava, BossBar bossBar, LivingEntity visualFish, ItemDisplay starDisplay,
                       PullStyle pullStyle, int requiredClicks, int maxCountdownCycles) {
            this.playerId = playerId;
            this.fish = fish;
            this.species = species;
            this.rod = rod;
            this.rodUid = rodUid;
            this.mode = mode;
            this.anchorLoc = anchorLoc;
            this.lava = lava;
            this.bossBar = bossBar;
            this.visualFish = visualFish;
            this.starDisplay = starDisplay;
            this.pullStyle = pullStyle;
            this.requiredClicks = requiredClicks;
            this.maxCountdownCycles = maxCountdownCycles;
            this.remainingCycles = maxCountdownCycles;
        }
    }

    public FishingSessionManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys,
                                 RodManager rodManager, FishManager fishManager, StatsManager statsManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.rodManager = rodManager;
        this.fishManager = fishManager;
        this.statsManager = statsManager;
        this.mainTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 2L, 2L);
    }

    /**
     * Pure helper (unit-testable): tính số nhịp click cần để kéo cá lên bờ.
     */
    public static int computeRequiredClicks(double weightKg, double rodPullPower, boolean netherStar) {
        int fallbackBase = netherStar ? 26 : (weightKg >= 10000.0 ? 22 : (weightKg >= 2500.0 ? 18 : (weightKg >= 500.0 ? 14 : (weightKg >= 100.0 ? 11 : 8))));
        return computeRequiredClicks(fallbackBase, weightKg, rodPullPower, netherStar);
    }

    /**
     * Pure helper (unit-testable): tính số nhịp click theo từng loài cá (baseClicks) + cân nặng - sức kéo của cần.
     * Kẹp trong [6, 30] để trận câu dài và đa dạng hơn theo từng loài mà vẫn không mỏi tay trên Bedrock/Pojav.
     */
    public static int computeRequiredClicks(int speciesBaseClicks, double weightKg, double rodPullPower, boolean netherStar) {
        int base = Math.max(6, Math.min(28, speciesBaseClicks));
        int weightBonus = 0;
        if (netherStar || weightKg >= 15000.0) weightBonus = 4;
        else if (weightKg >= 3000.0) weightBonus = 3;
        else if (weightKg >= 600.0) weightBonus = 2;
        else if (weightKg >= 100.0) weightBonus = 1;
        int rodBonus = rodPullPower <= 1.2 ? 0 : Math.min(4, (int) Math.floor((rodPullPower - 1.0) / 1.25));
        return Math.max(6, Math.min(30, base + weightBonus - rodBonus));
    }

    /**
     * Pure helper (unit-testable): tính thời gian đếm ngược (giây) tỷ lệ theo số click (trần 55s).
     */
    /**
     * Pure helper (unit-testable): tính số nhịp click cho trận Boss Đại Chiến (50 - 100 lần click).
     * Tỉ lệ theo cân nặng & độ hiếm, cần xịn giảm nhẹ nhưng luôn nằm trong [minClicks, maxClicks].
     */
    public static int computeBossMarathonClicks(int minClicks, int maxClicks, double weightKg, double rodPullPower, boolean ultraBoss, double rollUnit) {
        int lo = Math.max(30, minClicks);
        int hi = Math.max(lo, Math.min(120, maxClicks));
        double clampedRoll = Math.max(0.0, Math.min(1.0, rollUnit));
        double weightFactor = Math.min(0.25, Math.log10(Math.max(10.0, weightKg)) / 22.0);
        double ultraBonus = ultraBoss ? 0.15 : 0.0;
        double rodRelief = rodPullPower <= 1.2 ? 0.0 : Math.min(0.20, (rodPullPower - 1.0) * 0.032);
        double ratio = Math.max(0.0, Math.min(1.0, clampedRoll * 0.78 + weightFactor + ultraBonus - rodRelief));
        return Math.max(lo, Math.min(hi, (int) Math.round(lo + (hi - lo) * ratio)));
    }

    public static double computeTimeLimitSeconds(int requiredClicks) {
        if (requiredClicks >= 50) {
            return Math.max(58.0, Math.min(150.0, requiredClicks * 1.18 + 6.0));
        }
        return Math.max(8.5, Math.min(55.0, requiredClicks * 1.45 + 3.5));
    }

    public static double computeTimeLimitSeconds(int requiredClicks, boolean rareOrBoss, double rareTimeMultiplier) {
        double base = computeTimeLimitSeconds(requiredClicks);
        if (!rareOrBoss) return base;
        double safeMult = Math.max(0.75, Math.min(1.0, rareTimeMultiplier));
        // Đảm bảo vẫn khả thi toán học cho cả Java & Bedrock/4G (kể cả trận Boss 50-100 click)
        double minFair = requiredClicks >= 50
                ? Math.max(55.0, requiredClicks * 1.05 + 10.0)
                : Math.max(7.5, requiredClicks * 1.22 + 4.5);
        return Math.max(minFair, base * safeMult);
    }

    /**
     * Pure helper (unit-testable): chuẩn hóa tỉ lệ tự đứt dây theo tổng số click gốc (baseClicks)
     * để dù 8 click hay 28 click thì xác suất đứt cả trận vẫn ổn định (~6%–22%) và giảm nhờ cần xịn.
     */
    public static int stepOverTensionTicks(double tensionBeforeDecay, int currentOverTensionTicks) {
        if (tensionBeforeDecay >= 96.0) {
            return currentOverTensionTicks + 1;
        }
        return Math.max(0, currentOverTensionTicks - 1);
    }

    /**
     * Từ Cần Netherite (Bậc 9) trở lên, dây câu dài hơn dần (+10 block ở bậc 9, +2.5 block mỗi bậc tiếp theo, tối đa 80 block).
     */
    public static double computeEffectiveMaxLineLength(double baseLineLength, int rodTier) {
        double clampedBase = Math.max(30.0, Math.min(50.0, baseLineLength));
        if (rodTier < 9) return clampedBase;
        return Math.min(80.0, clampedBase + 10.0 + (rodTier - 9) * 2.5);
    }

    /**
     * Hệ số giảm tỉ lệ đứt cước cho Cần từ Netherite (Bậc 9) trở lên: 0.65 (-35%) ở bậc 9 giảm dần về 0.30 (-70%) ở bậc 18.
     */
    public static double computeTierSnapMitigation(int rodTier) {
        if (rodTier < 9) return 1.0;
        return Math.max(0.30, 0.65 - (rodTier - 9) * 0.04);
    }

    public static double computeRandomSnapChance(boolean rareOrBoss, double rodTensionResist, double targetFightBase, double targetFightRareBonus) {
        return computeRandomSnapChance(12, rareOrBoss, rodTensionResist, targetFightBase, targetFightRareBonus);
    }

    public static double computeRandomSnapChance(int baseClicks, boolean rareOrBoss, double rodTensionResist, double targetFightBase, double targetFightRareBonus) {
        double targetFight = Math.max(0.02, targetFightBase) + (rareOrBoss ? Math.max(0.0, targetFightRareBonus) : 0.0);
        double resistDiv = Math.max(0.75, rodTensionResist);
        double adjustedFight = Math.max(0.03, Math.min(0.28, targetFight / resistDiv));
        int clicks = Math.max(6, baseClicks);
        double perPull = 1.0 - Math.pow(1.0 - adjustedFight, 1.0 / clicks);
        return Math.max(0.0004, Math.min(0.035, perPull));
    }

    /**
     * Pure helper (unit-testable): phân loại khoảng thời gian giữa 2 lần click (chống spam + lọc duplicate Bedrock/offhand).
     */
    public static PullTiming evaluatePullInterval(long deltaMs, long duplicateMs, long minIntervalMs) {
        if (deltaMs < duplicateMs) {
            return PullTiming.DUPLICATE_IGNORE;
        }
        if (deltaMs < minIntervalMs) {
            return PullTiming.SPAM;
        }
        return PullTiming.VALID;
    }

    /**
     * Pure helper (unit-testable): tính lượng độ bền giáp bị cá cắn/phá thêm.
     * Có tôn trọng né đòn (giảm 65%) và phù phép Unbreaking (Chậm Hỏng).
     */
    public static int computeArmorShred(int baseShred, boolean dodged, int unbreakingLevel) {
        if (baseShred <= 0) return 0;
        double raw = dodged ? Math.ceil(baseShred * 0.35) : baseShred;
        double unbreakingDiv = 1.0 + Math.max(0, unbreakingLevel) * 0.45;
        return Math.max(1, (int) Math.round(raw / unbreakingDiv));
    }

    /**
     * Pure helper (unit-testable, v5.2.0): tính mục tiêu SPAM CLICK từ 500 đến 10,000 (Boss cực khó tới 10,000 điểm).
     */
    public static int computeSpamFrenzyTarget(int minTarget, int maxTarget, double weightKg, boolean bossOrOtherDim, double rollUnit) {
        int lo = Math.max(500, minTarget);
        int hi = Math.max(lo, Math.min(10000, maxTarget));
        double clamped = Math.max(0.0, Math.min(1.0, rollUnit));
        double weightBias = Math.min(0.22, Math.log10(Math.max(10.0, weightKg)) / 24.0);
        double bossBias = bossOrOtherDim ? 0.22 : 0.0;
        double ratio = Math.max(0.0, Math.min(1.0, clamped * 0.78 + weightBias + bossBias));
        int raw = (int) Math.round(lo + (hi - lo) * ratio);
        int snapped = ((raw + 25) / 50) * 50;
        return Math.max(lo, Math.min(hi, snapped));
    }

    /**
     * Pure helper (unit-testable, v4.0.0): điểm cộng mỗi cú click trong chế độ SPAM CLICK.
     * Nếu basePowerPerClick == 1 thì đếm đúng 1:1 từng click thô.
     */
    public static int computeSpamFrenzyIncrement(int basePowerPerClick, int comboStreak) {
        int base = Math.max(1, basePowerPerClick);
        if (base == 1) return 1;
        double comboMult = Math.min(1.65, 1.0 + Math.max(0, comboStreak) * 0.015);
        return Math.max(base, (int) Math.round(base * comboMult));
    }

    /**
     * Pure helper (unit-testable, v5.2.0): tính Dame kéo mỗi cú click ở chế độ RHYTHM_SINGLE.
     * Bình thường = 1; cường hóa Dame Boss (+1..+3), phù phép Lure/Luck (+1..+2), và Mồi (+0..+3) cộng dồn lên tới 2..8 nhịp/click.
     */
    public static int computeRhythmClickDamage(int upgBossDmg, int lureLevel, int luckOfTheSeaLevel, int baitPullDamage) {
        int dmg = 1;
        if (upgBossDmg >= 10) dmg += 3;
        else if (upgBossDmg >= 7) dmg += 2;
        else if (upgBossDmg >= 3) dmg += 1;

        int maxEnch = Math.max(0, Math.max(lureLevel, luckOfTheSeaLevel));
        if (lureLevel >= 5 && luckOfTheSeaLevel >= 5) dmg += 2;
        else if (maxEnch >= 3) dmg += 1;

        dmg += Math.max(0, Math.min(4, baitPullDamage));
        return Math.max(1, Math.min(8, dmg));
    }

    /**
     * Pure helper (unit-testable, v5.2.0): tính điểm cộng mỗi cú click ở chế độ SPAM_FRENZY có cộng Dame từ cường hóa, phù phép & mồi.
     */
    public static int computeSpamClickDamage(int basePowerPerClick, int comboStreak, int upgBossDmg,
                                             int lureLevel, int luckOfTheSeaLevel, int baitPullDamage) {
        int baseGain = computeSpamFrenzyIncrement(basePowerPerClick, comboStreak);
        int enchBonus = (lureLevel >= 5 && luckOfTheSeaLevel >= 5) ? 2 : (Math.max(lureLevel, luckOfTheSeaLevel) >= 3 ? 1 : 0);
        double mult = 1.0 + Math.max(0, upgBossDmg) * 0.10 + enchBonus * 0.20 + Math.max(0, baitPullDamage) * 0.28;
        return Math.max(baseGain, (int) Math.round(baseGain * mult));
    }

    /**
     * Pure helper (unit-testable, v5.2.0): tỉ lệ câu Boss thành công sau khi vượt qua trận đấu cực khó (cao hơn rõ rệt, trần 98%).
     */
    public static double computeBossCatchSuccessRate(double baseRate, int rodTier, double baitCatchBonus, int upgBossDmg, int helperCount) {
        double clampedBase = Math.max(0.20, Math.min(1.0, baseRate));
        double rodBonus = rodTier >= 9 ? (rodTier - 8) * 0.015 : 0.0;
        double coopBonus = Math.min(0.10, Math.max(0, helperCount) * 0.025);
        return Math.min(0.98, clampedBase + rodBonus + Math.max(0.0, baitCatchBonus) + Math.max(0, upgBossDmg) * 0.02 + coopBonus);
    }

    /**
     * Pure helper (unit-testable, v5.3.0): tính Levitation {amplifier, durationTicks} để ném người chơi lên đúng ~targetBlocks (100 block).
     * Công thức vanilla Minecraft: tốc độ bay = 0.9 * (amplifier + 1) blocks/giây -> an toàn 100% với Vulcan Anti-Cheat & Bedrock/Geyser.
     */
    public static int[] computeSkyTossLevitation(int targetBlocks) {
        int clamped = Math.max(20, Math.min(200, targetBlocks));
        int amplifier = 49; // Level 50 -> 45.0 blocks/giây
        double blocksPerSec = 0.9 * (amplifier + 1);
        int durationTicks = Math.max(10, (int) Math.round((clamped / blocksPerSec) * 20.0));
        return new int[]{amplifier, durationTicks};
    }

    /**
     * Pure helper (unit-testable, v5.3.0): kiểm tra loài cá có phải Boss Cá Sấu leo lên bờ chiến đấu 2,000 HP hay không.
     */
    public static boolean isCrocodileLandBoss(FishSpecies sp) {
        return sp != null && ("giant_crocodile".equalsIgnoreCase(sp.id()) || "CROCODILE_LAND_BOSS".equalsIgnoreCase(sp.specialAbility()));
    }

    /**
     * Pure helper (unit-testable, v5.3.1): kiểm tra điều kiện nuốt chửng bỏ qua Totem khi ở trong tầm hàm Cá Sấu.
     */
    public static boolean isWithinSwallowRange(double distSq, double swallowRange) {
        double safeRange = Math.max(2.0, Math.min(12.0, swallowRange));
        return distSq <= safeRange * safeRange;
    }

    public boolean isSwallowBypassTotem(UUID playerId) {
        return playerId != null && swallowBypassTotem.contains(playerId);
    }

    /**
     * Pure helper (unit-testable, v5.3.2): chống spam đòn cắn & spam chat của Cá Sấu (tối thiểu 900ms mỗi nạn nhân).
     */
    public static boolean canLandBossBiteNow(long lastBiteAtMs, long nowMs, long cooldownMs) {
        return lastBiteAtMs <= 0L || (nowMs - lastBiteAtMs) >= Math.max(250L, cooldownMs);
    }

    /**
     * Pure helper (unit-testable, v4.0.0): thời gian đếm ngược công bằng cho chế độ SPAM CLICK (Java + Bedrock/Pojav).
     */
    public static double computeSpamTimeLimitSeconds(int target, int basePowerPerClick, double minSec, double maxSec) {
        int effPower = Math.max(1, basePowerPerClick);
        double avgPerClick = effPower == 1 ? 1.0 : effPower * 1.25;
        double estClicks = Math.ceil(Math.max(1, target) / avgPerClick);
        double fairNeeded = estClicks / 4.2 + 5.5;
        if (effPower <= 2) {
            return Math.max(minSec, Math.min(1200.0, fairNeeded));
        }
        double hi = Math.max(minSec, Math.max(maxSec, estClicks / 4.8 + 4.5));
        return Math.max(minSec, Math.min(hi, fairNeeded));
    }

    /**
     * Pure helper (unit-testable, v4.0.0): hệ số sức mạnh +50% cho cá thế giới khác (Nether & The End).
     */
    public static double computeOtherDimensionPowerMultiplier(boolean otherDimension, double configuredMult) {
        return otherDimension ? Math.max(1.0, Math.min(3.0, configuredMult)) : 1.0;
    }

    /**
     * Pure helper (unit-testable, v4.0.0): sát thương xuyên khiên (Nether/End/Boss chỉ bị khiên giảm ~32% thay vì 75%).
     */
    public static double computeShieldPiercedDamage(double rawDmg, boolean shieldBlocked, boolean piercesShield, double pierceMitigation) {
        if (!shieldBlocked) return Math.max(0.0, rawDmg);
        if (piercesShield) {
            double mit = Math.max(0.0, Math.min(0.65, pierceMitigation));
            return Math.max(0.5, rawDmg * (1.0 - mit));
        }
        return Math.max(0.0, rawDmg * 0.25);
    }

    /**
     * Pure helper (unit-testable, v4.0.0): ánh xạ scale logic (0.5..16.0) sang scale hiển thị an toàn cho ENDER_DRAGON (0.16..1.45).
     */
    /**
     * Pure helper (unit-testable, v4.0.0): kiểm tra tỉ lệ khuất phục Thần (~1%).
     */
    public static boolean rollDeityCatchSuccess(double configuredRate, double rollUnit) {
        double rate = Math.max(0.001, Math.min(0.25, configuredRate));
        return rollUnit < rate;
    }

    /**
     * Pure helper (unit-testable, v4.0.1): tính vector kéo người chơi thẳng về vị trí con cá (nước xa bờ / hồ Lava / vực The Void), an toàn không NaN & thân thiện Vulcan.
     */
    public static Vector computeHazardPullVector(Location playerLoc, Location targetLoc, double horizSpeed, double yBoost) {
        if (playerLoc == null || targetLoc == null) return new Vector(0, 0, 0);
        Vector pull = targetLoc.toVector().subtract(playerLoc.toVector()).setY(0);
        if (pull.lengthSquared() <= 1e-4) {
            return new Vector(0, Math.max(-0.30, Math.min(0.32, yBoost)), 0);
        }
        double clampedH = Math.max(0.15, Math.min(0.82, horizSpeed));
        double clampedY = Math.max(-0.30, Math.min(0.38, yBoost));
        return pull.normalize().multiply(clampedH).setY(clampedY);
    }

    public static double computeVisualEntityScale(EntityType type, double logicalScale) {
        if (type == EntityType.ENDER_DRAGON) {
            return Math.max(0.16, Math.min(1.45, 0.16 + (Math.max(0.5, Math.min(16.0, logicalScale)) / 16.0) * 1.29));
        }
        return Math.max(0.5, Math.min(16.0, logicalScale));
    }

    public boolean hasActiveSession(UUID playerId) {
        return sessions.containsKey(playerId);
    }

    public boolean isRodLockedInSession(UUID playerId, String rodUid) {
        if (rodUid == null) return false;
        FishingSession s = sessions.get(playerId);
        return s != null && rodUid.equals(s.rodUid);
    }

    public boolean isBiteTelegraphActive(UUID playerId) {
        return isDangerTelegraphActive(playerId);
    }

    public boolean isDangerTelegraphActive(UUID playerId) {
        FishingSession s = sessions.get(playerId);
        return s != null && (s.biteTelegraphTicks > 0 || s.sonicTelegraphTicks > 0 || s.specialTelegraphTicks > 0);
    }

    public boolean hasAnyBossSession() {
        return !sessions.isEmpty();
    }

    public boolean isHelpingSession(UUID playerId) {
        UUID ownerId = helperToOwner.get(playerId);
        if (ownerId == null) return false;
        FishingSession s = sessions.get(ownerId);
        if (s == null || !s.helpers.contains(playerId)) {
            helperToOwner.remove(playerId);
            return false;
        }
        return true;
    }

    public boolean isBossSession(FishingSession s) {
        if (s == null) return false;
        return s.fish.netherStar()
                || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM)
                || FishManager.isWorldDeityId(s.species.id())
                || s.requiredClicks >= 50
                || s.pullStyle == PullStyle.SPAM_FRENZY;
    }

    public void detachHelper(UUID helperId, boolean silent) {
        UUID ownerId = helperToOwner.remove(helperId);
        if (ownerId == null) return;
        FishingSession s = sessions.get(ownerId);
        if (s != null) {
            s.helpers.remove(helperId);
            s.helperLastPull.remove(helperId);
            s.helperSpamCombo.remove(helperId);
            Player helper = Bukkit.getPlayer(helperId);
            if (helper != null && helper.isOnline()) {
                helper.hideBossBar(s.bossBar);
                if (!silent) {
                    helper.sendActionBar(MM.deserialize("<gray>Bạn đã rời khỏi trận hỗ trợ câu Boss."));
                }
            }
        }
    }

    /**
     * v5.2.0: Cho phép người chơi khác quăng cần hoặc click vào Boss để hỗ trợ đồng đội kéo Boss!
     * Khi câu thành công, toàn bộ Boss & vật phẩm rơi từ Boss sẽ rơi vào túi của người câu xuất hiện Boss.
     */
    public boolean tryJoinBossAssist(Player helper, Location targetLoc, ItemStack rodItem) {
        if (helper == null || targetLoc == null || targetLoc.getWorld() == null) return false;
        if (sessions.containsKey(helper.getUniqueId())) return false;
        if (rodManager.getRodTier(rodItem) == null) return false;

        UUID existingOwner = helperToOwner.get(helper.getUniqueId());
        if (existingOwner != null && sessions.containsKey(existingOwner)) {
            return true; // Đang hỗ trợ rồi
        }

        FishingSession best = null;
        double bestDistSq = 12.0 * 12.0; // bán kính 12 block quanh Boss
        for (FishingSession s : sessions.values()) {
            if (s.playerId.equals(helper.getUniqueId())) continue;
            if (!isBossSession(s)) continue;
            if (s.anchorLoc.getWorld() == null || !s.anchorLoc.getWorld().equals(targetLoc.getWorld())) continue;
            Location bossLoc = (s.visualFish != null && s.visualFish.isValid()) ? s.visualFish.getLocation() : s.anchorLoc;
            double dSq = Math.min(bossLoc.distanceSquared(targetLoc), s.anchorLoc.distanceSquared(targetLoc));
            if (dSq <= bestDistSq) {
                bestDistSq = dSq;
                best = s;
            }
        }
        if (best == null) return false;

        if (best.helpers.size() >= MAX_COOP_HELPERS) {
            helper.sendActionBar(MM.deserialize("<yellow>Trận Boss này đã đủ tối đa <white>" + MAX_COOP_HELPERS + " <yellow>người hỗ trợ!"));
            return false;
        }

        best.helpers.add(helper.getUniqueId());
        helperToOwner.put(helper.getUniqueId(), best.playerId);
        helper.showBossBar(best.bossBar);

        Player owner = Bukkit.getPlayer(best.playerId);
        String ownerName = owner != null ? owner.getName() : "đồng đội";
        helper.playSound(helper.getLocation(), Sound.BLOCK_BELL_USE, 0.7f, 1.35f);
        helper.sendMessage(MM.deserialize(config.prefix()
                + "<aqua><bold>🤝 HỖ TRỢ!</bold> <yellow>Bạn đã móc cần phụ <white>" + ownerName
                + " <yellow>kéo <gold>" + best.fish.effectiveName().replace("<", "").replace(">", "") + "<yellow>!"));
        if (owner != null && owner.isOnline()) {
            owner.playSound(owner.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.35f);
            owner.sendMessage(MM.deserialize(config.prefix()
                    + "<aqua><bold>🤝 ĐỒNG ĐỘI!</bold> <white>" + helper.getName()
                    + " <green>đã tham gia phụ kéo Boss!"));
        }
        return true;
    }

    public boolean tryJoinBossAssistByEntity(Player helper, Entity clickedEntity, ItemStack rodItem) {
        if (helper == null || clickedEntity == null || rodManager.getRodTier(rodItem) == null) return false;
        if (sessions.containsKey(helper.getUniqueId())) return false;
        for (FishingSession s : sessions.values()) {
            if (s.playerId.equals(helper.getUniqueId())) continue;
            if (!isBossSession(s)) continue;
            boolean match = (s.visualFish != null && s.visualFish.getUniqueId().equals(clickedEntity.getUniqueId()))
                    || (s.starDisplay != null && s.starDisplay.getUniqueId().equals(clickedEntity.getUniqueId()));
            if (match) {
                return tryJoinBossAssist(helper, clickedEntity.getLocation(), rodItem);
            }
        }
        return false;
    }

    public void handleHelperPull(Player helper, ItemStack rodItem) {
        UUID ownerId = helperToOwner.get(helper.getUniqueId());
        if (ownerId == null) return;
        FishingSession s = sessions.get(ownerId);
        Player owner = Bukkit.getPlayer(ownerId);
        if (s == null || owner == null || !owner.isOnline()) {
            detachHelper(helper.getUniqueId(), true);
            return;
        }
        if (rodManager.getRodTier(rodItem) == null) {
            helper.sendActionBar(MM.deserialize("<red>Hãy cầm Cần Câu Soracauca để tiếp tục hỗ trợ kéo Boss!"));
            return;
        }
        double baseLineLen = Math.max(30.0, Math.min(50.0, config.main().getDouble("fishing.line-max-length-blocks", 42.0)));
        double maxHelperDist = computeEffectiveMaxLineLength(baseLineLen, s.rod.tier());
        if (!helper.getWorld().equals(s.anchorLoc.getWorld()) || helper.getLocation().distanceSquared(s.anchorLoc) > maxHelperDist * maxHelperDist) {
            detachHelper(helper.getUniqueId(), false);
            return;
        }

        long nowMs = System.currentTimeMillis();
        long lastMs = s.helperLastPull.getOrDefault(helper.getUniqueId(), 0L);

        int helperUpgDmg = 0;
        if (rodItem.hasItemMeta()) {
            helperUpgDmg = rodItem.getItemMeta().getPersistentDataContainer().getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
        }
        int helperLure = rodItem.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LURE);
        int helperLuck = rodItem.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LUCK_OF_THE_SEA);

        if (s.pullStyle == PullStyle.SPAM_FRENZY) {
            if (lastMs > 0L && (nowMs - lastMs) < 80L) return;
            int combo = s.helperSpamCombo.getOrDefault(helper.getUniqueId(), 0);
            combo = (lastMs > 0L && (nowMs - lastMs) <= 350L) ? Math.min(60, combo + 1) : Math.max(0, combo - 3);
            s.helperSpamCombo.put(helper.getUniqueId(), combo);
            s.helperLastPull.put(helper.getUniqueId(), nowMs);

            int basePower = config.main().getInt("v4-mechanics.spam-power-per-click", 18);
            int gain = computeSpamClickDamage(basePower, combo, helperUpgDmg, helperLure, helperLuck, 0);
            s.clicksDone = Math.min(s.requiredClicks, s.clicksDone + gain);

            float pitch = 0.95f + 0.85f * ((float) s.clicksDone / Math.max(1, s.requiredClicks));
            helper.playSound(helper.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.55f, pitch);
            s.anchorLoc.getWorld().spawnParticle(s.lava ? Particle.LAVA : Particle.SPLASH, s.anchorLoc, 6, 0.45, 0.3, 0.45, 0.1);
            helper.sendActionBar(MM.deserialize("<aqua>🤝 Phụ kéo <light_purple>+" + gain + " điểm <dark_gray>| <gold>"
                    + FishManager.formatNumber(s.clicksDone) + "/" + FishManager.formatNumber(s.requiredClicks)));
        } else {
            long minIntervalMs = config.main().getLong("rhythm.min-interval-ms", 480L);
            if (lastMs > 0L && (nowMs - lastMs) < minIntervalMs) {
                helper.sendActionBar(MM.deserialize("<yellow>⏳ Chờ nhịp phụ kéo... <gray>("
                        + FishManager.formatNumber(s.clicksDone) + "/" + FishManager.formatNumber(s.requiredClicks) + ")"));
                return;
            }
            s.helperLastPull.put(helper.getUniqueId(), nowMs);
            int gain = computeRhythmClickDamage(helperUpgDmg, helperLure, helperLuck, 0);
            s.clicksDone = Math.min(s.requiredClicks, s.clicksDone + gain);

            float pitch = 0.9f + 0.7f * ((float) s.clicksDone / Math.max(1, s.requiredClicks));
            helper.playSound(helper.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.75f, pitch);
            s.anchorLoc.getWorld().spawnParticle(s.lava ? Particle.LAVA : Particle.SPLASH, s.anchorLoc, 10, 0.5, 0.35, 0.5, 0.12);
            helper.sendActionBar(MM.deserialize("<aqua>🤝 Phụ kéo <green>+" + gain + " nhịp <dark_gray>| <gold>"
                    + FishManager.formatNumber(s.clicksDone) + "/" + FishManager.formatNumber(s.requiredClicks)));
        }

        if (s.clicksDone >= s.requiredClicks) {
            completeCatch(owner, s);
        }
    }

    public void handleQuit(UUID playerId) {
        postTimeoutDrags.remove(playerId);
        skillCooldowns.remove(playerId);
        for (LandBossEncounter enc : landBosses.values()) {
            enc.lastBiteMs.remove(playerId);
            enc.barViewers.remove(playerId);
        }
        detachHelper(playerId, true);
        FishingSession removed = sessions.remove(playerId);
        if (removed != null) {
            cleanupSession(Bukkit.getPlayer(playerId), removed, false);
        }
    }

    public void startSession(Player player, CaughtFish fish, RodTier rod, String rodUid, Location hookLoc, boolean lava) {
        startSession(player, fish, rod, rodUid, hookLoc, lava, 0.0);
    }

    public void startSession(Player player, CaughtFish fish, RodTier rod, String rodUid, Location hookLoc, boolean lava, double ambushBonus) {
        startSession(player, fish, rod, rodUid, hookLoc, lava, ambushBonus, 0.0, null);
    }

    public void startSession(Player player, CaughtFish fish, RodTier rod, String rodUid, Location hookLoc, boolean lava,
                             double ambushBonus, double baitCatchBonus, ItemStack rodItem) {
        startSession(player, fish, rod, rodUid, hookLoc, lava, ambushBonus, baitCatchBonus, 0, rodItem);
    }

    public void startSession(Player player, CaughtFish fish, RodTier rod, String rodUid, Location hookLoc, boolean lava,
                             double ambushBonus, double baitCatchBonus, int baitPullDamage, ItemStack rodItem) {
        if (sessions.containsKey(player.getUniqueId())) return;
        detachHelper(player.getUniqueId(), true);
        FishSpecies sp = fishManager.getSpecies(fish.speciesId());
        if (sp == null) return;

        // v5.3.0: Cá Sấu Cổ Đại phóng thẳng lên bờ thành Boss chiến đấu 2,000 HP (dùng Kiếm / Mace tấn công)!
        if (isCrocodileLandBoss(sp)) {
            spawnCrocodileLandBoss(player, fish, sp, hookLoc);
            return;
        }

        int upgEasy = 0, upgBossDmg = 0, upgRes = 0;
        int enchantLure = 0, enchantLuck = 0;
        if (rodItem != null) {
            enchantLure = rodItem.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LURE);
            enchantLuck = rodItem.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LUCK_OF_THE_SEA);
            if (rodItem.hasItemMeta()) {
                var pdc = rodItem.getItemMeta().getPersistentDataContainer();
                upgEasy = pdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
                upgBossDmg = pdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
                upgRes = pdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);
            }
        }

        if ("sea_guardian_sovereign".equalsIgnoreCase(sp.id()) && plugin.seaGuardianRaidManager() != null) {
            double raidChance = config.main().getDouble("sea-guardian-raid.trigger-chance-on-sovereign", 1.0);
            if (ThreadLocalRandom.current().nextDouble() < raidChance) {
                plugin.seaGuardianRaidManager().triggerRaid(player, hookLoc);
            }
        }
        boolean otherDim = lava || sp.voidFish() || hookLoc.getWorld().getEnvironment() != World.Environment.NORMAL;
        boolean isRareOrBoss = fish.netherStar() || sp.voidFish() || sp.weightChance() <= 20 || fish.sizeTier().isAtLeast(SizeTier.GOLEM);
        boolean isBossTier = fish.netherStar() || sp.baseClicks() >= 20 || fish.sizeTier().isAtLeast(SizeTier.GOLEM) || FishManager.isWorldDeityId(sp.id());

        double spamChance = config.main().getDouble("v4-mechanics.spam-frenzy-chance", 0.45);
        PullStyle pullStyle = ThreadLocalRandom.current().nextDouble() < spamChance
                ? PullStyle.SPAM_FRENZY
                : PullStyle.RHYTHM_SINGLE;

        int reqClicks;
        boolean bossMarathon = false;
        double timeSec;
        if (pullStyle == PullStyle.SPAM_FRENZY) {
            int minSpam = isBossTier
                    ? Math.max(4500, config.main().getInt("v4-mechanics.spam-min-clicks", 500) * 8)
                    : config.main().getInt("v4-mechanics.spam-min-clicks", 500);
            int maxSpam = isBossTier
                    ? config.main().getInt("v4-mechanics.spam-max-clicks", 10000)
                    : Math.min(3500, config.main().getInt("v4-mechanics.spam-max-clicks", 10000));
            int spamPower = config.main().getInt("v4-mechanics.spam-power-per-click", 18);
            reqClicks = computeSpamFrenzyTarget(minSpam, maxSpam, fish.weightKg(), isBossTier || otherDim, ThreadLocalRandom.current().nextDouble());
            timeSec = computeSpamTimeLimitSeconds(
                    reqClicks, spamPower,
                    config.main().getDouble("v4-mechanics.spam-min-seconds", 14.0),
                    config.main().getDouble("v4-mechanics.spam-max-seconds", 65.0)
            );
        } else {
            reqClicks = computeRequiredClicks(sp.baseClicks(), fish.weightKg(), rod.pullPower(), fish.netherStar());
            if (isBossTier) {
                double marathonChance = config.main().getDouble("v3-mechanics.boss-marathon-chance", 0.75);
                if (fish.netherStar() || sp.baseClicks() >= 26 || FishManager.isWorldDeityId(sp.id())) {
                    marathonChance = Math.min(0.95, marathonChance + 0.15);
                }
                if (ThreadLocalRandom.current().nextDouble() < marathonChance) {
                    int minM = config.main().getInt("v3-mechanics.boss-marathon-min-clicks", 65);
                    int maxM = config.main().getInt("v3-mechanics.boss-marathon-max-clicks", 90);
                    reqClicks = computeBossMarathonClicks(minM, maxM, fish.weightKg(), rod.pullPower(),
                            fish.netherStar() || sp.baseClicks() >= 26 || FishManager.isWorldDeityId(sp.id()), ThreadLocalRandom.current().nextDouble());
                    bossMarathon = true;
                }
            }
            double rareTimeMult = config.main().getDouble("v3-mechanics.rare-time-multiplier", 0.85);
            timeSec = computeTimeLimitSeconds(reqClicks, isRareOrBoss, rareTimeMult);
        }

        if (upgEasy > 0) {
            double easyScale = Math.max(0.70, 1.0 - upgEasy * 0.03);
            reqClicks = pullStyle == PullStyle.SPAM_FRENZY
                    ? Math.max(300, (int) Math.round(reqClicks * easyScale))
                    : Math.max(6, (int) Math.round(reqClicks * easyScale));
        }

        double timeMult = config.main().getDouble("rhythm.time-limit-multiplier", 1.0);
        int countdownCycles = Math.max(58, (int) Math.round(timeSec * Math.max(0.7, Math.min(1.5, timeMult)) * 10.0)) + upgEasy * 5;

        BossBar bar = BossBar.bossBar(
                buildBossBarTitle(fish, 0, reqClicks, countdownCycles, false, pullStyle),
                1.0f,
                pullStyle == PullStyle.SPAM_FRENZY ? BossBar.Color.PURPLE
                        : (bossMarathon ? BossBar.Color.RED : (fish.netherStar() ? BossBar.Color.YELLOW : BossBar.Color.GREEN)),
                BossBar.Overlay.NOTCHED_10
        );
        if (pullStyle == PullStyle.SPAM_FRENZY) {
            player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 0.75f, 1.35f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<light_purple><bold>⚡ SPAM CLICK!</bold> <yellow>Đạt <aqua><bold>"
                    + FishManager.formatNumber(reqClicks) + "</bold> <yellow>trong <white>" + String.format("%.1fs", countdownCycles / 10.0) + "</white>!"));
        } else if (bossMarathon) {
            player.playSound(player.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.80f, 0.75f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<dark_red><bold>🔥 CÁ BOSS!</bold> <yellow>Cần kéo <gold><bold>"
                    + reqClicks + " nhịp</bold><yellow>!"));
        }
        player.showBossBar(bar);

        // Spawn cá khổng lồ thật nổi trên mặt nước (an toàn cho cả ENDER_DRAGON & SHULKER)
        Location spawnLoc = hookLoc.clone().add(0, sp.entityType() == EntityType.ENDER_DRAGON ? 1.8 : 0.35, 0);
        LivingEntity visual = spawnSafeVisualEntity(
                spawnLoc, sp.entityType(), fish.scale(),
                MM.deserialize(fish.sizeTier().colorTag() + fish.effectiveName().replace("<", "").replace(">", ""))
        );

        ItemDisplay star = null;
        if (fish.netherStar()) {
            star = spawnLoc.getWorld().spawn(spawnLoc.clone().add(0, 1.0, 0), ItemDisplay.class, d -> {
                d.setItemStack(new ItemStack(Material.NETHER_STAR));
                d.setGlowing(true);
                d.setPersistent(false);
                d.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
            });
        }

        FishingSession session = new FishingSession(
                player.getUniqueId(), fish, sp, rod, rodUid, sp.combatMode(),
                spawnLoc, lava, bar, visual, star, pullStyle, reqClicks, countdownCycles
        );
        session.ambushBonus = Math.max(0.0, ambushBonus);
        session.baitCatchBonus = Math.max(0.0, baitCatchBonus);
        session.baitPullDamage = Math.max(0, baitPullDamage);
        session.enchantLure = enchantLure;
        session.enchantLuck = enchantLuck;
        session.upgEasy = upgEasy;
        session.upgBossDmg = upgBossDmg;
        session.upgRes = upgRes;
        sessions.put(player.getUniqueId(), session);

        player.playSound(player.getLocation(), Sound.BLOCK_BELL_USE, 0.75f, 0.75f);
        if (FishManager.isWorldDeityId(sp.id())) {
            player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.65f, 0.80f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<dark_red><bold>☄ CHẠM TRÁN THẦN CAI QUẢN!</bold> <gold>"
                    + fish.effectiveName().replace("<", "").replace(">", "")));
        } else {
            player.sendMessage(MM.deserialize(config.prefix() + "<gold><bold>⚡ DÍNH CÁ KHỦNG! </bold>"
                    + fish.sizeTier().colorTag() + fish.effectiveName().replace("<", "").replace(">", "")
                    + " <gray>— <aqua>" + FishManager.formatNumber(fish.weightKg()) + " kg"));
        }
    }

    public void handlePlayerPull(Player player) {
        if (player == null || !player.isOnline() || player.isDead()) return;
        FishingSession s = sessions.get(player.getUniqueId());
        if (s == null) return;

        // Nếu đang bị dìm dưới nước -> bấm để vùng thoát (không tính spam)
        if (s.dragTicks > 0) {
            long nowMs = System.currentTimeMillis();
            if (nowMs - s.lastPullMillis < 100L) return;
            s.lastPullMillis = nowMs;
            s.dragEscapeClicks++;
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 0.8f, 1.3f);
            int needed = config.main().getInt("combat.drag-escape-clicks", 5);
            if (s.dragEscapeClicks >= needed) {
                breakOutOfDrag(player, s);
            }
            return;
        }

        ItemStack mainHand = player.getInventory().getItemInMainHand();
        ItemStack offHand = player.getInventory().getItemInOffHand();
        String mainUid = rodManager.getRodUid(mainHand);
        String offUid = rodManager.getRodUid(offHand);
        if (!s.rodUid.equals(mainUid) && !s.rodUid.equals(offUid)) {
            player.sendActionBar(MM.deserialize("<red>Hãy cầm đúng cây Cần Câu đang dính cá trên tay!"));
            return;
        }

        long nowMs = System.currentTimeMillis();

        // v5.0: Thế Phản Kích (COUNTER_STANCE) với 400ms đệm ping cho Bedrock + chống đa đòn 250ms
        if (s.counterStanceCycles > 0 && (nowMs - s.counterStartMs) >= 400L) {
            if (s.lastPullMillis > 0L && (nowMs - s.lastPullMillis) < 250L) {
                return;
            }
            s.lastPullMillis = nowMs;
            double powerMult = getPowerMultiplier(s);
            double dmg = 6.5 * powerMult;
            s.tension = Math.min(96.0, s.tension + 24.0);
            player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.95f, 0.65f);
            player.sendActionBar(MM.deserialize("<dark_red><bold>⚡ BOSS PHẢN KÍCH!</bold> <red>-"
                    + String.format("%.1f", dmg) + " HP"));
            boolean survived = applyControlledDamage(player, dmg, DamageType.THORNS, config.main().getBoolean("combat.lethal-bite", true));
            if (!survived || player.isDead()) {
                sessions.remove(player.getUniqueId());
                failSession(player, s, "<dark_red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn đã gục ngã vì đòn Phản Kích của Boss!");
            }
            return;
        }

        // === CHẾ ĐỘ SPAM CLICK ĐIÊN CUỒNG (500 - 5,000) ===
        if (s.pullStyle == PullStyle.SPAM_FRENZY) {
            if (s.lastPullMillis > 0L && (nowMs - s.lastPullMillis) < 25L) {
                return; // Lọc gói đúp vật lý < 25ms
            }
            if (s.lastPullMillis > 0L && (nowMs - s.lastPullMillis) <= 350L) {
                s.spamCombo = Math.min(60, s.spamCombo + 1);
            } else {
                s.spamCombo = Math.max(0, s.spamCombo - 3);
            }
            s.lastPullMillis = nowMs;
            int basePower = config.main().getInt("v4-mechanics.spam-power-per-click", 18);
            int gain = computeSpamClickDamage(basePower, s.spamCombo, s.upgBossDmg, s.enchantLure, s.enchantLuck, s.baitPullDamage);
            s.clicksDone = Math.min(s.requiredClicks, s.clicksDone + gain);
            // Gai Phản Đòn của Giám Hộ Cao Niên khi đang dựng gai / nổi điên
            if ("elder_guardian_overlord".equals(s.species.id())
                    && (s.enragedTicks > 0 || s.specialTelegraphTicks > 0)
                    && ThreadLocalRandom.current().nextDouble() < 0.30) {
                player.playSound(player.getLocation(), Sound.ENCHANT_THORNS_HIT, 0.85f, 0.9f);
                boolean survived = applyControlledDamage(player, 2.5, DamageType.THORNS, config.main().getBoolean("combat.lethal-bite", true));
                if (!survived || player.isDead()) {
                    sessions.remove(player.getUniqueId());
                    failSession(player, s, "<dark_aqua><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn đã gục ngã bởi gai phản đòn của Giám Hộ Cao Niên!");
                    return;
                }
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>⚡ GAI GIÁM HỘ CAO NIÊN ĐÂM PHẢN ĐÒN! </bold><red>-2.5 HP"));
            }
            if (s.tensionFreezeTicks <= 0) {
                s.tension = Math.min(82.0, s.tension + (3.2 / Math.max(0.8, s.rod.tensionResist() + s.upgRes * 0.08)));
            }
            if (s.clicksDone % Math.max(1, basePower * 2) < gain || s.clicksDone >= s.requiredClicks) {
                float pitch = 0.95f + 0.85f * ((float) s.clicksDone / Math.max(1, s.requiredClicks));
                player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.70f, pitch);
                s.anchorLoc.getWorld().spawnParticle(s.lava ? Particle.LAVA : Particle.SPLASH, s.anchorLoc, 8, 0.55, 0.35, 0.55, 0.12);
            }
            if (checkAndTriggerPredatorAmbush(player, s)) {
                return;
            }
            if (s.clicksDone >= s.requiredClicks) {
                completeCatch(player, s);
            }
            return;
        }

        long dupMs = config.main().getLong("rhythm.duplicate-filter-ms", 120L);
        long minIntervalMs = config.main().getLong("rhythm.min-interval-ms", 750L);
        int maxSpamStrikes = Math.max(1, config.main().getInt("rhythm.max-spam-strikes", 3));

        if (s.lastPullMillis > 0L) {
            long delta = nowMs - s.lastPullMillis;
            PullTiming timing = evaluatePullInterval(delta, dupMs, minIntervalMs);
            if (timing == PullTiming.DUPLICATE_IGNORE) {
                return;
            }
            if (timing == PullTiming.SPAM) {
                s.lastPullMillis = nowMs;
                s.spamStrikes++;
                s.consecutiveGoodPulls = 0;
                s.tension = Math.min(100.0, s.tension + 34.0);

                boolean ultraSpamSnap = delta < 360L && s.spamStrikes >= 2;
                if (s.spamStrikes >= maxSpamStrikes || ultraSpamSnap) {
                    sessions.remove(player.getUniqueId());
                    failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn spam kéo quá nhanh làm đứt phăng dây câu, cá đã tuột mất!");
                    return;
                }
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.65f, 1.35f);
                player.sendActionBar(MM.deserialize("<red><bold>⚠ ĐỪNG SPAM!</bold> <yellow>Kéo đúng nhịp <gray>"
                        + s.spamStrikes + "/" + maxSpamStrikes));
                return;
            }
        }
        s.lastPullMillis = nowMs;

        // Kéo lúc cá đang Nổi Điên (đèn đỏ, chống auto-clicker 900ms)
        if (s.enragedTicks > 0 && s.tensionFreezeTicks <= 0) {
            s.tension = Math.min(100.0, s.tension + 28.0);
            double snapMit = computeTierSnapMitigation(s.rod.tier());
            double enragedSnap = config.main().getDouble("combat.enraged-pull-snap-chance", 0.25) * snapMit;
            if (s.tension >= 65.0 && ThreadLocalRandom.current().nextDouble() < enragedSnap) {
                sessions.remove(player.getUniqueId());
                failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn cố giật lúc cá đang nổi điên làm đứt phăng dây câu!");
                return;
            }
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.9f, 0.65f);
            player.sendActionBar(MM.deserialize("<red><bold>⚠ CÁ ĐANG NỔI ĐIÊN! </bold><yellow>Căng dây tăng vọt — cẩn thận đứt cước!"));
        }

        // Kiểm tra quá tải cần câu & xác suất cá vùng giật đứt cước
        boolean overloaded = s.fish.weightKg() > s.rod.maxSafeWeightKg();
        double overloadMult = overloaded
                ? Math.min(3.0, 1.35 + (s.fish.weightKg() / Math.max(50.0, s.rod.maxSafeWeightKg())) * 0.25)
                : 1.0;

        double effTensionResist = s.rod.tensionResist() + s.upgRes * 0.08;
        if (s.tensionFreezeTicks <= 0) {
            double tensionAdd = (overloaded ? 22.0 : 12.0) * overloadMult / Math.max(0.6, effTensionResist);
            s.tension = Math.min(100.0, s.tension + tensionAdd);
        }

        double snapMit = computeTierSnapMitigation(s.rod.tier());
        double snapChance = config.main().getDouble("combat.line-snap-chance", 0.08) * snapMit;
        if (s.tension >= 85.0 && s.tensionFreezeTicks <= 0 && ThreadLocalRandom.current().nextDouble() < snapChance * overloadMult) {
            sessions.remove(player.getUniqueId());
            failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Con cá vùng quá mạnh làm đứt dây câu!");
            return;
        }

        // Tỉ lệ tự đứt dây giữa trận do cá giằng mạnh (tăng độ khó, giảm nhẹ nhờ cần xịn)
        int snapGrace = s.requiredClicks >= 50 ? 5 : 3;
        if (s.tensionFreezeTicks <= 0 && s.clicksDone >= 1 && s.clicksDone < s.requiredClicks - snapGrace) {
            boolean rareOrBoss = s.fish.netherStar() || s.species.voidFish() || s.species.weightChance() <= 20 || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM);
            double rSnap = computeRandomSnapChance(
                    Math.max(s.species.baseClicks(), s.requiredClicks), rareOrBoss, effTensionResist,
                    config.main().getDouble("v3-mechanics.random-snap-base-chance", 0.12),
                    config.main().getDouble("v3-mechanics.random-snap-rare-bonus", 0.10)
            );
            if (ThreadLocalRandom.current().nextDouble() < rSnap * overloadMult * snapMit) {
                sessions.remove(player.getUniqueId());
                failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Con cá giật ngược bất ngờ khiến dây câu tự đứt phăng!");
                return;
            }
        }

        // v5.2.0: Nhịp kéo hợp lệ! Dame kéo (+1..+8/click) từ Cường hóa, Phù phép & Mồi câu
        int clickDmg = computeRhythmClickDamage(s.upgBossDmg, s.enchantLure, s.enchantLuck, s.baitPullDamage);
        s.clicksDone = Math.min(s.requiredClicks, s.clicksDone + clickDmg);
        if ("elder_guardian_overlord".equals(s.species.id())
                && (s.enragedTicks > 0 || s.specialTelegraphTicks > 0)) {
            player.playSound(player.getLocation(), Sound.ENCHANT_THORNS_HIT, 0.90f, 0.9f);
            boolean survived = applyControlledDamage(player, 3.5, DamageType.THORNS, config.main().getBoolean("combat.lethal-bite", true));
            if (!survived || player.isDead()) {
                sessions.remove(player.getUniqueId());
                failSession(player, s, "<dark_aqua><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn đã gục ngã bởi gai phản đòn của Giám Hộ Cao Niên!");
                return;
            }
            player.sendActionBar(MM.deserialize("<dark_aqua><bold>⚡ GAI PHẢN ĐÒN!</bold> <red>-3.5 HP"));
        }
        s.consecutiveGoodPulls++;
        if (s.consecutiveGoodPulls >= 2 && s.spamStrikes > 0) {
            s.spamStrikes--;
            s.consecutiveGoodPulls = 0;
        }

        float pitch = 0.9f + 0.7f * ((float) s.clicksDone / Math.max(1, s.requiredClicks));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.95f, pitch);
        s.anchorLoc.getWorld().spawnParticle(s.lava ? Particle.LAVA : Particle.SPLASH, s.anchorLoc, 16, 0.65, 0.45, 0.65, 0.14);

        if (checkAndTriggerPredatorAmbush(player, s)) {
            return;
        }
        if (s.clicksDone >= s.requiredClicks) {
            completeCatch(player, s);
        }
    }

    private boolean checkAndTriggerPredatorAmbush(Player player, FishingSession s) {
        if (s.predatorAmbushed || FishManager.isWorldDeityId(s.species.id())) return false;
        double pct = (double) s.clicksDone / Math.max(1, s.requiredClicks);
        if (pct < 0.65 || pct >= 0.94) return false;
        s.predatorAmbushed = true;
        double baseChance = config.main().getDouble("v5-mechanics.predator-ambush-chance", 0.14);
        boolean inChum = plugin.baitAndDropManager() != null && plugin.baitAndDropManager().isInsideChumZone(s.anchorLoc);
        double totalChance = Math.min(0.65, baseChance + s.ambushBonus + (inChum ? 0.14 : 0.0));
        if (ThreadLocalRandom.current().nextDouble() >= totalChance) return false;

        CaughtFish predatorFish = fishManager.rollPredatorUpgrade(s.fish, s.anchorLoc, s.rod, player.getName(), s.lava, s.species.voidFish());
        if (predatorFish == null) return false;
        FishSpecies predatorSpecies = fishManager.getSpecies(predatorFish.speciesId());
        if (predatorSpecies == null) return false;

        // Thay thế cá cũ bằng kẻ săn mồi khổng lồ ngay giữa trận!
        String oldName = s.fish.effectiveName().replace("<", "").replace(">", "");
        if (s.visualFish != null && s.visualFish.isValid()) s.visualFish.remove();
        if (s.starDisplay != null && s.starDisplay.isValid()) s.starDisplay.remove();

        s.fish = predatorFish;
        s.species = predatorSpecies;
        s.visualFish = spawnSafeVisualEntity(
                s.anchorLoc.clone().add(0, 0.3, 0),
                predatorSpecies.entityType(),
                predatorFish.scale(),
                MM.deserialize("<dark_red><bold>🦈 " + predatorFish.effectiveName().replace("<", "").replace(">", "")
                        + " <aqua>" + FishManager.formatNumber(predatorFish.weightKg()) + " kg")
        );
        s.starDisplay = predatorFish.netherStar()
                ? s.anchorLoc.getWorld().spawn(s.anchorLoc.clone().add(0, 1.0, 0), ItemDisplay.class, d -> {
                    d.setItemStack(new ItemStack(Material.NETHER_STAR));
                    d.setGlowing(true);
                    d.setPersistent(false);
                    d.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
                })
                : null;
        int oldDone = s.clicksDone;
        int addedClicks = s.pullStyle == PullStyle.SPAM_FRENZY
                ? Math.max(400, (int) Math.round(s.requiredClicks * 0.45))
                : Math.max(8, (int) Math.round(s.requiredClicks * 0.55));
        s.requiredClicks = s.requiredClicks + addedClicks;
        s.clicksDone = Math.min(s.requiredClicks - 1, Math.max((int) Math.round(oldDone * 0.65), (int) Math.round(s.requiredClicks * 0.45)));
        int clicksLeft = Math.max(1, s.requiredClicks - s.clicksDone);
        double neededSec;
        if (s.pullStyle == PullStyle.SPAM_FRENZY) {
            int powerPerClick = Math.max(1, config.main().getInt("v4-mechanics.spam-power-per-click", 18));
            double spamMin = config.main().getDouble("v4-mechanics.spam-min-seconds", 14.0);
            double spamMax = config.main().getDouble("v4-mechanics.spam-max-seconds", 65.0);
            neededSec = computeSpamTimeLimitSeconds(clicksLeft, powerPerClick, spamMin, spamMax);
        } else {
            double rareMult = config.main().getDouble("v3-mechanics.rare-time-multiplier", 0.85);
            neededSec = computeTimeLimitSeconds(clicksLeft, true, rareMult);
        }
        int neededCycles = Math.max(140, (int) Math.ceil(neededSec * 10.0));
        s.remainingCycles = Math.max(s.remainingCycles + 90, neededCycles);
        s.maxCountdownCycles = Math.max(s.maxCountdownCycles, s.remainingCycles);
        s.tension = Math.min(75.0, s.tension + 15.0);
        s.bossPhase = 1;

        player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.95f, 0.75f);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 1.0f, 0.65f);
        s.anchorLoc.getWorld().spawnParticle(Particle.EXPLOSION, s.anchorLoc.clone().add(0, 0.6, 0), 3, 0.6, 0.4, 0.6, 0.0);
        player.showTitle(Title.title(
                MM.deserialize("<dark_red><bold>⚠ CÁ LỚN NUỐT CÁ BÉ!</bold>"),
                MM.deserialize("<yellow>" + predatorFish.effectiveName().replace("<", "").replace(">", "")
                        + " <gray>đã cắn nuốt <white>" + oldName + "<gray>!"),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(350))
        ));
        player.sendMessage(MM.deserialize(config.prefix()
                + "<dark_red><bold>🦈 CƯỚP MỒI!</bold> <yellow>"
                + predatorFish.effectiveName().replace("<", "").replace(">", "")
                + " <gray>(" + FishManager.formatNumber(predatorFish.weightKg()) + " kg) đã nuốt con cá cũ!"));
        return true;
    }

    public void handlePlayerJump(Player player) {
        FishingSession s = sessions.get(player.getUniqueId());
        if (s != null && s.dragTicks > 0) {
            s.dragEscapeClicks++;
            int needed = config.main().getInt("combat.drag-escape-clicks", 5);
            if (s.dragEscapeClicks >= needed) {
                breakOutOfDrag(player, s);
            }
        }
    }

    /**
     * Pure helper (unit-testable): kiểm tra nhấn đúp Shift trong cửa sổ thời gian (450ms).
     */
    public static boolean isDoubleTapWithinWindow(long prevMs, long nowMs, long windowMs) {
        return prevMs > 0L && nowMs >= prevMs && (nowMs - prevMs) <= windowMs;
    }

    public void handlePlayerSneakSkill(Player player) {
        handlePlayerSkillTrigger(player, false);
    }

    public void handlePlayerSkillTrigger(Player player, boolean bypassDoubleTap) {
        FishingSession s = sessions.get(player.getUniqueId());
        if (s == null) return;
        if (s.siphonCycles > 0) {
            s.siphonCycles = 0;
            player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.9f, 1.4f);
            player.sendActionBar(MM.deserialize("<green><bold>✔ ĐÃ NGẮT CHIÊU HẤP THỤ!</bold>"));
            return;
        }
        long nowMs = System.currentTimeMillis();
        FishingSkill previewSkill = statsManager.getSkill(player.getUniqueId());
        if (!bypassDoubleTap) {
            if ((s.biteTelegraphTicks > 0 || s.sonicTelegraphTicks > 0 || s.specialTelegraphTicks > 0) && previewSkill != FishingSkill.DINH_HAI) {
                return; // Đang cúi né cú táp / đòn tụ khí, chỉ Định Hải Thần Châm được phép ngắt đòn
            }
            if (!isDoubleTapWithinWindow(s.lastSneakTapMs, nowMs, 450L)) {
                s.lastSneakTapMs = nowMs;
                return;
            }
            s.lastSneakTapMs = 0L;
        }
        if (nowMs - s.lastSkillMillis < 200L) return;
        s.lastSkillMillis = nowMs;
        if (!s.rod.canUseSkills()) {
            player.sendActionBar(MM.deserialize("<red>Cần này chưa mở khóa Điếu Pháp!"));
            return;
        }
        FishingSkill skill = statsManager.getSkill(player.getUniqueId());
        long readyAt = skillCooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (nowMs < readyAt) {
            long left = (readyAt - nowMs + 999) / 1000;
            player.sendActionBar(MM.deserialize("<yellow>Điếu Pháp hồi chiêu còn <white>" + left + "s"));
            return;
        }

        int cdSec = config.skills().getInt("skills." + skill.id() + ".cooldown-seconds", skill.defaultCooldownSeconds());
        skillCooldowns.put(player.getUniqueId(), nowMs + cdSec * 1000L);

        switch (skill) {
            case THAI_CUC -> {
                s.tension = Math.max(0.0, s.tension * 0.40);
                s.spamStrikes = 0;
                s.tensionFreezeTicks = 25; // 2.5s đóng băng căng dây & tạm dừng đếm ngược
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.9f, 1.4f);
                player.sendActionBar(MM.deserialize("<#4FC3F7><bold>✦ THÁI CỰC ĐIẾU PHÁP!</bold>"));
            }
            case VAN_CO -> {
                int boost = s.pullStyle == PullStyle.SPAM_FRENZY
                        ? Math.max(60, (int) Math.round(s.requiredClicks * 0.12))
                        : Math.max(2, (int) Math.round(s.requiredClicks * 0.08));
                s.clicksDone = Math.min(s.requiredClicks, s.clicksDone + boost);
                player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.5f);
                s.anchorLoc.getWorld().spawnParticle(Particle.CRIT, s.anchorLoc, 28, 0.8, 0.8, 0.8, 0.2);
                player.sendActionBar(MM.deserialize("<#F59E0B><bold>✦ VẠN CỔ TRẤN HẢI!</bold> <green>+" + boost
                        + (s.pullStyle == PullStyle.SPAM_FRENZY ? " điểm" : " nhịp")));
                if (s.clicksDone >= s.requiredClicks) {
                    completeCatch(player, s);
                }
            }
            case DINH_HAI -> {
                s.stunnedTicks = 30; // 3.0s choáng cá
                s.enragedTicks = 0;
                s.biteTelegraphTicks = 0;
                s.sonicTelegraphTicks = 0;
                s.specialTelegraphTicks = 0;
                if (s.dragTicks > 0) breakOutOfDrag(player, s);
                player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f, 1.4f);
                s.anchorLoc.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, s.anchorLoc, 35, 1.0, 1.0, 1.0, 0.15);
                player.sendActionBar(MM.deserialize("<#A855F7><bold>✦ ĐỊNH HẢI THẦN CHÂM!</bold> <gray>Choáng 3s"));
            }
        }
    }

    private void breakOutOfDrag(Player player, FishingSession s) {
        s.dragTicks = 0;
        s.dragEscapeClicks = 0;
        s.stunnedTicks = 15;
        player.setVelocity(new Vector(0, 0.55, 0));
        player.setRemainingAir(Math.min(player.getMaximumAir(), player.getRemainingAir() + player.getMaximumAir() / 2));
        player.playSound(player.getLocation(), Sound.ENTITY_DOLPHIN_JUMP, 1.0f, 1.2f);
        player.sendActionBar(MM.deserialize("<green><bold>✦ ĐÃ VÙNG THOÁT!</bold>"));
    }

    private void tickAll() {
        tickPostTimeoutDrags();
        tickLandBosses();
        int maxOverTension = Math.max(5, (int) Math.round(config.main().getDouble("fishing.max-overtension-seconds", 1.5) * 10));

        Iterator<Map.Entry<UUID, FishingSession>> it = sessions.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, FishingSession> entry = it.next();
            UUID uuid = entry.getKey();
            FishingSession s = entry.getValue();
            Player player = Bukkit.getPlayer(uuid);

            if (player == null || !player.isOnline() || player.isDead()
                    || !player.getWorld().equals(s.anchorLoc.getWorld())) {
                it.remove();
                cleanupSession(player, s, false);
                continue;
            }

            // v5.1.3: Chiều dài dây cước (từ Cần Netherite bậc 9 trở lên dây dài hơn dần tới +32.5 block)
            double baseLineLen = Math.max(30.0, Math.min(50.0, config.main().getDouble("fishing.line-max-length-blocks", 42.0)));
            double maxLineLen = computeEffectiveMaxLineLength(baseLineLen, s.rod.tier());
            double curDistSq = player.getLocation().distanceSquared(s.anchorLoc);
            if (curDistSq > maxLineLen * maxLineLen) {
                it.remove();
                failSession(player, s, "<red><bold>💥 ĐỨT CƯỚC!</bold> <gray>Bạn đi quá xa giới hạn dây câu (<white>" + (int) maxLineLen + " block<gray>)!");
                continue;
            }
            boolean nearLineLimit = curDistSq >= (maxLineLen * 0.85) * (maxLineLen * 0.85);
            if (s.lineWarnCooldown > 0) s.lineWarnCooldown--;
            if (nearLineLimit && s.lineWarnCooldown <= 0) {
                s.lineWarnCooldown = 10;
                player.playSound(player.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 0.95f, 0.50f);
            }

            // v5.0: Cơ chế bỏ cuộc khi đổi ô hotbar (ân hạn 5 giây ẩn để ăn đồ trên Bedrock/Java, KHÔNG hiện timer)
            String mUid = rodManager.getRodUid(player.getInventory().getItemInMainHand());
            String oUid = rodManager.getRodUid(player.getInventory().getItemInOffHand());
            if (s.rodUid.equals(mUid) || s.rodUid.equals(oUid)) {
                s.unheldRodCycles = 0;
            } else {
                s.unheldRodCycles++;
                int graceCycles = Math.max(10, (int) Math.round(config.main().getDouble("v5-mechanics.hotbar-swap-grace-seconds", 7.0) * 10.0));
                if (s.unheldRodCycles > graceCycles) {
                    it.remove();
                    handleAbandonForfeitPenalty(player, s);
                    continue;
                }
                if (s.unheldRodCycles >= graceCycles - 25 && s.unheldRodCycles % 5 == 0) {
                    double secLeft = Math.max(0.1, (graceCycles - s.unheldRodCycles) / 10.0);
                    player.sendActionBar(MM.deserialize("<red><bold>⚠ CẦM LẠI CẦN CÂU NGAY!</bold> <yellow>(" + String.format("%.1fs", secLeft) + ")"));
                }
            }

            // v5.6.0: Câu xuống vực Void (The End) -> lúc giằng co Thực Thể Hư Không tự dịch chuyển an toàn quanh player
            long nowMsV56 = System.currentTimeMillis();
            if (s.species.voidFish()) {
                long tpInt = Math.max(2000L, config.main().getLong("sky-void.void-teleport-interval-ms", 4200L));
                if (s.lastVoidTeleportMs == 0L) s.lastVoidTeleportMs = nowMsV56;
                if (nowMsV56 - s.lastVoidTeleportMs >= tpInt) {
                    s.lastVoidTeleportMs = nowMsV56;
                    double safeMaxDist = Math.min(11.0, maxLineLen * 0.78);
                    double safeMinDist = Math.min(6.0, safeMaxDist * 0.6);
                    for (int attempt = 0; attempt < 6; attempt++) {
                        double angle = ThreadLocalRandom.current().nextDouble(0.0, Math.PI * 2.0);
                        double dist = ThreadLocalRandom.current().nextDouble(safeMinDist, Math.max(safeMinDist + 0.5, safeMaxDist));
                        double nx = player.getLocation().getX() + Math.cos(angle) * dist;
                        double nz = player.getLocation().getZ() + Math.sin(angle) * dist;
                        Location cand = new Location(s.anchorLoc.getWorld(), nx, s.anchorLoc.getY(), nz);
                        if (!cand.getBlock().getType().isSolid()) {
                            s.anchorLoc.setX(nx);
                            s.anchorLoc.setZ(nz);
                            if (s.visualFish != null && s.visualFish.isValid()) {
                                s.visualFish.teleport(s.anchorLoc);
                            }
                            player.getWorld().spawnParticle(Particle.PORTAL, s.anchorLoc.clone().add(0, 0.8, 0), 25, 0.5, 0.5, 0.5, 0.15);
                            player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.9f, 1.15f);
                            player.sendActionBar(MM.deserialize("<dark_purple><bold>🌀 Thực Thể Hư Không vừa dịch chuyển sang hướng khác!"));
                            break;
                        }
                    }
                }
            }

            // v5.6.0: Ra Khơi Trên Thuyền (chỉ kiểm tra mỗi 5s để tối ưu MSPT) -> Thủy quái húc phá nát thuyền
            if (s.fish.weightKg() >= 200.0 && player.isInsideVehicle() && plugin.offshoreBoatManager() != null
                    && nowMsV56 - s.lastBoatSmashMs >= 5000L) {
                s.lastBoatSmashMs = nowMsV56;
                if (plugin.offshoreBoatManager().isOffshoreOnBoat(player)
                        && ThreadLocalRandom.current().nextDouble() < plugin.offshoreBoatManager().getBossBreakBoatChance()) {
                    plugin.offshoreBoatManager().smashPlayerBoat(player, FishManager.plainTextOnly(s.fish.effectiveName()));
                    s.enragedTicks = Math.max(s.enragedTicks, 40);
                }
            }

                        // v5.0: Chuyển giai đoạn Boss 3 Phase (100-70% / 70-35% / <35%)
            if (s.fish.netherStar() || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM)) {
                double pctDone = (double) s.clicksDone / Math.max(1, s.requiredClicks);
                if (pctDone >= 0.65 && s.bossPhase < 3) {
                    s.bossPhase = 3;
                    s.enragedTicks = Math.max(s.enragedTicks, 24);
                    player.playSound(player.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.65f, 1.15f);
                    player.sendMessage(MM.deserialize(config.prefix() + "<dark_red><bold>☠ BOSS CUỒNG NỘ!</bold>"));
                } else if (pctDone >= 0.30 && s.bossPhase < 2) {
                    s.bossPhase = 2;
                    s.enragedTicks = Math.max(s.enragedTicks, 18);
                    player.playSound(player.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.80f, 0.90f);
                    player.sendMessage(MM.deserialize(config.prefix() + "<gold><bold>🔥 BOSS NỔI GIẬN!</bold>"));
                }
            }

            // v5.0: Cập nhật Counter Stance & Life Siphon
            if (s.counterStanceCycles > 0) {
                s.counterStanceCycles--;
                s.anchorLoc.getWorld().spawnParticle(Particle.FLAME, s.anchorLoc.clone().add(0, 0.8, 0), 8, 0.9, 0.4, 0.9, 0.03);
            }
            if (s.siphonCycles > 0) {
                s.siphonCycles--;
                s.anchorLoc.getWorld().spawnParticle(Particle.WITCH, s.anchorLoc.clone().add(0, 0.9, 0), 10, 0.8, 0.5, 0.8, 0.04);
                if (s.siphonCycles == 0) {
                    int heal = Math.max(1, (int) Math.round(s.requiredClicks * 0.12));
                    s.clicksDone = Math.max(0, s.clicksDone - heal);
                    player.playSound(player.getLocation(), Sound.ENTITY_WITCH_DRINK, 0.9f, 0.8f);
                    player.sendActionBar(MM.deserialize("<dark_purple><bold>🩸 BOSS HẤP THỤ! -12% tiến độ</bold>"));
                }
            }

            s.elapsedTicks++;
            if (s.stunnedTicks > 0) s.stunnedTicks--;
            if (s.tensionFreezeTicks > 0) s.tensionFreezeTicks--;
            if (s.enragedTicks > 0) s.enragedTicks--;
            if (s.attackCooldownTicks > 0) s.attackCooldownTicks--;

            // Đóng băng đồng hồ đếm ngược khi đang né đòn / bị dìm / dùng Thái Cực để đảm bảo công bằng toán học
            boolean timerPaused = s.biteTelegraphTicks > 0 || s.sonicTelegraphTicks > 0 || s.specialTelegraphTicks > 0
                    || s.dragTicks > 0 || s.tensionFreezeTicks > 0 || s.enragedTicks > 0 || s.counterStanceCycles > 0;
            if (!timerPaused) {
                s.remainingCycles--;
            }

            // HẾT THỜI GIAN -> 2 Hình Phạt (1: Đứt cước / 2: Lôi xuống nước gây dame + dìm + Yếu Đuối + Mù Quáng + Mất Oxy)
            if (s.remainingCycles <= 0) {
                it.remove();
                handleTimeoutPenalty(player, s);
                continue;
            }

            // Kiểm tra quá tải căng dây TRƯỚC khi giảm tự nhiên (từ Cần Netherite bậc 9 trở lên dẻo dai hơn, chịu căng lâu hơn)
            int effectiveMaxOverTension = maxOverTension + (s.rod.tier() >= 16 ? 15 : (s.rod.tier() >= 13 ? 10 : (s.rod.tier() >= 9 ? 5 : 0)));
            s.overTensionTicks = stepOverTensionTicks(s.tension, s.overTensionTicks);
            if (s.overTensionTicks >= effectiveMaxOverTension) {
                it.remove();
                failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Độ căng dây quá tải, con cá đã tuột mất!");
                continue;
            }

            // Giảm căng dây tự nhiên khi thả tay
            double relaxRate = s.enragedTicks > 0 ? 1.8 : 4.2;
            s.tension = Math.max(0.0, s.tension - relaxRate);

            // Kích hoạt Nổi Điên + Cá Tấn Công Cắn (tần suất cao hơn + có Global Attack Cooldown)
            if (s.stunnedTicks <= 0 && s.biteTelegraphTicks <= 0 && s.sonicTelegraphTicks <= 0 && s.specialTelegraphTicks <= 0 && s.dragTicks <= 0) {
                if (s.enragedTicks <= 0 && s.elapsedTicks % 32 == 16 && ThreadLocalRandom.current().nextDouble() < 0.45) {
                    s.enragedTicks = 16; // 1.6s nổi điên (chống macro 900ms)
                    player.playSound(player.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.65f, 1.25f);
                }

                // Cá cắn người chơi (áp dụng cho mọi cá khủng >= 20kg, tấn công dày hơn)
                if (s.attackCooldownTicks <= 0
                        && config.main().getBoolean("combat.bite-enabled", true)
                        && s.elapsedTicks % 26 == 14
                        && ThreadLocalRandom.current().nextDouble() < config.main().getDouble("combat.bite-chance", 0.58)) {
                    s.biteTelegraphTicks = 13; // Báo trước 1.3s
                    s.attackCooldownTicks = 24;
                    player.playSound(player.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 1.0f, 0.8f);
                    player.sendActionBar(MM.deserialize("<red><bold>⚠ CÁ LAO LÊN TÁP!</bold>"));
                }

                // Lôi xuống nước / hồ Lava / vực The Void giữa trận (từ cỡ Golem hoặc cá thế giới khác)
                boolean allowHazardDrag = config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true);
                boolean canMidDrag = allowHazardDrag || (!s.lava && player.getWorld().getEnvironment() == World.Environment.NORMAL);
                if (s.attackCooldownTicks <= 0 && canMidDrag
                        && config.main().getBoolean("combat.abyssal-drag-enabled", true)
                        && (s.fish.sizeTier().isAtLeast(SizeTier.GOLEM) || isOtherDimension(s))
                        && s.elapsedTicks % 48 == 32
                        && ThreadLocalRandom.current().nextDouble() < 0.48) {
                    s.dragTicks = Math.max(35, config.main().getInt("v4-mechanics.offshore-drag-cycles", 50));
                    s.dragEscapeClicks = 0;
                    s.attackCooldownTicks = 28;
                    if (player.isInsideVehicle()) player.leaveVehicle();
                    boolean isNetherLava = s.lava || player.getWorld().getEnvironment() == World.Environment.NETHER;
                    boolean isEndVoid = s.species.voidFish() || player.getWorld().getEnvironment() == World.Environment.THE_END;
                    player.playSound(player.getLocation(), isNetherLava ? Sound.ITEM_BUCKET_FILL_LAVA : Sound.AMBIENT_UNDERWATER_ENTER, 1.0f, 0.7f);
                    String midMsg = isNetherLava
                            ? "<gold><bold>🔥 BỊ LÔI XUỐNG LAVA!</bold> <yellow>Bấm Nhảy để thoát!"
                            : (isEndVoid
                                ? "<dark_purple><bold>🌌 BỊ LÔI XUỐNG THE VOID!</bold> <yellow>Bấm Nhảy để thoát!"
                                : "<dark_aqua><bold>⚠ BỊ LÔI XUỐNG NƯỚC!</bold> <yellow>Bấm Nhảy để thoát!");
                    player.sendActionBar(MM.deserialize(midMsg));
                }
            }

            // Xử lý đòn Cắn sau khi hết báo hiệu
            if (s.biteTelegraphTicks > 0) {
                s.biteTelegraphTicks--;
                if (s.biteTelegraphTicks == 0) {
                    s.attackCooldownTicks = Math.max(s.attackCooldownTicks, 22);
                    if (!executeFishBite(player, s)) {
                        it.remove();
                        failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn bị cá cắn trọng thương, dây câu đã đứt!");
                        continue;
                    }
                    if (!sessions.containsKey(s.playerId)) {
                        continue;
                    }
                }
            }

            // === Chiêu thức đặc biệt v4.0.0 (Thần Cai Quản đánh dồn dập cực dày, Giám Hộ Cao Niên, Thủy Quái) ===
            boolean isDeity = FishManager.isWorldDeityId(s.species.id());
            if (s.specialCooldownTicks > 0) s.specialCooldownTicks--;
            if (s.attackCooldownTicks <= 0 && s.specialCooldownTicks <= 0
                    && s.specialTelegraphTicks == 0 && s.biteTelegraphTicks == 0
                    && s.sonicTelegraphTicks == 0 && s.dragTicks == 0 && s.stunnedTicks == 0) {
                String ability = resolveSessionAbility(s);
                int modPeriod = isDeity ? 10 : 20;
                int modRem = isDeity ? 4 : 10;
                double triggerChance = isDeity ? 0.82 : config.main().getDouble("v3-mechanics.special-skill-chance", 0.45);
                if (!"NONE".equals(ability) && s.elapsedTicks % modPeriod == modRem
                        && ThreadLocalRandom.current().nextDouble() < triggerChance) {
                    s.activeSpecial = ability;
                    boolean isDeitySkill = "DEITY_WRATH".equals(ability) || "END_DEITY_CATACLYSM".equals(ability) || "NETHER_DEITY_INFERNO".equals(ability);
                    s.specialTelegraphTicks = isDeitySkill ? 14 : 13;
                    s.specialCooldownTicks = isDeity ? 16 : 44;
                    s.attackCooldownTicks = isDeity ? 10 : 24;
                    sendSpecialTelegraph(player, s, ability);
                }
            }
            if (s.specialTelegraphTicks > 0) {
                s.specialTelegraphTicks--;
                tickSpecialTelegraphParticles(player, s);
                if (s.specialTelegraphTicks == 0) {
                    s.attackCooldownTicks = Math.max(s.attackCooldownTicks, isDeity ? 10 : 24);
                    if (!executeSpecialAbility(player, s, s.activeSpecial)) {
                        it.remove();
                        failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn đã gục ngã hoặc gãy cần trước chiêu thức của thủy quái!");
                        continue;
                    }
                    if (!sessions.containsKey(s.playerId)) {
                        continue;
                    }
                }
            }

            // Chiêu Boss tụ khí phát chấn khí dành riêng cho Boss cá (Đại Thủy Quái / Cự Ngư / Vạn Cân / Sao Nether)
            boolean isBossFish = s.fish.netherStar() || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM);
            if (isBossFish && config.main().getBoolean("combat.sonic-boom-enabled", true)) {
                if (s.sonicCooldownTicks > 0) s.sonicCooldownTicks--;
                if (s.attackCooldownTicks <= 0 && s.sonicTelegraphTicks == 0 && s.sonicCooldownTicks == 0
                        && s.biteTelegraphTicks == 0 && s.specialTelegraphTicks == 0 && s.dragTicks == 0 && s.stunnedTicks == 0) {
                    if (ThreadLocalRandom.current().nextDouble() < 0.12) {
                        s.sonicTelegraphTicks = 15; // 1.5s tụ khí
                        s.sonicCooldownTicks = 65;  // 6.5s hồi
                        s.attackCooldownTicks = 28;
                        player.playSound(player.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 0.8f, 1.5f);
                    player.sendActionBar(MM.deserialize("<#38BDF8><bold>✦ BOSS ĐANG TỤ KHÍ!</bold>"));
                    }
                }
                if (s.sonicTelegraphTicks > 0) {
                    s.sonicTelegraphTicks--;
                    if (s.visualFish != null && s.visualFish.isValid()) {
                        s.visualFish.getWorld().spawnParticle(Particle.SCULK_SOUL, s.visualFish.getLocation().add(0, 0.8, 0), 8, 0.5, 0.5, 0.5, 0.04);
                    }
                    if (s.sonicTelegraphTicks == 0) {
                        s.attackCooldownTicks = Math.max(s.attackCooldownTicks, 24);
                        if (!executeWardenSonicBoom(player, s)) {
                            it.remove();
                            failSession(player, s, "<#38BDF8><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn bị luồng chấn khí của Boss đánh gục!");
                            continue;
                        }
                        if (!sessions.containsKey(s.playerId)) {
                            continue;
                        }
                    }
                }
            }

            // Xử lý Lôi Xuống Nước & Rút Oxy giữa trận
            if (s.dragTicks > 0) {
                s.dragTicks--;
                if (!tickAbyssalDrag(player, s)) {
                    it.remove();
                    failSession(player, s, "<dark_aqua><bold>Ôi thôi đứt cước rồi!</bold> <gray>Bạn cạn sạch oxy dưới nước, thủy quái đã vùng thoát!");
                    continue;
                }
            }

            // Chuyển động cá khổng lồ
            animateVisualFish(s);

            // Cập nhật BossBar (tiến độ thời gian còn lại) & ActionBar
            float timeProg = (float) Math.max(0.0, Math.min(1.0, (double) s.remainingCycles / Math.max(1, s.maxCountdownCycles)));
            s.bossBar.progress(timeProg);
            // Dọn các đồng đội hỗ trợ đi quá xa / offline / chết
            if (!s.helpers.isEmpty()) {
                for (UUID hId : new ArrayList<>(s.helpers)) {
                    Player hp = Bukkit.getPlayer(hId);
                    if (hp == null || !hp.isOnline() || hp.isDead()
                            || !hp.getWorld().equals(s.anchorLoc.getWorld())
                            || hp.getLocation().distanceSquared(s.anchorLoc) > 56.0 * 56.0) {
                        detachHelper(hId, true);
                    }
                }
            }
            s.bossBar.name(buildBossBarTitle(s.fish, s.clicksDone, s.requiredClicks, s.remainingCycles, s.enragedTicks > 0, s.pullStyle, s.helpers.size()));
            if (s.biteTelegraphTicks > 0 || s.sonicTelegraphTicks > 0 || s.specialTelegraphTicks > 0 || s.enragedTicks > 0 || s.remainingCycles <= 30) {
                s.bossBar.color(BossBar.Color.RED);
            } else if (s.remainingCycles <= s.maxCountdownCycles / 2) {
                s.bossBar.color(BossBar.Color.YELLOW);
            } else {
                s.bossBar.color(s.fish.netherStar() ? BossBar.Color.YELLOW : BossBar.Color.GREEN);
            }
            if (nearLineLimit) {
                player.sendActionBar(MM.deserialize("<red><bold>⚠ DÂY CƯỚC SẮP ĐỨT! <gray>("
                        + (int) Math.sqrt(curDistSq) + "/" + (int) maxLineLen + " block) <yellow>| Tiến lại gần cá!"));
            } else {
                player.sendActionBar(buildActionBar(s));
            }
        }
    }

    /**
     * Xử lý hết thời gian kéo cá:
     * 1) 50% Đứt cước mất cá ("Ôi thôi đứt cước rồi!")
     * 2) 50% Bị cá lôi thẳng xuống nước gây dame + dìm + Yếu Đuối + Mù Quáng + Mất Oxy
     */
    private void handleTimeoutPenalty(Player player, FishingSession s) {
        boolean allowHazard = config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true);
        boolean canDrag = allowHazard || (!s.lava && player.getWorld().getEnvironment() == World.Environment.NORMAL);
        double dragChance = canDrag ? config.main().getDouble("combat.timeout-drag-chance", 0.50) : 0.0;
        if (ThreadLocalRandom.current().nextDouble() >= dragChance) {
            failSession(player, s, "<red><bold>Ôi thôi đứt cước rồi!</bold> <gray>Hết thời gian kéo, con cá đã giật đứt cước tuột mất!");
            return;
        }

        // Nhánh 2: Lôi xuống nước gây dame + dìm + Yếu Đuối + Mù Quáng + Mất Oxy
        cleanupSession(player, s, false);
        if (player == null || !player.isOnline()) return;

        ItemStack trackedRod = rodManager.findRodByUid(player, s.rodUid);
        int lost = rodManager.applyCatchDurabilityLoss(player, trackedRod, s.fish.weightKg(), true);

        if (player.isInsideVehicle()) {
            player.leaveVehicle();
        }

        double dmg = config.main().getDouble("combat.timeout-drag-damage", 8.0);
        boolean lethal = config.main().getBoolean("combat.lethal-drown", true);
        double hpBefore = player.getHealth() + player.getAbsorptionAmount();
        boolean survived = applyControlledDamage(player, dmg, DamageType.DROWN, lethal);
        if (!survived || player.isDead()) return;
        if ((player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
            shredPlayerArmor(player, config.main().getInt("combat.armor-shred-drag", 10), false);
        }

        // Hiệu ứng Yếu Đuối + Mù Quáng + Chậm Chạp + Mất Oxy
        player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 120, 1, true, true));   // 6s Weakness II
        player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 100, 0, true, true));  // 5s Blindness I
        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 0, true, true));    // 4s Slowness I
        player.setRemainingAir(Math.min(player.getRemainingAir(), 30)); // Tụt mạnh oxy xuống còn ~1.5s

        World.Environment env = player.getWorld().getEnvironment();
        boolean hazardLava = s.lava || env == World.Environment.NETHER;
        boolean hazardVoid = s.species.voidFish() || env == World.Environment.THE_END;
        Location dragTarget = (hazardLava || hazardVoid) ? s.anchorLoc.clone() : findSafeWaterDepth(s.anchorLoc);
        postTimeoutDrags.put(player.getUniqueId(), new PostTimeoutDrag(dragTarget, 40));
        if (hazardLava || hazardVoid) {
            Vector yank = computeHazardPullVector(player.getLocation(), dragTarget, 0.76, 0.26);
            applyVulcanSafeVelocity(player, yank);
            if (hazardLava) player.setFireTicks(Math.max(player.getFireTicks(), 120));
        }

        player.playSound(player.getLocation(), hazardLava ? Sound.ITEM_BUCKET_FILL_LAVA : Sound.AMBIENT_UNDERWATER_ENTER, 1.0f, 0.65f);
        String dragMsg = hazardLava
                ? "<gold><bold>🔥 HẾT GIỜ! QUÁI NGƯ LÔI THẲNG BẠN XUỐNG HỒ DUNG NHAM!</bold>"
                : (hazardVoid
                    ? "<dark_purple><bold>🌌 HẾT GIỜ! QUÁI NGƯ HƯ KHÔNG LÔI THẲNG BẠN XUỐNG THE VOID!</bold>"
                    : "<dark_aqua><bold>⚠ HẾT GIỜ! CON CÁ LÔI BẠN RA XA BỜ DÌM XUỐNG NƯỚC!</bold>");
        player.sendMessage(MM.deserialize(config.prefix() + dragMsg + " <red>-" + String.format("%.1f", dmg) + " HP!"));
    }

    /**
     * Quét cột nước thực tế tại anchorLoc (tối đa sâu 2 block) để không kéo player cắm vào nền đất.
     */
    private Location findSafeWaterDepth(Location anchor) {
        Location target = anchor.clone();
        World w = target.getWorld();
        if (w == null) return target;
        int bx = target.getBlockX();
        int by = target.getBlockY();
        int bz = target.getBlockZ();
        int deepestY = by;
        for (int dy = 0; dy >= -2; dy--) {
            if (w.getBlockAt(bx, by + dy, bz).getType() == Material.WATER) {
                deepestY = by + dy;
            } else if (dy < 0) {
                break;
            }
        }
        target.setY(deepestY + 0.2);
        return target;
    }

    /**
     * Quản lý tập trung tác vụ dìm nước sau hết giờ (0 task leak, an toàn tuyệt đối với Vulcan).
     */
    private void tickPostTimeoutDrags() {
        if (postTimeoutDrags.isEmpty()) return;
        Iterator<Map.Entry<UUID, PostTimeoutDrag>> it = postTimeoutDrags.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, PostTimeoutDrag> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            PostTimeoutDrag d = e.getValue();
            if (p == null || !p.isOnline() || p.isDead()
                    || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR
                    || !p.getWorld().equals(d.waterTarget.getWorld())
                    || p.getLocation().distanceSquared(d.waterTarget) > 80 * 80) {
                it.remove();
                continue;
            }
            d.remainingCycles--;
            if (d.remainingCycles <= 0) {
                it.remove();
                continue;
            }
            // Đẩy nhẹ theo nhịp mỗi 6 ticks (3 cycles) với lực <= 0.56 để thân thiện Vulcan
            if (d.remainingCycles % 3 == 0) {
                if (p.isInsideVehicle()) p.leaveVehicle();
                boolean inOtherWorld = p.getWorld().getEnvironment() != World.Environment.NORMAL;
                Vector pull = computeHazardPullVector(p.getLocation(), d.waterTarget, inOtherWorld ? 0.68 : 0.56, inOtherWorld ? 0.16 : -0.22);
                p.setVelocity(pull);
                p.getWorld().spawnParticle(inOtherWorld ? Particle.PORTAL : Particle.BUBBLE_POP, p.getLocation().add(0, 0.7, 0), 8, 0.35, 0.35, 0.35, 0.04);
            }
            // Chỉ rút oxy & gây ngạt khi người chơi thực sự ở trong nước
            if (p.isInWater()) {
                int nextAir = Math.max(0, p.getRemainingAir() - 12);
                p.setRemainingAir(nextAir);
                if (nextAir <= 0 && d.remainingCycles % 5 == 0) {
                    boolean lethal = config.main().getBoolean("combat.lethal-drown", true);
                    applyControlledDamage(p, 1.5, DamageType.DROWN, lethal);
                }
            }
        }
    }

    private boolean applyControlledDamage(Player player, double dmg, DamageType type, boolean lethal) {
        return applyControlledDamageWithSource(player, dmg, DamageSource.builder(type).build(), lethal);
    }

    private boolean applyControlledDamageWithSource(Player player, double dmg, DamageSource source, boolean lethal) {
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            return true;
        }
        if (plugin.fishArmorManager() != null) {
            FishArmorManager.ArmorStats armorStats = plugin.fishArmorManager().computeWornStats(player);
            if (armorStats.piecesWorn() > 0) {
                dmg = Math.max(0.5, dmg * Math.max(0.40, 1.0 - armorStats.damageReduction()));
                if (source.getDamageType() != DamageType.DROWN) {
                    plugin.fishArmorManager().onPlayerDamagedByFish(player, armorStats);
                }
            }
        }
        if (!lethal && player.getHealth() - dmg <= 1.0) {
            double safeDmg = Math.max(0.0, player.getHealth() - 1.0);
            if (safeDmg > 0.0) {
                player.damage(safeDmg, source);
            }
            return !player.isDead() && player.getHealth() >= 0.5;
        }
        player.damage(dmg, source);
        return !player.isDead() && player.getHealth() > 0.5;
    }

    public boolean isManagedEntity(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof org.bukkit.entity.ComplexEntityPart part) {
            entity = part.getParent();
        }
        return entity != null && entity.getPersistentDataContainer().has(keys.managedEntity, PersistentDataType.BYTE);
    }

    public boolean handleEntityInteractPull(Player player, org.bukkit.inventory.EquipmentSlot hand) {
        if (player == null || !hasActiveSession(player.getUniqueId())) return false;
        if (hand == org.bukkit.inventory.EquipmentSlot.OFF_HAND) {
            ItemStack off = player.getInventory().getItemInOffHand();
            if (off.getType() == Material.SHIELD || rodManager.getRodTier(off) == null) {
                return false;
            }
            handlePlayerPull(player);
            return true;
        }
        ItemStack main = player.getInventory().getItemInMainHand();
        if (rodManager.getRodTier(main) == null) {
            return false;
        }
        if (player.getInventory().getItemInOffHand().getType() == Material.SHIELD
                && isDangerTelegraphActive(player.getUniqueId())) {
            return false;
        }
        handlePlayerPull(player);
        return true;
    }

    /**
     * Phá độ bền toàn bộ các mảnh giáp đang mặc khi bị cá khủng tấn công.
     */
    private void shredPlayerArmor(Player player, int baseShred, boolean dodged) {
        if (baseShred <= 0 || !config.main().getBoolean("combat.armor-shred-enabled", true)) return;
        if (player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) return;
        ItemStack[] armor = player.getInventory().getArmorContents();
        boolean changed = false;
        boolean brokeAny = false;
        int maxApplied = 0;

        for (int i = 0; i < armor.length; i++) {
            ItemStack piece = armor[i];
            if (piece == null || piece.getType().isAir()) continue;
            ItemMeta meta = piece.getItemMeta();
            if (!(meta instanceof Damageable dmgMeta) || meta.isUnbreakable()) continue;
            int maxDur = dmgMeta.hasMaxDamage() ? dmgMeta.getMaxDamage() : piece.getType().getMaxDurability();
            if (maxDur <= 0) continue;

            int unbreaking = piece.getEnchantmentLevel(Enchantment.UNBREAKING);
            int extra = computeArmorShred(baseShred, dodged, unbreaking);
            if (plugin.fishArmorManager() != null && plugin.fishArmorManager().isFishArmor(piece)) {
                double resist = plugin.fishArmorManager().computePieceShredResist(piece);
                if (resist > 0.0) {
                    extra = Math.max(1, (int) Math.round(extra * (1.0 - resist)));
                }
            }
            int nextDmg = dmgMeta.getDamage() + extra;
            changed = true;
            maxApplied = Math.max(maxApplied, extra);

            if (nextDmg >= maxDur) {
                armor[i] = null;
                brokeAny = true;
            } else {
                dmgMeta.setDamage(nextDmg);
                piece.setItemMeta(meta);
            }
        }

        if (changed) {
            player.getInventory().setArmorContents(armor);
            if (brokeAny) {
                player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 0.85f);
                player.sendMessage(MM.deserialize(config.prefix() + "<dark_red><bold>💥 VỠ GIÁP!</bold> <red>Cú tấn công của cá khủng đã làm vỡ mảnh giáp của bạn!"));
            } else if (!dodged && maxApplied >= 4) {
            player.sendActionBar(MM.deserialize("<gold>⚠ Giáp bị ăn mòn -" + maxApplied + " độ bền"));
        }
        }
    }


    private boolean isOtherDimension(FishingSession s) {
        return s.lava || s.species.voidFish()
                || (s.anchorLoc.getWorld() != null && s.anchorLoc.getWorld().getEnvironment() != World.Environment.NORMAL);
    }

    private double getPowerMultiplier(FishingSession s) {
        double dimMult = computeOtherDimensionPowerMultiplier(
                isOtherDimension(s),
                config.main().getDouble("v4-mechanics.other-dimension-power-multiplier", 1.75)
        );
        double bossMult = (s.fish.netherStar() || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM))
                ? Math.max(1.0, config.main().getDouble("v5-mechanics.boss-power-multiplier", 1.35))
                : 1.0;
        double phaseMult = s.bossPhase == 3 ? 1.35 : (s.bossPhase == 2 ? 1.18 : 1.0);
        return dimMult * bossMult * phaseMult;
    }

    /**
     * Xử lý bỏ cuộc khi người chơi cất/chuyển ô cầm cần quá 5 giây: lôi xuống nước/lava/void + rủi ro mất cần hoặc hỏng nặng!
     */
    private void handleAbandonForfeitPenalty(Player player, FishingSession s) {
        cleanupSession(player, s, false);
        double loseChance = Math.max(0.0, Math.min(1.0, config.main().getDouble("v5-mechanics.abandon-lose-rod-chance", 0.25)));
        ItemStack trackedRod = rodManager.findRodByUid(player, s.rodUid);
        boolean brokenRod = false;
        if (trackedRod != null) {
            if (ThreadLocalRandom.current().nextDouble() < loseChance) {
                ItemStack[] inv = player.getInventory().getContents();
                for (int i = 0; i < inv.length; i++) {
                    if (inv[i] != null && s.rodUid.equals(rodManager.getRodUid(inv[i]))) {
                        brokenRod = rodManager.markRodBroken(inv[i]);
                        break;
                    }
                }
                player.getInventory().setContents(inv);
            } else {
                damageActiveRodFromAttack(player, s, 0.35);
            }
        }
        Vector yank = computeHazardPullVector(player.getLocation(), s.anchorLoc, 0.78, 0.22);
        applyVulcanSafeVelocity(player, yank);
        postTimeoutDrags.put(player.getUniqueId(), new PostTimeoutDrag(s.anchorLoc.clone(), 28));
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 1.0f, 0.75f);
        player.sendMessage(MM.deserialize(config.prefix() + (brokenRod
                ? "<dark_red><bold>💥 HỎNG CẦN CÂU!</bold> <red>Thủy quái đã giật hỏng cần của bạn! Gõ <yellow>/ca suacan <red>để sửa (giữ nguyên toàn bộ Enchant & Cường Hóa)."
                : "<red><bold>⚠ ĐỨT CƯỚC!</bold> <gray>Bạn buông cần quá lâu, cá đã tuột mất!")));
    }

    private boolean piercesShield(FishingSession s) {
        return isOtherDimension(s) || s.fish.netherStar() || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM);
    }

    private void applyShieldPierceEffect(Player target, boolean shieldBlocked, boolean pierces) {
        if (!shieldBlocked) return;
        if (pierces) {
            damageOffhandShield(target, 14);
            int disableTicks = Math.max(20, config.main().getInt("v4-mechanics.shield-disable-ticks", 80));
            target.setCooldown(Material.SHIELD, disableTicks);
            target.playSound(target.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.90f, 0.85f);
            target.sendActionBar(MM.deserialize("<dark_red><bold>🛡 XUYÊN KHIÊN!</bold> <red>Khóa khiên "
                    + String.format("%.1fs", disableTicks / 20.0)));
        } else {
            damageOffhandShield(target, 5);
        }
    }

    private void damageNearbyPlayersAoE(Player angler, Location center, double baseDmg, double kbHoriz, double kbY,
                                        boolean pierces, DamageType type, String msgPrefix, Sound sound,
                                        PotionEffect... effects) {
        if (center == null || center.getWorld() == null || baseDmg <= 0.0) return;
        FishingSession ownerSession = sessions.get(angler.getUniqueId());
        boolean isCoopBoss = ownerSession != null && !ownerSession.helpers.isEmpty();
        double baseRadius = Math.max(2.0, config.main().getDouble("v4-mechanics.aoe-radius", 7.5));
        // v5.3.0: Khi chung sức câu Boss, mở rộng tầm tấn công diện rộng & đánh trúng toàn bộ đồng đội hỗ trợ!
        double radius = isCoopBoss ? Math.max(14.0, baseRadius) : baseRadius;
        double aoeMult = Math.max(0.2, Math.min(1.2, config.main().getDouble("v4-mechanics.aoe-damage-multiplier", 0.70)));
        if (isCoopBoss) {
            aoeMult = Math.max(0.85, aoeMult);
        }
        double pierceMit = config.main().getDouble("v4-mechanics.shield-pierce-mitigation", 0.32);
        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);
        double rSq = radius * radius;
        Location bossAnchor = (ownerSession != null && ownerSession.anchorLoc != null && ownerSession.anchorLoc.getWorld().equals(center.getWorld()))
                ? ownerSession.anchorLoc : center;

        for (Player nearby : center.getWorld().getPlayers()) {
            if (nearby.getUniqueId().equals(angler.getUniqueId())) continue;
            if (!nearby.isOnline() || nearby.isDead()) continue;
            if (nearby.getGameMode() == GameMode.CREATIVE || nearby.getGameMode() == GameMode.SPECTATOR) continue;
            boolean isHelper = isCoopBoss && ownerSession.helpers.contains(nearby.getUniqueId());
            boolean inRange = nearby.getLocation().distanceSquared(center) <= rSq
                    || nearby.getLocation().distanceSquared(bossAnchor) <= rSq;
            if (!isHelper && !inRange) continue;

            boolean sBlock = isShieldBlocking(nearby);
            double raw = baseDmg * aoeMult;
            double dmg = computeShieldPiercedDamage(raw, sBlock, pierces, pierceMit);
            double hpBefore = nearby.getHealth() + nearby.getAbsorptionAmount();
            DamageSource aoeSrc = DamageSource.builder(type).withCausingEntity(angler).withDirectEntity(angler).build();
            boolean survived = applyControlledDamageWithSource(nearby, dmg, aoeSrc, lethal);
            boolean didDamage = nearby.isDead() || (nearby.getHealth() + nearby.getAbsorptionAmount()) < (hpBefore - 1e-6);
            if (!didDamage) {
                // Tôn trọng WorldGuard pvp:deny / vùng an toàn bất tử: không phá khiên, không đẩy lùi, không gắn hiệu ứng
                continue;
            }
            applyShieldPierceEffect(nearby, sBlock, pierces);
            nearby.playSound(nearby.getLocation(), sBlock && !pierces ? Sound.ITEM_SHIELD_BLOCK : sound, 0.85f, 0.85f);
            nearby.sendActionBar(MM.deserialize(msgPrefix + " <red>-" + String.format("%.1f", dmg) + " HP"));
            if (kbHoriz > 0.0 || kbY != 0.0) {
                Vector kb = computeSafeKnockback(nearby, center, sBlock && !pierces ? kbHoriz * 0.45 : kbHoriz, kbY);
                applyVulcanSafeVelocity(nearby, kb);
            }
            if (survived && !nearby.isDead()) {
                shredPlayerArmor(nearby, (int) Math.round(config.main().getInt("combat.armor-shred-bite", 14) * aoeMult), sBlock && !pierces);
                if (effects != null) {
                    for (PotionEffect eff : effects) {
                        if (eff != null) nearby.addPotionEffect(eff);
                    }
                }
            } else if (isHelper) {
                detachHelper(nearby.getUniqueId(), true);
            }
        }
    }

    private LivingEntity spawnSafeVisualEntity(Location spawnLoc, EntityType type, double logicalScale, Component customName) {
        if (spawnLoc == null || spawnLoc.getWorld() == null) return null;
        Class<? extends Entity> entityClass = type.getEntityClass();
        if (entityClass == null || !LivingEntity.class.isAssignableFrom(entityClass)) return null;
        @SuppressWarnings("unchecked")
        Class<? extends LivingEntity> livingClass = (Class<? extends LivingEntity>) entityClass;
        double visualScale = computeVisualEntityScale(type, logicalScale);
        return spawnLoc.getWorld().spawn(spawnLoc, livingClass, le -> {
            le.setAI(false);
            le.setSilent(true); // Tuyệt đối không phát âm thanh vanilla gây ồn toàn server
            le.setInvulnerable(true);
            le.setGravity(false);
            le.setCollidable(false);
            le.setPersistent(false);
            le.setRemoveWhenFarAway(false);
            le.setCustomNameVisible(true);
            if (le instanceof EnderDragon dragon) {
                dragon.setPhase(EnderDragon.Phase.HOVER);
            }
            if (le instanceof WitherSkeleton ws && ws.getEquipment() != null) {
                ws.getEquipment().setItemInMainHand(new ItemStack(Material.NETHERITE_SWORD));
                ws.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));
                ws.getEquipment().setItemInMainHandDropChance(0.0f);
                ws.getEquipment().setHelmetDropChance(0.0f);
            }
            if (le instanceof Drowned drowned) {
                drowned.setShouldBurnInDay(false);
                if (drowned.getEquipment() != null) {
                    if (ThreadLocalRandom.current().nextBoolean()) {
                        drowned.getEquipment().setItemInMainHand(new ItemStack(Material.TRIDENT));
                    } else {
                        ItemStack giantRod = new ItemStack(Material.FISHING_ROD);
                        giantRod.addUnsafeEnchantment(Enchantment.LURE, 3);
                        drowned.getEquipment().setItemInMainHand(giantRod);
                    }
                    drowned.getEquipment().setItemInMainHandDropChance(0.0f);
                }
            }
            if (customName != null) {
                le.customName(customName);
            }
            le.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
            AttributeInstance scaleAttr = le.getAttribute(Attribute.SCALE);
            if (scaleAttr != null) {
                scaleAttr.setBaseValue(visualScale);
            }
        });
    }

    public static void spawnDragonBreath(World w, Location loc, int count, double ox, double oy, double oz, double extra) {
        if (w == null || loc == null) return;
        if (Particle.DRAGON_BREATH.getDataType() == Float.class) {
            w.spawnParticle(Particle.DRAGON_BREATH, loc, count, ox, oy, oz, extra, 1.0f);
        } else {
            w.spawnParticle(Particle.DRAGON_BREATH, loc, count, ox, oy, oz, extra);
        }
    }

    private String resolveSessionAbility(FishingSession s) {
        String sp = s.species.specialAbility();
        double roll = ThreadLocalRandom.current().nextDouble();
        if (sp != null && !sp.isBlank() && !"NONE".equalsIgnoreCase(sp)) {
            if (roll < 0.60) return sp.toUpperCase(java.util.Locale.ROOT);
            return roll < 0.80 ? "BREACH_SLAM" : "PULL_DOWN";
        }
        // Cá ở BẤT KỲ thế giới nào (Overworld, Nether, The End) đều có kỹ năng đánh bật lùi hoặc kéo xuống!
        return roll < 0.50 ? "BREACH_SLAM" : "PULL_DOWN";
    }

    private boolean isShieldBlocking(Player player) {
        if (player.isBlocking()) return true;
        ItemStack off = player.getInventory().getItemInOffHand();
        return player.isSneaking() && off != null && off.getType() == Material.SHIELD;
    }

    private void damageOffhandShield(Player player, int amount) {
        if (amount <= 0 || player.getGameMode() == org.bukkit.GameMode.CREATIVE || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return;
        boolean inOff = true;
        ItemStack off = player.getInventory().getItemInOffHand();
        if (off == null || off.getType() != Material.SHIELD) {
            off = player.getInventory().getItemInMainHand();
            inOff = false;
        }
        if (off == null || off.getType() != Material.SHIELD) return;
        ItemMeta meta = off.getItemMeta();
        if (!(meta instanceof Damageable dmg) || meta.isUnbreakable()) return;
        int maxDur = dmg.hasMaxDamage() ? dmg.getMaxDamage() : off.getType().getMaxDurability();
        if (maxDur <= 0) return;
        int unb = off.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.UNBREAKING);
        int applied = 0;
        for (int i = 0; i < amount; i++) {
            if (unb <= 0 || ThreadLocalRandom.current().nextInt(unb + 1) == 0) {
                applied++;
            }
        }
        if (applied <= 0) return;
        int next = (dmg.hasDamage() ? dmg.getDamage() : 0) + applied;
        if (next >= maxDur) {
            if (inOff) player.getInventory().setItemInOffHand(null); else player.getInventory().setItemInMainHand(null);
            player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BREAK, 0.85f, 0.9f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>🛡 Khiên tay phụ của bạn đã vỡ do đỡ đòn thủy quái!"));
        } else {
            dmg.setDamage(next);
            off.setItemMeta(meta);
        }
    }

    private boolean damageActiveRodFromAttack(Player player, FishingSession s, double fractionOfMax) {
        ItemStack tracked = rodManager.findRodByUid(player, s.rodUid);
        if (tracked == null || tracked.getType() != Material.FISHING_ROD) return false;
        return rodManager.applyFishAttackRodDamage(player, tracked, fractionOfMax);
    }

    private void sendSpecialTelegraph(Player player, FishingSession s, String ability) {
        switch (ability) {
            case "BREACH_SLAM" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_DOLPHIN_SPLASH, 0.80f, 0.7f);
                player.sendActionBar(MM.deserialize("<gold><bold>🌊 CÁ ĐANG PHÓNG LÊN BỜ!</bold>"));
            }
            case "TENTACLE_GRAB" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_SQUID_SQUIRT, 0.80f, 0.75f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🐙 XÚC TU ĐANG TRỒI LÊN!</bold>"));
            }
            case "TRIDENT_THROW" -> {
                player.playSound(player.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_1, 0.80f, 0.85f);
                player.sendActionBar(MM.deserialize("<aqua><bold>🔱 ZOMBIE ĐUỐI NƯỚC ĐANG VUNG ĐINH BA!</bold>"));
            }
            case "PULL_DOWN" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_FISHING_BOBBER_SPLASH, 0.80f, 0.65f);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>⬇ CÁ ĐANG GIẬT KÉO XUỐNG!</bold>"));
            }
            case "DEITY_WRATH" -> {
                player.playSound(player.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.85f, 0.6f);
                player.sendActionBar(MM.deserialize("<gold><bold>⚡ CƠN THỊNH NỘ CỦA HẢI THẦN!</bold>"));
            }
            case "VOID_VORTEX" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_STARE, 0.80f, 0.65f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🌀 XOÁY HƯ KHÔNG BÙNG NỔ!</bold>"));
            }
            case "DRAGON_BREATH_BURST" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.85f, 0.80f);
                player.sendActionBar(MM.deserialize("<light_purple><bold>🐉 HƠI THỞ RỒNG ENDER!</bold>"));
            }
            case "SHULKER_BARRAGE" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_SHULKER_SHOOT, 0.90f, 0.75f);
                player.sendActionBar(MM.deserialize("<#D946EF><bold>🦪 LOẠT ĐẠN SHULKER!</bold>"));
            }
            case "MAGMA_ERUPTION" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 0.90f, 0.65f);
                player.sendActionBar(MM.deserialize("<gold><bold>🌋 PHUN TRÀO DUNG NHAM!</bold>"));
            }
            case "END_DEITY_CATACLYSM" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_STARE, 0.95f, 0.55f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>☄ HƯ KHÔNG DIỆT THẾ!</bold>"));
            }
            case "NETHER_DEITY_INFERNO" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.90f, 0.60f);
                player.sendActionBar(MM.deserialize("<dark_red><bold>🔥 ĐỊA NGỤC HỎA PHẠT!</bold>"));
            }
            case "ELDER_GUARDIAN_CURSE" -> {
                // Jumpscare mặt Giám Hộ Cao Niên chuẩn Vanilla ngay lúc báo chiêu!
                player.spawnParticle(Particle.ELDER_GUARDIAN, player.getLocation(), 1);
                player.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.95f, 0.95f);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>👁 GIÁM HỘ CAO NIÊN NẠP LASER!</bold>"));
            }
            case "LIGHTNING_ARC" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.75f, 1.45f);
                player.sendActionBar(MM.deserialize("<aqua><bold>⚡ LÔI ĐIỆN ĐANG TỤ!</bold>"));
            }
            case "WHIRLPOOL_DRAG" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_DROWNED_AMBIENT_WATER, 0.90f, 0.75f);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>🌀 XOÁY NƯỚC ĐANG HÚT!</bold>"));
            }
            case "INK_BLIND" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_SQUID_AMBIENT, 0.95f, 0.65f);
                player.sendActionBar(MM.deserialize("<dark_gray><bold>🦑 QUÁI SẮP PHUN MỰC!</bold>"));
            }
            case "FROST_BIND" -> {
                player.playSound(player.getLocation(), Sound.BLOCK_POWDER_SNOW_STEP, 1.0f, 0.65f);
                player.sendActionBar(MM.deserialize("<aqua><bold>❄ BÃO BĂNG SẮP ĐÓNG BĂNG!</bold>"));
            }
            case "FLAME_SCORCH" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, 0.90f, 0.75f);
                player.sendActionBar(MM.deserialize("<gold><bold>🔥 HỎA DIỆM SẮP THIÊU DÂY!</bold>"));
            }
            case "LIFE_SIPHON" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_WITHER_AMBIENT, 0.75f, 1.35f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🩸 BOSS SẮP HẤP THỤ HỒI MÁU!</bold>"));
            }
            case "COUNTER_STANCE" -> {
                player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.90f, 1.15f);
                player.sendActionBar(MM.deserialize("<red><bold>🛡 BOSS SẮP PHẢN KÍCH — NGỪNG KÉO!</bold>"));
            }
            case "KRAKEN_TENTACLE_SLAM" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_SQUID_SQUIRT, 1.0f, 0.55f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🐙 BẠCH TUỘC VỰC SÂU VUNG XÚC TU ĐẬP VẬT LÝ!</bold>"));
            }
            case "THUNDER_CHAIN_STRIKE" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.9f, 1.35f);
                player.sendActionBar(MM.deserialize("<aqua><bold>⚡ VUA LƯƠN SẤM SÉT TỤ LÔI ĐIỆN!</bold>"));
            }
            case "FROST_BREATH_BITE" -> {
                player.playSound(player.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.95f, 0.65f);
                player.sendActionBar(MM.deserialize("<aqua><bold>❄ THỦY LONG BĂNG GIÁ PHẢ HƠI LẠNH & LAO TÁP!</bold>"));
            }
            case "MAGMA_TITAN_CHARGE" -> {
                player.playSound(player.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.95f, 0.7f);
                player.sendActionBar(MM.deserialize("<gold><bold>🌋 CÁ MẬP TITAN DUNG NHAM ĐANG HÚC TỚI!</bold>"));
            }
            case "SEA_GUARDIAN_ARMY" -> {
                player.playSound(player.getLocation(), Sound.EVENT_RAID_HORN, 1.0f, 0.95f);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>🔱 NGƯỜI CANH GIỮ BIỂN KHƠI VUNG ĐINH BA & TRIỆU HỒI QUÂN!</bold>"));
            }
            default -> {}
        }
    }

    private void tickSpecialTelegraphParticles(Player player, FishingSession s) {
        Location origin = (s.visualFish != null && s.visualFish.isValid())
                ? s.visualFish.getLocation().add(0, 0.9, 0)
                : s.anchorLoc.clone().add(0, 0.8, 0);
        World w = origin.getWorld();
        if (w == null) return;
        String ab = s.activeSpecial == null ? "" : s.activeSpecial;
        switch (ab) {
            case "BREACH_SLAM" -> w.spawnParticle(Particle.SPLASH, origin, 10, 0.6, 0.5, 0.6, 0.08);
            case "PULL_DOWN" -> {
                w.spawnParticle(Particle.BUBBLE_POP, origin, 10, 0.5, 0.4, 0.5, 0.05);
                w.spawnParticle(Particle.CLOUD, player.getLocation().add(0, 0.2, 0), 5, 0.35, 0.1, 0.35, 0.02);
            }
            case "TENTACLE_GRAB" -> {
                w.spawnParticle(Particle.SQUID_INK, origin, 8, 0.5, 0.4, 0.5, 0.04);
                w.spawnParticle(Particle.BUBBLE_POP, player.getLocation().add(0, 0.5, 0), 6, 0.4, 0.3, 0.4, 0.03);
            }
            case "TRIDENT_THROW" -> w.spawnParticle(Particle.ELECTRIC_SPARK, origin, 8, 0.4, 0.5, 0.4, 0.05);
            case "DEITY_WRATH" -> {
                Location pLoc = player.getLocation();
                for (double y = 0.5; y <= 4.5; y += 1.0) {
                    w.spawnParticle(Particle.END_ROD, pLoc.clone().add(0, y, 0), 4, 0.25, 0.1, 0.25, 0.02);
                }
            }
            case "VOID_VORTEX" -> {
                w.spawnParticle(Particle.PORTAL, origin, 24, 1.2, 0.8, 1.2, 0.12);
                w.spawnParticle(Particle.REVERSE_PORTAL, player.getLocation().add(0, 1.0, 0), 12, 0.7, 0.5, 0.7, 0.05);
            }
            case "DRAGON_BREATH_BURST" -> {
                spawnDragonBreath(w, origin, 22, 1.1, 0.8, 1.1, 0.06);
                spawnDragonBreath(w, player.getLocation().add(0, 0.8, 0), 12, 0.8, 0.4, 0.8, 0.04);
            }
            case "SHULKER_BARRAGE" -> {
                w.spawnParticle(Particle.END_ROD, origin, 14, 0.8, 0.6, 0.8, 0.06);
                w.spawnParticle(Particle.WITCH, player.getLocation().add(0, 1.0, 0), 10, 0.6, 0.4, 0.6, 0.04);
            }
            case "MAGMA_ERUPTION" -> {
                w.spawnParticle(Particle.LAVA, origin, 14, 0.9, 0.6, 0.9, 0.08);
                w.spawnParticle(Particle.FLAME, player.getLocation().add(0, 0.6, 0), 14, 0.8, 0.4, 0.8, 0.05);
            }
            case "END_DEITY_CATACLYSM" -> {
                w.spawnParticle(Particle.REVERSE_PORTAL, origin, 30, 1.5, 1.2, 1.5, 0.14);
                w.spawnParticle(Particle.END_ROD, player.getLocation().add(0, 1.5, 0), 14, 0.8, 1.0, 0.8, 0.05);
            }
            case "NETHER_DEITY_INFERNO" -> {
                w.spawnParticle(Particle.SOUL_FIRE_FLAME, origin, 26, 1.4, 1.0, 1.4, 0.10);
                w.spawnParticle(Particle.LAVA, player.getLocation().add(0, 1.0, 0), 14, 0.8, 0.6, 0.8, 0.08);
            }
            case "ELDER_GUARDIAN_CURSE" -> {
                // Vẽ tia Laser Giám Hộ đang khóa mục tiêu tới người chơi!
                Location to = player.getEyeLocation().clone().add(0, -0.25, 0);
                if (w.equals(to.getWorld())) {
                    Vector dir = to.toVector().subtract(origin.toVector());
                    double dist = dir.length();
                    if (dist > 0.2) {
                        Vector step = dir.normalize();
                        int steps = Math.min(28, Math.max(5, (int) Math.ceil(dist * 2.0)));
                        for (int i = 1; i <= steps; i++) {
                            Location pt = origin.clone().add(step.clone().multiply(i * (dist / steps)));
                            w.spawnParticle(Particle.ELECTRIC_SPARK, pt, 1, 0.05, 0.05, 0.05, 0.0);
                        }
                    }
                }
            }
            case "LIGHTNING_ARC" -> {
                w.spawnParticle(Particle.ELECTRIC_SPARK, origin, 16, 0.8, 0.8, 0.8, 0.08);
                w.spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 1.2, 0), 8, 0.5, 0.5, 0.5, 0.05);
            }
            case "WHIRLPOOL_DRAG" -> {
                w.spawnParticle(Particle.BUBBLE_POP, origin, 18, 1.0, 0.5, 1.0, 0.06);
                w.spawnParticle(Particle.SPLASH, player.getLocation().add(0, 0.4, 0), 10, 0.6, 0.3, 0.6, 0.04);
            }
            case "INK_BLIND" -> w.spawnParticle(Particle.SQUID_INK, origin, 16, 0.8, 0.6, 0.8, 0.05);
            case "FROST_BIND" -> {
                w.spawnParticle(Particle.SNOWFLAKE, origin, 18, 0.9, 0.7, 0.9, 0.05);
                w.spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, 1.0, 0), 10, 0.6, 0.5, 0.6, 0.04);
            }
            case "FLAME_SCORCH" -> {
                w.spawnParticle(Particle.FLAME, origin, 20, 0.9, 0.6, 0.9, 0.06);
                w.spawnParticle(Particle.SMOKE, player.getLocation().add(0, 0.8, 0), 10, 0.5, 0.4, 0.5, 0.03);
            }
            case "LIFE_SIPHON" -> w.spawnParticle(Particle.WITCH, origin, 18, 0.9, 0.8, 0.9, 0.06);
            case "COUNTER_STANCE" -> w.spawnParticle(Particle.CRIT, origin, 16, 0.8, 0.8, 0.8, 0.08);
            case "KRAKEN_TENTACLE_SLAM" -> {
                w.spawnParticle(Particle.SQUID_INK, origin, 22, 1.0, 0.7, 1.0, 0.06);
                w.spawnParticle(Particle.SWEEP_ATTACK, player.getLocation().add(0, 1.0, 0), 3, 0.4, 0.2, 0.4, 0.0);
            }
            case "THUNDER_CHAIN_STRIKE" -> {
                w.spawnParticle(Particle.ELECTRIC_SPARK, origin, 22, 1.0, 1.0, 1.0, 0.10);
                w.spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 1.2, 0), 14, 0.6, 0.6, 0.6, 0.08);
            }
            case "FROST_BREATH_BITE" -> {
                w.spawnParticle(Particle.SNOWFLAKE, origin, 24, 1.1, 0.8, 1.1, 0.06);
                w.spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, 1.0, 0), 14, 0.7, 0.5, 0.7, 0.05);
            }
            case "MAGMA_TITAN_CHARGE" -> {
                w.spawnParticle(Particle.LAVA, origin, 20, 1.0, 0.7, 1.0, 0.10);
                w.spawnParticle(Particle.FLAME, player.getLocation().add(0, 0.8, 0), 16, 0.8, 0.5, 0.8, 0.07);
            }
            case "SEA_GUARDIAN_ARMY" -> {
                w.spawnParticle(Particle.ELECTRIC_SPARK, origin, 24, 1.2, 1.0, 1.2, 0.10);
                w.spawnParticle(Particle.SPLASH, origin, 20, 1.0, 0.6, 1.0, 0.08);
            }
            default -> {}
        }
    }

    private boolean isColumnSafeFromHazard(World world, Location base, Vector dir) {
        int baseY = base.getBlockY();
        int minY = world.getMinHeight();
        for (double dist : new double[]{1.0, 2.0, 3.0, 4.0}) {
            Location probe = base.clone().add(dir.clone().multiply(dist));
            int highest = world.getHighestBlockYAt(probe);
            if (highest <= minY) return false; // The Void
            boolean foundSolid = false;
            for (int dy = 0; dy >= -3; dy--) {
                int y = Math.max(minY, baseY + dy);
                Material mat = world.getBlockAt(probe.getBlockX(), y, probe.getBlockZ()).getType();
                if (mat == Material.LAVA) return false; // Hồ dung nham Nether/Overworld
                if (mat.isSolid()) {
                    foundSolid = true;
                    break;
                }
            }
            if (!foundSolid && world.getEnvironment() != World.Environment.NORMAL) {
                return false;
            }
        }
        return true;
    }

    private Vector computeSafeKnockback(Player player, Location from, double horizSpeed, double yVel) {
        Vector dir = player.getLocation().toVector().subtract(from.toVector()).setY(0);
        if (dir.lengthSquared() < 0.001) {
            dir = player.getLocation().getDirection().multiply(-1).setY(0);
        }
        if (dir.lengthSquared() < 0.001) {
            dir = new Vector(1, 0, 0);
        }
        dir.normalize();
        // Raycast 2-4 block chống hất rơi xuống The Void / Lava (chỉ kích hoạt khi allow-hazard-pull-lava-void = false)
        if (!config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true)
                && !isColumnSafeFromHazard(player.getWorld(), player.getLocation(), dir)) {
            Vector rev = dir.clone().multiply(-1);
            if (isColumnSafeFromHazard(player.getWorld(), player.getLocation(), rev)) {
                dir = rev;
            } else {
                // Đứng trên cầu 1 block: triệt tiêu lực ngang, chỉ giật nhẹ lên trên (an toàn tuyệt đối)
                return new Vector(0, Math.min(0.24, Math.max(-0.25, yVel)), 0);
            }
        }
        double clampedH = Math.min(0.95, Math.max(0.0, horizSpeed));
        double clampedY = Math.max(-0.32, Math.min(0.48, yVel));
        return dir.multiply(clampedH).setY(clampedY);
    }

    private void applyVulcanSafeVelocity(Player player, Vector vel) {
        Vector adjusted = vel.clone();
        if (plugin.fishArmorManager() != null) {
            FishArmorManager.ArmorStats armorStats = plugin.fishArmorManager().computeWornStats(player);
            if (armorStats.piecesWorn() > 0 && armorStats.knockbackResist() > 0.0) {
                double hMult = Math.max(0.12, 1.0 - armorStats.knockbackResist());
                double yMult = Math.max(0.45, 1.0 - armorStats.knockbackResist() * 0.45);
                adjusted.setX(adjusted.getX() * hMult);
                adjusted.setZ(adjusted.getZ() * hMult);
                adjusted.setY(adjusted.getY() * yMult);
            }
        }
        World originWorld = player.getWorld();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline() && !player.isDead()
                    && player.getWorld().equals(originWorld)
                    && player.getGameMode() != org.bukkit.GameMode.CREATIVE
                    && player.getGameMode() != org.bukkit.GameMode.SPECTATOR) {
                player.setVelocity(adjusted);
            }
        }, 1L);
    }

    private boolean executeSpecialAbility(Player player, FishingSession s, String ability) {
        if (ability == null || "NONE".equals(ability)) return true;
        Location from = (s.visualFish != null && s.visualFish.isValid())
                ? s.visualFish.getLocation().add(0, 0.8, 0)
                : s.anchorLoc.clone().add(0, 0.8, 0);

        boolean shieldBlocked = isShieldBlocking(player);
        boolean pierces = piercesShield(s);
        boolean dodged = (!pierces && shieldBlocked) || player.isSneaking();
        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);
        double powerMult = getPowerMultiplier(s);
        double pierceMit = config.main().getDouble("v4-mechanics.shield-pierce-mitigation", 0.32);
        int baseShred = (int) Math.round(config.main().getInt("combat.armor-shred-bite", 14) * powerMult);
        double rodHitPct = config.main().getDouble("v3-mechanics.rod-hit-damage-percent", 0.10) * powerMult;
        double rodBossPct = config.main().getDouble("v3-mechanics.rod-hit-boss-damage-percent", 0.16) * powerMult;

        switch (ability) {
            case "BREACH_SLAM" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                if (s.visualFish != null && s.visualFish.isValid() && from.getWorld().equals(player.getWorld())) {
                    Location leap = from.clone().add(player.getLocation().toVector().subtract(from.toVector()).multiply(0.45));
                    leap.setY(Math.max(from.getY(), player.getLocation().getY()) + 0.9);
                    s.visualFish.teleport(leap);
                    s.animationFreezeTicks = 6;
                }
                boolean isBig = s.fish.sizeTier().isAtLeast(SizeTier.COW) || isOtherDimension(s);
                double rawDmg = (isBig ? Math.min(18.0, 8.5 + s.fish.scale() * 0.90) : 3.5) * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.55 : rawDmg);
                player.playSound(player.getLocation(), shieldBlocked && !pierces ? Sound.ITEM_SHIELD_BLOCK : Sound.ENTITY_IRON_GOLEM_ATTACK, 0.90f, 0.80f);
                player.sendActionBar(MM.deserialize(dodged
                        ? "<green>✦ Né bớt cú húc! <gray>-" + String.format("%.1f", dmg) + " HP"
                        : "<gold><bold>🌊 CÁ HÚC VĂNG!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, dodged ? DamageType.MOB_ATTACK : DamageType.SONIC_BOOM, lethal);
                Vector kb = computeSafeKnockback(player, from, dodged ? 0.42 : 0.95, dodged ? 0.24 : 0.48);
                applyVulcanSafeVelocity(player, kb);
                // AoE lan sang những người chơi đứng gần!
                damageNearbyPlayersAoE(player, player.getLocation(), rawDmg, 0.90, 0.45, pierces,
                        DamageType.SONIC_BOOM, "<gold><bold>🌊 CÁ KHỦNG HÚC VĂNG LAN SANG BẠN!</bold>", Sound.ENTITY_IRON_GOLEM_ATTACK);
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, baseShred, dodged);
                    if (!dodged && damageActiveRodFromAttack(player, s, rodHitPct)) {
                        return false;
                    }
                }
                return survived;
            }
            case "PULL_DOWN" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                boolean isLarge = s.fish.sizeTier().isAtLeast(SizeTier.COW) || isOtherDimension(s);
                double rawDmg = (isLarge ? Math.min(14.0, 6.0 + s.fish.scale() * 0.65) : 3.0) * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.45 : rawDmg);
                World.Environment env = player.getWorld().getEnvironment();
                player.playSound(player.getLocation(), shieldBlocked && !pierces ? Sound.ITEM_SHIELD_BLOCK : Sound.ENTITY_DROWNED_SWIM, 0.85f, 0.72f);
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, pierces ? DamageType.SONIC_BOOM : DamageType.MOB_ATTACK, lethal);
                if (!dodged && survived && !player.isDead()) {
                    s.remainingCycles += 24;
                    if (env == World.Environment.NORMAL && !s.lava) {
                        int dragCycles = Math.max(35, config.main().getInt("v4-mechanics.offshore-drag-cycles", 50));
                        player.sendActionBar(MM.deserialize("<dark_aqua><bold>⬇ BỊ LÔI XUỐNG NƯỚC!</bold> <red>-"
                                + String.format("%.1f", dmg) + " HP <yellow>| Bấm Nhảy!"));
                        s.dragTicks = dragCycles;
                        s.dragEscapeClicks = 0;
                    } else if (s.lava || env == World.Environment.NETHER) {
                        boolean allowHazard = config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true);
                        player.sendActionBar(MM.deserialize("<gold><bold>🔥 BỊ LÔI XUỐNG LAVA!</bold> <red>-"
                                + String.format("%.1f", dmg) + " HP <yellow>| Bấm Nhảy!"));
                        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, false));
                        player.setFireTicks(Math.max(player.getFireTicks(), 120));
                        if (allowHazard) {
                            s.dragTicks = 35;
                            s.dragEscapeClicks = 0;
                            Vector yank = computeHazardPullVector(player.getLocation(), s.anchorLoc, 0.76, 0.26);
                            applyVulcanSafeVelocity(player, yank);
                        } else {
                            Vector pull = computeSafeKnockback(player, from, 0.78, 0.36);
                            applyVulcanSafeVelocity(player, pull);
                        }
                    } else {
                        boolean allowHazard = config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true);
                        player.sendActionBar(MM.deserialize("<dark_purple><bold>🌌 BỊ LÔI XUỐNG THE VOID!</bold> <red>-"
                                + String.format("%.1f", dmg) + " HP <yellow>| Bấm Nhảy!"));
                        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 70, 1, true, false));
                        player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, false));
                        if (allowHazard) {
                            s.dragTicks = 30;
                            s.dragEscapeClicks = 0;
                            Vector yank = computeHazardPullVector(player.getLocation(), s.anchorLoc, 0.78, 0.24);
                            applyVulcanSafeVelocity(player, yank);
                        } else {
                            Vector kb = computeSafeKnockback(player, from, 0.82, 0.34);
                            applyVulcanSafeVelocity(player, kb);
                        }
                    }
                    if (isLarge && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                        shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-drag", 10) * powerMult), false);
                        if (damageActiveRodFromAttack(player, s, rodHitPct)) {
                            return false;
                        }
                    }
                } else if (dodged) {
                    player.sendActionBar(MM.deserialize("<green>✦ Giữ vững chân! <gray>-" + String.format("%.1f", dmg) + " HP"));
                }
                return survived;
            }
            case "TENTACLE_GRAB" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 11.5 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.45 : rawDmg);
                player.playSound(player.getLocation(), shieldBlocked && !pierces ? Sound.ITEM_SHIELD_BLOCK : Sound.ENTITY_SQUID_HURT, 0.85f, 0.7f);
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, dodged ? DamageType.MOB_ATTACK : DamageType.SONIC_BOOM, lethal);
                if (!dodged && survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 45, 0, true, false));
                    boolean tossUp = ThreadLocalRandom.current().nextBoolean() || player.getWorld().getEnvironment() == World.Environment.THE_END;
                    if (tossUp) {
                        player.sendActionBar(MM.deserialize("<dark_purple><bold>🐙 XÚC TU HẤT VĂNG!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                        Vector toss = computeSafeKnockback(player, from, 0.85, 0.48);
                        applyVulcanSafeVelocity(player, toss);
                    } else {
                        player.sendActionBar(MM.deserialize("<dark_purple><bold>🐙 XÚC TU LÔI XUỐNG NƯỚC!</bold> <red>-"
                                + String.format("%.1f", dmg) + " HP <yellow>| Bấm Nhảy!"));
                        s.remainingCycles += 24;
                        s.dragTicks = Math.max(35, config.main().getInt("v4-mechanics.offshore-drag-cycles", 50));
                        s.dragEscapeClicks = 0;
                    }
                    damageNearbyPlayersAoE(player, player.getLocation(), rawDmg, 0.78, 0.40, pierces,
                            DamageType.SONIC_BOOM, "<dark_purple><bold>🐙 XÚC TU QUẬT TRÚNG BẠN!</bold>", Sound.ENTITY_SQUID_HURT,
                            new PotionEffect(PotionEffectType.SLOWNESS, 50, 1, true, false));
                    if ((player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                        shredPlayerArmor(player, baseShred, false);
                        if (damageActiveRodFromAttack(player, s, rodHitPct)) {
                            return false;
                        }
                    }
                } else if (dodged) {
                    player.sendActionBar(MM.deserialize("<green>✦ Đã né xúc tu! <gray>-" + String.format("%.1f", dmg) + " HP"));
                }
                return survived;
            }
            case "TRIDENT_THROW" -> {
                // Con Đuối Nước cầm Đinh Ba hoặc Cần Câu Khủng: 1 là ném Đinh Ba, 2 là móc cần câu giật thẳng xuống nước!
                boolean hasFishingRod = s.visualFish instanceof Drowned dr
                        && dr.getEquipment() != null
                        && dr.getEquipment().getItemInMainHand().getType() == Material.FISHING_ROD;
                boolean hookYankMode = hasFishingRod || ThreadLocalRandom.current().nextBoolean();

                if (hookYankMode) {
                    // Nhánh 2: Móc lưỡi câu giật phăng người chơi xuống nước ra tận chỗ con cá!
                    if (from.getWorld() != null && from.getWorld().equals(player.getWorld())) {
                        Location to = player.getEyeLocation().clone().add(0, -0.3, 0);
                        Vector line = to.toVector().subtract(from.toVector());
                        double dist = line.length();
                        if (dist > 0.2) {
                            Vector step = line.normalize();
                            int steps = Math.min(28, Math.max(5, (int) Math.ceil(dist * 2.0)));
                            for (int i = 1; i <= steps; i++) {
                                Location pt = from.clone().add(step.clone().multiply(i * (dist / steps)));
                                from.getWorld().spawnParticle(Particle.CRIT, pt, 1, 0.04, 0.04, 0.04, 0.0);
                            }
                        }
                    }
                    applyShieldPierceEffect(player, shieldBlocked, pierces);
                    double rawDmg = 10.5 * powerMult;
                    double dmg = shieldBlocked
                            ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                            : (player.isSneaking() ? rawDmg * 0.55 : rawDmg);
                    player.playSound(player.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1.0f, 0.70f);
                    player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_SPLASH, 0.90f, 0.85f);
                    player.sendActionBar(MM.deserialize("<aqua><bold>🎣 BỊ MÓC CẦN GIẬT XUỐNG NƯỚC!</bold> <red>-"
                            + String.format("%.1f", dmg) + " HP"));
                    double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                    boolean survived = applyControlledDamage(player, dmg, pierces ? DamageType.SONIC_BOOM : DamageType.MOB_ATTACK, lethal);
                    if (survived && !player.isDead()) {
                        if (player.isInsideVehicle()) player.leaveVehicle();
                        s.remainingCycles += 24;
                        s.dragTicks = Math.max(35, config.main().getInt("v4-mechanics.offshore-drag-cycles", 50));
                        s.dragEscapeClicks = 0;
                        Vector yank = computeHazardPullVector(player.getLocation(), s.anchorLoc, 0.80, 0.28);
                        applyVulcanSafeVelocity(player, yank);
                        player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, false));
                        if ((player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                            shredPlayerArmor(player, baseShred, false);
                            if (damageActiveRodFromAttack(player, s, rodHitPct)) return false;
                        }
                    }
                    return survived;
                }

                // Nhánh 1: Ném Đinh Ba Khổng Lồ
                if (from.getWorld() != null && from.getWorld().equals(player.getWorld())) {
                    Vector aim = player.getEyeLocation().toVector().subtract(from.toVector());
                    if (aim.lengthSquared() > 0.01) {
                        Trident trident = from.getWorld().spawn(from.clone().add(0, 0.6, 0), Trident.class, t -> {
                            t.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);
                            t.setSilent(true);
                            t.setPersistent(false);
                            t.setDamage(9.5 * powerMult);
                            t.setVelocity(aim.normalize().multiply(1.50));
                            t.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
                            if (s.visualFish instanceof org.bukkit.projectiles.ProjectileSource src) {
                                t.setShooter(src);
                            }
                        });
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (trident.isValid()) trident.remove();
                        }, 100L);
                    }
                }
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                if (shieldBlocked && !pierces) {
                    player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.85f, 1.0f);
                    player.sendActionBar(MM.deserialize("<green><bold>🛡 ĐÃ ĐỠ ĐINH BA!</bold>"));
                    return true;
                }
                boolean farDodged = !pierces && (dodged || (from.getWorld() != null && from.getWorld().equals(player.getWorld()) && player.getLocation().distanceSquared(from) > 10.0 * 10.0));
                double rawDmg = 12.5 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (farDodged ? rawDmg * 0.35 : rawDmg);
                player.playSound(player.getLocation(), Sound.ITEM_TRIDENT_HIT, 0.85f, 0.85f);
                player.sendActionBar(MM.deserialize("<aqua><bold>🔱 TRÚNG ĐINH BA!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, pierces ? DamageType.SONIC_BOOM : DamageType.MOB_ATTACK, lethal);
                damageNearbyPlayersAoE(player, player.getLocation(), rawDmg, 0.65, 0.32, pierces,
                        DamageType.MOB_ATTACK, "<aqua><bold>🔱 SÓNG ĐINH BA LAN TRÚNG BẠN!</bold>", Sound.ITEM_TRIDENT_HIT);
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, baseShred, farDodged);
                    if (!farDodged && damageActiveRodFromAttack(player, s, rodBossPct)) {
                        return false;
                    }
                }
                return survived;
            }
            case "VOID_VORTEX" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 13.0 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.72 : rawDmg);
                Location pLoc = player.getLocation();
                pLoc.getWorld().spawnParticle(Particle.PORTAL, pLoc.clone().add(0, 1.0, 0), 40, 1.4, 0.9, 1.4, 0.15);
                pLoc.getWorld().spawnParticle(Particle.EXPLOSION, pLoc.clone().add(0, 1.0, 0), 2, 0.5, 0.5, 0.5, 0.02);
                player.playSound(pLoc, Sound.ENTITY_ENDERMAN_SCREAM, 0.85f, 0.65f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🌀 XOÁY HƯ KHÔNG!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
                boolean pullVoid = config.main().getBoolean("v4-mechanics.allow-hazard-pull-lava-void", true)
                        && ThreadLocalRandom.current().nextBoolean();
                if (pullVoid) {
                    s.dragTicks = 28;
                    s.dragEscapeClicks = 0;
                    applyVulcanSafeVelocity(player, computeHazardPullVector(player.getLocation(), s.anchorLoc, 0.78, 0.24));
                } else {
                    Vector kb = computeSafeKnockback(player, from, 0.92, 0.44);
                    applyVulcanSafeVelocity(player, kb);
                }
                if (survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 80, 0, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 70, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg, 0.88, 0.42, true,
                        DamageType.SONIC_BOOM, "<dark_purple><bold>🌀 XOÁY HƯ KHÔNG QUÉT TRÚNG BẠN!</bold>", Sound.ENTITY_ENDERMAN_SCREAM,
                        new PotionEffect(PotionEffectType.DARKNESS, 65, 0, true, false),
                        new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "DRAGON_BREATH_BURST" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 15.5 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.72 : rawDmg);
                Location pLoc = player.getLocation();
                spawnDragonBreath(pLoc.getWorld(), pLoc.clone().add(0, 1.0, 0), 55, 2.0, 1.0, 2.0, 0.08);
                pLoc.getWorld().spawnParticle(Particle.SONIC_BOOM, pLoc.clone().add(0, 1.1, 0), 2, 0.4, 0.3, 0.4, 0.0);
                player.playSound(pLoc, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.90f, 0.72f);
                player.sendActionBar(MM.deserialize("<light_purple><bold>🐉 HƠI THỞ RỒNG ENDER!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
                Vector kb = computeSafeKnockback(player, from, 0.95, 0.48);
                applyVulcanSafeVelocity(player, kb);
                if (survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 80, 1, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 70, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg, 0.92, 0.46, true,
                        DamageType.SONIC_BOOM, "<light_purple><bold>🐉 HƠI THỞ CÁ RỒNG ENDER THIÊU ĐỐT BẠN!</bold>", Sound.ENTITY_ENDER_DRAGON_SHOOT,
                        new PotionEffect(PotionEffectType.WITHER, 70, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "SHULKER_BARRAGE" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 12.0 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.70 : rawDmg);
                Location pLoc = player.getLocation();
                pLoc.getWorld().spawnParticle(Particle.END_ROD, pLoc.clone().add(0, 1.0, 0), 32, 1.3, 0.8, 1.3, 0.08);
                pLoc.getWorld().spawnParticle(Particle.WITCH, pLoc.clone().add(0, 1.0, 0), 24, 1.2, 0.8, 1.2, 0.06);
                player.playSound(pLoc, Sound.ENTITY_SHULKER_BULLET_HIT, 0.90f, 0.80f);
                player.sendActionBar(MM.deserialize("<#D946EF><bold>🦪 ĐẠN SHULKER!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
                Vector kb = computeSafeKnockback(player, from, 0.88, 0.44);
                applyVulcanSafeVelocity(player, kb);
                if (survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, 45, 1, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg, 0.84, 0.42, true,
                        DamageType.SONIC_BOOM, "<#D946EF><bold>🦪 ĐẠN SHULKER THE VOID BẮN TRÚNG BẠN!</bold>", Sound.ENTITY_SHULKER_BULLET_HIT,
                        new PotionEffect(PotionEffectType.LEVITATION, 40, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, baseShred, false);
                    if (damageActiveRodFromAttack(player, s, rodHitPct)) return false;
                }
                return survived;
            }
            case "MAGMA_ERUPTION" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 13.0 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.70 : rawDmg);
                Location pLoc = player.getLocation();
                pLoc.getWorld().spawnParticle(Particle.LAVA, pLoc.clone().add(0, 0.8, 0), 35, 1.5, 0.8, 1.5, 0.12);
                pLoc.getWorld().spawnParticle(Particle.FLAME, pLoc.clone().add(0, 0.8, 0), 40, 1.6, 0.8, 1.6, 0.08);
                player.playSound(pLoc, Sound.ENTITY_GENERIC_EXPLODE, 0.80f, 0.75f);
                player.sendActionBar(MM.deserialize("<gold><bold>🌋 DUNG NHAM PHUN TRÀO!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
                Vector kb = computeSafeKnockback(player, from, 0.92, 0.46);
                applyVulcanSafeVelocity(player, kb);
                if (survived && !player.isDead()) {
                    player.setFireTicks(Math.max(player.getFireTicks(), 100));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg, 0.86, 0.42, true,
                        DamageType.SONIC_BOOM, "<gold><bold>🌋 DUNG NHAM PHUN TRÀO THIÊU ĐỐT BẠN!</bold>", Sound.ENTITY_BLAZE_SHOOT,
                        new PotionEffect(PotionEffectType.WEAKNESS, 60, 0, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "DEITY_WRATH" -> {
                if (player.getWorld().getEnvironment() != World.Environment.NORMAL) return true;
                applyShieldPierceEffect(player, shieldBlocked, true);
                Location pLoc = player.getLocation();
                for (double y = 0.2; y <= 6.5; y += 0.6) {
                    player.getWorld().spawnParticle(Particle.END_ROD, pLoc.clone().add(0, y, 0), 6, 0.35, 0.15, 0.35, 0.04);
                    player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, pLoc.clone().add(0, y, 0), 8, 0.4, 0.2, 0.4, 0.06);
                }
                // Chỉ phát âm thanh riêng cho người bị đánh, tuyệt đối không phát toàn server!
                player.playSound(pLoc, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.75f, 0.9f);
                double rawDmg = 26.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit) : rawDmg;
                player.sendActionBar(MM.deserialize("<dark_red><bold>⚡ LÔI PHẠT HẢI THẦN!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, true);
                Vector kb = computeSafeKnockback(player, from, 0.90, 0.45);
                applyVulcanSafeVelocity(player, kb);
                damageNearbyPlayersAoE(player, pLoc, rawDmg * 0.75, 0.85, 0.42, true,
                        DamageType.SONIC_BOOM, "<gold><bold>⚡ LÔI PHẠT HẢI THẦN ĐÁNH LAN SANG BẠN!</bold>", Sound.ENTITY_LIGHTNING_BOLT_IMPACT);
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) {
                        return false;
                    }
                }
                return survived;
            }
            case "END_DEITY_CATACLYSM" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 24.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit) : rawDmg;
                Location pLoc = player.getLocation();
                pLoc.getWorld().spawnParticle(Particle.REVERSE_PORTAL, pLoc.clone().add(0, 1.2, 0), 65, 2.2, 1.4, 2.2, 0.18);
                pLoc.getWorld().spawnParticle(Particle.SONIC_BOOM, pLoc.clone().add(0, 1.1, 0), 3, 0.6, 0.4, 0.6, 0.0);
                player.playSound(pLoc, Sound.ENTITY_ENDERMAN_SCREAM, 0.95f, 0.55f);
                player.playSound(pLoc, Sound.ENTITY_GENERIC_EXPLODE, 0.80f, 0.65f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>☄ HƯ KHÔNG DIỆT THẾ!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, true);
                Vector kb = computeSafeKnockback(player, from, 0.95, 0.48);
                applyVulcanSafeVelocity(player, kb);
                if (survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 100, 0, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 80, 1, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 90, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg * 0.85, 0.92, 0.46, true,
                        DamageType.SONIC_BOOM, "<dark_purple><bold>☄ THẦN THE END ĐÁNH LAN SANG BẠN!</bold>", Sound.ENTITY_ENDERMAN_SCREAM,
                        new PotionEffect(PotionEffectType.DARKNESS, 80, 0, true, false),
                        new PotionEffect(PotionEffectType.WITHER, 60, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "NETHER_DEITY_INFERNO" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 24.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit) : rawDmg;
                Location pLoc = player.getLocation();
                pLoc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, pLoc.clone().add(0, 1.0, 0), 60, 2.0, 1.2, 2.0, 0.12);
                pLoc.getWorld().spawnParticle(Particle.LAVA, pLoc.clone().add(0, 1.0, 0), 40, 1.8, 1.0, 1.8, 0.14);
                player.playSound(pLoc, Sound.ENTITY_WITHER_SHOOT, 0.95f, 0.60f);
                player.playSound(pLoc, Sound.ENTITY_GENERIC_EXPLODE, 0.80f, 0.70f);
                player.sendActionBar(MM.deserialize("<dark_red><bold>🔥 ĐỊA NGỤC HỎA PHẠT!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, true);
                Vector kb = computeSafeKnockback(player, from, 0.95, 0.48);
                applyVulcanSafeVelocity(player, kb);
                if (survived && !player.isDead()) {
                    player.setFireTicks(Math.max(player.getFireTicks(), 140));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 90, 1, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 100, 1, true, false));
                }
                damageNearbyPlayersAoE(player, pLoc, rawDmg * 0.85, 0.92, 0.46, true,
                        DamageType.SONIC_BOOM, "<dark_red><bold>🔥 HỎA THẦN NETHER THIÊU ĐỐT LAN SANG BẠN!</bold>", Sound.ENTITY_WITHER_SHOOT,
                        new PotionEffect(PotionEffectType.WITHER, 70, 1, true, false),
                        new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "ELDER_GUARDIAN_CURSE" -> {
                applyShieldPierceEffect(player, shieldBlocked, true);
                double rawDmg = 14.5 * powerMult;
                double dmg = shieldBlocked
                        ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.70 : rawDmg);
                Location pLoc = player.getLocation();
                // Hiệu ứng Jumpscare Giám Hộ Cao Niên Vanilla + Laser + Đào Mỏ Chậm III + Mù + Chậm + Kéo xa bờ!
                player.spawnParticle(Particle.ELDER_GUARDIAN, pLoc, 1);
                pLoc.getWorld().spawnParticle(Particle.BUBBLE_POP, pLoc.clone().add(0, 1.0, 0), 30, 1.2, 0.8, 1.2, 0.08);
                pLoc.getWorld().spawnParticle(Particle.CRIT, pLoc.clone().add(0, 1.0, 0), 25, 1.0, 0.7, 1.0, 0.12);
                player.playSound(pLoc, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.95f, 0.85f);
                player.playSound(pLoc, Sound.ENTITY_GUARDIAN_ATTACK, 0.95f, 0.75f);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>👁 LỜI NGUYỀN GIÁM HỘ!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                double hpBefore = player.getHealth() + player.getAbsorptionAmount();
                boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
                if (survived && !player.isDead()) {
                    player.addPotionEffect(new PotionEffect(PotionEffectType.MINING_FATIGUE, 240, 2, true, true)); // 12s Mining Fatigue III (Vanilla!)
                    player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 70, 0, true, false));
                    player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 90, 1, true, false));
                    if (player.getWorld().getEnvironment() == World.Environment.NORMAL && !s.lava) {
                        s.remainingCycles += 24;
                        s.dragTicks = Math.max(35, config.main().getInt("v4-mechanics.offshore-drag-cycles", 50));
                        s.dragEscapeClicks = 0;
                    }
                }
                // Đánh lan AoE & nguyền rủa Đào Mỏ Chậm III sang cả những người chơi đứng gần!
                damageNearbyPlayersAoE(player, pLoc, rawDmg, 0.82, 0.36, true,
                        DamageType.SONIC_BOOM, "<dark_aqua><bold>👁 LỜI NGUYỀN GIÁM HỘ CAO NIÊN LAN SANG BẠN!</bold>", Sound.ENTITY_ELDER_GUARDIAN_CURSE,
                        new PotionEffect(PotionEffectType.MINING_FATIGUE, 200, 2, true, true),
                        new PotionEffect(PotionEffectType.SLOWNESS, 70, 1, true, false));
                if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
                    shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), false);
                    if (damageActiveRodFromAttack(player, s, rodBossPct)) return false;
                }
                return survived;
            }
            case "LIGHTNING_ARC" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 10.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 1.0, 0), 28, 0.9, 0.8, 0.9, 0.12);
                player.playSound(player.getLocation(), Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.8f, 1.25f);
                s.tension = Math.min(95.0, s.tension + (shieldBlocked || player.isSneaking() ? 12.0 : 22.0));
                player.sendActionBar(MM.deserialize("<aqua><bold>⚡ LÔI ĐIỆN GIẬT DÂY!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.LIGHTNING_BOLT, lethal);
            }
            case "WHIRLPOOL_DRAG" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 9.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.BUBBLE_POP, player.getLocation().add(0, 0.7, 0), 30, 1.2, 0.5, 1.2, 0.08);
                player.playSound(player.getLocation(), Sound.ENTITY_DROWNED_SWIM, 0.9f, 0.7f);
                s.tension = Math.min(95.0, s.tension + (shieldBlocked || player.isSneaking() ? 10.0 : 18.0));
                Vector pull = computeHazardPullVector(player.getLocation(), s.anchorLoc, player.isSneaking() ? 0.30 : 0.52, 0.12);
                applyVulcanSafeVelocity(player, pull);
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>🌀 XOÁY NƯỚC!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.DROWN, lethal);
            }
            case "INK_BLIND" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 6.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.SQUID_INK, player.getLocation().add(0, 1.1, 0), 28, 0.9, 0.7, 0.9, 0.06);
                player.playSound(player.getLocation(), Sound.ENTITY_SQUID_SQUIRT, 0.95f, 0.8f);
                player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, shieldBlocked ? 25 : 50, 0, true, false));
                player.sendActionBar(MM.deserialize("<dark_gray><bold>🦑 PHUN MỰC!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
            }
            case "FROST_BIND" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 9.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, 1.0, 0), 32, 1.1, 0.8, 1.1, 0.06);
                player.playSound(player.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.9f, 1.4f);
                s.tension = Math.min(95.0, s.tension + (shieldBlocked || player.isSneaking() ? 10.0 : 20.0));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, shieldBlocked ? 30 : 60, 1, true, false));
                player.sendActionBar(MM.deserialize("<aqua><bold>❄ BÃO BĂNG!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.FREEZE, lethal);
            }
            case "FLAME_SCORCH" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 11.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.FLAME, player.getLocation().add(0, 1.0, 0), 35, 1.0, 0.7, 1.0, 0.08);
                player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.9f, 0.85f);
                player.setFireTicks(Math.max(player.getFireTicks(), shieldBlocked ? 40 : 100));
                player.sendActionBar(MM.deserialize("<gold><bold>🔥 HỎA DIỆM!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                boolean survived = applyControlledDamage(player, dmg, DamageType.IN_FIRE, lethal);
                if (survived && !player.isDead() && damageActiveRodFromAttack(player, s, rodHitPct * 1.15)) {
                    return false;
                }
                return survived;
            }
            case "LIFE_SIPHON" -> {
                s.siphonCycles = 20;
                player.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 0.85f, 1.25f);
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🩸 BOSS ĐANG HẤP THỤ — BẤM SHIFT NGẮT!</bold>"));
                return true;
            }
            case "COUNTER_STANCE" -> {
                s.counterStanceCycles = 25;
                s.counterStartMs = System.currentTimeMillis();
                player.playSound(player.getLocation(), Sound.ITEM_SHIELD_BLOCK, 0.9f, 0.75f);
                player.sendActionBar(MM.deserialize("<dark_red><bold>🛡 PHẢN KÍCH — NGỪNG KÉO!</bold>"));
                return true;
            }
            case "KRAKEN_TENTACLE_SLAM" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 11.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.SQUID_INK, player.getLocation().add(0, 1.0, 0), 34, 1.0, 0.7, 1.0, 0.08);
                player.getWorld().spawnParticle(Particle.SWEEP_ATTACK, player.getLocation().add(0, 1.0, 0), 4, 0.5, 0.2, 0.5, 0.0);
                player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.0f, 0.75f);
                player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, shieldBlocked ? 30 : 60, 0, true, false));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, shieldBlocked ? 40 : 80, 1, true, false));
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, s.anchorLoc, 0.70, 0.34));
                player.sendActionBar(MM.deserialize("<dark_purple><bold>🐙 XÚC TU VẬT LÝ & PHUN MỰC!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                boolean alive = applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
                if (alive && !player.isDead() && damageActiveRodFromAttack(player, s, rodHitPct)) return false;
                return alive;
            }
            case "THUNDER_CHAIN_STRIKE" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 11.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().strikeLightningEffect(player.getLocation());
                player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 1.0, 0), 32, 0.9, 0.8, 0.9, 0.12);
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, s.anchorLoc, 0.62, 0.30));
                player.sendActionBar(MM.deserialize("<aqua><bold>⚡ SẤM SÉT LAN & HÚC ĐIỆN!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
            }
            case "FROST_BREATH_BITE" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 12.0 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.SNOWFLAKE, player.getLocation().add(0, 1.0, 0), 38, 1.1, 0.8, 1.1, 0.08);
                player.playSound(player.getLocation(), Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.0f, 0.7f);
                player.setFreezeTicks(Math.max(player.getFreezeTicks(), shieldBlocked ? 80 : 180));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, shieldBlocked ? 40 : 80, 2, true, false));
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, s.anchorLoc, 0.58, 0.28));
                player.sendActionBar(MM.deserialize("<aqua><bold>❄ ĐÓNG BĂNG & CẮN VẬT LÝ!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
            }
            case "MAGMA_TITAN_CHARGE" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 13.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().spawnParticle(Particle.LAVA, player.getLocation().add(0, 0.8, 0), 30, 1.0, 0.6, 1.0, 0.12);
                player.getWorld().spawnParticle(Particle.EXPLOSION, player.getLocation().add(0, 0.8, 0), 2, 0.3, 0.2, 0.3, 0.0);
                player.playSound(player.getLocation(), Sound.ENTITY_RAVAGER_ATTACK, 1.0f, 0.75f);
                player.setFireTicks(Math.max(player.getFireTicks(), shieldBlocked ? 60 : 120));
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, s.anchorLoc, 0.82, 0.38));
                player.sendActionBar(MM.deserialize("<gold><bold>🌋 HÚC TITAN DUNG NHAM!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                boolean alive = applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
                if (alive && !player.isDead() && damageActiveRodFromAttack(player, s, rodHitPct * 1.2)) return false;
                return alive;
            }
            case "SEA_GUARDIAN_ARMY" -> {
                applyShieldPierceEffect(player, shieldBlocked, pierces);
                double rawDmg = 12.5 * powerMult;
                double dmg = shieldBlocked ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                        : (player.isSneaking() ? rawDmg * 0.65 : rawDmg);
                player.getWorld().strikeLightningEffect(player.getLocation());
                player.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, player.getLocation().add(0, 1.0, 0), 36, 1.1, 0.9, 1.1, 0.12);
                player.playSound(player.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 1.0f, 0.95f);
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, s.anchorLoc, 0.74, 0.35));
                if (plugin.seaGuardianRaidManager() != null && !plugin.seaGuardianRaidManager().hasActiveRaid(player.getUniqueId())) {
                    plugin.seaGuardianRaidManager().triggerRaid(player, s.anchorLoc);
                }
                player.sendActionBar(MM.deserialize("<dark_aqua><bold>🔱 SÓNG XUNG KÍCH ĐINH BA!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
                return applyControlledDamage(player, dmg, DamageType.MOB_ATTACK, lethal);
            }
            default -> {
                return true;
            }
        }
    }

    private boolean executeFishBite(Player player, FishingSession s) {
        boolean shieldBlocked = isShieldBlocking(player);
        boolean pierces = piercesShield(s);
        boolean dodged = (!pierces && shieldBlocked) || player.isSneaking()
                || player.getLocation().distanceSquared(s.anchorLoc) > 9.0 * 9.0;
        applyShieldPierceEffect(player, shieldBlocked, pierces);

        double powerMult = getPowerMultiplier(s);
        double pierceMit = config.main().getDouble("v4-mechanics.shield-pierce-mitigation", 0.32);
        double base = config.main().getDouble("combat.bite-base-damage", 7.5);
        double scaleMult = config.main().getDouble("combat.bite-scale-multiplier", 1.15);
        double maxDmg = config.main().getDouble("combat.bite-max-damage", 18.0);
        double rawDmg = Math.min(maxDmg, base + s.fish.scale() * scaleMult) * powerMult;
        double dmg = shieldBlocked
                ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                : (dodged ? rawDmg * 0.35 : rawDmg);
        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);

        player.playSound(player.getLocation(), shieldBlocked && !pierces ? Sound.ITEM_SHIELD_BLOCK : Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.0f, 0.9f);
        if (dodged) {
            player.sendActionBar(MM.deserialize("<green>✦ Đỡ được cú táp! <gray>-" + String.format("%.1f", dmg) + " HP"));
        } else {
            player.sendActionBar(MM.deserialize("<red><bold>💥 BỊ CÁ CẮN!</bold> <yellow>-" + String.format("%.1f", dmg) + " HP"));
        }

        // v5.3.0: Khi chung sức câu Boss (hoặc Boss khủng), cú táp của Boss đánh lan toàn bộ người xung quanh & đồng đội hỗ trợ!
        if (!s.helpers.isEmpty() || isBossSession(s)) {
            damageNearbyPlayersAoE(player, s.anchorLoc, rawDmg, 0.72, 0.34, pierces,
                    DamageType.SONIC_BOOM, "<red><bold>💥 BOSS TÁP LAN SANG BẠN!</bold>", Sound.ENTITY_EVOKER_FANGS_ATTACK);
        }

        double hpBefore = player.getHealth() + player.getAbsorptionAmount();
        DamageType dt = dodged ? DamageType.MOB_ATTACK : DamageType.SONIC_BOOM;
        boolean survived = applyControlledDamage(player, dmg, dt, lethal);
        if (!dodged && survived && !player.isDead() && isOtherDimension(s)) {
            Vector kb = computeSafeKnockback(player, s.anchorLoc, 0.78, 0.38);
            applyVulcanSafeVelocity(player, kb);
        }
        if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
            shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-bite", 14) * powerMult), dodged);
            if (!dodged && damageActiveRodFromAttack(player, s, config.main().getDouble("v3-mechanics.rod-hit-damage-percent", 0.10) * powerMult)) {
                return false;
            }
        }
        if (!survived) return false;

        if (!dodged && s.species.id().contains("puffer")) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 80, 0));
        } else if (!dodged && s.species.id().contains("guardian")) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0));
        }
        return true;
    }

    private boolean executeWardenSonicBoom(Player player, FishingSession s) {
        Location from = (s.visualFish != null && s.visualFish.isValid())
                ? s.visualFish.getLocation().add(0, 0.8, 0)
                : s.anchorLoc.clone().add(0, 1.0, 0);
        Location to = player.getEyeLocation().clone().add(0, -0.3, 0);

        if (from.getWorld().equals(to.getWorld())) {
            Vector dir = to.toVector().subtract(from.toVector());
            double dist = dir.length();
            if (dist > 0.1) {
                Vector step = dir.normalize();
                int steps = Math.min(32, Math.max(4, (int) Math.ceil(dist)));
                for (int i = 1; i <= steps; i++) {
                    Location pt = from.clone().add(step.clone().multiply(i * (dist / steps)));
                    from.getWorld().spawnParticle(Particle.SONIC_BOOM, pt, 1, 0, 0, 0, 0);
                }
            }
        }
        player.playSound(player.getLocation(), Sound.ENTITY_BLAZE_SHOOT, 0.85f, 0.65f);

        boolean shieldBlocked = isShieldBlocking(player);
        boolean pierces = true; // Sóng chấn khí Boss luôn xuyên khiên!
        boolean dodged = player.isSneaking()
                || (from.getWorld().equals(player.getWorld()) && player.getLocation().distanceSquared(from) > 12.0 * 12.0);
        applyShieldPierceEffect(player, shieldBlocked, pierces);

        double powerMult = getPowerMultiplier(s);
        double pierceMit = config.main().getDouble("v4-mechanics.shield-pierce-mitigation", 0.32);
        double rawDmg = config.main().getDouble("combat.sonic-boom-damage", 13.5) * powerMult;
        double dmg = shieldBlocked
                ? computeShieldPiercedDamage(rawDmg, true, pierces, pierceMit)
                : (dodged ? rawDmg * 0.45 : rawDmg);
        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);

        Vector kb = computeSafeKnockback(player, from, dodged ? 0.48 : 0.92, 0.42);
        applyVulcanSafeVelocity(player, kb);

        if (dodged) {
            player.sendActionBar(MM.deserialize("<green>✦ Né bớt chấn khí! <gray>-" + String.format("%.1f", dmg) + " HP"));
        } else {
            player.sendActionBar(MM.deserialize("<#38BDF8><bold>✦ TRÚNG CHẤN KHÍ BOSS!</bold> <red>-" + String.format("%.1f", dmg) + " HP"));
        }

        double hpBefore = player.getHealth() + player.getAbsorptionAmount();
        boolean survived = applyControlledDamage(player, dmg, DamageType.SONIC_BOOM, lethal);
        damageNearbyPlayersAoE(player, player.getLocation(), rawDmg, 0.85, 0.40, true,
                DamageType.SONIC_BOOM, "<#38BDF8><bold>✦ SÓNG CHẤN KHÍ BOSS QUÉT TRÚNG BẠN!</bold>", Sound.ENTITY_BLAZE_SHOOT);
        if (survived && !player.isDead() && (player.getHealth() + player.getAbsorptionAmount()) < hpBefore) {
            shredPlayerArmor(player, (int) Math.round(config.main().getInt("combat.armor-shred-sonic", 22) * powerMult), dodged);
            if (!dodged && damageActiveRodFromAttack(player, s, config.main().getDouble("v3-mechanics.rod-hit-boss-damage-percent", 0.16) * powerMult)) {
                return false;
            }
        }
        return survived;
    }

    public void applyCatchFatigue(Player player, double weightKg) {
        if (!config.main().getBoolean("fatigue.enabled", true)) return;
        int minFood = Math.max(0, Math.min(18, config.main().getInt("fatigue.min-food-level", 2)));
        int drain;
        if (weightKg < 20.0) {
            drain = 1;
        } else if (weightKg < 200.0) {
            drain = 5;
        } else if (weightKg < 1000.0) {
            drain = 9;
        } else if (weightKg < 5000.0) {
            drain = 14;
        } else {
            drain = 18;
        }
        int curFood = player.getFoodLevel();
        int nextFood = Math.min(curFood, Math.max(minFood, curFood - drain));
        player.setFoodLevel(nextFood);
        if (weightKg >= 20.0) {
            player.setSaturation(0f);
        }
        if (weightKg >= 500.0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 0, true, false));
            player.sendActionBar(MM.deserialize("<yellow>Bạn thấm mệt vì kéo con cá nặng <aqua>"
                    + FishManager.formatNumber(weightKg) + " kg"));
        }
    }

    private boolean tickAbyssalDrag(Player player, FishingSession s) {
        if (player.getGameMode() == org.bukkit.GameMode.CREATIVE || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return true;
        double strength = Math.min(0.75, config.main().getDouble("combat.drag-velocity-strength", 0.65));
        World.Environment env = player.getWorld().getEnvironment();
        boolean isLavaDrag = s.lava || env == World.Environment.NETHER;
        boolean isVoidDrag = s.species.voidFish() || env == World.Environment.THE_END;

        Location target = (isLavaDrag || isVoidDrag) ? s.anchorLoc.clone() : findSafeWaterDepth(s.anchorLoc);
        double distSq = player.getLocation().distanceSquared(target);
        // Kéo liên tục mỗi 6 ticks (3 cycles) ra tận chỗ con cá (nước xa bờ / hồ Lava / vực The Void)
        if (s.dragTicks % 3 == 0) {
            if (distSq > 2.25) {
                double spd = (isLavaDrag || isVoidDrag) ? 0.72 : Math.min(0.62, strength * 0.92);
                double yVel = (isLavaDrag || isVoidDrag) ? 0.18 : (player.isInWater() ? -0.18 : 0.18);
                player.setVelocity(computeHazardPullVector(player.getLocation(), target, spd, yVel));
            } else {
                player.setVelocity(new Vector(0, -0.26, 0));
            }
        }
        Particle dragPart = isLavaDrag ? Particle.LAVA : (isVoidDrag ? Particle.PORTAL : Particle.BUBBLE_POP);
        player.getWorld().spawnParticle(dragPart, player.getLocation().add(0, 0.8, 0), 8, 0.4, 0.4, 0.4, 0.05);
        if (isLavaDrag) {
            if (s.dragTicks % 8 == 0 && player.isInLava()) {
                player.setFireTicks(Math.max(player.getFireTicks(), 80));
                return applyControlledDamage(player, 2.5, DamageType.LAVA, config.main().getBoolean("combat.lethal-drown", true));
            }
            return true;
        }
        if (isVoidDrag) {
            return true;
        }

        int baseDrain = config.main().getInt("combat.drag-air-drain-per-cycle", 12);
        boolean hasBreath = player.hasPotionEffect(PotionEffectType.WATER_BREATHING)
                || player.hasPotionEffect(PotionEffectType.CONDUIT_POWER);
        double mult = hasBreath ? config.main().getDouble("combat.water-breathing-drain-multiplier", 0.30) : 1.0;
        int drain = Math.max(2, (int) Math.round(baseDrain * mult));

        if (!player.isInWater()) {
            return true;
        }
        int nextAir = Math.max(0, player.getRemainingAir() - drain);
        player.setRemainingAir(nextAir);
        if (s.dragTicks % 10 == 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 35, 0, true, false));
            player.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 40, 0, true, false));
        }

        if (nextAir <= 0) {
            boolean lethalDrown = config.main().getBoolean("combat.lethal-drown", true);
            return applyControlledDamage(player, 4.0, DamageType.DROWN, lethalDrown);
        }
        return true;
    }

    private void animateVisualFish(FishingSession s) {
        if (s.visualFish == null || !s.visualFish.isValid()) return;
        if (s.animationFreezeTicks > 0) { s.animationFreezeTicks--; return; }
        double angle = s.elapsedTicks * (s.enragedTicks > 0 ? 0.55 : 0.25);
        double radius = s.enragedTicks > 0 ? 1.4 : 0.7;
        double bobY = Math.sin(angle * 2.0) * (s.enragedTicks > 0 ? 0.8 : 0.25);
        Location next = s.anchorLoc.clone().add(Math.cos(angle) * radius, bobY, Math.sin(angle) * radius);
        next.setYaw((float) Math.toDegrees(angle));
        s.visualFish.teleport(next);
        if (s.starDisplay != null && s.starDisplay.isValid()) {
            s.starDisplay.teleport(next.clone().add(0, Math.max(0.8, s.fish.scale() * 0.22), 0));
            next.getWorld().spawnParticle(Particle.END_ROD, next, 2, 0.5, 0.5, 0.5, 0.02);
        }
        if (s.elapsedTicks % 4 == 0) {
            next.getWorld().spawnParticle(s.lava ? Particle.LAVA : Particle.SPLASH, next, 8, 0.6, 0.3, 0.6, 0.08);
        }
    }

    private void completeCatch(Player player, FishingSession s) {
        sessions.remove(player.getUniqueId());

        // v5.2.0: Tăng mạnh tỉ lệ bắt Boss thành công (đổi lại trận đấu cực khó 65-90 click / 10,000 điểm!)
        if (!FishManager.isWorldDeityId(s.species.id()) && (s.fish.netherStar() || s.fish.sizeTier().isAtLeast(SizeTier.GOLEM))) {
            double baseBossRate = config.main().getDouble("v5-mechanics.boss-catch-success-rate", 0.80);
            double finalRate = computeBossCatchSuccessRate(baseBossRate, s.rod.tier(), s.baitCatchBonus, s.upgBossDmg, s.helpers.size());
            if (ThreadLocalRandom.current().nextDouble() >= finalRate) {
                Location from = (s.visualFish != null && s.visualFish.isValid()) ? s.visualFish.getLocation() : s.anchorLoc;
                applyVulcanSafeVelocity(player, computeSafeKnockback(player, from, 0.80, 0.38));
                failSession(player, s, "<red><bold>💥 BOSS VÙNG THOÁT!</bold> <gray>"
                        + s.fish.effectiveName().replace("<", "").replace(">", "")
                        + " quá khỏe đã giật đứt dây câu ở giây cuối!");
                return;
            }
        }

        // Thần Cai Quản Thế Giới (tăng tỉ lệ khuất phục khi vượt qua trận 90 click / 10k điểm)
        if (FishManager.isWorldDeityId(s.species.id())) {
            double deityBase = config.main().getDouble("v4-mechanics.deity-catch-success-rate", 0.25);
            double deityRate = Math.min(0.65, deityBase + s.baitCatchBonus * 0.45 + s.upgBossDmg * 0.015 + s.helpers.size() * 0.03);
            if (!rollDeityCatchSuccess(deityRate, ThreadLocalRandom.current().nextDouble())) {
                Location from = (s.visualFish != null && s.visualFish.isValid()) ? s.visualFish.getLocation() : s.anchorLoc;
                Vector kb = computeSafeKnockback(player, from, 0.95, 0.48);
                applyVulcanSafeVelocity(player, kb);
                damageNearbyPlayersAoE(player, player.getLocation(), 12.0, 0.85, 0.42, true,
                        DamageType.SONIC_BOOM, "<dark_purple><bold>☄ THẦN UY BÙNG NỔ HẤT VĂNG MỌI NGƯỜI!</bold>", Sound.ENTITY_WITHER_BREAK_BLOCK);
                failSession(player, s, "<dark_purple><bold>☄ THẦN UY BẤT KHẢ XÂM PHẠM!</bold> <red>"
                        + s.fish.effectiveName().replace("<", "").replace(">", "")
                        + " đã phá tan dây câu và biến mất!");
                return;
            }
        }

        cleanupSession(player, s, true);

        ItemStack trackedRod = rodManager.findRodByUid(player, s.rodUid);
        if (trackedRod == null) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Cần câu đã biến mất khỏi túi đồ, cá đã vùng thoát!"));
            return;
        }
        int lostDur = rodManager.applyCatchDurabilityLoss(player, trackedRod, s.fish.weightKg(), false);

        statsManager.recordCatch(player.getUniqueId(), player.getName(), s.fish);
        if (plugin.tournamentManager() != null) {
            plugin.tournamentManager().recordCatch(player, s.fish);
        }
        if (plugin.worldEventManager() != null && plugin.worldEventManager().isInsideEvent(s.anchorLoc)) {
            plugin.worldEventManager().recordEventCatch(player, s.fish);
        }
        if (plugin.duelManager() != null) {
            plugin.duelManager().recordCatch(player, s.fish);
        }
        if (trackedRod != null) {
            int mXp = (s.fish.netherStar() || s.fish.weightKg() >= 500.0) ? 80 : 25;
            rodManager.addMasteryXp(player, trackedRod, mXp);
        }
        applyCatchFatigue(player, s.fish.weightKg());
        spawnCatchShowcase(player, s.fish, s.species, s.anchorLoc);

        ItemStack fishItem = fishManager.createFishItem(s.fish);
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(fishItem);
        overflow.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
        if (plugin.baitAndDropManager() != null) {
            plugin.baitAndDropManager().rollBossDrop(player, s.fish, s.species);
        }

        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.75f, 1.2f);
        player.sendMessage(MM.deserialize(config.prefix() + "<green><bold>✓ CÂU THÀNH CÔNG!</bold> "
                + s.fish.sizeTier().colorTag() + s.fish.effectiveName().replace("<", "").replace(">", "")
                + " <gray>— <aqua>" + FishManager.formatNumber(s.fish.weightKg()) + " kg <gray>— <green>"
                + FishManager.formatNumber(s.fish.price()) + "$"));

        SizeTier broadcastMin = SizeTier.GHAST;
        try {
            broadcastMin = SizeTier.valueOf(config.main().getString("fishing.broadcast-min-tier", "GHAST").toUpperCase());
        } catch (IllegalArgumentException ignored) {}

        if (s.fish.netherStar() || s.fish.sizeTier().isAtLeast(broadcastMin)) {
            Bukkit.broadcast(MM.deserialize(config.prefix() + "<gold><bold>★ KỶ LỤC CÂU CÁ! </bold><yellow>"
                    + player.getName() + " <white>vừa khuất phục "
                    + (s.fish.netherStar() ? "<gold><bold>★ " : s.fish.sizeTier().colorTag())
                    + s.fish.effectiveName().replace("<", "").replace(">", "")
                    + " <gray>(<aqua>" + FishManager.formatNumber(s.fish.weightKg()) + " kg<gray>)!"));
        }
    }

    private void spawnCatchShowcase(Player player, CaughtFish fish, FishSpecies sp, Location from) {
        long seconds = Math.max(1L, Math.round(config.main().getDouble("fishing.catch-showcase-seconds", 3.5)));
        LivingEntity le = spawnSafeVisualEntity(
                from, sp.entityType(), fish.scale(),
                MM.deserialize(fish.sizeTier().colorTag() + fish.effectiveName().replace("<", "").replace(">", "")
                        + " <aqua>" + FishManager.formatNumber(fish.weightKg()) + " kg")
        );
        if (le == null) return;
        Vector arc = player.getLocation().toVector().subtract(from.toVector()).multiply(0.18).setY(0.85);
        le.setVelocity(arc);
        showcaseEntities.add(le.getUniqueId());

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            showcaseEntities.remove(le.getUniqueId());
            if (le.isValid()) {
                le.getWorld().spawnParticle(Particle.CLOUD, le.getLocation(), 12, 0.5, 0.5, 0.5, 0.05);
                le.remove();
            }
        }, seconds * 20L);
    }

    private void failSession(Player player, FishingSession s, String reason) {
        cleanupSession(player, s, false);
        if (player != null && player.isOnline()) {
            ItemStack trackedRod = rodManager.findRodByUid(player, s.rodUid);
            if (trackedRod != null) {
                rodManager.applyCatchDurabilityLoss(player, trackedRod, s.fish.weightKg(), true);
            }
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9f, 0.7f);
            player.sendMessage(MM.deserialize(config.prefix() + reason));
        }
    }

    private void cleanupSession(Player player, FishingSession s, boolean won) {
        if (player != null) {
            player.hideBossBar(s.bossBar);
            player.sendActionBar(Component.empty());
        }
        String ownerName = player != null ? player.getName() : "người câu Boss";
        for (UUID hId : new ArrayList<>(s.helpers)) {
            helperToOwner.remove(hId);
            Player hp = Bukkit.getPlayer(hId);
            if (hp != null && hp.isOnline()) {
                hp.hideBossBar(s.bossBar);
                hp.sendActionBar(Component.empty());
                if (won) {
                    hp.playSound(hp.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.70f, 1.25f);
                    hp.sendMessage(MM.deserialize(config.prefix()
                            + "<green><bold>🤝 HỖ TRỢ THÀNH CÔNG!</bold> <yellow>Cả đội đã khuất phục <gold>"
                            + s.fish.effectiveName().replace("<", "").replace(">", "") + "<yellow>!"));
                }
            }
        }
        s.helpers.clear();
        s.helperLastPull.clear();
        s.helperSpamCombo.clear();
        if (s.visualFish != null && s.visualFish.isValid()) s.visualFish.remove();
        if (s.starDisplay != null && s.starDisplay.isValid()) s.starDisplay.remove();
    }

    private Component buildBossBarTitle(CaughtFish fish, int clicksDone, int reqClicks, int remCycles, boolean enraged, PullStyle style) {
        return buildBossBarTitle(fish, clicksDone, reqClicks, remCycles, enraged, style, 0);
    }

    private Component buildBossBarTitle(CaughtFish fish, int clicksDone, int reqClicks, int remCycles, boolean enraged, PullStyle style, int helperCount) {
        String state = style == PullStyle.SPAM_FRENZY
                ? "<light_purple><bold>[⚡ SPAM CLICK!] "
                : (enraged ? "<red><bold>[NỔI ĐIÊN!] " : "");
        String timeColor = remCycles <= 30 ? "<red>" : "<yellow>";
        String label = style == PullStyle.SPAM_FRENZY ? "<light_purple>SPAM: <white>" : "<green>Kéo: <white>";
        String coopTag = helperCount > 0 ? " <dark_gray>| <aqua>🤝 +" + helperCount : "";
        return MM.deserialize(state + fish.sizeTier().colorTag() + fish.effectiveName().replace("<", "").replace(">", "")
                + " <gray>— <aqua>" + FishManager.formatNumber(fish.weightKg()) + " kg"
                + " <dark_gray>| " + label + FishManager.formatNumber(clicksDone) + "/" + FishManager.formatNumber(reqClicks)
                + coopTag
                + " <dark_gray>| " + timeColor + "⏱ " + String.format("%.1fs", remCycles / 10.0));
    }

    private Component buildActionBar(FishingSession s) {
        if (s.dragTicks > 0) {
            int needed = config.main().getInt("combat.drag-escape-clicks", 5);
            String kind = s.lava ? "<gold><bold>🔥 ĐANG BỊ LÔI XUỐNG LAVA! </bold>"
                    : (s.species.voidFish() ? "<dark_purple><bold>🌌 ĐANG BỊ LÔI XUỐNG THE VOID! </bold>"
                    : "<dark_aqua><bold>⬇ ĐANG BỊ LÔI RA XA BỜ! </bold>");
            return MM.deserialize(kind + "<yellow>Bấm Nhảy/Chuột Phải thoát: <green>"
                    + s.dragEscapeClicks + "/" + needed);
        }
        if (s.counterStanceCycles > 0) {
            return MM.deserialize("<dark_red><bold>🛡 QUÁI BẬT PHẢN ĐÒN! NGỪNG KÉO NGAY!</bold> <gray>("
                    + String.format("%.1fs", s.counterStanceCycles / 10.0) + ")");
        }
        if (s.siphonCycles > 0) {
            return MM.deserialize("<#C084FC><bold>🩸 BOSS ĐANG HẤP THỤ HỒI MÁU! BẤM SHIFT ĐỂ NGẮT!</bold>");
        }
        if (s.specialTelegraphTicks > 0) {
            return MM.deserialize("<gold><bold>⚠ CHIÊU ĐẶC BIỆT SẮP TUNG! </bold><yellow>Giơ Khiên / Shift / Cầm Totem!");
        }
        if (s.sonicTelegraphTicks > 0) {
            return MM.deserialize("<#38BDF8><bold>✦ BOSS ĐANG TỤ KHÍ! </bold><yellow>Giơ Khiên / Shift / Lùi xa!");
        }
        if (s.biteTelegraphTicks > 0) {
            return MM.deserialize("<red><bold>⚠ CÁ LAO LÊN TÁP! </bold><yellow>Giơ Khiên / Lùi / Shift ngay!");
        }
        if (s.pullStyle == PullStyle.SPAM_FRENZY) {
            return MM.deserialize("<light_purple><bold>⚡ SPAM CLICK ĐIÊN CUỒNG! </bold><gold>"
                    + FishManager.formatNumber(s.clicksDone) + "/" + FishManager.formatNumber(s.requiredClicks)
                    + " <dark_gray>| <yellow>Combo x" + s.spamCombo
                    + (s.rod.canUseSkills() ? " <dark_gray>| <aqua>Shift: Kỹ năng" : ""));
        }
        if (s.enragedTicks > 0) {
            return MM.deserialize("<red><bold>🔥 CÁ ĐANG NỔI ĐIÊN! </bold><yellow>Tạm thả tay kẻo đứt cước!");
        }

        long minIntervalMs = config.main().getLong("rhythm.min-interval-ms", 750L);
        long sinceLast = s.lastPullMillis == 0L ? minIntervalMs : (System.currentTimeMillis() - s.lastPullMillis);
        String tensionColor = s.tension >= 80 ? "<red>" : (s.tension >= 50 ? "<yellow>" : "<green>");

        if (sinceLast >= minIntervalMs) {
            return MM.deserialize("<green><bold>● KÉO NGAY! </bold><dark_gray>| <aqua>"
                    + s.clicksDone + "/" + s.requiredClicks
                    + " <dark_gray>| <gray>Căng: " + tensionColor + (int) s.tension + "%"
                    + (s.rod.canUseSkills() ? " <dark_gray>| <aqua>Shift: Kỹ năng" : ""));
        } else {
            double waitSec = Math.max(0.1, (minIntervalMs - sinceLast) / 1000.0);
            return MM.deserialize("<red><bold>⏳ CHỜ NHỊP (" + String.format("%.1fs", waitSec)
                    + ") — ĐỪNG SPAM! </bold><dark_gray>| <gray>Căng: " + tensionColor + (int) s.tension + "%");
        }
    }

    // =========================================================================
    // v5.3.0: BOSS CÁ SẤU CỔ ĐẠI LEO LÊN BỜ CHIẾN ĐẤU (2,000 HP — KIẾM / MACE)
    // =========================================================================

    private void spawnCrocodileLandBoss(Player owner, CaughtFish fish, FishSpecies sp, Location hookLoc) {
        // Tìm vị trí gần người câu trên bờ để Cá Sấu lao thẳng lên săn đuổi
        Location spawnLoc = owner.getLocation().clone();
        Vector dir = hookLoc.toVector().subtract(owner.getLocation().toVector()).setY(0);
        if (dir.lengthSquared() > 0.25) {
            dir.normalize().multiply(Math.min(4.5, Math.max(2.5, owner.getLocation().distance(hookLoc) * 0.5)));
            Location candidate = owner.getLocation().clone().add(dir);
            candidate.setY(candidate.getWorld().getHighestBlockYAt(candidate) + 1.0);
            if (Math.abs(candidate.getY() - owner.getLocation().getY()) <= 6.0) {
                spawnLoc = candidate;
            }
        }

        double maxHp = config.main().getDouble("v5-mechanics.crocodile-max-health", CROCODILE_MAX_HEALTH);
        Ravager croc = spawnLoc.getWorld().spawn(spawnLoc, Ravager.class, r -> {
            r.setAI(true);
            r.setInvulnerable(false);
            r.setPersistent(false);
            r.setRemoveWhenFarAway(false);
            r.setCustomNameVisible(true);
            r.customName(MM.deserialize("<#22C55E><bold>🐊 Cá Sấu Cổ Đại</bold> <red>❤ " + FishManager.formatNumber(maxHp) + " HP"));
            var hpAttr = r.getAttribute(Attribute.MAX_HEALTH);
            if (hpAttr != null) hpAttr.setBaseValue(maxHp);
            r.setHealth(maxHp);
            var spdAttr = r.getAttribute(Attribute.MOVEMENT_SPEED);
            if (spdAttr != null) spdAttr.setBaseValue(0.34);
            var kbAttr = r.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (kbAttr != null) kbAttr.setBaseValue(0.75);
            var scaleAttr = r.getAttribute(Attribute.SCALE);
            if (scaleAttr != null) scaleAttr.setBaseValue(1.35);
            r.setTarget(owner);
        });
        croc.getPersistentDataContainer().set(keys.landBoss, PersistentDataType.STRING, croc.getUniqueId().toString());

        BossBar bar = BossBar.bossBar(
                MM.deserialize("<#22C55E><bold>🐊 CÁ SẤU CỔ ĐẠI</bold> <dark_gray>| <red>❤ "
                        + FishManager.formatNumber(maxHp) + " / " + FishManager.formatNumber(maxHp) + " HP"),
                1.0f, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10
        );
        LandBossEncounter enc = new LandBossEncounter(croc.getUniqueId(), owner.getUniqueId(), owner.getName(), fish, sp, bar);
        landBosses.put(croc.getUniqueId(), enc);

        for (Player p : spawnLoc.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(spawnLoc) <= 36.0 * 36.0) {
                p.showBossBar(bar);
                enc.barViewers.add(p.getUniqueId());
                p.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.95f, 0.65f);
                p.sendMessage(MM.deserialize(config.prefix()
                        + "<#22C55E><bold>🐊 CÁ SẤU CỔ ĐẠI</bold> <yellow>đã lao lên bờ! Hãy tiêu diệt nó!"));
            }
        }
    }

    private void tickLandBosses() {
        if (landBosses.isEmpty()) return;
        Iterator<Map.Entry<UUID, LandBossEncounter>> it = landBosses.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, LandBossEncounter> entry = it.next();
            LandBossEncounter enc = entry.getValue();
            Entity ent = Bukkit.getEntity(enc.entityId);
            if (!(ent instanceof LivingEntity le) || !le.isValid() || le.isDead()) {
                cleanupLandBoss(enc);
                it.remove();
                continue;
            }
            enc.ticksAlive++;
            // Tự thu hồi sau 5 phút (3000 chu kỳ 2-tick) nếu không bị hạ
            if (enc.ticksAlive >= 3000) {
                le.remove();
                cleanupLandBoss(enc);
                it.remove();
                continue;
            }

            Location loc = le.getLocation();
            updateLandBossBar(le, enc);

            // Đảm bảo Cá Sấu luôn đuổi cắn người chơi gần nhất trên bờ
            Player nearest = null;
            double bestDistSq = 28.0 * 28.0;
            for (Player p : loc.getWorld().getPlayers()) {
                if (!p.isOnline() || p.isDead()) continue;
                if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
                double dSq = p.getLocation().distanceSquared(loc);
                if (dSq <= 36.0 * 36.0) {
                    if (enc.barViewers.add(p.getUniqueId())) {
                        p.showBossBar(enc.bossBar);
                    }
                } else if (enc.barViewers.remove(p.getUniqueId())) {
                    p.hideBossBar(enc.bossBar);
                }
                if (dSq < bestDistSq) {
                    bestDistSq = dSq;
                    nearest = p;
                }
            }
            if (nearest != null && le instanceof Mob mob && (mob.getTarget() == null || !mob.getTarget().isValid() || mob.getTarget().isDead())) {
                mob.setTarget(nearest);
            }

            // Skill 1: Nuốt Chửng Bỏ Qua Totem (CROCODILE_SWALLOW)
            boolean swallowEnabled = config.main().getBoolean("v5-mechanics.crocodile-swallow-enabled", true);
            if (enc.swallowTelegraphCycles > 0) {
                enc.swallowTelegraphCycles--;
                loc.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, loc.clone().add(0, 1.1, 0), 14, 1.0, 0.5, 1.0, 0.08);
                if (enc.swallowTelegraphCycles == 0) {
                    executeCrocodileSwallow(le, enc);
                    int cdCycles = Math.max(80, (int) Math.round(config.main().getDouble("v5-mechanics.crocodile-swallow-cooldown-seconds", 16.0) * 10.0));
                    enc.swallowCooldownCycles = cdCycles;
                }
                continue;
            }

            // Skill 2: Ném Lên Trời 100 Block (SKY_TOSS_100)
            if (enc.skyTossTelegraphCycles > 0) {
                enc.skyTossTelegraphCycles--;
                loc.getWorld().spawnParticle(Particle.CRIT, loc.clone().add(0, 1.2, 0), 12, 1.2, 0.5, 1.2, 0.15);
                if (enc.skyTossTelegraphCycles == 0) {
                    executeCrocodileSkyToss(le, enc);
                    enc.skyTossCooldownCycles = 115; // hồi 11.5s
                }
                continue;
            }

            if (enc.swallowCooldownCycles > 0) enc.swallowCooldownCycles--;
            if (enc.skyTossCooldownCycles > 0) enc.skyTossCooldownCycles--;

            double swallowRange = config.main().getDouble("v5-mechanics.crocodile-swallow-range", 5.0);
            if (swallowEnabled && enc.swallowCooldownCycles <= 0 && nearest != null && isWithinSwallowRange(bestDistSq, swallowRange + 2.5)) {
                enc.swallowTelegraphCycles = 22; // báo trước 2.2s để kịp né trên cả Java & Bedrock
                for (Player p : loc.getWorld().getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 22.0 * 22.0) {
                        p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.90f, 0.65f);
                        p.showTitle(Title.title(
                                MM.deserialize("<dark_red><bold>☠ CÁ SẤU HÁ MỒM NUỐT CHỬNG!</bold>"),
                                MM.deserialize("<yellow>Lùi xa hơn <white>" + String.format("%.0f", swallowRange) + " block <yellow>ngay!"),
                                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1400), Duration.ofMillis(250))
                        ));
                    }
                }
            } else if (enc.skyTossCooldownCycles <= 0 && nearest != null && bestDistSq <= 11.0 * 11.0) {
                enc.skyTossTelegraphCycles = 12; // báo trước 1.2s
                for (Player p : loc.getWorld().getPlayers()) {
                    if (p.getLocation().distanceSquared(loc) <= 22.0 * 22.0) {
                        p.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.95f, 0.55f);
                        p.sendActionBar(MM.deserialize("<dark_red><bold>⚠ CÁ SẤU SẮP HẤT TUNG!</bold> <yellow>Lùi xa ngay!"));
                    }
                }
            }
        }
    }

    private void executeCrocodileSwallow(LivingEntity croc, LandBossEncounter enc) {
        Location center = croc.getLocation();
        double swallowRange = config.main().getDouble("v5-mechanics.crocodile-swallow-range", 5.0);
        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);
        double healAmt = Math.max(0.0, config.main().getDouble("v5-mechanics.crocodile-swallow-heal", 100.0));
        int devouredCount = 0;
        List<String> devouredNames = new ArrayList<>();

        for (Player p : center.getWorld().getPlayers()) {
            if (!p.isOnline() || p.isDead()) continue;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            double dSq = p.getLocation().distanceSquared(center);
            if (!isWithinSwallowRange(dSq, swallowRange)) {
                if (dSq <= 16.0 * 16.0) {
                    p.sendActionBar(MM.deserialize("<green>✦ Bạn đã né kịp cú nuốt chửng!"));
                }
                continue;
            }
            DamageSource killSrc = DamageSource.builder(DamageType.GENERIC_KILL)
                    .withCausingEntity(croc)
                    .withDirectEntity(croc)
                    .build();
            if (lethal) {
                swallowBypassTotem.add(p.getUniqueId());
                inLandBossDamage.add(p.getUniqueId());
                try {
                    p.damage(9999.0, killSrc);
                } finally {
                    inLandBossDamage.remove(p.getUniqueId());
                    swallowBypassTotem.remove(p.getUniqueId());
                }
                if (p.isDead()) {
                    devouredCount++;
                    devouredNames.add(p.getName());
                    p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EAT, 1.0f, 0.55f);
                    p.playSound(p.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.90f, 0.50f);
                    center.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, p.getLocation().add(0, 1.0, 0), 20, 0.6, 0.6, 0.6, 0.05);
                }
            } else {
                double hpBefore = p.getHealth() + p.getAbsorptionAmount();
                inLandBossDamage.add(p.getUniqueId());
                try {
                    applyControlledDamageWithSource(p, Math.max(0.0, p.getHealth() - 1.0), killSrc, false);
                } finally {
                    inLandBossDamage.remove(p.getUniqueId());
                }
                if ((p.getHealth() + p.getAbsorptionAmount()) < hpBefore - 1e-6) {
                    devouredCount++;
                    p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EAT, 1.0f, 0.55f);
                    p.sendActionBar(MM.deserialize("<dark_red><bold>☠ BỊ CÁ SẤU NGOẠM!</bold>"));
                }
            }
        }

        if (!devouredNames.isEmpty()) {
            Bukkit.broadcast(MM.deserialize(config.prefix()
                    + "<dark_red><bold>🐊 NUỐT CHỬNG!</bold> <yellow>" + String.join(", ", devouredNames)
                    + " <red>đã bị <gold><bold>Cá Sấu Cổ Đại</bold> <red>nuốt sống!"));
        }

        if (devouredCount > 0 && healAmt > 0.0 && croc.isValid() && !croc.isDead()) {
            var hpAttr = croc.getAttribute(Attribute.MAX_HEALTH);
            double maxHp = hpAttr != null ? hpAttr.getValue() : CROCODILE_MAX_HEALTH;
            croc.setHealth(Math.min(maxHp, croc.getHealth() + healAmt * devouredCount));
            updateLandBossBar(croc, enc);
        }
    }

    private void executeCrocodileSkyToss(LivingEntity croc, LandBossEncounter enc) {
        Location center = croc.getLocation();
        int tossBlocks = config.main().getInt("v5-mechanics.crocodile-sky-toss-blocks", CROCODILE_SKY_TOSS_BLOCKS);
        int[] lev = computeSkyTossLevitation(tossBlocks);
        boolean hitAny = false;
        for (Player p : center.getWorld().getPlayers()) {
            if (!p.isOnline() || p.isDead()) continue;
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.getLocation().distanceSquared(center) > 8.0 * 8.0) continue;
            hitAny = true;
            if (p.isInsideVehicle()) p.leaveVehicle();
            p.addPotionEffect(new PotionEffect(PotionEffectType.LEVITATION, lev[1], lev[0], false, true, true));
            p.playSound(p.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.0f, 0.70f);
            p.sendActionBar(MM.deserialize("<#22C55E><bold>🌪 CÁ SẤU HẤT TUNG BẠN LÊN TRỜI!</bold>"));
        }
        if (hitAny) {
            center.getWorld().spawnParticle(Particle.CLOUD, center.clone().add(0, 1.0, 0), 30, 1.8, 0.5, 1.8, 0.15);
        }
    }

    public void handleLandBossDamaged(Entity entity) {
        if (!(entity instanceof LivingEntity le)) return;
        LandBossEncounter enc = landBosses.get(le.getUniqueId());
        if (enc == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (le.isValid() && !le.isDead()) {
                updateLandBossBar(le, enc);
            }
        });
    }

    public void handleLandBossAttack(org.bukkit.event.entity.EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof LivingEntity croc)) return;
        LandBossEncounter enc = landBosses.get(croc.getUniqueId());
        if (enc == null) return;
        if (!(event.getEntity() instanceof Player target)) return;
        if (target.getGameMode() == GameMode.CREATIVE || target.getGameMode() == GameMode.SPECTATOR) return;

        // Chống đệ quy vô hạn khi tự gọi target.damage(..., DamageSource.withDirectEntity(croc))
        if (inLandBossDamage.contains(target.getUniqueId())) {
            return;
        }

        // Tắt sát thương vanilla gốc, kiểm tra cooldown cắn tối thiểu 900ms để không bao giờ spam hit/chat
        event.setCancelled(true);
        long nowMs = System.currentTimeMillis();
        long lastMs = enc.lastBiteMs.getOrDefault(target.getUniqueId(), 0L);
        if (!canLandBossBiteNow(lastMs, nowMs, CROCODILE_BITE_COOLDOWN_MS)) {
            return;
        }
        enc.lastBiteMs.put(target.getUniqueId(), nowMs);

        boolean sBlock = isShieldBlocking(target);
        double pierceMit = config.main().getDouble("v4-mechanics.shield-pierce-mitigation", 0.32);
        double rawDmg = config.main().getDouble("v5-mechanics.crocodile-bite-damage", 12.5);
        double finalDmg = sBlock ? computeShieldPiercedDamage(rawDmg, true, true, pierceMit) : rawDmg;

        boolean lethal = config.main().getBoolean("combat.lethal-bite", true);
        double hpBefore = target.getHealth() + target.getAbsorptionAmount();
        boolean survived;
        inLandBossDamage.add(target.getUniqueId());
        try {
            DamageSource src = DamageSource.builder(DamageType.SONIC_BOOM).withCausingEntity(croc).withDirectEntity(croc).build();
            survived = applyControlledDamageWithSource(target, finalDmg, src, lethal);
        } finally {
            inLandBossDamage.remove(target.getUniqueId());
        }
        boolean didDamage = target.isDead() || (target.getHealth() + target.getAbsorptionAmount()) < hpBefore - 1e-6;
        if (!didDamage) return;

        applyShieldPierceEffect(target, sBlock, true);
        target.playSound(target.getLocation(), Sound.ENTITY_EVOKER_FANGS_ATTACK, 1.0f, 0.65f);
        target.sendActionBar(MM.deserialize("<dark_red><bold>🐊 CÁ SẤU CẮN XUYÊN GIÁP!</bold> <red>-" + String.format("%.1f", finalDmg) + " HP"));
        if (survived && !target.isDead()) {
            shredPlayerArmor(target, 20, false);
            target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 1, true, false));
        }
    }

    public void handleLandBossDeath(org.bukkit.event.entity.EntityDeathEvent event) {
        LivingEntity le = event.getEntity();
        LandBossEncounter enc = landBosses.remove(le.getUniqueId());
        if (enc == null) return;
        event.getDrops().clear();
        event.setDroppedExp(120);
        cleanupLandBoss(enc);

        Player owner = Bukkit.getPlayer(enc.ownerId);
        Player recipient = (owner != null && owner.isOnline()) ? owner : le.getKiller();
        if (recipient != null && recipient.isOnline()) {
            statsManager.recordCatch(recipient.getUniqueId(), recipient.getName(), enc.fish);
            if (plugin.tournamentManager() != null) {
                plugin.tournamentManager().recordCatch(recipient, enc.fish);
            }
            ItemStack fishItem = fishManager.createFishItem(enc.fish);
            Map<Integer, ItemStack> overflow = recipient.getInventory().addItem(fishItem);
            overflow.values().forEach(rem -> recipient.getWorld().dropItemNaturally(recipient.getLocation(), rem));
            if (plugin.baitAndDropManager() != null) {
                plugin.baitAndDropManager().rollBossDrop(recipient, enc.fish, enc.species);
            }
            recipient.playSound(recipient.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.1f);
            recipient.sendMessage(MM.deserialize(config.prefix()
                    + "<green><bold>✓ HẠ GỤC CÁ SẤU CỔ ĐẠI!</bold> <gold>"
                    + enc.fish.effectiveName().replace("<", "").replace(">", "")
                    + " <gray>(<aqua>" + FishManager.formatNumber(enc.fish.weightKg()) + " kg<gray>)"));
        }

        Bukkit.broadcast(MM.deserialize(config.prefix()
                + "<#22C55E><bold>🐊 HẠ GỤC BOSS!</bold> <yellow>"
                + (recipient != null ? recipient.getName() : enc.ownerName)
                + " <white>đã tiêu diệt <gold><bold>Cá Sấu Cổ Đại</bold> <gray>— <aqua>"
                + FishManager.formatNumber(enc.fish.weightKg()) + " kg<white>!"));
    }

    public void handleLandBossUnloaded(UUID entityId) {
        LandBossEncounter enc = landBosses.remove(entityId);
        if (enc != null) cleanupLandBoss(enc);
    }

    private void updateLandBossBar(LivingEntity le, LandBossEncounter enc) {
        var hpAttr = le.getAttribute(Attribute.MAX_HEALTH);
        double maxHp = hpAttr != null ? hpAttr.getValue() : CROCODILE_MAX_HEALTH;
        double curHp = Math.max(0.0, le.getHealth());
        double roundedHp = Math.ceil(curHp);
        if (roundedHp == enc.lastDisplayedHp) {
            return;
        }
        enc.lastDisplayedHp = roundedHp;
        float progress = (float) Math.max(0.0, Math.min(1.0, curHp / Math.max(1.0, maxHp)));
        enc.bossBar.progress(progress);
        enc.bossBar.name(MM.deserialize("<#22C55E><bold>🐊 CÁ SẤU CỔ ĐẠI</bold> <dark_gray>| <red>❤ "
                + FishManager.formatNumber(roundedHp) + " / " + FishManager.formatNumber(maxHp) + " HP"));
        le.customName(MM.deserialize("<#22C55E><bold>🐊 Cá Sấu Cổ Đại</bold> <red>❤ " + FishManager.formatNumber(roundedHp) + " HP"));
    }

    private void cleanupLandBoss(LandBossEncounter enc) {
        for (UUID uid : new ArrayList<>(enc.barViewers)) {
            Player p = Bukkit.getPlayer(uid);
            if (p != null) p.hideBossBar(enc.bossBar);
        }
        enc.barViewers.clear();
        enc.lastBiteMs.clear();
    }

    public void shutdown() {
        if (mainTask != null) mainTask.cancel();
        postTimeoutDrags.clear();
        skillCooldowns.clear();
        for (Map.Entry<UUID, LandBossEncounter> e : landBosses.entrySet()) {
            cleanupLandBoss(e.getValue());
            Entity ent = Bukkit.getEntity(e.getKey());
            if (ent != null && ent.isValid()) ent.remove();
        }
        landBosses.clear();
        swallowBypassTotem.clear();
        inLandBossDamage.clear();
        for (Map.Entry<UUID, FishingSession> e : sessions.entrySet()) {
            cleanupSession(Bukkit.getPlayer(e.getKey()), e.getValue(), false);
        }
        sessions.clear();
        helperToOwner.clear();
        for (World w : Bukkit.getWorlds()) {
            for (Entity ent : w.getEntities()) {
                if (ent.getPersistentDataContainer().has(keys.managedEntity, PersistentDataType.BYTE)
                        || ent.getPersistentDataContainer().has(keys.landBoss, PersistentDataType.STRING)
                        || showcaseEntities.contains(ent.getUniqueId())) {
                    ent.remove();
                }
            }
        }
        showcaseEntities.clear();
    }
}
