package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * v5.6.0: Thách Đấu Câu Cá 1v1 (/ca thachdau <player> <tiền_cược>).
 * - Đặt cược bằng tiền Vault ($) với thuế 5% chống lạm phát (KHÔNG dùng Coin).
 * - Kéo dài 3 phút (config), câu tự do bất kỳ đâu; hết giờ ai câu con cá nặng nhất ăn trọn pot sau thuế.
 */
public final class DuelManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record PendingInvite(UUID challenger, UUID target, double bet, long expiresAtMs) {}

    private static final class ActiveDuel {
        final UUID p1;
        final UUID p2;
        final double bet;
        double bestKg1 = 0.0;
        double bestKg2 = 0.0;
        String bestFish1 = "Chưa có";
        String bestFish2 = "Chưa có";
        BukkitTask endTask;

        ActiveDuel(UUID p1, UUID p2, double bet) {
            this.p1 = p1;
            this.p2 = p2;
            this.bet = bet;
        }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final Map<UUID, PendingInvite> pendingByTarget = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveDuel> activeByPlayer = new ConcurrentHashMap<>();

    public DuelManager(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
    }

    public static double computeWinnerPayout(double singleBet, double taxRate) {
        if (!Double.isFinite(singleBet) || singleBet <= 0.0) return 0.0;
        double clampedTax = Math.max(0.0, Math.min(0.5, taxRate));
        return Math.round(singleBet * 2.0 * (1.0 - clampedTax));
    }

    public void sendInvite(Player challenger, Player target, double bet) {
        if (!config.main().getBoolean("duel.enabled", true)) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Tính năng thách đấu 1v1 đang tắt!"));
            return;
        }
        if (challenger.getUniqueId().equals(target.getUniqueId())) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không thể tự thách đấu chính mình!"));
            return;
        }
        if (activeByPlayer.containsKey(challenger.getUniqueId()) || activeByPlayer.containsKey(target.getUniqueId())) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Một trong hai người đang trong trận thách đấu khác!"));
            return;
        }
        double minBet = config.main().getDouble("duel.min-bet", 5000.0);
        double maxBet = config.main().getDouble("duel.max-bet", 5000000.0);
        if (!Double.isFinite(bet) || bet < minBet || bet > maxBet) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Tiền cược phải nằm trong khoảng <gold>"
                    + FishManager.formatNumber(minBet) + "$ – " + FishManager.formatNumber(maxBet) + "$<red>!"));
            return;
        }
        if (plugin.economy() == null || !plugin.economy().has(challenger, bet)) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không đủ <gold>" + FishManager.formatNumber(bet) + "$ <red>để đặt cược!"));
            return;
        }
        pendingByTarget.put(target.getUniqueId(), new PendingInvite(
                challenger.getUniqueId(), target.getUniqueId(), bet, System.currentTimeMillis() + 60_000L));
        challenger.sendMessage(MM.deserialize(config.prefix() + "<green>Đã gửi lời thách đấu câu cá 1v1 tới <yellow>"
                + target.getName() + " <gray>(Cược: <gold>" + FishManager.formatNumber(bet) + "$<gray>, hết hạn sau 60s)."));
        target.sendMessage(MM.deserialize(config.prefix() + "<gold><bold>⚔ LỜI THÁCH ĐẤU CÂU CÁ 1v1!</bold> <yellow>"
                + challenger.getName() + " <white>mời bạn đấu câu cá nặng nhất — Cược: <gold>" + FishManager.formatNumber(bet)
                + "$ <gray>(Thuế 5%). Gõ <green>/ca thachdau accept <gray>hoặc <red>/ca thachdau deny<gray>."));
    }

    public void acceptInvite(Player target) {
        PendingInvite inv = pendingByTarget.remove(target.getUniqueId());
        if (inv == null || System.currentTimeMillis() > inv.expiresAtMs()) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không có lời thách đấu nào còn hiệu lực!"));
            return;
        }
        Player challenger = Bukkit.getPlayer(inv.challenger());
        if (challenger == null || !challenger.isOnline()) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Người gửi lời mời đã thoát game!"));
            return;
        }
        if (activeByPlayer.containsKey(challenger.getUniqueId()) || activeByPlayer.containsKey(target.getUniqueId())) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Một trong hai người đã vào trận đấu khác!"));
            return;
        }
        if (plugin.economy() == null || !plugin.economy().has(challenger, inv.bet()) || !plugin.economy().has(target, inv.bet())) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Một trong hai người không đủ tiền cược <gold>" + FishManager.formatNumber(inv.bet()) + "$<red>!"));
            return;
        }

        // Thu tiền cược ngay khi bắt đầu trận (chống quỵt kèo)
        var w1 = plugin.economy().withdrawPlayer(challenger, inv.bet());
        if (w1 == null || !w1.transactionSuccess()) return;
        var w2 = plugin.economy().withdrawPlayer(target, inv.bet());
        if (w2 == null || !w2.transactionSuccess()) {
            plugin.economy().depositPlayer(challenger, inv.bet());
            return;
        }

        int durationSec = Math.max(30, config.main().getInt("duel.duration-seconds", 180));
        ActiveDuel duel = new ActiveDuel(challenger.getUniqueId(), target.getUniqueId(), inv.bet());
        activeByPlayer.put(duel.p1, duel);
        activeByPlayer.put(duel.p2, duel);

        double pot = computeWinnerPayout(inv.bet(), config.main().getDouble("duel.tax-rate", 0.05));
        String startMsg = config.prefix() + "<gold><bold>⚔ TRẬN THÁCH ĐẤU 1v1 BẮT ĐẦU!</bold> <yellow>"
                + challenger.getName() + " <gray>vs <yellow>" + target.getName()
                + " <gray>• Thời gian: <aqua>" + durationSec + "s <gray>• Thưởng thắng: <green>" + FishManager.formatNumber(pot) + "$";
        challenger.sendMessage(MM.deserialize(startMsg));
        target.sendMessage(MM.deserialize(startMsg));
        challenger.playSound(challenger.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.3f);
        target.playSound(target.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.7f, 1.3f);

        duel.endTask = Bukkit.getScheduler().runTaskLater(plugin, () -> finishDuel(duel, null), durationSec * 20L);
    }

    public void denyInvite(Player target) {
        PendingInvite inv = pendingByTarget.remove(target.getUniqueId());
        if (inv == null) {
            target.sendMessage(MM.deserialize(config.prefix() + "<gray>Không có lời thách đấu nào để từ chối."));
            return;
        }
        target.sendMessage(MM.deserialize(config.prefix() + "<yellow>Đã từ chối lời thách đấu."));
        Player ch = Bukkit.getPlayer(inv.challenger());
        if (ch != null && ch.isOnline()) {
            ch.sendMessage(MM.deserialize(config.prefix() + "<red>" + target.getName() + " đã từ chối lời thách đấu câu cá."));
        }
    }

    public void recordCatch(Player player, CaughtFish fish) {
        if (player == null || fish == null) return;
        ActiveDuel duel = activeByPlayer.get(player.getUniqueId());
        if (duel == null) return;
        boolean updated = false;
        if (player.getUniqueId().equals(duel.p1) && fish.weightKg() > duel.bestKg1) {
            duel.bestKg1 = fish.weightKg();
            duel.bestFish1 = FishManager.plainTextOnly(fish.effectiveName());
            updated = true;
        } else if (player.getUniqueId().equals(duel.p2) && fish.weightKg() > duel.bestKg2) {
            duel.bestKg2 = fish.weightKg();
            duel.bestFish2 = FishManager.plainTextOnly(fish.effectiveName());
            updated = true;
        }
        if (updated) {
            String msg = config.prefix() + "<aqua>⚔ Thách đấu 1v1: <yellow>" + player.getName()
                    + " <white>vừa lập mốc <gold>" + FishManager.formatNumber(fish.weightKg()) + " kg <gray>(" + FishManager.plainTextOnly(fish.effectiveName()) + ")";
            Player o1 = Bukkit.getPlayer(duel.p1);
            Player o2 = Bukkit.getPlayer(duel.p2);
            if (o1 != null) o1.sendMessage(MM.deserialize(msg));
            if (o2 != null) o2.sendMessage(MM.deserialize(msg));
        }
    }

    private void finishDuel(ActiveDuel duel, UUID forfeitLoser) {
        if (activeByPlayer.remove(duel.p1, duel)) {
            activeByPlayer.remove(duel.p2, duel);
        } else {
            return;
        }
        if (duel.endTask != null) duel.endTask.cancel();

        UUID winnerId = null;
        if (forfeitLoser != null) {
            winnerId = forfeitLoser.equals(duel.p1) ? duel.p2 : duel.p1;
        } else if (duel.bestKg1 > duel.bestKg2) {
            winnerId = duel.p1;
        } else if (duel.bestKg2 > duel.bestKg1) {
            winnerId = duel.p2;
        }

        Player p1 = Bukkit.getPlayer(duel.p1);
        Player p2 = Bukkit.getPlayer(duel.p2);
        if (winnerId == null) {
            // Hòa -> hoàn trả 100% tiền cược
            if (plugin.economy() != null) {
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(duel.p1), duel.bet);
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(duel.p2), duel.bet);
            }
            String draw = config.prefix() + "<yellow>⚖ Trận thách đấu 1v1 kết thúc HÒA (" + FishManager.formatNumber(duel.bestKg1)
                    + " kg) — Đã hoàn trả tiền cược cho cả hai!";
            if (p1 != null) p1.sendMessage(MM.deserialize(draw));
            if (p2 != null) p2.sendMessage(MM.deserialize(draw));
            return;
        }

        double payout = computeWinnerPayout(duel.bet, config.main().getDouble("duel.tax-rate", 0.05));
        if (plugin.economy() != null) {
            plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(winnerId), payout);
        }
        String winName = Bukkit.getOfflinePlayer(winnerId).getName();
        if (winName == null) winName = "Người thắng";
        String res = config.prefix() + "<gold><bold>🏆 KẾT QUẢ THÁCH ĐẤU 1v1:</bold> <green>" + winName
                + " <yellow>chiến thắng và nhận <gold>+" + FishManager.formatNumber(payout) + "$ <gray>(đã trừ 5% thuế)!";
        if (p1 != null) p1.sendMessage(MM.deserialize(res));
        if (p2 != null) p2.sendMessage(MM.deserialize(res));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID u = event.getPlayer().getUniqueId();
        pendingByTarget.remove(u);
        pendingByTarget.entrySet().removeIf(e -> e.getValue().challenger().equals(u));
        ActiveDuel duel = activeByPlayer.get(u);
        if (duel != null) {
            finishDuel(duel, u);
        }
    }

    public void shutdown() {
        for (ActiveDuel duel : new java.util.HashSet<>(activeByPlayer.values())) {
            if (duel.endTask != null) duel.endTask.cancel();
            if (plugin.economy() != null) {
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(duel.p1), duel.bet);
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(duel.p2), duel.bet);
            }
        }
        activeByPlayer.clear();
        pendingByTarget.clear();
    }
}
