package vn.soramc.soracauca.manager;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Giải Đấu Câu Cá định kỳ mỗi giờ (15 phút) — ai câu được con cá nặng nhất thắng giải.
 * Phần thưởng 100% là tiền Vault ($), Mồi Câu cao cấp & Nguyên liệu Boss — KHÔNG cấp Coin nạp!
 */
public final class TournamentManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    public record Entry(UUID uuid, String playerName, double weightKg, String fishName) {}

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;

    private BukkitTask scheduleTask;
    private BukkitTask activeTask;
    private BossBar bossBar;
    private boolean active = false;
    private long endTimeMs = 0L;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();

    public TournamentManager(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
        startScheduler();
    }

    public void reload() {
        stopTournament(false);
        if (scheduleTask != null) {
            scheduleTask.cancel();
            scheduleTask = null;
        }
        startScheduler();
    }

    private void startScheduler() {
        if (!config.main().getBoolean("tournament.enabled", true)) return;
        long initialDelayMin = Math.max(1L, config.main().getLong("tournament.initial-delay-minutes", 20L));
        long intervalMin = Math.max(15L, config.main().getLong("tournament.interval-minutes", 60L));
        this.scheduleTask = Bukkit.getScheduler().runTaskTimer(
                plugin,
                () -> {
                    if (!active && !Bukkit.getOnlinePlayers().isEmpty()) {
                        startTournament();
                    }
                },
                initialDelayMin * 60L * 20L,
                intervalMin * 60L * 20L
        );
    }

    public boolean isActive() {
        return active;
    }

    public long getRemainingSeconds() {
        if (!active) return 0L;
        return Math.max(0L, (endTimeMs - System.currentTimeMillis() + 999L) / 1000L);
    }

    public String getFormattedTimeLeft() {
        long sec = getRemainingSeconds();
        if (sec <= 0L) return "Chưa diễn ra";
        long m = sec / 60L;
        long s = sec % 60L;
        return String.format("%02d:%02d", m, s);
    }

    public List<Entry> getTopStandings(int limit) {
        return rankEntries(entries.values(), limit);
    }

    /**
     * Pure helper (unit-testable): sắp xếp bảng xếp hạng giải đấu theo cân nặng giảm dần.
     */
    public static List<Entry> rankEntries(Collection<Entry> raw, int limit) {
        if (raw == null || raw.isEmpty() || limit <= 0) return List.of();
        List<Entry> list = new ArrayList<>(raw);
        list.sort(Comparator.comparingDouble(Entry::weightKg).reversed());
        return list.size() > limit ? list.subList(0, limit) : list;
    }

    /**
     * Pure helper (unit-testable): mô tả phần thưởng từng hạng — chỉ tiền Vault ($), Mồi & Nguyên liệu Boss, KHÔNG cấp Coin.
     */
    public static String describeRankReward(int rank, double money) {
        String moneyText = FishManager.formatNumber(Math.max(0.0, money)) + "$";
        return switch (rank) {
            case 1 -> moneyText + " + 1x Mồi Thần Thoại + 1x Ngọc Đại Dương";
            case 2 -> moneyText + " + 1x Mồi Hư Không + 1x Răng Thủy Quái";
            case 3 -> moneyText + " + 1x Mồi Dung Nham + 1x Vây Cổ Đại";
            default -> moneyText;
        };
    }

    public boolean startTournament() {
        if (active) return false;
        long durationMin = Math.max(1L, config.main().getLong("tournament.duration-minutes", 15L));
        this.active = true;
        this.entries.clear();
        this.endTimeMs = System.currentTimeMillis() + durationMin * 60_000L;

        this.bossBar = BossBar.bossBar(
                MM.deserialize("<gold><bold>🏆 GIẢI ĐẤU CÂU CÁ</bold> <gray>• Còn <yellow>" + getFormattedTimeLeft()),
                1.0f,
                BossBar.Color.YELLOW,
                BossBar.Overlay.PROGRESS
        );
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showBossBar(bossBar);
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.15f);
        }

        Bukkit.broadcast(MM.deserialize(config.prefix()
                + "<gold><bold>🏆 GIẢI ĐẤU CÂU CÁ ĐÃ BẮT ĐẦU!</bold> <white>Trong <yellow>" + durationMin
                + " phút<white>, ai câu được con cá nặng nhất sẽ nhận <green>Tiền $, Mồi Siêu Cấp & Nguyên Liệu Boss<white>! Gõ <aqua>/ca tour <white>để xem bảng điểm."));

        final long totalMs = durationMin * 60_000L;
        this.activeTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!active) return;
            long leftMs = endTimeMs - System.currentTimeMillis();
            if (leftMs <= 0L) {
                stopTournament(true);
                return;
            }
            float progress = Math.max(0.0f, Math.min(1.0f, (float) leftMs / (float) totalMs));
            List<Entry> top = getTopStandings(1);
            String leaderText = top.isEmpty()
                    ? "<gray>Chưa có người ghi điểm"
                    : "<aqua>#1 " + MM.escapeTags(top.get(0).playerName()) + " <yellow>(" + FishManager.formatNumber(top.get(0).weightKg()) + " kg)";
            bossBar.progress(progress);
            bossBar.name(MM.deserialize("<gold><bold>🏆 GIẢI ĐẤU CÂU CÁ</bold> <gray>• <white>" + getFormattedTimeLeft() + " <dark_gray>| " + leaderText));
        }, 20L, 20L);
        return true;
    }

    public void recordCatch(Player player, CaughtFish fish) {
        if (!active || player == null || fish == null || fish.weightKg() <= 0.0) return;
        UUID uuid = player.getUniqueId();
        Entry prevLeader = getTopStandings(1).stream().findFirst().orElse(null);
        Entry prev = entries.get(uuid);
        if (prev == null || fish.weightKg() > prev.weightKg()) {
            String cleanFishName = FishManager.plainTextOnly(fish.effectiveName());
            entries.put(uuid, new Entry(uuid, player.getName(), fish.weightKg(), cleanFishName));
            if (prevLeader == null || (!prevLeader.uuid().equals(uuid) && fish.weightKg() > prevLeader.weightKg())) {
                Bukkit.broadcast(MM.deserialize(config.prefix()
                        + "<gold>🏆 <yellow>" + MM.escapeTags(player.getName())
                        + " <white>vừa vươn lên <gold><bold>HẠNG 1</bold> <white>Giải Đấu với <aqua>"
                        + MM.escapeTags(cleanFishName) + " <yellow>(" + FishManager.formatNumber(fish.weightKg()) + " kg)<white>!"));
            } else {
                player.sendMessage(MM.deserialize(config.prefix()
                        + "<gold>🏆 Kỷ lục Giải Đấu mới của bạn: <aqua>" + MM.escapeTags(cleanFishName)
                        + " <yellow>(" + FishManager.formatNumber(fish.weightKg()) + " kg)"));
            }
        }
    }

    public void stopTournament(boolean awardPrizes) {
        if (!active) return;
        this.active = false;
        if (activeTask != null) {
            activeTask.cancel();
            activeTask = null;
        }
        if (bossBar != null) {
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.hideBossBar(bossBar);
            }
            bossBar = null;
        }

        List<Entry> top3 = getTopStandings(3);
        int minParticipants = Math.max(1, config.main().getInt("tournament.min-participants", 1));
        if (!awardPrizes) {
            entries.clear();
            return;
        }
        if (entries.size() < minParticipants || top3.isEmpty()) {
            Bukkit.broadcast(MM.deserialize(config.prefix()
                    + "<yellow>🏆 Giải Đấu Câu Cá đã kết thúc nhưng chưa đủ người tham gia để trao thưởng."));
            entries.clear();
            return;
        }

        double[] moneyRewards = {
                Math.max(0.0, config.main().getDouble("tournament.top1-money", 500_000.0)),
                Math.max(0.0, config.main().getDouble("tournament.top2-money", 300_000.0)),
                Math.max(0.0, config.main().getDouble("tournament.top3-money", 150_000.0))
        };

        Bukkit.broadcast(MM.deserialize("<gold><bold>========== 🏆 KẾT QUẢ GIẢI ĐẤU CÂU CÁ =========="));
        for (int i = 0; i < top3.size(); i++) {
            int rank = i + 1;
            Entry e = top3.get(i);
            double money = moneyRewards[i];
            String medal = switch (rank) {
                case 1 -> "<gold><bold>🥇 #1";
                case 2 -> "<white><bold>🥈 #2";
                default -> "<#CD7F32><bold>🥉 #3";
            };
            Bukkit.broadcast(MM.deserialize(medal + " <yellow>" + MM.escapeTags(e.playerName())
                    + " <gray>— <aqua>" + MM.escapeTags(e.fishName())
                    + " <white>(" + FishManager.formatNumber(e.weightKg()) + " kg)"));

            // Trao thưởng tiền Vault ($) — tuyệt đối KHÔNG cấp Coin
            if (money > 0.0 && plugin.economy() != null) {
                OfflinePlayer offline = Bukkit.getOfflinePlayer(e.uuid());
                plugin.economy().depositPlayer(offline, money);
            }

            Player online = Bukkit.getPlayer(e.uuid());
            if (online != null && online.isOnline()) {
                List<ItemStack> items = buildRankItemRewards(rank);
                for (ItemStack it : items) {
                    Map<Integer, ItemStack> left = online.getInventory().addItem(it);
                    left.values().forEach(rem -> online.getWorld().dropItemNaturally(online.getLocation(), rem));
                }
                online.playSound(online.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.2f);
                online.sendMessage(MM.deserialize(config.prefix()
                        + "<green><bold>🎁 PHẦN THƯỞNG HẠNG " + rank + ":</bold> <yellow>" + describeRankReward(rank, money)));
            }
        }
        entries.clear();
    }

    private List<ItemStack> buildRankItemRewards(int rank) {
        List<ItemStack> list = new ArrayList<>();
        BaitAndDropManager bdm = plugin.baitAndDropManager();
        if (bdm == null) return list;
        switch (rank) {
            case 1 -> {
                list.add(bdm.createBaitItem(BaitAndDropManager.BaitType.MYTHIC, 1));
                list.add(bdm.createDropItem(BaitAndDropManager.DropMaterial.OCEAN_PEARL, 1));
            }
            case 2 -> {
                list.add(bdm.createBaitItem(BaitAndDropManager.BaitType.VOID, 1));
                list.add(bdm.createDropItem(BaitAndDropManager.DropMaterial.BOSS_FANG, 1));
            }
            case 3 -> {
                list.add(bdm.createBaitItem(BaitAndDropManager.BaitType.LAVA, 1));
                list.add(bdm.createDropItem(BaitAndDropManager.DropMaterial.ANCIENT_FIN, 1));
            }
            default -> {}
        }
        return list;
    }

    public void onPlayerJoin(Player player) {
        if (active && bossBar != null && player != null) {
            player.showBossBar(bossBar);
        }
    }

    public void shutdown() {
        if (scheduleTask != null) {
            scheduleTask.cancel();
            scheduleTask = null;
        }
        stopTournament(false);
    }
}
