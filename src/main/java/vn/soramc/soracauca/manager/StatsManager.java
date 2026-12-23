package vn.soramc.soracauca.manager;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishingSkill;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class StatsManager {
    public record TopEntry(UUID uuid, String name, double score, String detail) {}

    private static final class PlayerSnapshot {
        final UUID uuid;
        final String playerName;
        final double totalKg;
        final double recordKg;
        final String recordName;
        final int catches;
        final int bossKills;
        final String discoveredCsv;
        final String skillId;
        final boolean hideHeldSelf;

        PlayerSnapshot(UUID uuid, String playerName, double totalKg, double recordKg, String recordName,
                       int catches, int bossKills, String discoveredCsv, String skillId, boolean hideHeldSelf) {
            this.uuid = uuid;
            this.playerName = playerName;
            this.totalKg = totalKg;
            this.recordKg = recordKg;
            this.recordName = recordName;
            this.catches = catches;
            this.bossKills = bossKills;
            this.discoveredCsv = discoveredCsv;
            this.skillId = skillId;
            this.hideHeldSelf = hideHeldSelf;
        }
    }

    private final JavaPlugin plugin;
    private final File yamlFile;
    private final File dbFile;

    private final Map<UUID, String> playerNames = new ConcurrentHashMap<>();
    private final Map<UUID, Double> totalKg = new ConcurrentHashMap<>();
    private final Map<UUID, Double> recordKg = new ConcurrentHashMap<>();
    private final Map<UUID, String> recordName = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> totalCatches = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> bossKills = new ConcurrentHashMap<>();
    private final Map<UUID, Set<String>> discoveredSpecies = new ConcurrentHashMap<>();
    private final Map<UUID, FishingSkill> equippedSkill = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> hideHeldSelf = new ConcurrentHashMap<>();

    private boolean sqliteEnabled = false;
    private Connection sqliteConn;
    private ExecutorService dbExecutor;
    private final Set<UUID> dirtyUuids = ConcurrentHashMap.newKeySet();

    private final AtomicLong saveSeq = new AtomicLong(0);
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);
    private volatile long lastWrittenSeq = 0;

    public StatsManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.yamlFile = new File(plugin.getDataFolder(), "stats.yml");
        this.dbFile = new File(plugin.getDataFolder(), "stats.db");
        initStorageAndLoad();
    }

    private void initStorageAndLoad() {
        try {
            Class.forName("org.sqlite.JDBC");
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            this.sqliteConn = DriverManager.getConnection("jdbc:sqlite:" + dbFile.getAbsolutePath());
            try (Statement st = sqliteConn.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("""
                        CREATE TABLE IF NOT EXISTS player_stats (
                            uuid TEXT PRIMARY KEY,
                            player_name TEXT,
                            total_kg REAL NOT NULL DEFAULT 0,
                            record_kg REAL NOT NULL DEFAULT 0,
                            record_name TEXT NOT NULL DEFAULT 'Chưa có',
                            catches INTEGER NOT NULL DEFAULT 0,
                            boss_kills INTEGER NOT NULL DEFAULT 0,
                            discovered TEXT NOT NULL DEFAULT '',
                            skill TEXT NOT NULL DEFAULT 'thai_cuc',
                            hide_held_self INTEGER NOT NULL DEFAULT 0
                        );
                        """);
            }
            this.sqliteEnabled = true;
            this.dbExecutor = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "soracauca-sqlite-writer");
                t.setDaemon(true);
                return t;
            });

            int loadedRows = loadFromSqlite();
            if (loadedRows == 0 && yamlFile.exists()) {
                loadFromYaml();
                Set<UUID> migrated = collectAllUuids();
                if (!migrated.isEmpty()) {
                    for (UUID u : migrated) {
                        upsertSqliteSync(buildPlayerSnapshot(u));
                    }
                    plugin.getLogger().info("Đã tự động chuyển đổi " + migrated.size() + " hồ sơ từ stats.yml sang SQLite (stats.db)!");
                }
            }
        } catch (Throwable ex) {
            this.sqliteEnabled = false;
            closeSqliteQuietly();
            plugin.getLogger().warning("SQLite không khả dụng (" + ex.getMessage() + "), tạm dùng stats.yml.");
            loadFromYaml();
        }
    }

    private int loadFromSqlite() throws SQLException {
        int count = 0;
        try (Statement st = sqliteConn.createStatement();
             ResultSet rs = st.executeQuery("SELECT uuid, player_name, total_kg, record_kg, record_name, catches, boss_kills, discovered, skill, hide_held_self FROM player_stats")) {
            while (rs.next()) {
                try {
                    UUID uuid = UUID.fromString(rs.getString("uuid"));
                    String name = rs.getString("player_name");
                    if (name != null && !name.isBlank()) playerNames.put(uuid, name);
                    totalKg.put(uuid, rs.getDouble("total_kg"));
                    recordKg.put(uuid, rs.getDouble("record_kg"));
                    String rName = rs.getString("record_name");
                    recordName.put(uuid, (rName == null || rName.isBlank()) ? "Chưa có" : rName);
                    totalCatches.put(uuid, rs.getInt("catches"));
                    bossKills.put(uuid, rs.getInt("boss_kills"));
                    String discRaw = rs.getString("discovered");
                    if (discRaw != null && !discRaw.isBlank()) {
                        Set<String> set = ConcurrentHashMap.newKeySet();
                        for (String part : discRaw.split(",")) {
                            String clean = part.trim();
                            if (!clean.isEmpty()) set.add(clean);
                        }
                        discoveredSpecies.put(uuid, set);
                    }
                    equippedSkill.put(uuid, FishingSkill.fromId(rs.getString("skill")));
                    hideHeldSelf.put(uuid, rs.getInt("hide_held_self") != 0);
                    count++;
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return count;
    }

    private void loadFromYaml() {
        if (!yamlFile.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(yamlFile);
        for (String key : yml.getKeys(false)) {
            try {
                UUID uuid = UUID.fromString(key);
                String name = yml.getString(key + ".name", null);
                if (name != null && !name.isBlank()) playerNames.put(uuid, name);
                totalKg.put(uuid, yml.getDouble(key + ".total-kg", 0.0));
                recordKg.put(uuid, yml.getDouble(key + ".record-kg", 0.0));
                recordName.put(uuid, yml.getString(key + ".record-name", "Chưa có"));
                totalCatches.put(uuid, yml.getInt(key + ".catches", 0));
                bossKills.put(uuid, yml.getInt(key + ".boss-kills", 0));
                String discRaw = yml.getString(key + ".discovered", "");
                if (discRaw != null && !discRaw.isBlank()) {
                    Set<String> set = ConcurrentHashMap.newKeySet();
                    for (String part : discRaw.split(",")) {
                        String clean = part.trim();
                        if (!clean.isEmpty()) set.add(clean);
                    }
                    discoveredSpecies.put(uuid, set);
                }
                equippedSkill.put(uuid, FishingSkill.fromId(yml.getString(key + ".skill", "thai_cuc")));
                hideHeldSelf.put(uuid, yml.getBoolean(key + ".hide-held-self", false));
            } catch (IllegalArgumentException ignored) {}
        }
    }

    public boolean isSqliteEnabled() {
        return sqliteEnabled;
    }

    public void updatePlayerName(UUID uuid, String name) {
        if (uuid == null || name == null || name.isBlank()) return;
        String prev = playerNames.put(uuid, name);
        if (!name.equals(prev)) {
            markDirty(uuid);
        }
    }

    public String getPlayerName(UUID uuid) {
        if (uuid == null) return "Ẩn danh";
        String stored = playerNames.get(uuid);
        if (stored != null && !stored.isBlank()) return stored;
        try {
            OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
            if (op.getName() != null && !op.getName().isBlank()) {
                playerNames.put(uuid, op.getName());
                return op.getName();
            }
        } catch (Throwable ignored) {}
        return uuid.toString().substring(0, 8);
    }

    public void recordCatch(UUID uuid, CaughtFish fish) {
        recordCatch(uuid, null, fish);
    }

    public void recordCatch(UUID uuid, String playerName, CaughtFish fish) {
        if (uuid == null || fish == null) return;
        if (playerName != null && !playerName.isBlank()) {
            playerNames.put(uuid, playerName);
        }
        totalKg.merge(uuid, fish.weightKg(), Double::sum);
        totalCatches.merge(uuid, 1, Integer::sum);
        if (fish.speciesId() != null && !fish.speciesId().isBlank()) {
            discoveredSpecies.computeIfAbsent(uuid, k -> ConcurrentHashMap.newKeySet()).add(fish.speciesId());
        }
        if (fish.netherStar() || fish.sizeTier().isAtLeast(vn.soramc.soracauca.model.SizeTier.GOLEM)) {
            bossKills.merge(uuid, 1, Integer::sum);
        }
        double prev = recordKg.getOrDefault(uuid, 0.0);
        if (fish.weightKg() > prev) {
            recordKg.put(uuid, fish.weightKg());
            recordName.put(uuid, fish.effectiveName());
        }
        markDirty(uuid);
    }

    public double getTotalKg(UUID uuid) { return totalKg.getOrDefault(uuid, 0.0); }
    public double getRecordKg(UUID uuid) { return recordKg.getOrDefault(uuid, 0.0); }
    public String getRecordName(UUID uuid) { return recordName.getOrDefault(uuid, "Chưa có"); }
    public int getTotalCatches(UUID uuid) { return totalCatches.getOrDefault(uuid, 0); }
    public int getBossKills(UUID uuid) { return bossKills.getOrDefault(uuid, 0); }

    public boolean hasDiscovered(UUID uuid, String speciesId) {
        Set<String> set = discoveredSpecies.get(uuid);
        return set != null && speciesId != null && set.contains(speciesId);
    }

    public int getDiscoveredCount(UUID uuid) {
        Set<String> set = discoveredSpecies.get(uuid);
        return set == null ? 0 : set.size();
    }

    public Set<String> getDiscoveredSpecies(UUID uuid) {
        Set<String> set = discoveredSpecies.get(uuid);
        return set == null ? Set.of() : Collections.unmodifiableSet(set);
    }

    // ==================== Codex Completion Milestones (Buff vĩnh viễn — KHÔNG cấp Coin) ====================

    public static double computeCodexPercent(int discovered, int totalSpecies) {
        int safeTotal = Math.max(1, totalSpecies);
        return Math.max(0.0, Math.min(100.0, (Math.max(0, discovered) * 100.0) / safeTotal));
    }

    /**
     * +3% giá bán cá ở mốc 25%, +6% ở mốc 50%, +10% ở mốc 100% Sổ Tay.
     */
    public static double computeCodexSellBonus(int discovered, int totalSpecies) {
        int safeTotal = Math.max(1, totalSpecies);
        if (discovered >= safeTotal) return 0.10;
        double pct = computeCodexPercent(discovered, safeTotal);
        if (pct >= 50.0) return 0.06;
        if (pct >= 25.0) return 0.03;
        return 0.0;
    }

    /**
     * +5% tỉ lệ rơi nguyên liệu Boss ở mốc 50%, +10% ở mốc 100% Sổ Tay.
     */
    public static double computeCodexDropBonus(int discovered, int totalSpecies) {
        int safeTotal = Math.max(1, totalSpecies);
        if (discovered >= safeTotal) return 0.10;
        double pct = computeCodexPercent(discovered, safeTotal);
        if (pct >= 50.0) return 0.05;
        return 0.0;
    }

    /**
     * +10% tỉ lệ cá Đột Biến ở mốc 100% Sổ Tay.
     */
    public static double computeCodexMutationBonus(int discovered, int totalSpecies) {
        int safeTotal = Math.max(1, totalSpecies);
        return discovered >= safeTotal ? 0.10 : 0.0;
    }

    public double getCodexSellBonus(UUID uuid, int totalSpecies) {
        return computeCodexSellBonus(getDiscoveredCount(uuid), totalSpecies);
    }

    public double getCodexDropBonus(UUID uuid, int totalSpecies) {
        return computeCodexDropBonus(getDiscoveredCount(uuid), totalSpecies);
    }

    public double getCodexMutationBonus(UUID uuid, int totalSpecies) {
        return computeCodexMutationBonus(getDiscoveredCount(uuid), totalSpecies);
    }

    // ==================== Bảng Xếp Hạng (/ca top [kg|record|boss|codex]) ====================

    public List<TopEntry> getTopEntries(String category, int limit) {
        if (limit <= 0) return List.of();
        String cat = category == null ? "kg" : category.toLowerCase(Locale.ROOT);
        Set<UUID> all = collectAllUuids();
        List<TopEntry> rows = new ArrayList<>();
        for (UUID u : all) {
            double score;
            String detail;
            switch (cat) {
                case "record", "kyluc" -> {
                    score = getRecordKg(u);
                    detail = FishManager.plainTextOnly(getRecordName(u));
                }
                case "boss", "bosses" -> {
                    score = getBossKills(u);
                    detail = "Boss";
                }
                case "codex", "sotay" -> {
                    score = getDiscoveredCount(u);
                    detail = "loài";
                }
                default -> {
                    score = getTotalKg(u);
                    detail = getTotalCatches(u) + " con";
                }
            }
            if (score > 0.0) {
                rows.add(new TopEntry(u, getPlayerName(u), score, detail));
            }
        }
        rows.sort(Comparator.comparingDouble(TopEntry::score).reversed());
        return rows.size() > limit ? rows.subList(0, limit) : rows;
    }

    /**
     * Hệ thống Cấp Danh Hiệu (Tags) theo bộ sưu tập & chiến tích (không dùng cấp nghề XP).
     */
    public String getFisherTag(UUID uuid, int totalSpecies) {
        return computeFisherTag(getDiscoveredCount(uuid), getBossKills(uuid), getTotalCatches(uuid), totalSpecies);
    }

    public static String computeFisherTag(int discovered, int bosses, int catches, int totalSpecies) {
        int safeTotal = Math.max(1, totalSpecies);
        if (discovered >= safeTotal || (discovered >= 50 && bosses >= 25)) {
            return "<gradient:#FFD54F:#FF6F00><bold>★ NGƯ THẦN ★</bold></gradient>";
        }
        if (discovered >= 40 || bosses >= 15) {
            return "<#C084FC><bold>[Chinh Phục Hư Không]</bold>";
        }
        if (discovered >= 30 || bosses >= 8) {
            return "<#FF7043><bold>[Đồ Long Ngư Sư]</bold>";
        }
        if (discovered >= 20 || bosses >= 3) {
            return "<#38BDF8><bold>[Thợ Săn Biển Sâu]</bold>";
        }
        if (discovered >= 10 || catches >= 25) {
            return "<#4ADE80>[Ngư Dân Lão Luyện]";
        }
        return "<#94A3B8>[Tân Thủ Câu Cá]";
    }

    public FishingSkill getSkill(UUID uuid) {
        return equippedSkill.getOrDefault(uuid, FishingSkill.THAI_CUC);
    }

    public void setSkill(UUID uuid, FishingSkill skill) {
        equippedSkill.put(uuid, skill);
        markDirty(uuid);
    }

    public FishingSkill cycleSkill(UUID uuid) {
        FishingSkill next = getSkill(uuid).next();
        equippedSkill.put(uuid, next);
        markDirty(uuid);
        return next;
    }

    public boolean isHideHeldSelf(UUID uuid, boolean defaultVal) {
        return hideHeldSelf.getOrDefault(uuid, defaultVal);
    }

    public boolean toggleHideHeldSelf(UUID uuid, boolean defaultVal) {
        boolean next = !isHideHeldSelf(uuid, defaultVal);
        hideHeldSelf.put(uuid, next);
        markDirty(uuid);
        return next;
    }

    private void markDirty(UUID uuid) {
        if (sqliteEnabled) {
            dirtyUuids.add(uuid);
            PlayerSnapshot snap = buildPlayerSnapshot(uuid);
            if (dbExecutor != null && !dbExecutor.isShutdown()) {
                dbExecutor.submit(() -> {
                    upsertSqliteSync(snap);
                    dirtyUuids.remove(uuid);
                });
            }
        } else {
            saveAsync();
        }
    }

    private PlayerSnapshot buildPlayerSnapshot(UUID uuid) {
        Set<String> disc = discoveredSpecies.get(uuid);
        String discCsv = (disc == null || disc.isEmpty()) ? "" : String.join(",", disc);
        return new PlayerSnapshot(
                uuid,
                playerNames.getOrDefault(uuid, ""),
                totalKg.getOrDefault(uuid, 0.0),
                recordKg.getOrDefault(uuid, 0.0),
                recordName.getOrDefault(uuid, "Chưa có"),
                totalCatches.getOrDefault(uuid, 0),
                bossKills.getOrDefault(uuid, 0),
                discCsv,
                getSkill(uuid).id(),
                hideHeldSelf.getOrDefault(uuid, false)
        );
    }

    private synchronized void upsertSqliteSync(PlayerSnapshot s) {
        if (!sqliteEnabled || sqliteConn == null) return;
        String sql = """
                INSERT INTO player_stats (uuid, player_name, total_kg, record_kg, record_name, catches, boss_kills, discovered, skill, hide_held_self)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(uuid) DO UPDATE SET
                    player_name=excluded.player_name,
                    total_kg=excluded.total_kg,
                    record_kg=excluded.record_kg,
                    record_name=excluded.record_name,
                    catches=excluded.catches,
                    boss_kills=excluded.boss_kills,
                    discovered=excluded.discovered,
                    skill=excluded.skill,
                    hide_held_self=excluded.hide_held_self;
                """;
        try (PreparedStatement ps = sqliteConn.prepareStatement(sql)) {
            ps.setString(1, s.uuid.toString());
            ps.setString(2, s.playerName);
            ps.setDouble(3, s.totalKg);
            ps.setDouble(4, s.recordKg);
            ps.setString(5, s.recordName);
            ps.setInt(6, s.catches);
            ps.setInt(7, s.bossKills);
            ps.setString(8, s.discoveredCsv);
            ps.setString(9, s.skillId);
            ps.setInt(10, s.hideHeldSelf ? 1 : 0);
            ps.executeUpdate();
        } catch (SQLException ex) {
            plugin.getLogger().warning("Lỗi lưu SQLite stats cho " + s.uuid + ": " + ex.getMessage());
        }
    }

    public void saveAsync() {
        if (sqliteEnabled) return;
        dirty.set(true);
        if (flushScheduled.compareAndSet(false, true)) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                flushScheduled.set(false);
                if (dirty.compareAndSet(true, false)) {
                    long seq = saveSeq.incrementAndGet();
                    YamlConfiguration snapshot = buildYamlSnapshot();
                    plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> writeYamlSnapshot(snapshot, seq));
                }
            }, 100L);
        }
    }

    public void saveSync() {
        if (sqliteEnabled) {
            if (dbExecutor != null) {
                dbExecutor.shutdown();
                try {
                    dbExecutor.awaitTermination(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            for (UUID u : new ArrayList<>(dirtyUuids)) {
                upsertSqliteSync(buildPlayerSnapshot(u));
                dirtyUuids.remove(u);
            }
            closeSqliteQuietly();
            return;
        }
        dirty.set(false);
        long seq = saveSeq.incrementAndGet();
        writeYamlSnapshot(buildYamlSnapshot(), seq);
    }

    private void closeSqliteQuietly() {
        if (sqliteConn != null) {
            try { sqliteConn.close(); } catch (SQLException ignored) {}
            sqliteConn = null;
        }
    }

    private Set<UUID> collectAllUuids() {
        Set<UUID> allUsers = new HashSet<>();
        allUsers.addAll(playerNames.keySet());
        allUsers.addAll(totalKg.keySet());
        allUsers.addAll(recordKg.keySet());
        allUsers.addAll(recordName.keySet());
        allUsers.addAll(totalCatches.keySet());
        allUsers.addAll(bossKills.keySet());
        allUsers.addAll(equippedSkill.keySet());
        allUsers.addAll(hideHeldSelf.keySet());
        allUsers.addAll(discoveredSpecies.keySet());
        return allUsers;
    }

    private YamlConfiguration buildYamlSnapshot() {
        YamlConfiguration yml = new YamlConfiguration();
        for (UUID uuid : collectAllUuids()) {
            String k = uuid.toString();
            String name = playerNames.get(uuid);
            if (name != null && !name.isBlank()) yml.set(k + ".name", name);
            yml.set(k + ".total-kg", totalKg.getOrDefault(uuid, 0.0));
            yml.set(k + ".record-kg", recordKg.getOrDefault(uuid, 0.0));
            yml.set(k + ".record-name", recordName.getOrDefault(uuid, "Chưa có"));
            yml.set(k + ".catches", totalCatches.getOrDefault(uuid, 0));
            yml.set(k + ".boss-kills", bossKills.getOrDefault(uuid, 0));
            Set<String> disc = discoveredSpecies.get(uuid);
            if (disc != null && !disc.isEmpty()) {
                yml.set(k + ".discovered", String.join(",", disc));
            }
            yml.set(k + ".skill", getSkill(uuid).id());
            yml.set(k + ".hide-held-self", hideHeldSelf.getOrDefault(uuid, false));
        }
        return yml;
    }

    private synchronized void writeYamlSnapshot(YamlConfiguration yml, long seq) {
        if (seq < lastWrittenSeq) return;
        try {
            if (!plugin.getDataFolder().exists()) {
                plugin.getDataFolder().mkdirs();
            }
            File tmp = new File(yamlFile.getParentFile(), yamlFile.getName() + ".tmp");
            yml.save(tmp);
            try {
                Files.move(tmp.toPath(), yamlFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicEx) {
                Files.move(tmp.toPath(), yamlFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            lastWrittenSeq = seq;
        } catch (IOException ex) {
            dirty.set(true);
            plugin.getLogger().warning("Không thể lưu stats.yml: " + ex.getMessage());
        }
    }
}
