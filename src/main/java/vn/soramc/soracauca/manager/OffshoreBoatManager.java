package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import vn.soramc.soracauca.config.ConfigManager;

/**
 * v5.6.0: Cơ chế "Ra Khơi" Trên Thuyền (Offshore Boat Bonus).
 * - Ngồi trên thuyền ngoài vùng biển sâu cách đất liền >= 15 block: +25% cá khủng & Đột Biến.
 * - Đổi lại Thủy Quái có thể húc phá nát thuyền và lao vào tấn công liên tục người chơi.
 */
public final class OffshoreBoatManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final ConfigManager config;

    public OffshoreBoatManager(ConfigManager config) {
        this.config = config;
    }

    public boolean isOffshoreOnBoat(Player player) {
        if (player == null || !config.main().getBoolean("offshore-boat.enabled", true)) return false;
        Entity vehicle = player.getVehicle();
        if (!(vehicle instanceof Boat)) return false;
        Location loc = vehicle.getLocation();
        World world = loc.getWorld();
        if (world == null || world.getEnvironment() != World.Environment.NORMAL) return false;

        int minDist = Math.max(5, config.main().getInt("offshore-boat.min-land-distance", 15));
        int baseX = loc.getBlockX();
        int baseY = loc.getBlockY();
        int baseZ = loc.getBlockZ();

        // Kiểm tra 8 hướng ở khoảng cách 5, 10, minDist: không có khối đất liền ngang mặt nước
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
        int[] steps = {Math.min(5, minDist), Math.min(10, minDist), minDist};
        for (int[] d : dirs) {
            for (int r : steps) {
                int tx = baseX + d[0] * r;
                int tz = baseZ + d[1] * r;
                if (!world.isChunkLoaded(tx >> 4, tz >> 4)) return false;
                Material m0 = world.getBlockAt(tx, baseY, tz).getType();
                Material mBelow = world.getBlockAt(tx, baseY - 1, tz).getType();
                if (isSolidLand(m0) || isSolidLand(mBelow)) {
                    return false;
                }
            }
        }
        // Xác nhận bên dưới thuyền là nước sâu (>= 2 block nước)
        Material w1 = world.getBlockAt(baseX, baseY - 1, baseZ).getType();
        Material w2 = world.getBlockAt(baseX, baseY - 2, baseZ).getType();
        return w1 == Material.WATER && w2 == Material.WATER;
    }

    private static boolean isSolidLand(Material mat) {
        return mat != Material.WATER && mat != Material.AIR && mat != Material.CAVE_AIR
                && mat != Material.KELP && mat != Material.KELP_PLANT && mat != Material.SEAGRASS && mat != Material.TALL_SEAGRASS;
    }

    public double getGiantBonus() {
        return Math.max(0.0, config.main().getDouble("offshore-boat.giant-bonus", 0.25));
    }

    public double getMutationBonus() {
        return Math.max(0.0, config.main().getDouble("offshore-boat.mutation-bonus", 0.25));
    }

    public double getBossBreakBoatChance() {
        return Math.max(0.0, Math.min(1.0, config.main().getDouble("offshore-boat.boss-break-boat-chance", 0.45)));
    }

    /**
     * Thủy quái húc phá nát thuyền ngoài khơi, hất người chơi xuống nước để tiếp tục tấn công.
     */
    public boolean smashPlayerBoat(Player player, String bossName) {
        if (player == null || !player.isOnline()) return false;
        Entity vehicle = player.getVehicle();
        if (!(vehicle instanceof Boat boat)) return false;

        Location loc = boat.getLocation();
        boat.eject();
        boat.remove();
        loc.getWorld().spawnParticle(Particle.EXPLOSION, loc.clone().add(0, 0.5, 0), 3, 0.4, 0.3, 0.4, 0.02);
        loc.getWorld().spawnParticle(Particle.SPLASH, loc.clone().add(0, 0.4, 0), 30, 0.8, 0.5, 0.8, 0.1);
        loc.getWorld().playSound(loc, Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.1f, 0.75f);
        loc.getWorld().playSound(loc, Sound.ENTITY_GENERIC_SPLASH, 1.1f, 0.8f);

        // Đẩy nhẹ Vulcan-safe (<= 0.75) hất người chơi xuống nước
        Vector push = new Vector(
                (Math.random() - 0.5) * 0.6,
                0.35,
                (Math.random() - 0.5) * 0.6
        );
        player.setVelocity(push);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<dark_red><bold>💥 THỦY QUÁI HÚC VỠ THUYỀN!</bold> <red>" + bossName
                + " <yellow>đã đập nát thuyền của bạn ngoài khơi và đang lao tới tấn công liên tục!"));
        return true;
    }
}
