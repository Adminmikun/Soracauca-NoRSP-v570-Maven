package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * v5.6.0: Rương Đắm Tàu & Chai Thư Kho Báu (Sunken Treasure).
 * - Rương Đắm Tàu: Chuột phải mở ra Tiền Vault ($), Mồi hoặc Nguyên liệu Boss (KHÔNG cấp Coin).
 * - Chai Thư Kho Báu: Ghi tọa độ ẩn; chạy tới đào/bấm chuột phải sẽ kích hoạt phục kích Thủy Quái canh giữ,
 *   hạ hết lính canh sẽ nhận kho báu lớn (Tiền $ + Mồi cao cấp + Nguyên liệu Boss, KHÔNG cấp Coin).
 */
public final class TreasureManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private static final class AmbushSession {
        final UUID ownerUuid;
        final Set<UUID> guardIds = ConcurrentHashMap.newKeySet();
        final Location chestLoc;
        BukkitTask timeoutTask;

        AmbushSession(UUID ownerUuid, Location chestLoc) {
            this.ownerUuid = ownerUuid;
            this.chestLoc = chestLoc;
        }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final Map<UUID, AmbushSession> guardToSession = new ConcurrentHashMap<>();

    public TreasureManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
    }

    public boolean tryRollTreasure(Player player, Location hookLoc) {
        if (!config.main().getBoolean("treasure.enabled", true)) return false;
        if (player == null || hookLoc == null || hookLoc.getWorld() == null) return false;
        if (hookLoc.getWorld().getEnvironment() != World.Environment.NORMAL) return false;
        String biomeKey = hookLoc.getBlock().getBiome().getKey().getKey().toUpperCase(Locale.ROOT);
        if (!biomeKey.contains("OCEAN") && !biomeKey.contains("RIVER") && !biomeKey.contains("BEACH")) return false;

        double chance = Math.max(0.0, Math.min(0.4, config.main().getDouble("treasure.chance", 0.06)));
        if (ThreadLocalRandom.current().nextDouble() >= chance) return false;

        boolean isMap = ThreadLocalRandom.current().nextDouble() < 0.40;
        ItemStack reward = isMap ? createTreasureBottle(hookLoc) : createSunkenChestItem();
        Map<Integer, ItemStack> left = player.getInventory().addItem(reward);
        left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.25f);
        if (isMap) {
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<gold><bold>🍾 VỚT ĐƯỢC CHAI THƯ KHO BÁU!</bold> <yellow>Hãy chạy tới tọa độ ghi trong chai và bấm Chuột Phải để khai quật!"));
        } else {
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<gold><bold>🧰 VỚT ĐƯỢC RƯƠNG ĐẮM TÀU!</bold> <yellow>Cầm rương trên tay và bấm Chuột Phải để mở thưởng!"));
        }
        return true;
    }

    public ItemStack createSunkenChestItem() {
        ItemStack item = new ItemStack(Material.CHEST);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize("<gold><bold>🧰 Rương Đắm Tàu Cổ Đại").decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                MM.deserialize("<gray>Vớt lên từ đáy biển sâu Soracauca.").decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<yellow>▶ Bấm Chuột Phải để mở nhận Tiền $, Mồi & Nguyên liệu Boss!").decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(keys.sunkenChest, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack createTreasureBottle(Location origin) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int dx = (rng.nextBoolean() ? 1 : -1) * rng.nextInt(80, 260);
        int dz = (rng.nextBoolean() ? 1 : -1) * rng.nextInt(80, 260);
        int tx = origin.getBlockX() + dx;
        int tz = origin.getBlockZ() + dz;
        String worldName = origin.getWorld().getName();

        ItemStack item = new ItemStack(Material.GLASS_BOTTLE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize("<aqua><bold>🍾 Chai Thư Tọa Độ Kho Báu").decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                MM.deserialize("<gray>Tọa độ kho báu ẩn: <green>X: " + tx + " <gray>| <green>Z: " + tz).decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<gray>Thế giới: <white>" + worldName).decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<yellow>▶ Tới gần tọa độ (<= 6 block) rồi bấm Chuột Phải để đào!").decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<red>⚠ Cẩn thận: Thủy Quái canh giữ sẽ phục kích!").decoration(TextDecoration.ITALIC, false)
        ));
        var pdc = meta.getPersistentDataContainer();
        pdc.set(keys.treasureMapWorld, PersistentDataType.STRING, worldName);
        pdc.set(keys.treasureMapX, PersistentDataType.INTEGER, tx);
        pdc.set(keys.treasureMapZ, PersistentDataType.INTEGER, tz);
        item.setItemMeta(meta);
        return item;
    }

    private static double safeRange(ThreadLocalRandom rng, double lo, double hi) {
        double a = Double.isFinite(lo) ? Math.max(0.0, lo) : 0.0;
        double b = Double.isFinite(hi) ? Math.max(a, hi) : a;
        return b <= a ? a : rng.nextDouble(a, b);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack hand = event.getItem();
        if (hand == null || !hand.hasItemMeta()) return;
        var pdc = hand.getItemMeta().getPersistentDataContainer();
        boolean isChest = pdc.has(keys.sunkenChest, PersistentDataType.BYTE);
        boolean isMap = pdc.has(keys.treasureMapX, PersistentDataType.INTEGER);
        if (!isChest && !isMap) return;
        if (event.getHand() != EquipmentSlot.HAND) {
            event.setCancelled(true); // Chống đặt rương / múc nước bằng tay phụ làm mất PDC
            return;
        }
        Player player = event.getPlayer();

        // 1. Mở Rương Đắm Tàu
        if (pdc.has(keys.sunkenChest, PersistentDataType.BYTE)) {
            event.setCancelled(true);
            hand.setAmount(hand.getAmount() - 1);
            grantSunkenChestReward(player);
            return;
        }

        // 2. Dùng Chai Thư Kho Báu
        if (pdc.has(keys.treasureMapX, PersistentDataType.INTEGER)) {
            event.setCancelled(true);
            String targetWorld = pdc.getOrDefault(keys.treasureMapWorld, PersistentDataType.STRING, "world");
            int tx = pdc.getOrDefault(keys.treasureMapX, PersistentDataType.INTEGER, 0);
            int tz = pdc.getOrDefault(keys.treasureMapZ, PersistentDataType.INTEGER, 0);
            if (!player.getWorld().getName().equals(targetWorld)) {
                player.sendMessage(MM.deserialize(config.prefix() + "<red>Kho báu này nằm ở thế giới <yellow>" + targetWorld + "<red>!"));
                return;
            }
            double dist = Math.hypot(player.getLocation().getX() - tx, player.getLocation().getZ() - tz);
            if (dist > 7.0) {
                player.sendMessage(MM.deserialize(config.prefix()
                        + "<yellow>🧭 Bạn còn cách kho báu <gold>" + (int) Math.round(dist) + " block <gray>(X: " + tx + ", Z: " + tz + ")!"));
                return;
            }
            hand.setAmount(hand.getAmount() - 1);
            triggerTreasureAmbush(player, player.getLocation());
        }
    }

    private void grantSunkenChestReward(Player player) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double minM = config.main().getDouble("treasure.sunken-chest-min-money", 5000.0);
        double maxM = Math.max(minM, config.main().getDouble("treasure.sunken-chest-max-money", 35000.0));
        double money = Math.round(safeRange(rng, minM, maxM) / 100.0) * 100.0;
        if (plugin.economy() != null) {
            plugin.economy().depositPlayer(player, money);
        }
        BaitAndDropManager.BaitType[] baits = {BaitAndDropManager.BaitType.BASIC, BaitAndDropManager.BaitType.FRESH_MEAT, BaitAndDropManager.BaitType.LAVA};
        BaitAndDropManager.BaitType bait = baits[rng.nextInt(baits.length)];
        ItemStack baitItem = plugin.baitAndDropManager().createBaitItem(bait, 1);
        player.getInventory().addItem(baitItem).values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));

        String extra = "";
        if (rng.nextDouble() < 0.35) {
            BaitAndDropManager.DropMaterial[] mats = BaitAndDropManager.DropMaterial.values();
            BaitAndDropManager.DropMaterial dm = mats[rng.nextInt(mats.length)];
            ItemStack dmItem = plugin.baitAndDropManager().createDropItem(dm, 1);
            player.getInventory().addItem(dmItem).values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
            extra = " + <aqua>1x " + dm.displayName();
        }
        player.playSound(player.getLocation(), Sound.BLOCK_CHEST_OPEN, 1.0f, 1.15f);
        player.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, player.getLocation().add(0, 1.0, 0), 20, 0.5, 0.5, 0.5, 0.1);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<green><bold>🧰 MỞ RƯƠNG ĐẮM TÀU!</bold> <yellow>Nhận <gold>+" + FishManager.formatNumber(money) + "$ <yellow>+ <white>1x "
                + bait.displayName() + extra));
    }

    private void triggerTreasureAmbush(Player player, Location loc) {
        World world = loc.getWorld();
        if (world == null) return;
        AmbushSession session = new AmbushSession(player.getUniqueId(), loc.clone());
        int guards = 3;
        for (int i = 0; i < guards; i++) {
            Location sp = loc.clone().add(ThreadLocalRandom.current().nextDouble(-3.0, 3.0), 0.3,
                    ThreadLocalRandom.current().nextDouble(-3.0, 3.0));
            Drowned guard = world.spawn(sp, Drowned.class, d -> {
                d.customName(MM.deserialize("<red><bold>🔱 Thủy Quái Canh Kho Báu"));
                d.setCustomNameVisible(true);
                d.setTarget(player);
                d.setRemoveWhenFarAway(false);
                d.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
                var hp = d.getAttribute(Attribute.MAX_HEALTH);
                if (hp != null) { hp.setBaseValue(50.0); d.setHealth(50.0); }
                var eq = d.getEquipment();
                if (eq != null) {
                    eq.setItemInMainHand(new ItemStack(Material.TRIDENT));
                    eq.setItemInMainHandDropChance(0f);
                }
            });
            session.guardIds.add(guard.getUniqueId());
            guardToSession.put(guard.getUniqueId(), session);
        }
        session.timeoutTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (UUID gid : new ArrayList<>(session.guardIds)) {
                guardToSession.remove(gid);
                Entity ge = Bukkit.getEntity(gid);
                if (ge != null && ge.isValid()) ge.remove();
            }
            session.guardIds.clear();
        }, 3600L);
        world.playSound(loc, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 0.9f, 0.9f);
        world.spawnParticle(Particle.SPLASH, loc.clone().add(0, 1.0, 0), 50, 1.5, 1.0, 1.5, 0.1);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<dark_red><bold>⚠ PHỤC KÍCH KHO BÁU!</bold> <red>3 Thủy Quái Canh Giữ đã trồi lên! Tiêu diệt toàn bộ để nhận kho báu cổ đại!"));
    }

    @EventHandler
    public void onGuardDeath(EntityDeathEvent event) {
        UUID entId = event.getEntity().getUniqueId();
        AmbushSession session = guardToSession.remove(entId);
        if (session == null) return;
        session.guardIds.remove(entId);
        if (!session.guardIds.isEmpty()) return;
        if (session.timeoutTask != null) session.timeoutTask.cancel();

        // Toàn bộ lính canh đã bị tiêu diệt -> phát thưởng kho báu lớn (ZERO Coins)
        Player owner = Bukkit.getPlayer(session.ownerUuid);
        if (owner == null || !owner.isOnline()) return;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        double minM = config.main().getDouble("treasure.map-min-money", 15000.0);
        double maxM = Math.max(minM, config.main().getDouble("treasure.map-max-money", 60000.0));
        double money = Math.round(safeRange(rng, minM, maxM) / 500.0) * 500.0;
        if (plugin.economy() != null) {
            plugin.economy().depositPlayer(owner, money);
        }
        BaitAndDropManager.BaitType[] highBaits = {BaitAndDropManager.BaitType.LAVA, BaitAndDropManager.BaitType.VOID, BaitAndDropManager.BaitType.MYTHIC};
        BaitAndDropManager.BaitType bait = highBaits[rng.nextInt(highBaits.length)];
        BaitAndDropManager.DropMaterial[] mats = BaitAndDropManager.DropMaterial.values();
        BaitAndDropManager.DropMaterial dm = mats[rng.nextInt(mats.length)];

        owner.getInventory().addItem(plugin.baitAndDropManager().createBaitItem(bait, 1))
                .values().forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
        owner.getInventory().addItem(plugin.baitAndDropManager().createDropItem(dm, 2))
                .values().forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));

        owner.playSound(owner.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.1f);
        owner.sendMessage(MM.deserialize(config.prefix()
                + "<gold><bold>🏆 KHAI QUẬT KHO BÁU THÀNH CÔNG!</bold> <yellow>Nhận <gold>+" + FishManager.formatNumber(money)
                + "$ <yellow>+ <white>1x " + bait.displayName() + " <yellow>+ <aqua>2x " + dm.displayName() + "<yellow>!"));
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        for (Entity e : event.getEntities()) {
            AmbushSession session = guardToSession.remove(e.getUniqueId());
            if (session != null) {
                session.guardIds.remove(e.getUniqueId());
                e.remove();
                if (session.guardIds.isEmpty() && session.timeoutTask != null) {
                    session.timeoutTask.cancel();
                }
            }
        }
    }

    public void shutdown() {
        for (UUID id : guardToSession.keySet()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null && e.isValid()) e.remove();
        }
        guardToSession.clear();
    }
}
