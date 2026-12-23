package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.7.0: Đội Quân Người Canh Giữ Biển Khơi (Sea Guardian Raid).
 * Khi câu trúng Người Canh Giữ Biển Khơi (sea_guardian_sovereign), triệu hồi một đội quân bay & cưỡi ngựa tấn công:
 * - Kỵ Sĩ Đuối Nước (Drowned) cưỡi Phantom bay đến, cầm Đinh Ba ném ra 100% đánh sét xuống người chơi.
 * - Pháp Sư Evoker cưỡi Phantom bay hộ tống thả nanh & Vex.
 * - Kỵ Sĩ Xương (Skeleton) cưỡi Ngựa Xương (SkeletonHorse) mặc full giáp, cầm Cung Sức Mạnh 8 (Power VIII).
 * Phần thưởng dọn sạch: Tiền Vault ($) + Nguyên liệu Boss Drop (KHÔNG cấp Coin).
 */
public final class SeaGuardianRaidManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final NamespacedKey raidMobKey;
    private final NamespacedKey tridentDrownedKey;
    private final NamespacedKey lightningTridentKey;

    private final Map<UUID, ActiveRaid> activeRaids = new ConcurrentHashMap<>();

    private static final class ActiveRaid {
        final UUID ownerId;
        final String ownerName;
        final Set<UUID> commanderIds = ConcurrentHashMap.newKeySet();
        final Set<UUID> allEntityIds = ConcurrentHashMap.newKeySet();
        BukkitTask timeoutTask;
        boolean finished = false;

        ActiveRaid(UUID ownerId, String ownerName) {
            this.ownerId = ownerId;
            this.ownerName = ownerName;
        }
    }

    public SeaGuardianRaidManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.raidMobKey = new NamespacedKey(plugin, "sea_guardian_raid_mob");
        this.tridentDrownedKey = new NamespacedKey(plugin, "sea_guardian_trident_drowned");
        this.lightningTridentKey = new NamespacedKey(plugin, "sea_guardian_lightning_trident");
    }

    public static int resolveBowPowerLevel(int configured) {
        return Math.max(1, Math.min(10, configured));
    }

    public static boolean shouldStrikeLightningOnTridentHit(boolean taggedSeaGuardianTrident) {
        return taggedSeaGuardianTrident;
    }

    public static double computeRaidRewardMoney(double configured) {
        return Math.max(10_000.0, Math.min(2_000_000.0, configured));
    }

    /**
     * Pure helper (unit-testable): chọn ngẫu nhiên 1 cây cần thưởng từ danh sách cần Đội Quân Biển Khơi
     * (ưu tiên tỷ lệ cao cho cần đầu danh sách, cần cuối danh sách là jackpot hiếm).
     */
    public static String rollRaidRewardRodId(List<String> pool, double rollUnit) {
        if (pool == null || pool.isEmpty()) return "storm_sovereign";
        double clamped = Math.max(0.0, Math.min(0.999999, rollUnit));
        int n = pool.size();
        // Trọng số giảm dần (ví dụ 5 cần: 5, 4, 3, 2, 1 -> tổng 15)
        int totalWeight = n * (n + 1) / 2;
        double target = clamped * totalWeight;
        double acc = 0.0;
        for (int i = 0; i < n; i++) {
            acc += (n - i);
            if (target < acc) {
                return pool.get(i);
            }
        }
        return pool.get(n - 1);
    }

    public boolean hasActiveRaid(UUID playerId) {
        return playerId != null && activeRaids.containsKey(playerId);
    }

    public boolean triggerRaid(Player player, Location anchorLoc) {
        if (player == null || !player.isOnline() || anchorLoc == null || anchorLoc.getWorld() == null) return false;
        if (!config.main().getBoolean("sea-guardian-raid.enabled", true)) return false;
        if (activeRaids.containsKey(player.getUniqueId())) return false;

        World w = anchorLoc.getWorld();
        ActiveRaid raid = new ActiveRaid(player.getUniqueId(), player.getName());
        activeRaids.put(player.getUniqueId(), raid);

        int bowPower = resolveBowPowerLevel(config.main().getInt("sea-guardian-raid.skeleton-bow-power", 8));
        Location baseLoc = anchorLoc.clone().add(0, 1.0, 0);

        // 1. 2x Drowned cầm Đinh Ba cưỡi Phantom bay vào tấn công (100% sét khi ném đinh ba)
        for (int i = 0; i < 2; i++) {
            Location flyLoc = offsetAround(baseLoc, 4.0 + i * 2.0, 5.0 + i);
            spawnTridentDrownedRider(w, flyLoc, player, raid);
        }

        // 2. 1x Evoker cưỡi Phantom bay hộ tống
        Location evokerLoc = offsetAround(baseLoc, 5.5, 6.0);
        spawnFlyingEvoker(w, evokerLoc, player, raid);

        // 3. 2x Skeleton cưỡi Ngựa Xương (SkeletonHorse) full giáp, cầm Cung Sức Mạnh 8
        for (int i = 0; i < 2; i++) {
            Location groundLoc = findSafeGroundNear(player.getLocation(), 5.0 + i * 2.0);
            spawnSkeletonHorseman(w, groundLoc, player, raid, bowPower);
        }

        w.playSound(player.getLocation(), Sound.EVENT_RAID_HORN, 1.2f, 0.85f);
        w.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1.0f, 0.8f);
        w.spawnParticle(Particle.ELECTRIC_SPARK, baseLoc.clone().add(0, 2.0, 0), 40, 3.0, 2.0, 3.0, 0.15);

        Bukkit.broadcast(MM.deserialize(config.prefix()
                + "<dark_aqua><bold>🔱 ĐỘI QUÂN NGƯỜI CANH GIỮ BIỂN KHƠI!</bold> <yellow>" + player.getName()
                + " <white>đã đánh thức đội quân bay & kỵ sĩ xương canh giữ biển sâu!"));
        player.sendMessage(MM.deserialize(config.prefix()
                + "<red><bold>⚠ CẢNH BÁO!</bold> <yellow>Kỵ sĩ Đuối Nước (Đinh ba 100% Sét), Evoker bay và Kỵ Sĩ Xương Cung Power "
                + bowPower + " đã xuất hiện! Hãy tiêu diệt hết để nhận kho báu!"));

        long timeoutSec = Math.max(45L, config.main().getLong("sea-guardian-raid.timeout-seconds", 180L));
        raid.timeoutTask = Bukkit.getScheduler().runTaskLater(plugin, () -> expireRaid(raid), timeoutSec * 20L);
        return true;
    }

    private void spawnTridentDrownedRider(World w, Location loc, Player target, ActiveRaid raid) {
        Phantom mount = w.spawn(loc, Phantom.class, ph -> {
            ph.setSize(2);
            ph.setPersistent(false);
            ph.setRemoveWhenFarAway(false);
            ph.setTarget(target);
            tagManaged(ph, raid);
        });
        Drowned drowned = w.spawn(loc, Drowned.class, dr -> {
            dr.setPersistent(false);
            dr.setRemoveWhenFarAway(false);
            dr.setCustomNameVisible(true);
            dr.customName(MM.deserialize("<aqua><bold>🔱 Kỵ Sĩ Đuối Nước Lôi Đinh"));
            setMaxHp(dr, 45.0);
            EntityEquipment eq = dr.getEquipment();
            if (eq != null) {
                ItemStack trident = new ItemStack(Material.TRIDENT);
                trident.addUnsafeEnchantment(Enchantment.CHANNELING, 1);
                trident.addUnsafeEnchantment(Enchantment.IMPALING, 3);
                eq.setItemInMainHand(trident);
                eq.setItemInMainHandDropChance(0f);
                eq.setHelmet(new ItemStack(Material.TURTLE_HELMET));
                eq.setHelmetDropChance(0f);
                eq.setChestplate(new ItemStack(Material.DIAMOND_CHESTPLATE));
                eq.setChestplateDropChance(0f);
            }
            dr.getPersistentDataContainer().set(tridentDrownedKey, PersistentDataType.BYTE, (byte) 1);
            dr.setTarget(target);
            tagManaged(dr, raid);
        });
        mount.addPassenger(drowned);
        raid.commanderIds.add(drowned.getUniqueId());
    }

    private void spawnFlyingEvoker(World w, Location loc, Player target, ActiveRaid raid) {
        Phantom mount = w.spawn(loc, Phantom.class, ph -> {
            ph.setSize(3);
            ph.setPersistent(false);
            ph.setRemoveWhenFarAway(false);
            ph.setTarget(target);
            tagManaged(ph, raid);
        });
        Evoker evoker = w.spawn(loc, Evoker.class, ev -> {
            ev.setPersistent(false);
            ev.setRemoveWhenFarAway(false);
            ev.setCustomNameVisible(true);
            ev.customName(MM.deserialize("<dark_purple><bold>⚡ Pháp Sư Hải Tặc Biển Khơi"));
            setMaxHp(ev, 50.0);
            ev.setTarget(target);
            tagManaged(ev, raid);
        });
        mount.addPassenger(evoker);
        raid.commanderIds.add(evoker.getUniqueId());
    }

    private void spawnSkeletonHorseman(World w, Location loc, Player target, ActiveRaid raid, int bowPower) {
        SkeletonHorse horse = w.spawn(loc, SkeletonHorse.class, sh -> {
            sh.setTamed(true);
            sh.setPersistent(false);
            sh.setRemoveWhenFarAway(false);
            setMaxHp(sh, 40.0);
            tagManaged(sh, raid);
        });
        Skeleton sk = w.spawn(loc, Skeleton.class, s -> {
            s.setPersistent(false);
            s.setRemoveWhenFarAway(false);
            s.setCustomNameVisible(true);
            s.customName(MM.deserialize("<gold><bold>🏹 Kỵ Sĩ Xương Hải Thần (Power " + bowPower + ")"));
            setMaxHp(s, 55.0);
            EntityEquipment eq = s.getEquipment();
            if (eq != null) {
                ItemStack bow = new ItemStack(Material.BOW);
                bow.addUnsafeEnchantment(Enchantment.POWER, bowPower);
                bow.addUnsafeEnchantment(Enchantment.PUNCH, 1);
                eq.setItemInMainHand(bow);
                eq.setItemInMainHandDropChance(0f);

                eq.setHelmet(new ItemStack(Material.DIAMOND_HELMET));
                eq.setChestplate(new ItemStack(Material.NETHERITE_CHESTPLATE));
                eq.setLeggings(new ItemStack(Material.DIAMOND_LEGGINGS));
                eq.setBoots(new ItemStack(Material.DIAMOND_BOOTS));
                eq.setHelmetDropChance(0f);
                eq.setChestplateDropChance(0f);
                eq.setLeggingsDropChance(0f);
                eq.setBootsDropChance(0f);
            }
            s.setTarget(target);
            tagManaged(s, raid);
        });
        horse.addPassenger(sk);
        raid.commanderIds.add(sk.getUniqueId());
    }

    private void tagManaged(Entity e, ActiveRaid raid) {
        e.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
        e.getPersistentDataContainer().set(raidMobKey, PersistentDataType.STRING, raid.ownerId.toString());
        raid.allEntityIds.add(e.getUniqueId());
    }

    private static void setMaxHp(LivingEntity le, double hp) {
        var attr = le.getAttribute(Attribute.MAX_HEALTH);
        if (attr != null) attr.setBaseValue(hp);
        le.setHealth(hp);
    }

    private static Location offsetAround(Location center, double radius, double dy) {
        double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2.0);
        return center.clone().add(Math.cos(angle) * radius, dy, Math.sin(angle) * radius);
    }

    private static Location findSafeGroundNear(Location center, double radius) {
        World w = center.getWorld();
        if (w == null) return center.clone();
        double angle = ThreadLocalRandom.current().nextDouble(0, Math.PI * 2.0);
        int x = (int) Math.round(center.getX() + Math.cos(angle) * radius);
        int z = (int) Math.round(center.getZ() + Math.sin(angle) * radius);
        int y = Math.max(w.getMinHeight() + 1, w.getHighestBlockYAt(x, z) + 1);
        if (Math.abs(y - center.getBlockY()) > 12) {
            return center.clone().add(Math.cos(angle) * 3.0, 0.5, Math.sin(angle) * 3.0);
        }
        return new Location(w, x + 0.5, y, z + 0.5);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof Trident trident)) return;
        if (trident.getShooter() instanceof Drowned drowned
                && drowned.getPersistentDataContainer().has(tridentDrownedKey, PersistentDataType.BYTE)) {
            trident.getPersistentDataContainer().set(lightningTridentKey, PersistentDataType.BYTE, (byte) 1);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onProjectileHit(ProjectileHitEvent event) {
        if (!(event.getEntity() instanceof Trident trident)) return;
        boolean tagged = trident.getPersistentDataContainer().has(lightningTridentKey, PersistentDataType.BYTE);
        if (!shouldStrikeLightningOnTridentHit(tagged)) return;

        Location hitLoc = event.getHitEntity() != null ? event.getHitEntity().getLocation() : trident.getLocation();
        World w = hitLoc.getWorld();
        if (w == null) return;

        // 100% sét đánh xuống vị trí trúng (không đốt cháy block/vật phẩm rơi trên đất)
        w.strikeLightningEffect(hitLoc);
        w.spawnParticle(Particle.ELECTRIC_SPARK, hitLoc.clone().add(0, 1.0, 0), 25, 0.8, 1.0, 0.8, 0.15);
        double lightningDmg = Math.max(2.0, config.main().getDouble("sea-guardian-raid.lightning-damage", 6.0));
        if (event.getHitEntity() instanceof Player hitPlayer && !hitPlayer.isDead()
                && hitPlayer.getGameMode() != GameMode.CREATIVE && hitPlayer.getGameMode() != GameMode.SPECTATOR) {
            hitPlayer.damage(lightningDmg);
            hitPlayer.sendActionBar(MM.deserialize("<aqua><bold>⚡ BỊ SÉT ĐINH BA ĐÁNH TRÚNG! <red>-" + String.format("%.1f", lightningDmg) + " HP"));
        } else {
            for (Entity near : w.getNearbyEntities(hitLoc, 3.5, 3.5, 3.5)) {
                if (near instanceof Player p && !p.isDead()
                        && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) {
                    p.damage(lightningDmg * 0.75);
                    p.sendActionBar(MM.deserialize("<aqua><bold>⚡ SÉT ĐINH BA LAN TRÚNG!"));
                }
            }
        }
        trident.remove();
    }

    @EventHandler
    public void onRaidMobDeath(EntityDeathEvent event) {
        LivingEntity le = event.getEntity();
        String ownerStr = le.getPersistentDataContainer().get(raidMobKey, PersistentDataType.STRING);
        if (ownerStr == null) return;
        event.getDrops().clear();
        event.setDroppedExp(12);

        UUID ownerId;
        try {
            ownerId = UUID.fromString(ownerStr);
        } catch (IllegalArgumentException ex) {
            return;
        }
        ActiveRaid raid = activeRaids.get(ownerId);
        if (raid == null || raid.finished) return;

        raid.commanderIds.remove(le.getUniqueId());
        raid.allEntityIds.remove(le.getUniqueId());
        if (raid.commanderIds.isEmpty()) {
            completeRaidVictory(raid);
        }
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        for (Entity e : event.getEntities()) {
            if (e.getPersistentDataContainer().has(raidMobKey, PersistentDataType.STRING)) {
                e.remove();
            }
        }
    }

    private void completeRaidVictory(ActiveRaid raid) {
        if (raid.finished) return;
        raid.finished = true;
        activeRaids.remove(raid.ownerId);
        if (raid.timeoutTask != null) raid.timeoutTask.cancel();
        cleanupRaidEntities(raid);

        double rewardMoney = computeRaidRewardMoney(config.main().getDouble("sea-guardian-raid.reward-money", 150_000.0));
        Player owner = Bukkit.getPlayer(raid.ownerId);
        if (plugin.economy() != null) {
            plugin.economy().depositPlayer(Bukkit.getOfflinePlayer(raid.ownerId), rewardMoney);
        }
        String awardedRodLabel = null;
        if (owner != null && owner.isOnline() && plugin.baitAndDropManager() != null) {
            ItemStack pearls = plugin.baitAndDropManager().createDropItem(BaitAndDropManager.DropMaterial.OCEAN_PEARL, 2);
            ItemStack fin = plugin.baitAndDropManager().createDropItem(BaitAndDropManager.DropMaterial.ANCIENT_FIN, 1);
            owner.getInventory().addItem(pearls, fin).values()
                    .forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));

            if (config.main().getBoolean("sea-guardian-raid.reward-rod-enabled", true)
                    && ThreadLocalRandom.current().nextDouble() < config.main().getDouble("sea-guardian-raid.reward-rod-chance", 1.0)
                    && plugin.rodManager() != null) {
                List<String> pool = config.main().getStringList("sea-guardian-raid.reward-rod-pool");
                String pickedId = rollRaidRewardRodId(pool, ThreadLocalRandom.current().nextDouble());
                var rewardRod = plugin.rodManager().getById(pickedId);
                if (rewardRod == null) rewardRod = plugin.rodManager().getById("storm_sovereign");
                if (rewardRod != null) {
                    ItemStack rodItem = plugin.rodManager().createRodItem(rewardRod);
                    owner.getInventory().addItem(rodItem).values()
                            .forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
                    awardedRodLabel = rewardRod.displayName();
                }
            }

            owner.playSound(owner.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.1f);
            String rodSuffix = awardedRodLabel != null ? " <white>+ " + awardedRodLabel : "";
            owner.sendMessage(MM.deserialize(config.prefix()
                    + "<green><bold>🏆 ĐÁNH BẠI ĐỘI QUÂN BIỂN KHƠI!</bold> <white>Nhận thưởng <gold>+"
                    + FishManager.formatNumber(rewardMoney) + "$ <white>+ <aqua>2x Ngọc Trai Đại Dương <white>+ <aqua>1x Vây Cổ Đại"
                    + rodSuffix + "<white>!"));
        }
        String bcRod = awardedRodLabel != null ? " <white>và nhận được " + awardedRodLabel + "<white>!" : "!";
        Bukkit.broadcast(MM.deserialize(config.prefix()
                + "<gold><bold>🏆 CHIẾN THẮNG!</bold> <yellow>" + raid.ownerName
                + " <white>đã quét sạch Đội Quân Người Canh Giữ Biển Khơi" + bcRod));
    }

    private void expireRaid(ActiveRaid raid) {
        if (raid.finished) return;
        raid.finished = true;
        activeRaids.remove(raid.ownerId);
        cleanupRaidEntities(raid);
        Player owner = Bukkit.getPlayer(raid.ownerId);
        if (owner != null && owner.isOnline()) {
            owner.sendMessage(MM.deserialize(config.prefix()
                    + "<gray>Đội Quân Người Canh Giữ Biển Khơi đã rút lui xuống đáy đại dương."));
        }
    }

    private void cleanupRaidEntities(ActiveRaid raid) {
        for (UUID id : raid.allEntityIds) {
            Entity e = Bukkit.getEntity(id);
            if (e != null && e.isValid()) e.remove();
        }
        raid.allEntityIds.clear();
        raid.commanderIds.clear();
    }

    public void shutdown() {
        for (ActiveRaid raid : new ArrayList<>(activeRaids.values())) {
            raid.finished = true;
            if (raid.timeoutTask != null) raid.timeoutTask.cancel();
            cleanupRaidEntities(raid);
        }
        activeRaids.clear();
    }
}
