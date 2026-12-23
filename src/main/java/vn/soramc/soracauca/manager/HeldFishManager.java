package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishSpecies;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class HeldFishManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final FishManager fishManager;
    private final StatsManager statsManager;

    private final Map<UUID, HeldDisplay> activeDisplays = new ConcurrentHashMap<>();
    private BukkitTask tickTask;
    private long tickCounter = 0L;

    private static final class HeldDisplay {
        final String signature;
        final LivingEntity fishEntity;
        final ItemDisplay starDisplay;
        final double scale;
        boolean hiddenFromSelf;
        float spinAngle;
        double lastX;
        double lastY;
        double lastZ;
        float lastYaw;

        HeldDisplay(String signature, LivingEntity fishEntity, ItemDisplay starDisplay, double scale,
                    boolean hiddenFromSelf, Location initialLoc) {
            this.signature = signature;
            this.fishEntity = fishEntity;
            this.starDisplay = starDisplay;
            this.scale = scale;
            this.hiddenFromSelf = hiddenFromSelf;
            this.lastX = initialLoc.getX();
            this.lastY = initialLoc.getY();
            this.lastZ = initialLoc.getZ();
            this.lastYaw = initialLoc.getYaw();
        }
    }

    public HeldFishManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys,
                           FishManager fishManager, StatsManager statsManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.fishManager = fishManager;
        this.statsManager = statsManager;
        this.tickTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickAll, 2L, 2L);
    }

    /**
     * Pure helper (unit-testable): chỉ gửi gói teleport entity cá cầm tay khi người chơi thực sự dịch chuyển hoặc xoay góc nhìn.
     * Giảm mạnh packet entity-move cho người chơi Bedrock/Geyser v2 và server đông người.
     */
    public static boolean shouldTeleportDisplay(double lastX, double lastY, double lastZ, float lastYaw,
                                                double nextX, double nextY, double nextZ, float nextYaw) {
        double dx = nextX - lastX;
        double dy = nextY - lastY;
        double dz = nextZ - lastZ;
        if ((dx * dx + dy * dy + dz * dz) > 0.0025) {
            return true;
        }
        float yawDiff = Math.abs(nextYaw - lastYaw) % 360.0f;
        if (yawDiff > 180.0f) {
            yawDiff = 360.0f - yawDiff;
        }
        return yawDiff > 1.5f;
    }

    private void tickAll() {
        tickCounter++;
        if (!config.main().getBoolean("held-fish.enabled", true)) {
            if (!activeDisplays.isEmpty()) clearAll();
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            updatePlayer(player);
        }
        activeDisplays.keySet().removeIf(uuid -> {
            Player p = Bukkit.getPlayer(uuid);
            if (p == null || !p.isOnline()) {
                removeEntities(activeDisplays.get(uuid));
                return true;
            }
            return false;
        });
    }

    public void updatePlayer(Player player) {
        if (!player.isOnline() || player.isDead()
                || player.getGameMode() == GameMode.SPECTATOR
                || player.hasPotionEffect(PotionEffectType.INVISIBILITY)) {
            clearPlayer(player.getUniqueId());
            return;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        CaughtFish fish = fishManager.parseFish(hand);
        if (fish == null) {
            clearPlayer(player.getUniqueId());
            return;
        }

        String sig = fish.speciesId() + "|" + fish.weightKg() + "|" + fish.scale() + "|" + fish.effectiveName()
                + "|" + fish.netherStar() + "|" + player.getWorld().getName();
        HeldDisplay current = activeDisplays.get(player.getUniqueId());
        if (current == null || !current.signature.equals(sig) || !current.fishEntity.isValid()) {
            clearPlayer(player.getUniqueId());
            spawnHeldDisplay(player, fish, sig);
            return;
        }

        Location target = computeDisplayLocation(player, current.scale);
        boolean moved = shouldTeleportDisplay(
                current.lastX, current.lastY, current.lastZ, current.lastYaw,
                target.getX(), target.getY(), target.getZ(), target.getYaw()
        );
        if (moved) {
            current.fishEntity.teleport(target);
            current.lastX = target.getX();
            current.lastY = target.getY();
            current.lastZ = target.getZ();
            current.lastYaw = target.getYaw();
        }
        syncVisibilityIfChanged(player, current);

        if (current.starDisplay != null && current.starDisplay.isValid()) {
            boolean spinTick = (tickCounter % 2 == 0);
            if (moved || spinTick) {
                Vector forward = safeHorizontalForward(player);
                Location starLoc = target.clone().add(forward.multiply(Math.max(0.6, current.scale * 0.28)));
                if (moved) {
                    current.starDisplay.teleport(starLoc);
                }
                if (spinTick) {
                    current.spinAngle += 0.36f;
                    current.starDisplay.setTransformation(new Transformation(
                            new Vector3f(0, 0, 0),
                            new AxisAngle4f(current.spinAngle, 0, 1, 0),
                            new Vector3f(1.2f, 1.2f, 1.2f),
                            new AxisAngle4f(0, 0, 1, 0)
                    ));
                    target.getWorld().spawnParticle(Particle.END_ROD, starLoc, 2, 0.25, 0.25, 0.25, 0.01);
                }
            }
        }
    }

    private void spawnHeldDisplay(Player player, CaughtFish fish, String sig) {
        FishSpecies sp = fishManager.getSpecies(fish.speciesId());
        EntityType type = sp != null ? sp.entityType() : EntityType.SALMON;
        double maxHeld = config.main().getDouble("held-fish.max-held-scale", 4.5);
        double clampedScale = (type == EntityType.ENDER_DRAGON)
                ? Math.max(0.12, Math.min(0.32, 0.12 + (fish.scale() / 16.0) * 0.20))
                : Math.max(0.5, Math.min(maxHeld, fish.scale()));

        Location loc = computeDisplayLocation(player, type == EntityType.ENDER_DRAGON ? 1.8 : clampedScale);
        Class<? extends Entity> entityClass = type.getEntityClass();
        if (entityClass == null || !LivingEntity.class.isAssignableFrom(entityClass)) {
            return;
        }
        @SuppressWarnings("unchecked")
        Class<? extends LivingEntity> livingClass = (Class<? extends LivingEntity>) entityClass;
        LivingEntity living = loc.getWorld().spawn(loc, livingClass, le -> {
            le.setAI(false);
            le.setSilent(true);
            le.setInvulnerable(true);
            le.setGravity(false);
            le.setCollidable(false);
            le.setPersistent(false);
            le.setRemoveWhenFarAway(false);
            if (le instanceof EnderDragon dragon) {
                dragon.setPhase(EnderDragon.Phase.HOVER);
            }
            le.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
        });
        living.setCustomNameVisible(true);
        String prefixTag = fish.netherStar() ? "<gold><bold>★ " : fish.sizeTier().colorTag();
        living.customName(FishManager.renderNameComponent(fish.effectiveName(), prefixTag)
                .append(MM.deserialize(" <gray>(" + FishManager.formatNumber(fish.weightKg()) + " kg)")));
        living.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);

        AttributeInstance scaleAttr = living.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(clampedScale);
        }

        ItemDisplay star = null;
        if (fish.netherStar()) {
            star = loc.getWorld().spawn(loc, ItemDisplay.class, d -> {
                d.setItemStack(new ItemStack(Material.NETHER_STAR));
                d.setPersistent(false);
                d.setGlowing(true);
                d.getPersistentDataContainer().set(keys.managedEntity, PersistentDataType.BYTE, (byte) 1);
            });
        }

        boolean defaultHide = config.main().getBoolean("held-fish.default-hide-from-self", false);
        boolean hideSelf = statsManager.isHideHeldSelf(player.getUniqueId(), defaultHide);
        HeldDisplay display = new HeldDisplay(sig, living, star, clampedScale, hideSelf, loc);
        applyVisibilityNow(player, display, hideSelf);
        activeDisplays.put(player.getUniqueId(), display);
    }

    private void syncVisibilityIfChanged(Player owner, HeldDisplay display) {
        boolean defaultHide = config.main().getBoolean("held-fish.default-hide-from-self", false);
        boolean hideSelf = statsManager.isHideHeldSelf(owner.getUniqueId(), defaultHide);
        if (hideSelf != display.hiddenFromSelf) {
            display.hiddenFromSelf = hideSelf;
            applyVisibilityNow(owner, display, hideSelf);
        }
    }

    private void applyVisibilityNow(Player owner, HeldDisplay display, boolean hideSelf) {
        if (hideSelf) {
            owner.hideEntity(plugin, display.fishEntity);
            if (display.starDisplay != null) owner.hideEntity(plugin, display.starDisplay);
        } else {
            owner.showEntity(plugin, display.fishEntity);
            if (display.starDisplay != null) owner.showEntity(plugin, display.starDisplay);
        }
    }

    private Vector safeHorizontalForward(Player player) {
        Vector forward = player.getLocation().getDirection().setY(0);
        if (forward.lengthSquared() < 1e-4) {
            return new Vector(0, 0, 1);
        }
        return forward.normalize();
    }

    private Location computeDisplayLocation(Player player, double scale) {
        Location base = player.getLocation();
        Vector forward = safeHorizontalForward(player);
        double yOffset = scale <= 2.2 ? 1.35 : (2.15 + Math.min(4.8, scale * 0.24));
        double forwardOffset = scale <= 2.2 ? 0.95 : (1.1 + Math.min(2.2, scale * 0.10));
        Location target = base.clone().add(forward.multiply(forwardOffset)).add(0, yOffset, 0);
        target.setYaw(base.getYaw() + 90f);
        target.setPitch(0f);
        return target;
    }

    public void clearPlayer(UUID uuid) {
        removeEntities(activeDisplays.remove(uuid));
    }

    private void removeEntities(HeldDisplay display) {
        if (display == null) return;
        if (display.fishEntity != null && display.fishEntity.isValid()) display.fishEntity.remove();
        if (display.starDisplay != null && display.starDisplay.isValid()) display.starDisplay.remove();
    }

    public void clearAll() {
        for (HeldDisplay d : activeDisplays.values()) removeEntities(d);
        activeDisplays.clear();
    }

    public void shutdown() {
        if (tickTask != null) tickTask.cancel();
        clearAll();
    }
}
