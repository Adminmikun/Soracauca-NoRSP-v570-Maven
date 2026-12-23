package vn.soramc.soracauca.listener;

import org.bukkit.entity.ComplexEntityPart;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerBucketEntityEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerPickupArrowEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.EntitiesUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.soracauca.manager.FishingSessionManager;
import vn.soramc.soracauca.manager.PdcKeys;

public final class EntityProtectListener implements Listener {
    private final PdcKeys keys;
    private final FishingSessionManager sessionManager;

    public EntityProtectListener(PdcKeys keys, FishingSessionManager sessionManager) {
        this.keys = keys;
        this.sessionManager = sessionManager;
    }

    private boolean isManaged(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof ComplexEntityPart part) {
            entity = part.getParent();
        }
        return entity != null && entity.getPersistentDataContainer().has(keys.managedEntity, PersistentDataType.BYTE);
    }

    private boolean isLandBoss(Entity entity) {
        if (entity == null) return false;
        if (entity instanceof ComplexEntityPart part) {
            entity = part.getParent();
        }
        return entity != null && entity.getPersistentDataContainer().has(keys.landBoss, PersistentDataType.STRING);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (isManaged(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (isLandBoss(event.getEntity())) {
            // Cập nhật thanh máu BossBar của Cá Sấu 2,000 HP sau khi bị chém Kiếm / đập Mace
            sessionManager.handleLandBossDamaged(event.getEntity());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamageByManaged(EntityDamageByEntityEvent event) {
        if (isManaged(event.getDamager())) {
            event.setCancelled(true);
            return;
        }
        if (isLandBoss(event.getDamager())) {
            // Đòn cắn xuyên giáp siêu đau của Cá Sấu Khổng Lồ trên bờ
            sessionManager.handleLandBossAttack(event);
        }
    }

    @EventHandler
    public void onLandBossDeath(EntityDeathEvent event) {
        if (isLandBoss(event.getEntity())) {
            sessionManager.handleLandBossDeath(event);
        }
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void onResurrect(EntityResurrectEvent event) {
        if (sessionManager.isSwallowBypassTotem(event.getEntity().getUniqueId())) {
            // Bị Cá Sấu Cổ Đại nuốt chửng -> chết thẳng, bỏ qua hoàn toàn Totem of Undying!
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCombust(EntityCombustEvent event) {
        if (isManaged(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent event) {
        if (isManaged(event.getEntity())) {
            event.setCancelled(true);
            event.blockList().clear();
        }
    }

    @EventHandler
    public void onChangeBlock(EntityChangeBlockEvent event) {
        if (isManaged(event.getEntity()) || isLandBoss(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onTeleport(EntityTeleportEvent event) {
        if (isManaged(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onPickupManagedProjectile(PlayerPickupArrowEvent event) {
        if (isManaged(event.getArrow())) {
            event.setCancelled(true);
            event.getArrow().remove();
        }
    }

    @EventHandler
    public void onManagedProjectileHit(ProjectileHitEvent event) {
        if (isManaged(event.getEntity())) {
            event.getEntity().remove();
        }
    }

    @EventHandler
    public void onEntitiesUnload(EntitiesUnloadEvent event) {
        for (Entity e : event.getEntities()) {
            if (isManaged(e)) {
                e.remove();
            } else if (isLandBoss(e)) {
                sessionManager.handleLandBossUnloaded(e.getUniqueId());
                e.remove();
            }
        }
    }

    @EventHandler
    public void onTarget(EntityTargetEvent event) {
        if (isManaged(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onBucketEntity(PlayerBucketEntityEvent event) {
        if (isManaged(event.getEntity())) event.setCancelled(true);
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        if (isManaged(event.getRightClicked())) {
            event.setCancelled(true);
            sessionManager.handleEntityInteractPull(event.getPlayer(), event.getHand());
        }
    }

    @EventHandler
    public void onInteractAtEntity(PlayerInteractAtEntityEvent event) {
        if (isManaged(event.getRightClicked())) event.setCancelled(true);
    }

    @EventHandler
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (isManaged(event.getEntered())) event.setCancelled(true);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent event) {
        if (isManaged(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }
}
