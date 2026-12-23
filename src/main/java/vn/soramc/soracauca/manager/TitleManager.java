package vn.soramc.soracauca.manager;

import java.util.List;
import java.util.UUID;

/**
 * v5.6.0: Hệ thống Danh Hiệu & Kỷ Lục Server (Titles & PAPI cho LPC-Pro).
 * Tự động mở khóa danh hiệu dựa trên: giữ kỷ lục cá nặng nhất server, hoàn thành Codex, số Boss hạ gục.
 */
public final class TitleManager {
    private final StatsManager statsManager;
    private final FishManager fishManager;

    public TitleManager(StatsManager statsManager, FishManager fishManager) {
        this.statsManager = statsManager;
        this.fishManager = fishManager;
    }

    public StatsManager.TopEntry getServerRecordHolder() {
        List<StatsManager.TopEntry> top = statsManager.getTopEntries("record", 1);
        if (top.isEmpty() || top.get(0).score() <= 0.0) return null;
        return top.get(0);
    }

    public boolean isServerRecordHolder(UUID uuid) {
        if (uuid == null) return false;
        StatsManager.TopEntry top = getServerRecordHolder();
        return top != null && uuid.equals(top.uuid());
    }

    public String getMiniMessageTitle(UUID uuid) {
        int totalSp = Math.max(1, fishManager.allSpecies().size());
        int disc = statsManager.getDiscoveredCount(uuid);
        int bosses = statsManager.getBossKills(uuid);
        int catches = statsManager.getTotalCatches(uuid);
        return computeTitleMiniMessage(isServerRecordHolder(uuid), disc, bosses, catches, totalSp);
    }

    public String getLegacyTitle(UUID uuid) {
        int totalSp = Math.max(1, fishManager.allSpecies().size());
        int disc = statsManager.getDiscoveredCount(uuid);
        int bosses = statsManager.getBossKills(uuid);
        int catches = statsManager.getTotalCatches(uuid);
        return computeTitleLegacy(isServerRecordHolder(uuid), disc, bosses, catches, totalSp);
    }

    public static String computeTitleMiniMessage(boolean isServerRecord, int discovered, int bosses, int catches, int totalSpecies) {
        if (isServerRecord) return "<gradient:#FFD700:#FF5252><bold>[👑 Vua Kỷ Lục]</bold></gradient>";
        if (totalSpecies > 0 && discovered >= totalSpecies) return "<gradient:#00E5FF:#D500F9><bold>[📖 Toàn Tri Đại Dương]</bold></gradient>";
        if (bosses >= 50) return "<dark_red><bold>[⚔ Sát Thủ Thủy Quái]</bold></dark_red>";
        if (bosses >= 15) return "<red>[🔱 Thợ Săn Biển Sâu]</red>";
        if (totalSpecies > 0 && (discovered * 100.0 / totalSpecies) >= 50.0) return "<aqua>[🐟 Học Giả Ngư Phủ]</aqua>";
        return StatsManager.computeFisherTag(discovered, bosses, catches, totalSpecies);
    }

    public static String computeTitleLegacy(boolean isServerRecord, int discovered, int bosses, int catches, int totalSpecies) {
        if (isServerRecord) return "§6§l[👑 Vua Kỷ Lục]§r";
        if (totalSpecies > 0 && discovered >= totalSpecies) return "§b§l[📖 Toàn Tri Đại Dương]§r";
        if (bosses >= 50) return "§4§l[⚔ Sát Thủ Thủy Quái]§r";
        if (bosses >= 15) return "§c[🔱 Thợ Săn Biển Sâu]§r";
        if (totalSpecies > 0 && (discovered * 100.0 / totalSpecies) >= 50.0) return "§b[🐟 Học Giả Ngư Phủ]§r";
        if (catches >= 50) return "§a[🎣 Cần Thủ]§r";
        return "§7[Ngư Dân]§r";
    }
}
