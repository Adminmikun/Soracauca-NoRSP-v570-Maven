package vn.soramc.soracauca.manager;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.inventory.ItemStack;
import vn.soramc.soracauca.model.CaughtFish;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sự kiện Xuất Hiện Cá Khủng tự động:
 * - Tự chạy lần đầu sau 5 phút (initial-delay-minutes) rồi lặp lại định kỳ.
 * - Ưu tiên tìm mặt biển / hồ dung nham gần người chơi hoặc chunk đã tải, fallback bất đồng bộ an toàn.
 * - Hiển thị Global BossBar đếm ngược + tọa độ cho toàn server.
 */
public final class WorldEventManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;

    private volatile Location eventCenter;
    private volatile String eventAreaName = "";
    private boolean eventLava = false;
    private volatile long eventEndMillis = 0L;
    private long eventDurationMillis = 1L;
    private BossBar globalBossBar;
    private final AtomicInteger searchToken = new AtomicInteger(0);

    public record EventCatchEntry(UUID playerId, String playerName, double weightKg, String fishName) {}
    private final Map<UUID, EventCatchEntry> eventScores = new ConcurrentHashMap<>();

    public static List<EventCatchEntry> rankEntries(Collection<EventCatchEntry> entries, int topN) {
        return entries.stream()
                .sorted(Comparator.comparingDouble(EventCatchEntry::weightKg).reversed())
                .limit(Math.max(1, topN))
                .toList();
    }

    public static String describeEventRankReward(int rank, double money) {
        String extras = switch (rank) {
            case 1 -> "4x Mồi Thần Thoại + 2x Ngọc Trai Đại Dương + 1x Tinh Thể Hư Không";
            case 2 -> "3x Mồi Hư Không + 2x Vây Cổ Đại";
            default -> "2x Mồi Dung Nham + 1x Nanh Boss Thủy Quái";
        };
        return FishManager.formatNumber(money) + "$ + " + extras;
    }

    public void recordEventCatch(Player player, CaughtFish fish) {
        if (!isEventActive() || player == null || fish == null) return;
        eventScores.compute(player.getUniqueId(), (id, cur) -> {
            if (cur == null || fish.weightKg() > cur.weightKg()) {
                return new EventCatchEntry(id, player.getName(), fish.weightKg(), fish.effectiveName());
            }
            return cur;
        });
    }

    private BukkitTask scheduleTask;
    private BukkitTask tickTask;

    public WorldEventManager(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
        startScheduler();
    }

    public void reload() {
        if (scheduleTask != null) scheduleTask.cancel();
        if (tickTask != null) tickTask.cancel();
        if (!config.main().getBoolean("world-event.enabled", true)) {
            stopEvent();
            return;
        }
        startScheduler();
    }

    private void startScheduler() {
        if (!config.main().getBoolean("world-event.enabled", true)) return;
        long initDelayTicks = Math.max(1L, config.main().getLong("world-event.initial-delay-minutes", 5L)) * 60L * 20L;
        long intervalTicks = Math.max(5L, config.main().getLong("world-event.interval-minutes", 60L)) * 60L * 20L;
        scheduleTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> startEvent("random", null), initDelayTicks, intervalTicks);
        tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickEvent, 10L, 10L);
    }

    public void startEvent(String mode, Location forcedLoc) {
        if ("here".equalsIgnoreCase(mode) && forcedLoc != null) {
            boolean isLava = forcedLoc.getWorld().getEnvironment() == World.Environment.NETHER;
            activateEvent(forcedLoc.clone(), isLava, isLava ? "Hồ Dung Nham (Admin)" : "Vùng Nước Sự Kiện (Admin)");
            return;
        }

        boolean tryNether = "nether".equalsIgnoreCase(mode)
                || ("random".equalsIgnoreCase(mode) && ThreadLocalRandom.current().nextDouble() < 0.30);

        World world = resolveWorld(tryNether);
        if (world == null) {
            world = Bukkit.getWorlds().get(0);
            tryNether = world.getEnvironment() == World.Environment.NETHER;
        }

        // Bước 1: Quét nhanh các chunk đã load (0 lag, 100% không ép load chunk)
        Location quick = findInLoadedChunks(world, tryNether);
        if (quick != null) {
            activateEvent(quick, tryNether, tryNether ? "Hồ Dung Nham Nether" : "Vùng Biển / Tàn Tích Đại Dương");
            return;
        }

        // Bước 2: Tìm bất đồng bộ quanh spawn/khu vực (getChunkAtAsync generate=true, 1 chunk mỗi bước)
        searchAsyncAttempt(world, tryNether, 0, searchToken.incrementAndGet());
    }

    private World resolveWorld(boolean nether) {
        String name = config.main().getString(nether ? "world-event.nether-name" : "world-event.overworld-name",
                nether ? "world_nether" : "world");
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        World.Environment targetEnv = nether ? World.Environment.NETHER : World.Environment.NORMAL;
        for (World candidate : Bukkit.getWorlds()) {
            if (candidate.getEnvironment() == targetEnv) return candidate;
        }
        return null;
    }

    private Location findInLoadedChunks(World world, boolean lava) {
        Chunk[] loaded = world.getLoadedChunks();
        if (loaded.length == 0) return null;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int tries = Math.min(40, loaded.length);
        for (int i = 0; i < tries; i++) {
            Chunk c = loaded[rng.nextInt(loaded.length)];
            int x = (c.getX() << 4) + rng.nextInt(16);
            int z = (c.getZ() << 4) + rng.nextInt(16);
            Location match = checkColumn(world, x, z, lava);
            if (match != null) return match;
        }
        return null;
    }

    private Location checkColumn(World world, int x, int z, boolean lava) {
        if (lava) {
            int y = 31;
            if (world.getBlockAt(x, y, z).getType() == Material.LAVA
                    && world.getBlockAt(x, y + 1, z).getType() == Material.AIR) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
            return null;
        }
        int y = world.getHighestBlockYAt(x, z);
        if (world.getBlockAt(x, y, z).getType() == Material.WATER) {
            Biome b = world.getBiome(x, y, z);
            String bk = b.getKey().getKey().toUpperCase();
            if (bk.contains("OCEAN") || bk.contains("RIVER") || bk.contains("BEACH") || bk.contains("SWAMP")) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
        }
        return null;
    }

    private void searchAsyncAttempt(World world, boolean lava, int attempt, int token) {
        if (token != searchToken.get()) return;
        if (attempt >= 12) {
            Location fb = world.getSpawnLocation().clone().add(0, 1, 0);
            activateEvent(fb, lava, lava ? "Khu Vực Nether" : "Vùng Nước Gần Spawn");
            return;
        }
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        Location origin = world.getSpawnLocation();
        int x = origin.getBlockX() + rng.nextInt(-1800, 1801);
        int z = origin.getBlockZ() + rng.nextInt(-1800, 1801);
        world.getChunkAtAsync(x >> 4, z >> 4, false).thenAccept(chunk -> {
            if (!plugin.isEnabled()) return;
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (token != searchToken.get()) return;
                if (chunk == null) {
                    searchAsyncAttempt(world, lava, attempt + 1, token);
                    return;
                }
                Location match = checkColumn(world, x, z, lava);
                if (match != null) {
                    activateEvent(match, lava, lava ? "Hồ Dung Nham Nether" : "Vùng Biển / Tàn Tích Đại Dương");
                } else {
                    searchAsyncAttempt(world, lava, attempt + 1, token);
                }
            });
        });
    }

    private void activateEvent(Location found, boolean lava, String areaName) {
        clearBossBar();
        eventScores.clear();
        int durationMin = Math.max(1, config.main().getInt("world-event.duration-minutes", 15));
        this.eventCenter = found;
        this.eventLava = lava;
        this.eventAreaName = areaName;
        this.eventDurationMillis = durationMin * 60_000L;
        this.eventEndMillis = System.currentTimeMillis() + eventDurationMillis;

        this.globalBossBar = BossBar.bossBar(
                buildBarTitle(),
                1.0f,
                lava ? BossBar.Color.RED : BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(globalBossBar);
        }

        String raw = config.rawMessage("event-start")
                .replace("{area}", eventAreaName)
                .replace("{x}", String.valueOf(found.getBlockX()))
                .replace("{y}", String.valueOf(found.getBlockY()))
                .replace("{z}", String.valueOf(found.getBlockZ()))
                .replace("{world}", found.getWorld().getName())
                .replace("{minutes}", String.valueOf(durationMin));
        Bukkit.broadcast(MM.deserialize(config.prefix() + raw));
    }

    public void onPlayerJoin(Player player) {
        if (isEventActive() && globalBossBar != null) {
            player.showBossBar(globalBossBar);
        }
    }

    public void stopEvent() {
        searchToken.incrementAndGet();
        if (eventCenter == null && globalBossBar == null) return;
        String area = eventAreaName;
        eventCenter = null;
        eventEndMillis = 0L;
        clearBossBar();
        List<EventCatchEntry> top3 = rankEntries(eventScores.values(), 3);
        eventScores.clear();
        Bukkit.broadcast(MM.deserialize(config.prefix() + config.rawMessage("event-end").replace("{area}", area)));
        if (!top3.isEmpty()) {
            double[] prizes = {
                    config.main().getDouble("world-event.top1-money", 400_000.0),
                    config.main().getDouble("world-event.top2-money", 250_000.0),
                    config.main().getDouble("world-event.top3-money", 120_000.0)
            };
            Bukkit.broadcast(MM.deserialize("<gold><bold>🏆 KẾT QUẢ TOP 1–3 EVENT CÁ KHỦNG:</bold>"));
            for (int i = 0; i < top3.size(); i++) {
                int rank = i + 1;
                EventCatchEntry e = top3.get(i);
                double money = prizes[Math.min(i, prizes.length - 1)];
                if (plugin.economy() != null && money > 0.0) {
                    plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(e.playerId()), money);
                }
                Player online = Bukkit.getPlayer(e.playerId());
                if (online != null && online.isOnline() && plugin.baitAndDropManager() != null) {
                    var bd = plugin.baitAndDropManager();
                    List<ItemStack> items = switch (rank) {
                        case 1 -> List.of(bd.createBaitItem(BaitAndDropManager.BaitType.MYTHIC, 4),
                                bd.createDropItem(BaitAndDropManager.DropMaterial.OCEAN_PEARL, 2),
                                bd.createDropItem(BaitAndDropManager.DropMaterial.VOID_CRYSTAL, 1));
                        case 2 -> List.of(bd.createBaitItem(BaitAndDropManager.BaitType.VOID, 3),
                                bd.createDropItem(BaitAndDropManager.DropMaterial.ANCIENT_FIN, 2));
                        default -> List.of(bd.createBaitItem(BaitAndDropManager.BaitType.LAVA, 2),
                                bd.createDropItem(BaitAndDropManager.DropMaterial.BOSS_FANG, 1));
                    };
                    for (ItemStack it : items) {
                        online.getInventory().addItem(it).values()
                                .forEach(rem -> online.getWorld().dropItemNaturally(online.getLocation(), rem));
                    }
                    online.playSound(online.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.15f);
                }
                String medal = rank == 1 ? "<gold><bold>🥇 TOP 1" : (rank == 2 ? "<white><bold>🥈 TOP 2" : "<#CD7F32><bold>🥉 TOP 3");
                Bukkit.broadcast(MM.deserialize(medal + " <yellow>" + e.playerName()
                        + " <gray>(" + FishManager.formatNumber(e.weightKg()) + " kg) <white>— Thưởng: <green>"
                        + describeEventRankReward(rank, money)));
            }
        }
    }

    private void clearBossBar() {
        if (globalBossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(globalBossBar);
            }
            globalBossBar = null;
        }
    }

    public boolean isEventActive() {
        Location c = this.eventCenter;
        return c != null && System.currentTimeMillis() < this.eventEndMillis;
    }

    public Location getEventCenter() {
        Location c = this.eventCenter;
        return (c != null && System.currentTimeMillis() < this.eventEndMillis) ? c.clone() : null;
    }

    public boolean isInsideEvent(Location loc) {
        Location c = this.eventCenter;
        if (c == null || System.currentTimeMillis() >= this.eventEndMillis || loc == null || !loc.getWorld().equals(c.getWorld())) return false;
        double r = config.main().getDouble("world-event.radius-blocks", 15.0);
        return loc.distanceSquared(c) <= r * r;
    }

    public String activeCoordsSummary() {
        Location c = this.eventCenter;
        long end = this.eventEndMillis;
        String area = this.eventAreaName;
        if (c == null || System.currentTimeMillis() >= end) return "Chưa có (tự mở định kỳ)";
        long leftSec = Math.max(0, (end - System.currentTimeMillis()) / 1000L);
        return area + " (" + c.getBlockX() + ", " + c.getBlockY() + ", " + c.getBlockZ()
                + " • " + c.getWorld().getName() + " • còn " + (leftSec / 60) + "p" + (leftSec % 60) + "s)";
    }

    private net.kyori.adventure.text.Component buildBarTitle() {
        long leftSec = Math.max(0, (eventEndMillis - System.currentTimeMillis()) / 1000L);
        return MM.deserialize("<gold><bold>⚡ EVENT CÁ KHỦNG: </bold><aqua>" + eventAreaName
                + " <gray>| <green>X:" + eventCenter.getBlockX() + " Y:" + eventCenter.getBlockY() + " Z:" + eventCenter.getBlockZ()
                + " <gray>(" + eventCenter.getWorld().getName() + ") | <yellow>" + String.format("%02d:%02d", leftSec / 60, leftSec % 60));
    }

    private void tickEvent() {
        if (eventCenter == null || eventCenter.getWorld() == null) return;
        long now = System.currentTimeMillis();
        if (now >= eventEndMillis) {
            stopEvent();
            return;
        }
        if (globalBossBar != null) {
            float prog = (float) Math.max(0.0, Math.min(1.0, (double) (eventEndMillis - now) / (double) eventDurationMillis));
            globalBossBar.progress(prog);
            globalBossBar.name(buildBarTitle());
        }
        if (!eventCenter.getWorld().isChunkLoaded(eventCenter.getBlockX() >> 4, eventCenter.getBlockZ() >> 4)) {
            return;
        }
        Particle p = eventLava ? Particle.FLAME : Particle.SPLASH;
        double r = config.main().getDouble("world-event.radius-blocks", 15.0);
        for (int i = 0; i < 16; i++) {
            double ang = (Math.PI * 2.0 / 16.0) * i + (now / 400.0);
            Location pt = eventCenter.clone().add(Math.cos(ang) * r, 0.3, Math.sin(ang) * r);
            eventCenter.getWorld().spawnParticle(p, pt, 2, 0.2, 0.2, 0.2, 0.02);
        }
        eventCenter.getWorld().spawnParticle(Particle.END_ROD, eventCenter.clone().add(0, 2.0, 0), 5, 0.8, 1.5, 0.8, 0.03);
    }

    public void shutdown() {
        if (scheduleTask != null) scheduleTask.cancel();
        if (tickTask != null) tickTask.cancel();
        clearBossBar();
        eventCenter = null;
    }
}
