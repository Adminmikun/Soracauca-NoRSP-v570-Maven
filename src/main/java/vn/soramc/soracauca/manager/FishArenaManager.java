package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishMutation;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.6.0: Đấu Trường Chọi Cá 1v1 (/ca choida <player>) & Đặt Cược Cổ Vũ (/ca cuoc <player> <tiền>).
 * Hai con cá khủng (dựa theo kg, SizeTier, đột biến) được triệu hồi thật trên sân lao vào húc nhau
 * cho tới khi 1 bên chiến thắng; khán giả đặt cược bằng tiền Vault ($) có thuế 5%.
 */
public final class FishArenaManager implements org.bukkit.event.Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private record PendingChallenge(UUID p1, UUID p2, CaughtFish fish1, Location arenaLoc, long expiresAtMs) {}

    private static final class ActiveMatch {
        final UUID p1;
        final UUID p2;
        final String name1;
        final String name2;
        final CaughtFish fish1;
        final CaughtFish fish2;
        final Location center;
        final Map<UUID, Double> betsOn1 = new ConcurrentHashMap<>();
        final Map<UUID, Double> betsOn2 = new ConcurrentHashMap<>();
        boolean bettingOpen = true;
        int hp1;
        int hp2;
        int maxHp1;
        int maxHp2;
        double atk1;
        double atk2;
        LivingEntity mob1;
        LivingEntity mob2;
        BukkitTask task;

        ActiveMatch(UUID p1, String name1, CaughtFish fish1, UUID p2, String name2, CaughtFish fish2, Location center) {
            this.p1 = p1;
            this.name1 = name1;
            this.fish1 = fish1;
            this.p2 = p2;
            this.name2 = name2;
            this.fish2 = fish2;
            this.center = center;
            double pow1 = computeFishPower(fish1);
            double pow2 = computeFishPower(fish2);
            this.maxHp1 = (int) Math.round(100 + pow1 * 2.5);
            this.maxHp2 = (int) Math.round(100 + pow2 * 2.5);
            this.hp1 = maxHp1;
            this.hp2 = maxHp2;
            this.atk1 = 12.0 + pow1 * 0.45;
            this.atk2 = 12.0 + pow2 * 0.45;
        }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final FishManager fishManager;

    private final Map<UUID, PendingChallenge> pendingByTarget = new ConcurrentHashMap<>();
    private volatile ActiveMatch activeMatch;

    public FishArenaManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.fishManager = fishManager;
    }

    public static double computeFishPower(CaughtFish fish) {
        if (fish == null) return 10.0;
        double safeKg = Double.isFinite(fish.weightKg()) ? Math.max(1.0, fish.weightKg()) : 1.0;
        double weightScore = Math.log10(safeKg + 1.0) * 28.0;
        double tierBonus = fish.sizeTier().ordinal() * 14.0;
        double mutBonus = fish.mutation() != null && fish.mutation() != FishMutation.NONE ? 25.0 : 0.0;
        double starBonus = fish.netherStar() ? 35.0 : 0.0;
        return Math.max(10.0, weightScore + tierBonus + mutBonus + starBonus);
    }

    public void inviteArena(Player challenger, Player target) {
        if (!config.main().getBoolean("fish-arena.enabled", true)) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Đấu trường chọi cá đang tạm đóng!"));
            return;
        }
        if (activeMatch != null) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Đang có một trận chọi cá diễn ra! Chờ trận hiện tại kết thúc."));
            return;
        }
        if (challenger.getUniqueId().equals(target.getUniqueId())) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Không thể tự chọi cá với chính mình!"));
            return;
        }
        CaughtFish f1 = fishManager.parseFish(challenger.getInventory().getItemInMainHand());
        if (f1 == null || f1.cooked()) {
            challenger.sendMessage(MM.deserialize(config.prefix() + "<red>Hãy cầm một con cá sống trên tay chính để mang ra chọi!"));
            return;
        }
        pendingByTarget.put(target.getUniqueId(), new PendingChallenge(
                challenger.getUniqueId(), target.getUniqueId(), f1, challenger.getLocation().clone(),
                System.currentTimeMillis() + 60_000L));
        challenger.sendMessage(MM.deserialize(config.prefix() + "<green>Đã mời <yellow>" + target.getName()
                + " <green>chọi cá bằng <aqua>" + FishManager.plainTextOnly(f1.effectiveName())
                + " <gray>(" + FishManager.formatNumber(f1.weightKg()) + " kg)!"));
        target.sendMessage(MM.deserialize(config.prefix() + "<gold><bold>🐟 LỜI MỜI CHỌI CÁ!</bold> <yellow>"
                + challenger.getName() + " <white>dùng <aqua>" + FishManager.plainTextOnly(f1.effectiveName())
                + " (" + FishManager.formatNumber(f1.weightKg()) + " kg) <white>thách đấu! Cầm cá trên tay và gõ <green>/ca choida accept<white>."));
    }

    public void acceptArena(Player target) {
        if (activeMatch != null) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Đang có trận chọi cá khác diễn ra!"));
            return;
        }
        PendingChallenge ch = pendingByTarget.remove(target.getUniqueId());
        if (ch == null || System.currentTimeMillis() > ch.expiresAtMs()) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Không có lời mời chọi cá nào còn hiệu lực!"));
            return;
        }
        Player challenger = Bukkit.getPlayer(ch.p1());
        if (challenger == null || !challenger.isOnline()) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Người thách đấu đã thoát game!"));
            return;
        }
        CaughtFish f1Now = fishManager.parseFish(challenger.getInventory().getItemInMainHand());
        if (f1Now == null || f1Now.cooked() || !f1Now.speciesId().equals(ch.fish1().speciesId())) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Người thách đấu không còn cầm con cá ban đầu nên kèo đã hủy!"));
            return;
        }
        CaughtFish f2 = fishManager.parseFish(target.getInventory().getItemInMainHand());
        if (f2 == null || f2.cooked()) {
            target.sendMessage(MM.deserialize(config.prefix() + "<red>Hãy cầm con cá sống của bạn trên tay chính để nhận kèo!"));
            return;
        }

        Location center = challenger.getLocation().clone();
        ActiveMatch match = new ActiveMatch(challenger.getUniqueId(), challenger.getName(), ch.fish1(),
                target.getUniqueId(), target.getName(), f2, center);
        this.activeMatch = match;

        int betSec = Math.max(10, config.main().getInt("fish-arena.bet-window-seconds", 20));
        Bukkit.broadcast(MM.deserialize(config.prefix()
                + "<gold><bold>🏟 ĐẤU TRƯỜNG CHỌI CÁ MỞ CỬA!</bold> <yellow>" + match.name1
                + " <gray>(" + FishManager.plainTextOnly(f1Name(match)) + " - " + FishManager.formatNumber(match.fish1.weightKg()) + "kg) <red>VS <yellow>"
                + match.name2 + " <gray>(" + FishManager.plainTextOnly(f2Name(match)) + " - " + FishManager.formatNumber(match.fish2.weightKg())
                + "kg)! Đặt cược cổ vũ trong <aqua>" + betSec + "s <gray>bằng <green>/ca cuoc <tên> <tiền>"));

        spawnFighters(match);
        match.task = Bukkit.getScheduler().runTaskLater(plugin, () -> startCombatLoop(match), betSec * 20L);
    }

    public void placeBet(Player bettor, String fighterName, double amount) {
        ActiveMatch match = this.activeMatch;
        if (match == null || !match.bettingOpen) {
            bettor.sendMessage(MM.deserialize(config.prefix() + "<red>Hiện không có trận chọi cá nào đang mở cửa đặt cược!"));
            return;
        }
        double minB = config.main().getDouble("fish-arena.min-bet", 1000.0);
        double maxB = config.main().getDouble("fish-arena.max-bet", 2000000.0);
        if (!Double.isFinite(amount) || amount < minB || amount > maxB) {
            bettor.sendMessage(MM.deserialize(config.prefix() + "<red>Số tiền cược phải từ <gold>"
                    + FishManager.formatNumber(minB) + "$ – " + FishManager.formatNumber(maxB) + "$<red>!"));
            return;
        }
        if (bettor.getUniqueId().equals(match.p1) || bettor.getUniqueId().equals(match.p2)) {
            bettor.sendMessage(MM.deserialize(config.prefix() + "<red>Hai đấu thủ không được tự đặt cược vào trận của chính mình!"));
            return;
        }
        boolean on1 = fighterName.equalsIgnoreCase(match.name1);
        boolean on2 = fighterName.equalsIgnoreCase(match.name2);
        if (!on1 && !on2) {
            bettor.sendMessage(MM.deserialize(config.prefix() + "<red>Hãy chọn đúng tên đấu thủ: <yellow>"
                    + match.name1 + " <red>hoặc <yellow>" + match.name2));
            return;
        }
        if (plugin.economy() == null || !plugin.economy().has(bettor, amount)) {
            bettor.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không đủ tiền cược!"));
            return;
        }
        var resp = plugin.economy().withdrawPlayer(bettor, amount);
        if (resp == null || !resp.transactionSuccess()) return;

        if (on1) match.betsOn1.merge(bettor.getUniqueId(), amount, Double::sum);
        else match.betsOn2.merge(bettor.getUniqueId(), amount, Double::sum);

        bettor.sendMessage(MM.deserialize(config.prefix() + "<green>Đã đặt cược <gold>" + FishManager.formatNumber(amount)
                + "$ <green>cho cá của <yellow>" + (on1 ? match.name1 : match.name2) + "<green>!"));
    }

    private void spawnFighters(ActiveMatch match) {
        World w = match.center.getWorld();
        if (w == null) return;
        Location loc1 = match.center.clone().add(-2.2, 0.3, 0);
        Location loc2 = match.center.clone().add(2.2, 0.3, 0);
        match.mob1 = spawnFishGladiator(w, loc1, match.name1, match.fish1, match.hp1, match.maxHp1);
        match.mob2 = spawnFishGladiator(w, loc2, match.name2, match.fish2, match.hp2, match.maxHp2);
    }

    private LivingEntity spawnFishGladiator(World w, Location loc, String owner, CaughtFish fish, int hp, int maxHp) {
        EntityType type = EntityType.PUFFERFISH;
        var sp = fishManager.getSpecies(fish.speciesId());
        if (sp != null && sp.entityType() != null && sp.entityType().isAlive()) {
            type = sp.entityType();
        }
        Entity spawned = w.spawnEntity(loc, type);
        LivingEntity le;
        if (spawned instanceof LivingEntity living) {
            le = living;
        } else {
            spawned.remove();
            le = w.spawn(loc, PufferFish.class);
        }
        le.setAI(false);
        le.setInvulnerable(true);
        le.setPersistent(false);
        le.setCustomNameVisible(true);
        le.customName(MM.deserialize("<yellow>" + owner + " <gray>| <red>❤ " + hp + "/" + maxHp));
        var scaleAttr = le.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) scaleAttr.setBaseValue(Math.min(2.6, Math.max(1.0, fish.scale() * 0.45)));
        le.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
        return le;
    }

    private void startCombatLoop(ActiveMatch match) {
        if (this.activeMatch != match) return;
        match.bettingOpen = false;
        World w = match.center.getWorld();
        if (w != null) w.playSound(match.center, Sound.EVENT_RAID_HORN, 1.0f, 1.1f);

        match.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (this.activeMatch != match) {
                if (match.task != null) match.task.cancel();
                return;
            }
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            int dmg1 = Math.max(8, (int) Math.round(match.atk1 * rng.nextDouble(0.75, 1.35)));
            int dmg2 = Math.max(8, (int) Math.round(match.atk2 * rng.nextDouble(0.75, 1.35)));
            match.hp2 = Math.max(0, match.hp2 - dmg1);
            if (match.hp2 > 0) {
                match.hp1 = Math.max(0, match.hp1 - dmg2);
            }

            animateClash(match, dmg1, match.hp2 > 0 ? dmg2 : 0);

            if (match.hp1 <= 0 || match.hp2 <= 0) {
                if (match.task != null) match.task.cancel();
                boolean p1Won = match.hp2 <= 0;
                finishMatch(match, p1Won);
            }
        }, 15L, 18L);
    }

    public static String formatHitNameTag(String owner, int hp, int maxHp, int lastDamage) {
        String base = "<yellow>" + owner + " <gray>| <red>❤ " + hp + "/" + maxHp;
        return lastDamage > 0 ? base + " <dark_red><bold>(-" + lastDamage + "!)</bold>" : base;
    }

    private void animateClash(ActiveMatch match, int dmgToMob2, int dmgToMob1) {
        if (match.mob1 != null && match.mob1.isValid() && match.mob2 != null && match.mob2.isValid()) {
            World w = match.mob1.getWorld();
            Location loc1 = match.mob1.getLocation();
            Location loc2 = match.mob2.getLocation();
            Location mid = loc1.toVector().midpoint(loc2.toVector()).toLocation(w);

            // Hiệu ứng va chạm giữa sân
            w.spawnParticle(Particle.SPLASH, mid.clone().add(0, 0.5, 0), 18, 0.5, 0.4, 0.5, 0.1);
            w.playSound(mid, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.9f, 1.1f);

            // Animation dính đòn thật trên cá 2 (bị cá 1 húc)
            if (dmgToMob2 > 0) {
                playHitFeedback(match.mob2, loc1, dmgToMob2, match.name2, match.hp2, match.maxHp2);
            } else {
                match.mob2.customName(MM.deserialize(formatHitNameTag(match.name2, match.hp2, match.maxHp2, 0)));
            }

            // Animation dính đòn thật trên cá 1 (bị cá 2 phản đòn)
            if (dmgToMob1 > 0) {
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (this.activeMatch == match && match.mob1 != null && match.mob1.isValid()) {
                        playHitFeedback(match.mob1, loc2, dmgToMob1, match.name1, match.hp1, match.maxHp1);
                    }
                }, 4L);
            } else {
                match.mob1.customName(MM.deserialize(formatHitNameTag(match.name1, match.hp1, match.maxHp1, 0)));
            }
        }
    }

    private void playHitFeedback(LivingEntity victim, Location attackerLoc, int damage, String owner, int hp, int maxHp) {
        World w = victim.getWorld();
        Location vLoc = victim.getLocation();
        // Nháy đỏ dính đòn chuẩn EntityEffect.HURT + hạt tim vỡ DAMAGE_INDICATOR + SWEEP_ATTACK + CRIT
        victim.playHurtAnimation(0.0f);
        w.spawnParticle(Particle.DAMAGE_INDICATOR, vLoc.clone().add(0, 0.9, 0), Math.min(12, Math.max(3, damage / 4)), 0.35, 0.3, 0.35, 0.1);
        w.spawnParticle(Particle.SWEEP_ATTACK, vLoc.clone().add(0, 0.6, 0), 2, 0.2, 0.1, 0.2, 0.0);
        w.spawnParticle(Particle.CRIT, vLoc.clone().add(0, 0.7, 0), 14, 0.4, 0.3, 0.4, 0.12);
        w.playSound(vLoc, Sound.ENTITY_PLAYER_HURT, 0.95f, 1.05f);
        w.playSound(vLoc, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.85f, 1.15f);

        // Giật lùi theo hướng đòn đánh
        Vector kb = vLoc.toVector().subtract(attackerLoc.toVector()).setY(0);
        if (kb.lengthSquared() < 0.01) kb = new Vector(1, 0, 0);
        kb.normalize().multiply(0.32).setY(0.24);
        victim.setVelocity(kb);

        // Nháy số sát thương (-XX!) trên đầu cá rồi trả về thanh máu chuẩn
        victim.customName(MM.deserialize(formatHitNameTag(owner, hp, maxHp, damage)));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (victim.isValid()) {
                victim.customName(MM.deserialize(formatHitNameTag(owner, hp, maxHp, 0)));
            }
        }, 10L);
    }

    private void finishMatch(ActiveMatch match, boolean p1Won) {
        cleanupEntities(match);
        this.activeMatch = null;

        String winnerName = p1Won ? match.name1 : match.name2;
        Map<UUID, Double> winBets = p1Won ? match.betsOn1 : match.betsOn2;
        Map<UUID, Double> loseBets = p1Won ? match.betsOn2 : match.betsOn1;

        double totalWinPool = winBets.values().stream().mapToDouble(Double::doubleValue).sum();
        double totalLosePool = loseBets.values().stream().mapToDouble(Double::doubleValue).sum();
        double tax = Math.max(0.0, Math.min(0.5, config.main().getDouble("fish-arena.tax-rate", 0.05)));

        if (plugin.economy() != null && totalWinPool > 0.0) {
            double distributable = (totalWinPool + totalLosePool) * (1.0 - tax);
            for (Map.Entry<UUID, Double> e : winBets.entrySet()) {
                double share = Math.round(distributable * (e.getValue() / totalWinPool));
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(e.getKey()), share);
                Player p = Bukkit.getPlayer(e.getKey());
                if (p != null) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<green>🎉 Bạn đoán trúng kèo chọi cá! Nhận thưởng <gold>+"
                            + FishManager.formatNumber(share) + "$<green>!"));
                }
            }
        } else if (plugin.economy() != null && totalLosePool > 0.0) {
            // Không ai đặt cho phe thắng -> hoàn tiền cho phe thua để công bằng
            for (Map.Entry<UUID, Double> e : loseBets.entrySet()) {
                plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(e.getKey()), e.getValue());
            }
        }

        Bukkit.broadcast(MM.deserialize(config.prefix() + "<gold><bold>🏆 KẾT QUẢ CHỌI CÁ:</bold> Cá của <green>"
                + winnerName + " <yellow>đã hạ gục đối thủ trên đấu trường!"));
    }

    private void cleanupEntities(ActiveMatch match) {
        if (match.mob1 != null && match.mob1.isValid()) match.mob1.remove();
        if (match.mob2 != null && match.mob2.isValid()) match.mob2.remove();
    }

    private static String f1Name(ActiveMatch m) { return m.fish1.effectiveName(); }
    private static String f2Name(ActiveMatch m) { return m.fish2.effectiveName(); }

    @org.bukkit.event.EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent event) {
        UUID u = event.getPlayer().getUniqueId();
        pendingByTarget.remove(u);
        pendingByTarget.entrySet().removeIf(e -> e.getValue().p1().equals(u));
    }

    public void shutdown() {
        ActiveMatch match = this.activeMatch;
        this.activeMatch = null;
        if (match != null) {
            if (match.task != null) match.task.cancel();
            cleanupEntities(match);
            if (plugin.economy() != null) {
                match.betsOn1.forEach((u, v) -> plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(u), v));
                match.betsOn2.forEach((u, v) -> plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(u), v));
            }
        }
        pendingByTarget.clear();
    }
}
