package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * v5.6.0: Cá Axolotl (Kỳ Nhông Đại Dương - abyssal_axolotl) đặt ra khi đã thu phục,
 * có thể cưỡi và điều khiển theo hướng nhìn; cân nặng (kg) càng to thì tốc độ càng chậm!
 * Shift + Chuột Phải vào Axolotl chính chủ để thu hồi nguyên vẹn thành item cá.
 */
public final class AxolotlMountManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    public static final String AXOLOTL_SPECIES_ID = "abyssal_axolotl";

    private record ActiveMount(UUID ownerUuid, UUID entityUuid, double weightKg, ItemStack originalFishItem) {}

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final FishManager fishManager;

    private final Map<UUID, ActiveMount> mountByOwner = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveMount> mountByEntity = new ConcurrentHashMap<>();
    private BukkitTask driveTask;

    public AxolotlMountManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.fishManager = fishManager;
        startDriveTask();
    }

    /**
     * Công thức tốc độ nghịch đảo theo cân nặng: cá càng to (kg càng lớn) di chuyển càng chậm.
     */
    public static double computeMountSpeed(double weightKg, double minSpeed, double maxSpeed) {
        double safeMin = Math.max(0.08, minSpeed);
        double safeMax = Math.max(safeMin, maxSpeed);
        double clampedKg = Math.max(15.0, Math.min(4500.0, weightKg));
        double norm = Math.log10(clampedKg / 15.0) / Math.log10(4500.0 / 15.0);
        norm = Math.max(0.0, Math.min(1.0, norm));
        return safeMax - norm * (safeMax - safeMin);
    }

    public static double computeMountScale(double weightKg) {
        double clampedKg = Math.max(15.0, Math.min(4500.0, weightKg));
        double norm = Math.log10(clampedKg / 15.0) / Math.log10(4500.0 / 15.0);
        return Math.round((0.85 + norm * 2.35) * 100.0) / 100.0;
    }

    private void startDriveTask() {
        driveTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (mountByEntity.isEmpty()) return;
            double minSpd = config.main().getDouble("axolotl-mount.min-speed", 0.13);
            double maxSpd = config.main().getDouble("axolotl-mount.max-speed", 0.42);
            for (ActiveMount m : mountByEntity.values()) {
                Entity ent = Bukkit.getEntity(m.entityUuid());
                if (!(ent instanceof Axolotl axo) || !axo.isValid()) {
                    recallMount(m.ownerUuid(), false);
                    continue;
                }
                if (axo.getPassengers().isEmpty()) continue;
                Entity rider = axo.getPassengers().get(0);
                if (!(rider instanceof Player p) || !p.isOnline()) continue;

                // Nhìn cúi xuống sâu (pitch > 55 độ) để đứng yên (hỗ trợ dừng mượt trên Bedrock/Pojav/Java)
                if (p.getLocation().getPitch() > 55.0f) {
                    axo.setVelocity(new Vector(0, axo.isInWater() ? 0.0 : axo.getVelocity().getY(), 0));
                    continue;
                }
                double speed = computeMountSpeed(m.weightKg(), minSpd, maxSpd);
                Vector look = p.getLocation().getDirection();
                axo.setRotation(p.getLocation().getYaw(), 0f);
                boolean inWater = axo.isInWater();
                Vector vel;
                if (inWater) {
                    Vector dir = look.lengthSquared() > 0.001 ? look.clone().normalize() : new Vector(0, 0, 0);
                    vel = dir.multiply(speed * 1.10);
                } else {
                    Vector horiz = look.clone().setY(0);
                    double vy = axo.getVelocity().getY();
                    if (horiz.lengthSquared() > 0.001) {
                        Vector unitH = horiz.clone().normalize();
                        horiz = unitH.clone().multiply(speed);
                        Location front = axo.getLocation().add(unitH.multiply(0.75));
                        if (axo.isOnGround() && front.getBlock().getType().isSolid()
                                && !front.clone().add(0, 1, 0).getBlock().getType().isSolid()) {
                            vy = 0.42;
                        }
                    } else {
                        horiz = new Vector(0, 0, 0);
                    }
                    vel = new Vector(horiz.getX(), vy, horiz.getZ());
                }
                axo.setVelocity(vel);
            }
        }, 2L, 2L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlaceAxolotl(PlayerInteractEvent event) {
        if (!config.main().getBoolean("axolotl-mount.enabled", true)) return;
        if (event.getHand() != EquipmentSlot.HAND) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getClickedBlock() == null) return;

        ItemStack hand = event.getItem();
        CaughtFish fish = fishManager.parseFish(hand);
        if (fish == null || !AXOLOTL_SPECIES_ID.equalsIgnoreCase(fish.speciesId())) return;
        if (fish.cooked()) return;

        Player player = event.getPlayer();
        event.setCancelled(true);

        if (mountByOwner.containsKey(player.getUniqueId())) {
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<yellow>Bạn đã thả 1 Kỳ Nhông Đại Dương rồi! Hãy <aqua>Shift + Chuột Phải <yellow>vào nó để thu hồi trước."));
            return;
        }

        Location spawnLoc = event.getClickedBlock().getRelative(event.getBlockFace()).getLocation().add(0.5, 0.2, 0.5);
        if (spawnLoc.getBlock().getType().isSolid()) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Vị trí này quá chật, không thể thả Kỳ Nhông Đại Dương!"));
            return;
        }
        ItemStack singleCopy = hand.clone();
        singleCopy.setAmount(1);
        hand.setAmount(hand.getAmount() - 1);
        double scale = computeMountScale(fish.weightKg());
        double minSpd = config.main().getDouble("axolotl-mount.min-speed", 0.13);
        double maxSpd = config.main().getDouble("axolotl-mount.max-speed", 0.42);
        double spd = computeMountSpeed(fish.weightKg(), minSpd, maxSpd);

        Axolotl axo = spawnLoc.getWorld().spawn(spawnLoc, Axolotl.class, a -> {
            a.setAI(true);
            a.setInvulnerable(true);
            a.setPersistent(false);
            a.setRemoveWhenFarAway(false);
            a.setCustomNameVisible(true);
            a.customName(MM.deserialize("<light_purple><bold>🦎 " + FishManager.plainTextOnly(fish.effectiveName())
                    + " <gray>(" + FishManager.formatNumber(fish.weightKg()) + " kg)"));
            var scaleAttr = a.getAttribute(Attribute.SCALE);
            if (scaleAttr != null) scaleAttr.setBaseValue(scale);
            var pdc = a.getPersistentDataContainer();
            pdc.set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
            pdc.set(keys.axolotlMountOwner, PersistentDataType.STRING, player.getUniqueId().toString());
            pdc.set(keys.axolotlMountWeight, PersistentDataType.DOUBLE, fish.weightKg());
        });

        ActiveMount mount = new ActiveMount(player.getUniqueId(), axo.getUniqueId(), fish.weightKg(), singleCopy);
        mountByOwner.put(player.getUniqueId(), mount);
        mountByEntity.put(axo.getUniqueId(), mount);

        spawnLoc.getWorld().spawnParticle(Particle.HEART, spawnLoc.clone().add(0, 0.8, 0), 8, 0.4, 0.4, 0.4, 0.02);
        player.playSound(spawnLoc, Sound.ENTITY_AXOLOTL_SPLASH, 1.0f, 1.1f);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<green>Đã thả <light_purple>Kỳ Nhông Đại Dương <gray>(" + FishManager.formatNumber(fish.weightKg())
                + " kg • Tốc độ: <aqua>" + String.format("%.2f", spd)
                + "<gray>)! Bấm <yellow>Chuột Phải <green>để cưỡi, <yellow>Shift + Chuột Phải <green>để thu hồi."));
    }

    @EventHandler
    public void onInteractAxolotl(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        ActiveMount mount = mountByEntity.get(event.getRightClicked().getUniqueId());
        if (mount == null) return;
        event.setCancelled(true);

        Player player = event.getPlayer();
        if (!player.getUniqueId().equals(mount.ownerUuid())) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Đây là Kỳ Nhông Đại Dương của người chơi khác!"));
            return;
        }

        if (player.isSneaking()) {
            recallMount(player.getUniqueId(), true);
            return;
        }

        Entity ent = event.getRightClicked();
        if (ent.getPassengers().isEmpty()) {
            ent.addPassenger(player);
            player.sendActionBar(MM.deserialize("<aqua>🦎 Đang cưỡi Kỳ Nhông — Xoay góc nhìn để điều khiển, Shift để xuống!"));
        }
    }

    public void recallMount(UUID ownerUuid, boolean notify) {
        ActiveMount mount = mountByOwner.remove(ownerUuid);
        if (mount == null) return;
        mountByEntity.remove(mount.entityUuid());

        Entity ent = Bukkit.getEntity(mount.entityUuid());
        if (ent != null && ent.isValid()) {
            ent.eject();
            ent.remove();
        }
        Player owner = Bukkit.getPlayer(ownerUuid);
        if (owner != null && owner.isOnline()) {
            owner.getInventory().addItem(mount.originalFishItem()).values()
                    .forEach(rem -> owner.getWorld().dropItemNaturally(owner.getLocation(), rem));
            if (notify) {
                owner.playSound(owner.getLocation(), Sound.ITEM_BUCKET_FILL_AXOLOTL, 1.0f, 1.1f);
                owner.sendMessage(MM.deserialize(config.prefix() + "<green>Đã thu hồi Kỳ Nhông Đại Dương về túi đồ!"));
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        recallMount(event.getPlayer().getUniqueId(), false);
    }

    public void shutdown() {
        if (driveTask != null) driveTask.cancel();
        for (UUID owner : new java.util.ArrayList<>(mountByOwner.keySet())) {
            recallMount(owner, false);
        }
        mountByOwner.clear();
        mountByEntity.clear();
    }
}
