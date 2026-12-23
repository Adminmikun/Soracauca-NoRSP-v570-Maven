package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishSpecies;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.6.0: Chợ Cá Biến Động Theo Giờ (Dynamic Market).
 * Mỗi 30–60 phút xoay vòng 2–3 loài cá (+40%–80%) và 1 khu vực sốt giá
 * (Biển Sâu / Bầu Trời +40%–80%, riêng Nether / The End tăng vọt +80%–200%).
 */
public final class DynamicMarketManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final List<String> REGIONS = List.of("DEEP_OCEAN", "TROPICAL_SEA", "NETHER_LAVA", "END_VOID", "SKY_CLOUD");

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final FishManager fishManager;

    private volatile Map<String, Double> hotSpeciesBonus = Collections.emptyMap();
    private volatile String hotRegion = "";
    private volatile double hotRegionBonus = 0.0;
    private volatile long nextRotateAtMs = 0L;
    private BukkitTask rotateTask;

    public DynamicMarketManager(SoracaucaPlugin plugin, ConfigManager config, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.fishManager = fishManager;
        startScheduler();
    }

    public void reload() {
        if (rotateTask != null) rotateTask.cancel();
        if (!config.main().getBoolean("dynamic-market.enabled", true)) {
            hotSpeciesBonus = Collections.emptyMap();
            hotRegion = "";
            hotRegionBonus = 0.0;
            return;
        }
        startScheduler();
    }

    private void startScheduler() {
        if (!config.main().getBoolean("dynamic-market.enabled", true)) return;
        int intervalMin = Math.max(10, config.main().getInt("dynamic-market.interval-minutes", 45));
        rotateMarket(false);
        long ticks = intervalMin * 60L * 20L;
        rotateTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> rotateMarket(true), ticks, ticks);
    }

    public void rotateMarket(boolean broadcast) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double normMin = Math.max(0.10, config.main().getDouble("dynamic-market.normal-min-bonus", 0.40));
        double normMax = Math.max(normMin, config.main().getDouble("dynamic-market.normal-max-bonus", 0.80));
        double neMin = Math.max(0.40, config.main().getDouble("dynamic-market.nether-end-min-bonus", 0.80));
        double neMax = Math.max(neMin, config.main().getDouble("dynamic-market.nether-end-max-bonus", 2.00));

        List<FishSpecies> pool = new ArrayList<>(fishManager.allSpecies());
        Collections.shuffle(pool, rng);
        int pickCount = Math.min(pool.size(), rng.nextInt(2, 4));
        Map<String, Double> nextHot = new LinkedHashMap<>();
        for (int i = 0; i < pickCount; i++) {
            FishSpecies sp = pool.get(i);
            boolean isNetherEnd = sp.lavaFish() || sp.voidFish() || sp.biomeGroups().contains("NETHER_LAVA") || sp.biomeGroups().contains("END_VOID");
            double bonus = isNetherEnd ? safeRange(rng, neMin, neMax) : safeRange(rng, normMin, normMax);
            nextHot.put(sp.id(), Math.round(bonus * 20.0) / 20.0);
        }

        String pickedRegion = REGIONS.get(rng.nextInt(REGIONS.size()));
        boolean isHighRisk = "NETHER_LAVA".equals(pickedRegion) || "END_VOID".equals(pickedRegion);
        double regBonus = isHighRisk ? safeRange(rng, neMin, neMax) : safeRange(rng, normMin, normMax);
        regBonus = Math.round(regBonus * 20.0) / 20.0;

        this.hotSpeciesBonus = Collections.unmodifiableMap(nextHot);
        this.hotRegion = pickedRegion;
        this.hotRegionBonus = regBonus;
        int intervalMin = Math.max(10, config.main().getInt("dynamic-market.interval-minutes", 45));
        this.nextRotateAtMs = System.currentTimeMillis() + intervalMin * 60_000L;

        if (broadcast) {
            Bukkit.broadcast(MM.deserialize(config.prefix()
                    + "<gold><bold>📈 CHỢ CÁ BIẾN ĐỘNG!</bold> <yellow>Khu vực sốt giá: <aqua>"
                    + regionDisplayName(pickedRegion) + " <green>(+" + pct(regBonus) + "%) <gray>• Xem chi tiết tại <yellow>/ca cho"));
        }
    }

    /**
     * Tính hệ số nhân giá bán cho 1 con cá (1.0 = bình thường; tối đa 3.0 = +200%).
     */
    public double getPriceMultiplier(CaughtFish fish) {
        if (fish == null || !config.main().getBoolean("dynamic-market.enabled", true)) return 1.0;
        FishSpecies sp = fishManager.getSpecies(fish.speciesId());
        double spBonus = hotSpeciesBonus.getOrDefault(fish.speciesId(), 0.0);
        double regBonus = 0.0;
        if (sp != null && !hotRegion.isEmpty()) {
            if (sp.biomeGroups().contains(hotRegion)
                    || ("NETHER_LAVA".equals(hotRegion) && sp.lavaFish()) || ("END_VOID".equals(hotRegion) && sp.voidFish())) {
                regBonus = hotRegionBonus;
            }
        }
        return computeEffectiveMultiplier(spBonus, regBonus);
    }

    private static double safeRange(ThreadLocalRandom rng, double lo, double hi) {
        double a = Double.isFinite(lo) ? Math.max(0.0, lo) : 0.0;
        double b = Double.isFinite(hi) ? Math.max(a, hi) : a;
        return b <= a ? a : rng.nextDouble(a, b);
    }

    public static double computeEffectiveMultiplier(double speciesBonus, double regionBonus) {
        double sb = Double.isFinite(speciesBonus) ? Math.max(0.0, speciesBonus) : 0.0;
        double rb = Double.isFinite(regionBonus) ? Math.max(0.0, regionBonus) : 0.0;
        return Math.min(3.0, 1.0 + Math.max(sb, rb));
    }

    public Map<String, Double> hotSpeciesBonus() { return hotSpeciesBonus; }
    public String hotRegion() { return hotRegion; }
    public double hotRegionBonus() { return hotRegionBonus; }

    public String getFormattedSummary() {
        if (hotRegion == null || hotRegion.isEmpty()) return "Ổn định";
        return regionDisplayName(hotRegion) + " (+" + pct(hotRegionBonus) + "%)";
    }

    public String getRemainingTimeLabel() {
        long leftSec = Math.max(0L, (nextRotateAtMs - System.currentTimeMillis()) / 1000L);
        return (leftSec / 60) + "p" + String.format("%02d", leftSec % 60) + "s";
    }

    public static String regionDisplayName(String regionKey) {
        return switch (regionKey) {
            case "DEEP_OCEAN" -> "Biển Sâu";
            case "TROPICAL_SEA" -> "Biển Nhiệt Đới";
            case "NETHER_LAVA" -> "Địa Ngục (Nether)";
            case "END_VOID" -> "Vực Hư Không (The End)";
            case "SKY_CLOUD" -> "Bầu Trời Mây (Y>150)";
            default -> regionKey;
        };
    }

    private static int pct(double bonus) {
        return (int) Math.round(bonus * 100.0);
    }

    public void shutdown() {
        if (rotateTask != null) rotateTask.cancel();
    }
}
