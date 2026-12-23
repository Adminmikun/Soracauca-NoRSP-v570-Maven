package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishMutation;

import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.6.0: Hệ Thống Thời Tiết & Khung Giờ Săn Cá (Weather & Time Buff).
 * - Trời mưa / giông bão: +20% tốc độ cắn, mở tỉ lệ gặp Boss Biển Sâu / Cá Sấu cao hơn.
 * - Đêm Trăng Máu: tự kích hoạt ngẫu nhiên theo chu kỳ đêm Overworld, tăng mạnh tỉ lệ Đột Biến Nguyền Rủa,
 *   tăng sát thương thủy quái và tăng giá bán cá Nguyền Rủa.
 */
public final class WeatherTimeManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;

    private volatile boolean bloodMoonActive = false;
    private volatile long lastEvaluatedDay = -1L;
    private BukkitTask checkTask;

    public WeatherTimeManager(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
        startTask();
    }

    private void startTask() {
        checkTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickCycle, 100L, 100L);
    }

    private void tickCycle() {
        World overworld = findOverworld();
        if (overworld == null) return;
        long time = overworld.getTime();
        long day = overworld.getFullTime() / 24000L;
        boolean isNight = time >= 13000L && time < 23000L;

        if (!isNight) {
            if (bloodMoonActive) {
                bloodMoonActive = false;
                Bukkit.broadcast(MM.deserialize(config.prefix()
                        + "<yellow>☀ Bình minh đã ló dạng — <red>Đêm Trăng Máu <yellow>đã kết thúc."));
            }
            return;
        }

        if (day != lastEvaluatedDay) {
            lastEvaluatedDay = day;
            double chance = config.main().getDouble("weather-time.blood-moon-night-chance", 0.25);
            if (ThreadLocalRandom.current().nextDouble() < chance) {
                activateBloodMoon(true);
            }
        }
    }

    public void activateBloodMoon(boolean broadcast) {
        this.bloodMoonActive = true;
        if (broadcast) {
            Bukkit.broadcast(MM.deserialize(config.prefix()
                    + "<dark_red><bold>🩸 ĐÊM TRĂNG MÁU ĐÃ XUẤT HIỆN!</bold> <red>Thủy quái hung dữ hơn, tỉ lệ <dark_purple>Cá Đột Biến Nguyền Rủa <red>tăng vọt và bán được giá cao hơn!"));
        }
    }

    public void stopBloodMoon() {
        this.bloodMoonActive = false;
    }

    public boolean isBloodMoonActive() {
        return bloodMoonActive;
    }

    public boolean isStormy(World world) {
        return world != null && world.getEnvironment() == World.Environment.NORMAL
                && (world.hasStorm() || world.isThundering());
    }

    public double getRainBiteSpeedBonus(World world) {
        if (!isStormy(world)) return 0.0;
        return Math.max(0.0, config.main().getDouble("weather-time.rain-bite-speed-bonus", 0.20));
    }

    public double getRainBossMultiplier(World world) {
        if (!isStormy(world)) return 1.0;
        return Math.max(1.0, config.main().getDouble("weather-time.rain-boss-chance-multiplier", 1.35));
    }

    public double getBloodMoonCursedBonus() {
        if (!bloodMoonActive) return 0.0;
        return Math.max(0.0, config.main().getDouble("weather-time.blood-moon-cursed-bonus", 1.50));
    }

    public double getBloodMoonBossDamageMultiplier() {
        if (!bloodMoonActive) return 1.0;
        return Math.max(1.0, config.main().getDouble("weather-time.blood-moon-boss-damage-multiplier", 1.30));
    }

    public double getSellBonusMultiplier(CaughtFish fish) {
        if (fish == null) return 1.0;
        double bonus = config.main().getDouble("weather-time.blood-moon-sell-bonus", 0.40);
        return computeBloodMoonSellMultiplier(bloodMoonActive, fish.mutation() == FishMutation.CURSED, bonus);
    }

    public static double computeBloodMoonSellMultiplier(boolean bloodMoon, boolean isCursed, double bonus) {
        double safeBonus = Double.isFinite(bonus) ? Math.min(2.0, Math.max(0.0, bonus)) : 0.0;
        if (isCursed) {
            return 1.0 + (bloodMoon ? safeBonus : safeBonus * 0.5);
        }
        return bloodMoon ? 1.0 + (safeBonus * 0.25) : 1.0;
    }

    private World findOverworld() {
        String name = config.main().getString("world-event.overworld-name", "world");
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        for (World cand : Bukkit.getWorlds()) {
            if (cand.getEnvironment() == World.Environment.NORMAL) return cand;
        }
        return null;
    }

    public void shutdown() {
        if (checkTask != null) checkTask.cancel();
        bloodMoonActive = false;
    }
}
