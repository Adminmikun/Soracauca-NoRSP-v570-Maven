package vn.soramc.soracauca.listener;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.*;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.RodTier;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

public final class FishingListener implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final RodManager rodManager;
    private final FishManager fishManager;
    private final FishingSessionManager sessionManager;
    private final HeldFishManager heldFishManager;
    private final WorldEventManager worldEventManager;
    private final StatsManager statsManager;

    private final Map<UUID, BukkitTask> lavaWatchers = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> voidWatchers = new ConcurrentHashMap<>();
    private final Map<UUID, BukkitTask> skyWatchers = new ConcurrentHashMap<>();

    public FishingListener(SoracaucaPlugin plugin, ConfigManager config, RodManager rodManager,
                           FishManager fishManager, FishingSessionManager sessionManager,
                           HeldFishManager heldFishManager, WorldEventManager worldEventManager,
                           StatsManager statsManager) {
        this.plugin = plugin;
        this.config = config;
        this.rodManager = rodManager;
        this.fishManager = fishManager;
        this.sessionManager = sessionManager;
        this.heldFishManager = heldFishManager;
        this.worldEventManager = worldEventManager;
        this.statsManager = statsManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        Player player = event.getPlayer();
        EquipmentSlot slot = event.getHand() != null ? event.getHand() : EquipmentSlot.HAND;
        ItemStack hand = slot == EquipmentSlot.OFF_HAND
                ? player.getInventory().getItemInOffHand()
                : player.getInventory().getItemInMainHand();
        RodTier rod = rodManager.getRodTier(hand);

        // Nếu đang trong phiên đấu cá boss hoặc đang hỗ trợ kéo Boss -> cancel sự kiện câu vanilla
        if (sessionManager.hasActiveSession(player.getUniqueId()) || sessionManager.isHelpingSession(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }

        if (rod == null) return;

        if (rodManager.isBrokenRod(hand)) {
            event.setCancelled(true);
            double repairCost = RodManager.computeRepairCost(rod.tier(),
                    config.main().getDouble("v5-mechanics.broken-rod-repair-min-cost", 250_000.0),
                    config.main().getDouble("v5-mechanics.broken-rod-repair-max-cost", 1_000_000.0));
            player.playSound(player.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.7f, 0.8f);
            var reqMat = RodManager.getRepairBossMaterial(rod);
            int reqAmt = RodManager.getRepairBossMaterialAmount(rod);
            String matNote = (reqMat != null && reqAmt > 0) ? " + <aqua>" + reqAmt + "x " + reqMat.displayName() : "";
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<red>Cần câu này đang bị <dark_red><bold>[HỎNG]</bold><red>! Cầm cần trên tay và gõ <yellow>/ca suacan <red>để sửa với giá <gold>"
                    + FishManager.formatNumber(repairCost) + "$" + matNote + "<red>."));
            return;
        }

        // v5.2.0: Nếu quăng trúng entity Boss của người khác -> tham gia hỗ trợ kéo Boss ngay!
        if (event.getState() == PlayerFishEvent.State.CAUGHT_ENTITY && event.getCaught() != null) {
            if (sessionManager.tryJoinBossAssistByEntity(player, event.getCaught(), hand)) {
                event.setCancelled(true);
                if (event.getHook() != null && event.getHook().isValid()) event.getHook().remove();
                return;
            }
        }

        if (event.getState() == PlayerFishEvent.State.FISHING) {
            FishHook hook = event.getHook();
            if (sessionManager.hasAnyBossSession()) {
                final ItemStack castRodSnapshot = hand.clone();
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!player.isOnline() || !hook.isValid()) return;
                    if (sessionManager.hasActiveSession(player.getUniqueId()) || sessionManager.isHelpingSession(player.getUniqueId())) return;
                    if (sessionManager.tryJoinBossAssist(player, hook.getLocation(), castRodSnapshot)) {
                        cancelLavaWatcher(player.getUniqueId());
                        cancelVoidWatcher(player.getUniqueId());
        cancelSkyWatcher(player.getUniqueId());
                        hook.remove();
                    }
                }, 6L);
            }
            BaitAndDropManager.BaitType previewBait = plugin.baitAndDropManager().peekBestBait(player, false, false);
            int upgEasy = hand.hasItemMeta()
                    ? hand.getItemMeta().getPersistentDataContainer().getOrDefault(plugin.pdcKeys().upgStatB, org.bukkit.persistence.PersistentDataType.INTEGER, 0)
                    : 0;
            int lureLvl = hand.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LURE);
            // Tắt applyLure vanilla để tránh lỗi Lure IV/V trừ âm tick trên Paper, thay bằng công thức mượt có sàn an toàn
            hook.setApplyLure(false);
            rodManager.playMasteryCastEffect(player, hand);
            double masterySpd = RodManager.computeMasterySpeedBonus(rodManager.getMasteryLevel(hand));
            double rainSpd = plugin.weatherTimeManager() != null ? plugin.weatherTimeManager().getRainBiteSpeedBonus(player.getWorld()) : 0.0;
            int[] waitRange = computeWaterWaitTicks(
                    hook.getMinWaitTime(), hook.getMaxWaitTime(),
                    rod.biteSpeedBonus() + masterySpd + rainSpd,
                    previewBait != null ? previewBait.biteSpeedBonus() : 0.0,
                    upgEasy, lureLvl
            );
            hook.setMinWaitTime(waitRange[0]);
            hook.setMaxWaitTime(waitRange[1]);
            String castRodUid = rodManager.ensureRodUid(hand);
            if (rod.canFishLava()) {
                startLavaWatcher(player, hook, rod, castRodUid);
            }
            if (rod.canFishVoid() && player.getWorld().getEnvironment() == org.bukkit.World.Environment.THE_END) {
                startVoidWatcher(player, hook, rod, castRodUid);
            }
            int skyMinY = config.main().getInt("sky-void.sky-min-y", 150);
            if (player.getWorld().getEnvironment() == org.bukkit.World.Environment.NORMAL && player.getLocation().getY() > skyMinY) {
                startSkyWatcher(player, hook, rod, castRodUid);
            }
            return;
        }

        cancelLavaWatcher(player.getUniqueId());
        cancelVoidWatcher(player.getUniqueId());
        cancelSkyWatcher(player.getUniqueId());

        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            if (event.getCaught() != null) {
                event.getCaught().remove();
            }
            Location hookLoc = event.getHook().getLocation();
            boolean inEvent = worldEventManager.isInsideEvent(hookLoc);
            BaitAndDropManager.BaitType usedBait = plugin.baitAndDropManager().consumeBestBait(player, false, false);
            boolean inChum = plugin.baitAndDropManager().isInsideChumZone(hookLoc);
            double codexMut = statsManager.getCodexMutationBonus(player.getUniqueId(), fishManager.allSpecies().size());
            boolean offshore = plugin.offshoreBoatManager() != null && plugin.offshoreBoatManager().isOffshoreOnBoat(player);
            if (offshore) {
                codexMut += plugin.offshoreBoatManager().getMutationBonus();
            }
            if (plugin.weatherTimeManager() != null && plugin.weatherTimeManager().isBloodMoonActive()) {
                codexMut += 0.18;
            }
            int extraLuck = computeLuckLevel(player, hand) + (offshore ? 2 : 0)
                    + (plugin.weatherTimeManager() != null && plugin.weatherTimeManager().isStormy(player.getWorld()) ? 1 : 0);
            CaughtFish rolled = fishManager.rollCatch(hookLoc, rod, player.getName(), false, false, inEvent, extraLuck, usedBait, inChum, codexMut);
            if (rolled == null) return;

            // v5.6.0: Thử kích hoạt Câu Trúng "Đồ Dị" Gây Drama
            if (plugin.chaosCatchManager() != null && plugin.chaosCatchManager().tryTriggerChaos(player, hookLoc, rod, rolled)) {
                return;
            }
            // v5.6.0: Thử vớt Rương Đắm Tàu / Chai Thư Kho Báu
            if (plugin.treasureManager() != null) {
                plugin.treasureManager().tryRollTreasure(player, hookLoc);
            }

            double bossMinKg = config.main().getDouble("fishing.boss-min-weight-kg", 20.0);

            if (rolled.weightKg() < bossMinKg && !rolled.netherStar()) {
                int lost = rodManager.applyCatchDurabilityLoss(player, hand, rolled.weightKg(), false);
                rodManager.addMasteryXp(player, hand, 10);
                statsManager.recordCatch(player.getUniqueId(), player.getName(), rolled);
                if (plugin.tournamentManager() != null) plugin.tournamentManager().recordCatch(player, rolled);
                if (inEvent && worldEventManager != null) worldEventManager.recordEventCatch(player, rolled);
                if (plugin.duelManager() != null) plugin.duelManager().recordCatch(player, rolled);
                sessionManager.applyCatchFatigue(player, rolled.weightKg());
                ItemStack fishItem = fishManager.createFishItem(rolled);
                Map<Integer, ItemStack> left = player.getInventory().addItem(fishItem);
                left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                player.sendActionBar(MM.deserialize("<green>+ " + rolled.sizeTier().colorTag() + rolled.effectiveName().replace("<", "").replace(">", "")
                        + " <gray>(" + FishManager.formatNumber(rolled.weightKg()) + " kg • -" + lost + " độ bền)"));
            } else {
                String rodUid = rodManager.ensureRodUid(hand);
                sessionManager.startSession(player, rolled, rod, rodUid, hookLoc, false,
                        usedBait != null ? usedBait.ambushBonus() : 0.0,
                        usedBait != null ? usedBait.catchRateBonus() : 0.0,
                        usedBait != null ? usedBait.pullDamageBonus() : 0, hand);
            }
        }
    }

    private void startLavaWatcher(Player player, FishHook hook, RodTier rod, String rodUid) {
        cancelLavaWatcher(player.getUniqueId());
        BaitAndDropManager.BaitType lavaPreview = plugin.baitAndDropManager().peekBestBait(player, true, false);
        ItemStack lavaRodInit = rodManager.findRodByUid(player, rodUid);
        int lureLvlLava = lavaRodInit != null ? lavaRodInit.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LURE) : 0;
        int upgEasyLava = (lavaRodInit != null && lavaRodInit.hasItemMeta())
                ? lavaRodInit.getItemMeta().getPersistentDataContainer().getOrDefault(plugin.pdcKeys().upgStatB, org.bukkit.persistence.PersistentDataType.INTEGER, 0)
                : 0;
        double lavaFactor = Math.max(0.22, 1.0 - rod.biteSpeedBonus() * 0.5 - lureLvlLava * 0.08
                - (lavaPreview != null ? lavaPreview.biteSpeedBonus() : 0.0) - upgEasyLava * 0.035);
        int biteAfterTicks = Math.max(20, (int) Math.round(ThreadLocalRandom.current().nextInt(60, 140) * lavaFactor));
        double maxHookDist = Math.max(48.0, FishingSessionManager.computeEffectiveMaxLineLength(
                config.main().getDouble("fishing.line-max-length-blocks", 42.0), rod.tier()));
        final double maxHookDistSq = maxHookDist * maxHookDist;
        final int[] elapsed = {0};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || player.isDead() || !hook.isValid()
                    || !hook.getWorld().equals(player.getWorld())
                    || hook.getLocation().distanceSquared(player.getLocation()) > maxHookDistSq
                    || sessionManager.hasActiveSession(player.getUniqueId())) {
                if (hook.isValid()) hook.remove();
                cancelLavaWatcher(player.getUniqueId());
                return;
            }
            Location loc = hook.getLocation();
            Material mat = loc.getBlock().getType();
            Material below = loc.clone().add(0, -0.5, 0).getBlock().getType();
            if (mat == Material.LAVA || below == Material.LAVA) {
                hook.setFireTicks(0);
                hook.setVisualFire(false);
                elapsed[0] += 4;
                if (elapsed[0] % 12 == 0) {
                    loc.getWorld().spawnParticle(Particle.LAVA, loc.clone().add(0, 0.2, 0), 3, 0.3, 0.1, 0.3, 0.02);
                }
                if (elapsed[0] >= biteAfterTicks) {
                    cancelLavaWatcher(player.getUniqueId());
                    hook.remove();
                    ItemStack activeRod = rodManager.findRodByUid(player, rodUid);
                    if (activeRod == null) return;
                    boolean inEvent = worldEventManager.isInsideEvent(loc);
                    BaitAndDropManager.BaitType usedBait = plugin.baitAndDropManager().consumeBestBait(player, true, false);
                    boolean inChum = plugin.baitAndDropManager().isInsideChumZone(loc);
                    double codexMutLava = statsManager.getCodexMutationBonus(player.getUniqueId(), fishManager.allSpecies().size());
                    CaughtFish rolled = fishManager.rollCatch(loc, rod, player.getName(), true, false, inEvent, computeLuckLevel(player, activeRod), usedBait, inChum, codexMutLava);
                    if (rolled == null) return;
                    player.playSound(player.getLocation(), Sound.BLOCK_LAVA_POP, 0.80f, 0.8f);
                    sessionManager.startSession(player, rolled, rod, rodUid, loc, true,
                            usedBait != null ? usedBait.ambushBonus() : 0.0,
                            usedBait != null ? usedBait.catchRateBonus() : 0.0,
                            usedBait != null ? usedBait.pullDamageBonus() : 0, activeRod);
                }
            }
        }, 4L, 4L);
        lavaWatchers.put(player.getUniqueId(), task);
    }

    private void cancelLavaWatcher(UUID uuid) {
        BukkitTask t = lavaWatchers.remove(uuid);
        if (t != null) t.cancel();
    }

    private void startVoidWatcher(Player player, FishHook hook, RodTier rod, String rodUid) {
        cancelVoidWatcher(player.getUniqueId());
        cancelSkyWatcher(player.getUniqueId());
        ItemStack rodItemInit = rodManager.findRodByUid(player, rodUid);
        int lureLvl = rodItemInit != null ? rodItemInit.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LURE) : 0;
        BaitAndDropManager.BaitType voidPreview = plugin.baitAndDropManager().peekBestBait(player, false, true);
        int upgEasyVoid = (rodItemInit != null && rodItemInit.hasItemMeta())
                ? rodItemInit.getItemMeta().getPersistentDataContainer().getOrDefault(plugin.pdcKeys().upgStatB, org.bukkit.persistence.PersistentDataType.INTEGER, 0)
                : 0;
        double speedFactor = Math.max(0.22, 1.0 - rod.biteSpeedBonus() - lureLvl * 0.08
                - (voidPreview != null ? voidPreview.biteSpeedBonus() : 0.0) - upgEasyVoid * 0.035);
        int biteAfterTicks = Math.max(20, (int) Math.round(ThreadLocalRandom.current().nextInt(65, 145) * speedFactor));
        double maxHookDist = Math.max(48.0, FishingSessionManager.computeEffectiveMaxLineLength(
                config.main().getDouble("fishing.line-max-length-blocks", 42.0), rod.tier()));
        final double maxHookDistSq = maxHookDist * maxHookDist;
        final int[] elapsed = {0};
        final boolean[] suspended = {false};

        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || player.isDead() || !hook.isValid()
                    || !hook.getWorld().equals(player.getWorld())
                    || player.getWorld().getEnvironment() != org.bukkit.World.Environment.THE_END
                    || hook.getLocation().distanceSquared(player.getLocation()) > maxHookDistSq
                    || sessionManager.hasActiveSession(player.getUniqueId())) {
                if (hook.isValid()) hook.remove();
                cancelVoidWatcher(player.getUniqueId());
        cancelSkyWatcher(player.getUniqueId());
                return;
            }
            Location loc = hook.getLocation();
            boolean overVoid = isOverVoid(loc);
            if (!suspended[0] && overVoid && (loc.getY() <= player.getLocation().getY() - 2.0 || loc.getY() <= 14.0)) {
                suspended[0] = true;
                // Treo phao lơ lửng phía trên Hư Không trước khi rơi xuống Y=-64 bị server tự xóa
                hook.setGravity(false);
                hook.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                player.sendActionBar(MM.deserialize("<#C084FC>✦ Phao đã neo trên Hư Không The Void... Đang chờ thủy quái cắn câu!"));
            }
            if (suspended[0]) {
                hook.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                elapsed[0] += 3;
                if (elapsed[0] % 9 == 0) {
                    loc.getWorld().spawnParticle(Particle.PORTAL, loc.clone().add(0, 0.2, 0), 8, 0.35, 0.25, 0.35, 0.05);
                    vn.soramc.soracauca.manager.FishingSessionManager.spawnDragonBreath(loc.getWorld(), loc.clone().add(0, 0.1, 0), 3, 0.25, 0.15, 0.25, 0.01);
                }
                if (elapsed[0] >= biteAfterTicks) {
                    cancelVoidWatcher(player.getUniqueId());
        cancelSkyWatcher(player.getUniqueId());
                    hook.remove();
                    ItemStack activeRod = rodManager.findRodByUid(player, rodUid);
                    if (activeRod == null) return;
                    boolean inEvent = worldEventManager.isInsideEvent(loc);
                    BaitAndDropManager.BaitType usedBait = plugin.baitAndDropManager().consumeBestBait(player, false, true);
                    boolean inChum = plugin.baitAndDropManager().isInsideChumZone(loc);
                    double codexMutVoid = statsManager.getCodexMutationBonus(player.getUniqueId(), fishManager.allSpecies().size());
                    CaughtFish rolled = fishManager.rollCatch(loc, rod, player.getName(), false, true, inEvent, computeLuckLevel(player, activeRod), usedBait, inChum, codexMutVoid);
                    if (rolled == null) return;
                    player.playSound(player.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.65f, 0.85f);
                    double bossMinKg = config.main().getDouble("fishing.boss-min-weight-kg", 20.0);
                    if (rolled.weightKg() < bossMinKg && !rolled.netherStar()) {
                        int lost = rodManager.applyCatchDurabilityLoss(player, activeRod, rolled.weightKg(), false);
                        statsManager.recordCatch(player.getUniqueId(), player.getName(), rolled);
                        if (plugin.tournamentManager() != null) plugin.tournamentManager().recordCatch(player, rolled);
                        sessionManager.applyCatchFatigue(player, rolled.weightKg());
                        ItemStack fishItem = fishManager.createFishItem(rolled);
                        Map<Integer, ItemStack> left = player.getInventory().addItem(fishItem);
                        left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                        player.sendActionBar(MM.deserialize("<#C084FC>+ " + rolled.sizeTier().colorTag() + rolled.effectiveName().replace("<", "").replace(">", "")
                                + " <gray>(" + FishManager.formatNumber(rolled.weightKg()) + " kg • -" + lost + " độ bền)"));
                    } else {
                        // Neo cá ở tầm mắt gần mép đảo của người chơi để không bị chìm vào Void
                        Location safeAnchor = loc.clone();
                        safeAnchor.setY(Math.max(player.getLocation().getY() - 1.5, Math.max(8.0, loc.getY())));
                        sessionManager.startSession(player, rolled, rod, rodUid, safeAnchor, false,
                                usedBait != null ? usedBait.ambushBonus() : 0.0,
                                usedBait != null ? usedBait.catchRateBonus() : 0.0,
                                usedBait != null ? usedBait.pullDamageBonus() : 0, activeRod);
                    }
                }
            }
        }, 3L, 3L);
        voidWatchers.put(player.getUniqueId(), task);
    }

    private boolean isOverVoid(Location loc) {
        if (loc.getWorld() == null) return false;
        int minY = loc.getWorld().getMinHeight();
        int x = loc.getBlockX();
        int z = loc.getBlockZ();
        int startY = Math.min(loc.getBlockY(), loc.getWorld().getMaxHeight() - 1);
        for (int y = startY; y >= minY; y--) {
            if (!loc.getWorld().getBlockAt(x, y, z).getType().isAir()) {
                return false;
            }
        }
        return true;
    }

    private void cancelVoidWatcher(UUID uuid) {
        BukkitTask t = voidWatchers.remove(uuid);
        if (t != null) t.cancel();
    }

    private void startSkyWatcher(Player player, FishHook hook, RodTier rod, String rodUid) {
        cancelSkyWatcher(player.getUniqueId());
        int skyMinY = config.main().getInt("sky-void.sky-min-y", 150);
        double masterySpd = RodManager.computeMasterySpeedBonus(rodManager.getMasteryLevel(rodManager.findRodByUid(player, rodUid)));
        int biteAfterTicks = Math.max(24, (int) Math.round(ThreadLocalRandom.current().nextInt(60, 125) * Math.max(0.35, 1.0 - rod.biteSpeedBonus() - masterySpd)));
        double maxHookDist = Math.max(48.0, FishingSessionManager.computeEffectiveMaxLineLength(
                config.main().getDouble("fishing.line-max-length-blocks", 42.0), rod.tier()));
        final double maxHookDistSq = maxHookDist * maxHookDist;
        final int[] elapsed = {0};
        final boolean[] floating = {false};
        BukkitTask task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!player.isOnline() || player.isDead() || !hook.isValid()
                    || !hook.getWorld().equals(player.getWorld())
                    || hook.getLocation().distanceSquared(player.getLocation()) > maxHookDistSq
                    || player.getLocation().getY() <= skyMinY
                    || sessionManager.hasActiveSession(player.getUniqueId())) {
                if (hook.isValid()) hook.remove();
                cancelSkyWatcher(player.getUniqueId());
                return;
            }
            Location hLoc = hook.getLocation();
            if (!floating[0] && hLoc.getY() > skyMinY && hLoc.getBlock().getType().isAir()) {
                floating[0] = true;
                hook.setGravity(false);
                hook.setVelocity(new org.bukkit.util.Vector(0, 0, 0));
                player.sendActionBar(MM.deserialize("<aqua>☁ Phao đang lơ lửng trên tầng mây — chờ Rồng Mây/Cá Bay cắn câu..."));
            }
            if (floating[0]) {
                elapsed[0] += 4;
                if (elapsed[0] % 12 == 0) {
                    hLoc.getWorld().spawnParticle(Particle.CLOUD, hLoc, 4, 0.35, 0.15, 0.35, 0.01);
                }
                if (elapsed[0] >= biteAfterTicks) {
                    cancelSkyWatcher(player.getUniqueId());
                    hook.remove();
                    ItemStack activeRod = rodManager.findRodByUid(player, rodUid);
                    if (activeRod == null) return;
                    CaughtFish skyFish = fishManager.rollSkyCatch(hLoc, rod, player.getName(), computeLuckLevel(player, activeRod), 0.10, 0.10);
                    if (skyFish == null) return;
                    // Giật người chơi bay lơ lửng lên trời bằng Levitation ngắn + Slow Falling (100% Vulcan-safe)
                    int sfSec = Math.max(4, config.main().getInt("sky-void.sky-slow-falling-seconds", 10));
                    player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.LEVITATION, 8, 3, false, false, false));
                    player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SLOW_FALLING, sfSec * 20, 0));
                    player.playSound(player.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 1.1f, 0.9f);
                    player.sendMessage(MM.deserialize(config.prefix()
                            + "<aqua><bold>☁ CÁ BAY CẮN CÂU!</bold> <yellow>Nó vừa giật bạn bay lơ lửng lên tầng mây!"));
                    sessionManager.startSession(player, skyFish, rod, rodUid, hLoc, false, 0.0, 0.0, 0, activeRod);
                }
            }
        }, 4L, 4L);
        skyWatchers.put(player.getUniqueId(), task);
    }

    private void cancelSkyWatcher(UUID uuid) {
        BukkitTask t = skyWatchers.remove(uuid);
        if (t != null) t.cancel();
    }



    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        if (sessionManager.hasActiveSession(player.getUniqueId())) return;
        ItemStack main = player.getInventory().getItemInMainHand();
        if (rodManager.getRodTier(main) == null) return;
        if (sessionManager.isHelpingSession(player.getUniqueId())) {
            event.setCancelled(true);
            sessionManager.handleHelperPull(player, main);
            return;
        }
        if (sessionManager.tryJoinBossAssistByEntity(player, event.getRightClicked(), main)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player player = event.getPlayer();
        if (sessionManager.isHelpingSession(player.getUniqueId())) {
            if (event.getHand() == EquipmentSlot.OFF_HAND) {
                ItemStack off = player.getInventory().getItemInOffHand();
                if (off.getType() == Material.SHIELD || rodManager.getRodTier(off) == null) return;
                event.setCancelled(true);
                sessionManager.handleHelperPull(player, off);
                return;
            }
            ItemStack main = player.getInventory().getItemInMainHand();
            if (rodManager.getRodTier(main) == null) return;
            event.setCancelled(true);
            sessionManager.handleHelperPull(player, main);
            return;
        }
        if (!sessionManager.hasActiveSession(player.getUniqueId())) return;

        // Cho phép giơ Khiên ở tay phụ để đỡ cú táp; chỉ cho phép kéo bằng tay phụ nếu tay phụ đang cầm cần Soracauca
        if (event.getHand() == EquipmentSlot.OFF_HAND) {
            ItemStack off = player.getInventory().getItemInOffHand();
            if (off.getType() == Material.SHIELD || rodManager.getRodTier(off) == null) {
                return;
            }
            event.setCancelled(true);
            sessionManager.handlePlayerPull(player);
            return;
        }

        ItemStack main = player.getInventory().getItemInMainHand();
        // Cho phép ăn thức ăn / uống thuốc / dùng Khiên nếu không cầm Cần Câu Soracauca ở tay chính
        if (rodManager.getRodTier(main) == null) {
            return;
        }
        // Nếu đang cầm Khiên ở tay phụ và cá đang báo táp -> nhường thao tác cho Khiên
        if (player.getInventory().getItemInOffHand().getType() == Material.SHIELD
                && sessionManager.isDangerTelegraphActive(player.getUniqueId())) {
            return;
        }

        event.setCancelled(true);
        sessionManager.handlePlayerPull(player);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent event) {
        if (!event.isSneaking()) return;
        if (sessionManager.hasActiveSession(event.getPlayer().getUniqueId())) {
            sessionManager.handlePlayerSneakSkill(event.getPlayer());
        }
    }

    @EventHandler
    public void onJump(PlayerJumpEvent event) {
        if (sessionManager.hasActiveSession(event.getPlayer().getUniqueId())) {
            sessionManager.handlePlayerJump(event.getPlayer());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        statsManager.updatePlayerName(event.getPlayer().getUniqueId(), event.getPlayer().getName());
        rodManager.discoverAllFor(event.getPlayer());
        plugin.baitAndDropManager().discoverAllFor(event.getPlayer());
        worldEventManager.onPlayerJoin(event.getPlayer());
        if (plugin.tournamentManager() != null) plugin.tournamentManager().onPlayerJoin(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        cancelLavaWatcher(uuid);
        cancelVoidWatcher(uuid);
        cancelSkyWatcher(uuid);
        sessionManager.handleQuit(uuid);
        heldFishManager.clearPlayer(uuid);
    }

    private boolean isProtectedCustomIngredient(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return false;
        if (rodManager.getRodTier(it) != null) return true;
        if (plugin.baitAndDropManager().getDropId(it) != null) return true;
        if (plugin.baitAndDropManager().getBaitType(it) != null) return true;
        if (plugin.fishArmorManager() != null && plugin.fishArmorManager().isFishArmor(it)) return true;
        return it.getItemMeta().getPersistentDataContainer().has(plugin.pdcKeys().fishSpecies, org.bukkit.persistence.PersistentDataType.STRING);
    }

    private boolean isSoracaucaRecipeResult(ItemStack result) {
        if (result == null || result.getType().isAir()) return false;
        return rodManager.getRodTier(result) != null || plugin.baitAndDropManager().getBaitType(result) != null;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterCraft(CrafterCraftEvent event) {
        ItemStack[] matrix = (event.getBlock().getState() instanceof org.bukkit.block.Crafter crafter)
                ? crafter.getInventory().getContents()
                : new ItemStack[0];
        RodTier target = rodManager.getRodTier(event.getResult());
        if (target == null) {
            // Nếu không phải công thức Mồi của Soracauca -> chặn mọi vật phẩm custom (Cần, Nguyên liệu Boss, Mồi, Giáp Cá, Cá) dùng vào công thức Vanilla
            if (!isSoracaucaRecipeResult(event.getResult())) {
                for (ItemStack it : matrix) {
                    if (isProtectedCustomIngredient(it)) {
                        event.setCancelled(true);
                        return;
                    }
                }
            }
            return;
        }
        if (hasNonEmptyShulkerBox(matrix)) {
            event.setCancelled(true);
            return;
        }
        if (!plugin.baitAndDropManager().verifyRequiredDropMaterials(target.shape(), target.ingredients(), matrix)) {
            event.setCancelled(true);
            return;
        }
        String requiredPrevRod = null;
        for (String val : target.ingredients().values()) {
            if (val.startsWith("ROD:")) {
                requiredPrevRod = val.substring(4).toLowerCase();
                break;
            }
        }
        if (requiredPrevRod == null) {
            event.setResult(rodManager.createRodItem(target));
            return;
        }
        ItemStack matchedPrev = null;
        for (ItemStack slot : matrix) {
            RodTier found = rodManager.getRodTier(slot);
            if (found != null && found.id().equalsIgnoreCase(requiredPrevRod)) {
                matchedPrev = slot;
                break;
            }
        }
        if (matchedPrev == null) {
            event.setCancelled(true);
            return;
        }
        ItemStack freshRod = rodManager.createRodItem(target);
        if (!matchedPrev.getEnchantments().isEmpty()) {
            matchedPrev.getEnchantments().forEach((e, lvl) -> { if (lvl > freshRod.getEnchantmentLevel(e)) freshRod.addUnsafeEnchantment(e, lvl); });
        }
        event.setResult(freshRod);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraftRod(CraftItemEvent event) {
        ItemStack result = event.getCurrentItem();
        if (result == null && event.getRecipe() != null) result = event.getRecipe().getResult();
        RodTier target = rodManager.getRodTier(result);
        if (target == null) {
            if (!isSoracaucaRecipeResult(result)) {
                for (ItemStack slot : event.getInventory().getMatrix()) {
                    if (isProtectedCustomIngredient(slot)) {
                        event.setCancelled(true);
                        event.getInventory().setResult(null);
                        return;
                    }
                }
            }
            return;
        }
        if (!plugin.baitAndDropManager().verifyRequiredDropMaterials(target.shape(), target.ingredients(), event.getInventory().getMatrix())) {
            event.setCancelled(true);
            event.getInventory().setResult(null);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendMessage(MM.deserialize(config.prefix()
                        + "<red>Cần đúng nguyên liệu Boss rơi ra (Răng Thủy Quái / Vây Cổ Đại / Ngọc Hải Thần / Lõi Hỏa Ngục / Tinh Thạch Hư Không), không thể dùng đồ Vanilla thường!"));
            }
            return;
        }
        if (hasNonEmptyShulkerBox(event.getInventory().getMatrix())) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendMessage(MM.deserialize(config.prefix() + "<red>Không thể chế tạo bằng Hộp Shulker đang chứa đồ! Hãy lấy hết vật phẩm ra trước."));
            }
            return;
        }
        if (event.isShiftClick()) {
            // Chặn shift-click chế hàng loạt gây trùng rod_uid; mỗi lần chế 1 cây có UID riêng
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendMessage(net.kyori.adventure.text.minimessage.MiniMessage.miniMessage().deserialize(
                        config.prefix() + "<yellow>Vui lòng click từng lần để chế cần câu (mỗi cây có mã độ bền riêng)."));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        ItemStack result = inv.getResult();
        if (result == null && event.getRecipe() != null) result = event.getRecipe().getResult();
        RodTier target = rodManager.getRodTier(result);

        // Chặn ghép sửa đồ Vanilla / dùng Nguyên liệu Boss, Mồi, Cá, Giáp Cá vào công thức Vanilla
        if (target == null) {
            if (!isSoracaucaRecipeResult(result)) {
                for (ItemStack slot : inv.getMatrix()) {
                    if (isProtectedCustomIngredient(slot)) {
                        inv.setResult(null);
                        return;
                    }
                }
            }
            return;
        }

        if (hasNonEmptyShulkerBox(inv.getMatrix())) {
            inv.setResult(null);
            return;
        }
        if (!plugin.baitAndDropManager().verifyRequiredDropMaterials(target.shape(), target.ingredients(), inv.getMatrix())) {
            inv.setResult(null);
            return;
        }
        String requiredPrevRod = null;
        for (String val : target.ingredients().values()) {
            if (val.startsWith("ROD:")) {
                requiredPrevRod = val.substring(4).toLowerCase();
                break;
            }
        }
        if (requiredPrevRod == null) {
            // Sinh rod_uid mới cho mỗi cây Cần Gỗ chế ra
            inv.setResult(rodManager.createRodItem(target));
            return;
        }

        ItemStack matchedPrev = null;
        for (ItemStack slot : inv.getMatrix()) {
            RodTier found = rodManager.getRodTier(slot);
            if (found != null && found.id().equalsIgnoreCase(requiredPrevRod)) {
                matchedPrev = slot;
                break;
            }
        }
        if (matchedPrev == null) {
            inv.setResult(null);
            return;
        }
        ItemStack freshRod = rodManager.createRodItem(target);
        if (!matchedPrev.getEnchantments().isEmpty()) {
            matchedPrev.getEnchantments().forEach((e, lvl) -> { if (lvl > freshRod.getEnchantmentLevel(e)) freshRod.addUnsafeEnchantment(e, lvl); });
        }
        inv.setResult(freshRod);
    }

    @EventHandler
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        SmithingInventory inv = event.getInventory();
        ItemStack result = event.getResult();
        RodTier target = rodManager.getRodTier(result);
        if (target == null || !"SMITHING".equalsIgnoreCase(target.recipeType())) return;

        ItemStack base = inv.getInputEquipment();
        RodTier baseRod = rodManager.getRodTier(base);
        if (baseRod == null || !baseRod.id().equalsIgnoreCase(target.baseRodId())) {
            event.setResult(null);
            return;
        }

        // Tạo mới Cần Netherite sạch và copy thủ công Enchantment từ Cần Kim Cương
        ItemStack upgraded = rodManager.createRodItem(target);
        if (base != null && !base.getEnchantments().isEmpty()) {
            base.getEnchantments().forEach((e, lvl) -> { if (lvl > upgraded.getEnchantmentLevel(e)) upgraded.addUnsafeEnchantment(e, lvl); });
        }
        event.setResult(upgraded);
    }


    public static int[] computeWaterWaitTicks(int baseMin, int baseMax, double rodBonus, double baitBonus, int upgEasy, int lureLvl) {
        int safeBaseMin = Math.max(20, baseMin);
        int safeBaseMax = Math.max(safeBaseMin + 20, baseMax);
        double totalSpeedBonus = Math.min(0.85,
                Math.max(0.0, rodBonus)
                        + Math.max(0.0, baitBonus)
                        + Math.max(0, upgEasy) * 0.035
                        + Math.max(0, lureLvl) * 0.09);
        int minWait = Math.max(12, (int) Math.round(safeBaseMin * (1.0 - totalSpeedBonus)));
        int maxWait = Math.max(minWait + 12, (int) Math.round(safeBaseMax * (1.0 - totalSpeedBonus)));
        return new int[]{minWait, maxWait};
    }

    public static boolean hasNonEmptyShulkerBox(ItemStack[] matrix) {
        if (matrix == null) return false;
        for (ItemStack item : matrix) {
            if (item == null || !item.hasItemMeta()) continue;
            if (item.getItemMeta() instanceof org.bukkit.inventory.meta.BlockStateMeta bsm
                    && bsm.getBlockState() instanceof org.bukkit.block.ShulkerBox box) {
                for (ItemStack inside : box.getInventory().getContents()) {
                    if (inside != null && !inside.getType().isAir()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private int computeLuckLevel(Player player, ItemStack rodItem) {
        int lvl = rodItem != null ? rodItem.getEnchantmentLevel(org.bukkit.enchantments.Enchantment.LUCK_OF_THE_SEA) : 0;
        var luckEff = player.getPotionEffect(org.bukkit.potion.PotionEffectType.LUCK);
        if (luckEff != null) {
            lvl += luckEff.getAmplifier() + 1;
        }
        return lvl;
    }

    @EventHandler(ignoreCancelled = true)
    public void onDropActiveRod(PlayerDropItemEvent event) {
        String uid = rodManager.getRodUid(event.getItemDrop().getItemStack());
        if (sessionManager.isRodLockedInSession(event.getPlayer().getUniqueId(), uid)) {
            event.setCancelled(true);
            event.getPlayer().sendActionBar(MM.deserialize("<red>Không thể vứt Cần Câu khi đang kéo cá khủng!"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMoveActiveRod(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!sessionManager.hasActiveSession(player.getUniqueId())) return;
        ItemStack cur = event.getCurrentItem();
        ItemStack cursor = event.getCursor();
        ItemStack hotbar = event.getHotbarButton() >= 0
                ? player.getInventory().getItem(event.getHotbarButton())
                : null;
        ItemStack offhand = event.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                ? player.getInventory().getItemInOffHand()
                : null;
        if (sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(cur))
                || sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(cursor))
                || sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(hotbar))
                || sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(offhand))) {
            event.setCancelled(true);
            player.sendActionBar(MM.deserialize("<red>Không thể cất hoặc đổi Cần Câu khi đang kéo cá khủng!"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwapHandActiveRod(org.bukkit.event.player.PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (!sessionManager.hasActiveSession(player.getUniqueId())) return;
        if (sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(event.getMainHandItem()))
                || sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(event.getOffHandItem()))) {
            event.setCancelled(true);
            sessionManager.handlePlayerSkillTrigger(player, true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDragActiveRod(org.bukkit.event.inventory.InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!sessionManager.hasActiveSession(player.getUniqueId())) return;
        if (sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(event.getOldCursor()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntityWithActiveRod(org.bukkit.event.player.PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!sessionManager.hasActiveSession(player.getUniqueId())) return;
        if (sessionManager.isManagedEntity(event.getRightClicked())) return;
        ItemStack hand = event.getHand() == EquipmentSlot.OFF_HAND
                ? player.getInventory().getItemInOffHand()
                : player.getInventory().getItemInMainHand();
        if (sessionManager.isRodLockedInSession(player.getUniqueId(), rodManager.getRodUid(hand))) {
            event.setCancelled(true);
            player.sendActionBar(MM.deserialize("<red>Không thể cất Cần Câu lên khung tranh/thực thể khi đang kéo cá khủng!"));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRodItemDamage(PlayerItemDamageEvent event) {
        ItemStack item = event.getItem();
        if (item == null || item.getType() != Material.FISHING_ROD) return;
        RodTier rod = rodManager.getRodTier(item);
        if (!RodManager.isCustomMaterialRod(rod)) return;
        if (rodManager.isBrokenRod(item)) {
            event.setCancelled(true);
            return;
        }
        var meta = item.getItemMeta();
        if (!(meta instanceof org.bukkit.inventory.meta.Damageable dmg) || meta.isUnbreakable()) return;
        int maxD = dmg.hasMaxDamage() ? dmg.getMaxDamage() : item.getType().getMaxDurability();
        int curD = dmg.hasDamage() ? dmg.getDamage() : 0;
        if (maxD > 1 && curD + event.getDamage() >= maxD) {
            event.setCancelled(true);
            dmg.setDamage(maxD - 1);
            item.setItemMeta(meta);
            rodManager.markRodBroken(item);
            Player p = event.getPlayer();
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.9f, 0.85f);
            var reqMat = RodManager.getRepairBossMaterial(rod);
            int reqAmt = RodManager.getRepairBossMaterialAmount(rod);
            String matNote = (reqMat != null && reqAmt > 0) ? " + <aqua>" + reqAmt + "x " + reqMat.displayName() : "";
            p.sendMessage(MM.deserialize(config.prefix()
                    + "<dark_red><bold>⚠ CẦN ĐÃ HỎNG!</bold> <red>Cần câu vật phẩm đặc biệt không bị mất! Gõ <yellow>/ca suacan <red>(tiền" + matNote + "<red>) để sửa."));
        }
    }
}
