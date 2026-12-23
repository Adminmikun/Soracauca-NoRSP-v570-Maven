package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.RodTier;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.6.0: Câu Trúng "Đồ Dị" Gây Drama (Mystery & Chaos Catches).
 * 1. Thủy Lôi (SEA_MINE): Đếm ngược 3 giây rồi nổ hất tung mọi người xung quanh (không phá block, Vulcan-safe).
 * 2. Mạch Nước Phun Cá (FISH_FOUNTAIN): Phun cột nước hất 6–8 con cá sống văng lên bờ cho ai chạy nhanh nhặt.
 * 3. Hải Tặc Ma Đánh Úp (GHOST_PIRATE): Trồi lên đòi cướp giỏ cá, đánh bại nó để giữ cá + nhận thêm tiền $.
 */
public final class ChaosCatchManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    public enum ChaosType { SEA_MINE, FISH_FOUNTAIN, GHOST_PIRATE }

    private record PirateStolenFish(UUID ownerUuid, ItemStack fishItem, long expireAtMs) {}

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final FishManager fishManager;

    private final Map<UUID, PirateStolenFish> activePirates = new ConcurrentHashMap<>();
    private final Set<BukkitTask> activeTasks = ConcurrentHashMap.newKeySet();
    private final Map<UUID, BukkitTask> pirateTimeoutTasks = new ConcurrentHashMap<>();
    private final Set<UUID> activeMineMarkers = ConcurrentHashMap.newKeySet();

    public ChaosCatchManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.fishManager = fishManager;
    }

    /**
     * Trả về true nếu sự kiện Đồ Dị được kích hoạt và đã xử lý thay thế cú câu thường.
     */
    public boolean tryTriggerChaos(Player player, Location hookLoc, RodTier rod, CaughtFish originalFish) {
        if (!config.main().getBoolean("chaos-catches.enabled", true)) return false;
        if (player == null || hookLoc == null || hookLoc.getWorld() == null) return false;
        if (hookLoc.getWorld().getEnvironment() != World.Environment.NORMAL) return false;
        if (originalFish != null && (originalFish.netherStar() || originalFish.weightKg() >= 200.0)) return false;

        double chance = Math.max(0.0, Math.min(0.5, config.main().getDouble("chaos-catches.chance", 0.08)));
        if (ThreadLocalRandom.current().nextDouble() >= chance) return false;

        ChaosType[] types = ChaosType.values();
        ChaosType picked = types[ThreadLocalRandom.current().nextInt(types.length)];
        switch (picked) {
            case SEA_MINE -> spawnSeaMine(player, hookLoc);
            case FISH_FOUNTAIN -> spawnFishFountain(player, hookLoc, rod);
            case GHOST_PIRATE -> spawnGhostPirate(player, hookLoc, originalFish);
        }
        return true;
    }

    public void spawnSeaMine(Player trigger, Location hookLoc) {
        World world = hookLoc.getWorld();
        if (world == null) return;
        Vector flatDir = trigger.getLocation().getDirection().setY(0);
        if (flatDir.lengthSquared() < 1e-4) flatDir = new Vector(1.0, 0.0, 0.0);
        else flatDir.normalize();
        Location mineLoc = trigger.getLocation().clone().add(flatDir.multiply(1.4));
        mineLoc.setY(trigger.getLocation().getY() + 0.4);

        ArmorStand marker = world.spawn(mineLoc, ArmorStand.class, as -> {
            as.setInvisible(true);
            as.setMarker(true);
            as.setGravity(false);
            as.setCustomNameVisible(true);
            as.customName(MM.deserialize("<dark_red><bold>💣 THỦY LÔI! (3s)"));
            as.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
            as.getEquipment().setHelmet(new ItemStack(Material.TNT));
        });

        activeMineMarkers.add(marker.getUniqueId());
        trigger.sendMessage(MM.deserialize(config.prefix()
                + "<red><bold>💣 ÔI THÔI! Bạn vừa kéo trúng THỦY LÔI!</bold> <yellow>Chạy ngay trước khi nó nổ sau 3 giây!"));
        world.playSound(mineLoc, Sound.ENTITY_TNT_PRIMED, 1.2f, 0.9f);

        final int[] sec = {3};
        BukkitTask[] holder = new BukkitTask[1];
        holder[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!marker.isValid()) {
                if (holder[0] != null) { holder[0].cancel(); activeTasks.remove(holder[0]); }
                return;
            }
            if (sec[0] > 0) {
                marker.customName(MM.deserialize("<dark_red><bold>💣 THỦY LÔI! (" + sec[0] + "s)"));
                world.spawnParticle(Particle.SMOKE, mineLoc.clone().add(0, 1.0, 0), 10, 0.25, 0.25, 0.25, 0.02);
                world.spawnParticle(Particle.FLAME, mineLoc.clone().add(0, 1.0, 0), 5, 0.2, 0.2, 0.2, 0.02);
                world.playSound(mineLoc, Sound.BLOCK_NOTE_BLOCK_PLING, 1.0f, 0.7f + (3 - sec[0]) * 0.25f);
                sec[0]--;
                return;
            }
            activeMineMarkers.remove(marker.getUniqueId());
            marker.remove();
            if (holder[0] != null) { holder[0].cancel(); activeTasks.remove(holder[0]); }

            // Nổ không phá block, chỉ hất tung người chơi đứng gần (Vulcan-safe <= 1.15)
            world.spawnParticle(Particle.EXPLOSION_EMITTER, mineLoc, 1);
            world.spawnParticle(Particle.SPLASH, mineLoc, 45, 2.0, 1.2, 2.0, 0.2);
            world.playSound(mineLoc, Sound.ENTITY_GENERIC_EXPLODE, 1.3f, 0.85f);

            double kb = Math.min(1.15, Math.max(0.4, config.main().getDouble("chaos-catches.sea-mine-knockback", 1.05)));
            for (Entity ent : world.getNearbyEntities(mineLoc, 5.5, 5.5, 5.5)) {
                if (!(ent instanceof Player near)) continue;
                if (plugin.sessionManager() != null && plugin.sessionManager().hasActiveSession(near.getUniqueId())) continue;
                {
                    Vector dir = near.getLocation().toVector().subtract(mineLoc.toVector()).setY(0);
                    if (dir.lengthSquared() < 0.01) dir = new Vector(0.2, 0.0, 0.2);
                    dir.normalize().multiply(kb * 0.85).setY(Math.min(0.85, kb * 0.65));
                    near.setVelocity(dir);
                    near.sendActionBar(MM.deserialize("<red><bold>💥 BÙM! Thủy lôi đã hất tung bạn lên không trung!"));
                }
            }
        }, 0L, 20L);
        activeTasks.add(holder[0]);
    }

    public void spawnFishFountain(Player trigger, Location hookLoc, RodTier rod) {
        World world = hookLoc.getWorld();
        if (world == null) return;
        int minF = Math.max(3, config.main().getInt("chaos-catches.fountain-min-fish", 6));
        int maxF = Math.max(minF, config.main().getInt("chaos-catches.fountain-max-fish", 8));
        int count = ThreadLocalRandom.current().nextInt(minF, maxF + 1);

        trigger.sendMessage(MM.deserialize(config.prefix()
                + "<aqua><bold>🌊 MẠCH NƯỚC PHUN CÁ!</bold> <yellow>" + count
                + " con cá sống đang văng tung tóe lên bờ — nhanh tay chạy ra nhặt!"));
        world.playSound(hookLoc, Sound.ENTITY_PLAYER_SPLASH_HIGH_SPEED, 1.2f, 1.1f);
        world.spawnParticle(Particle.SPLASH, hookLoc.clone().add(0, 0.5, 0), 60, 0.8, 1.5, 0.8, 0.2);
        world.spawnParticle(Particle.CLOUD, hookLoc.clone().add(0, 0.8, 0), 20, 0.6, 1.0, 0.6, 0.05);

        Vector toPlayer = trigger.getLocation().toVector().subtract(hookLoc.toVector());
        if (toPlayer.lengthSquared() > 0.05) toPlayer.normalize();
        else toPlayer = new Vector(0, 0.3, 0);

        for (int i = 0; i < count; i++) {
            CaughtFish rolled = fishManager.rollCatch(hookLoc, rod, trigger.getName(), false, false, false, 0);
            if (rolled == null || rolled.netherStar() || rolled.weightKg() >= 400.0) continue;
            ItemStack item = fishManager.createFishItem(rolled);
            Item dropped = world.dropItem(hookLoc.clone().add(0, 0.6, 0), item);
            Vector vel = toPlayer.clone().multiply(0.35 + ThreadLocalRandom.current().nextDouble(0.25))
                    .add(new Vector(
                            ThreadLocalRandom.current().nextDouble(-0.28, 0.28),
                            0.55 + ThreadLocalRandom.current().nextDouble(0.25),
                            ThreadLocalRandom.current().nextDouble(-0.28, 0.28)
                    ));
            dropped.setVelocity(vel);
        }
    }

    public void spawnGhostPirate(Player trigger, Location hookLoc, CaughtFish originalFish) {
        World world = hookLoc.getWorld();
        if (world == null) return;
        ItemStack stolen = originalFish != null ? fishManager.createFishItem(originalFish) : null;

        Location spawnLoc = trigger.getLocation().clone().add(
                ThreadLocalRandom.current().nextDouble(-2.5, 2.5), 0.3, ThreadLocalRandom.current().nextDouble(-2.5, 2.5));
        Drowned pirate = world.spawn(spawnLoc, Drowned.class, d -> {
            d.customName(MM.deserialize("<dark_purple><bold>☠ Hải Tặc Ma Đánh Úp"));
            d.setCustomNameVisible(true);
            d.setTarget(trigger);
            d.setRemoveWhenFarAway(false);
            var hp = d.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) { hp.setBaseValue(45.0); d.setHealth(45.0); }
            var eq = d.getEquipment();
            if (eq != null) {
                eq.setHelmet(new ItemStack(Material.LEATHER_HELMET));
                eq.setChestplate(new ItemStack(Material.IRON_CHESTPLATE));
                eq.setItemInMainHand(new ItemStack(Material.IRON_SWORD));
                eq.setHelmetDropChance(0f);
                eq.setChestplateDropChance(0f);
                eq.setItemInMainHandDropChance(0f);
            }
        });

        activePirates.put(pirate.getUniqueId(), new PirateStolenFish(
                trigger.getUniqueId(), stolen, System.currentTimeMillis() + 90_000L));

        world.spawnParticle(Particle.SOUL_FIRE_FLAME, spawnLoc.clone().add(0, 1.0, 0), 25, 0.5, 0.8, 0.5, 0.03);
        world.playSound(spawnLoc, Sound.ENTITY_WITHER_SPAWN, 0.7f, 1.4f);
        trigger.sendMessage(MM.deserialize(config.prefix()
                + "<dark_purple><bold>☠ HẢI TẶC MA ĐÁNH ÚP!</bold> <red>Nó vừa trồi lên cướp con cá của bạn! Đánh bại nó ngay để đòi lại cá và nhận thưởng <gold>+$3,500<red>!"));

        // Timeout 90s: tự biến mất và hoàn trả cá cho chủ nhân tránh mất đồ oan
        BukkitTask t = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pirateTimeoutTasks.remove(pirate.getUniqueId());
            PirateStolenFish data = activePirates.remove(pirate.getUniqueId());
            if (pirate.isValid()) pirate.remove();
            if (data != null && data.fishItem() != null) {
                Player owner = Bukkit.getPlayer(data.ownerUuid());
                if (owner != null && owner.isOnline()) {
                    Map<Integer, ItemStack> left = owner.getInventory().addItem(data.fishItem());
                    left.values().forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
                    owner.sendMessage(MM.deserialize(config.prefix()
                            + "<gray>Hải Tặc Ma đã tan biến và làm rơi lại con cá vào túi đồ của bạn."));
                }
            }
        }, 1800L);
        pirateTimeoutTasks.put(pirate.getUniqueId(), t);
    }

    @EventHandler
    public void onPirateDeath(EntityDeathEvent event) {
        BukkitTask tt = pirateTimeoutTasks.remove(event.getEntity().getUniqueId());
        if (tt != null) tt.cancel();
        PirateStolenFish data = activePirates.remove(event.getEntity().getUniqueId());
        if (data == null) return;
        event.getDrops().clear();
        if (data.fishItem() != null) {
            event.getDrops().add(data.fishItem());
        }
        Player killer = event.getEntity().getKiller();
        Player rewardTarget = killer != null ? killer : Bukkit.getPlayer(data.ownerUuid());
        if (rewardTarget != null && rewardTarget.isOnline()) {
            double bonusMoney = 3500.0;
            if (plugin.economy() != null) {
                plugin.economy().depositPlayer(rewardTarget, bonusMoney);
            }
            rewardTarget.playSound(rewardTarget.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.2f);
            rewardTarget.sendMessage(MM.deserialize(config.prefix()
                    + "<green><bold>✔ ĐÃ HẠ GỤC HẢI TẶC MA!</bold> <yellow>Bạn đã thu hồi được cá và nhận thưởng <gold>+"
                    + FishManager.formatNumber(bonusMoney) + "$<yellow>!"));
        }
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        for (Entity e : event.getEntities()) {
            UUID id = e.getUniqueId();
            if (activeMineMarkers.remove(id)) {
                e.remove();
            }
            PirateStolenFish data = activePirates.remove(id);
            if (data != null) {
                BukkitTask tt = pirateTimeoutTasks.remove(id);
                if (tt != null) tt.cancel();
                e.remove();
                if (data.fishItem() != null) {
                    Player owner = Bukkit.getPlayer(data.ownerUuid());
                    if (owner != null && owner.isOnline()) {
                        owner.getInventory().addItem(data.fishItem()).values()
                                .forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
                    }
                }
            }
        }
    }

    public void shutdown() {
        for (UUID mid : new ArrayList<>(activeMineMarkers)) {
            Entity me = Bukkit.getEntity(mid);
            if (me != null && me.isValid()) me.remove();
        }
        activeMineMarkers.clear();
        for (BukkitTask t : activeTasks) {
            if (t != null) t.cancel();
        }
        activeTasks.clear();
        pirateTimeoutTasks.values().forEach(BukkitTask::cancel);
        pirateTimeoutTasks.clear();
        for (Map.Entry<UUID, PirateStolenFish> e : activePirates.entrySet()) {
            Entity ent = Bukkit.getEntity(e.getKey());
            if (ent != null && ent.isValid()) ent.remove();
            PirateStolenFish data = e.getValue();
            if (data.fishItem() != null) {
                Player owner = Bukkit.getPlayer(data.ownerUuid());
                if (owner != null && owner.isOnline()) {
                    owner.getInventory().addItem(data.fishItem()).values().forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
                }
            }
        }
        activePirates.clear();
    }
}
