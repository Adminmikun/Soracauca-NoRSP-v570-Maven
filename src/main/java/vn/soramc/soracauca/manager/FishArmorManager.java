package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.trim.ArmorTrim;
import org.bukkit.inventory.meta.trim.TrimMaterial;
import org.bukkit.inventory.meta.trim.TrimPattern;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Hệ thống Giáp Cá v5.1.0:
 * - 4 cấp giáp tượng trưng 4 màu Armor Trim Vanilla (Xanh, Đỏ, Tím, Vàng) tương thích 100% Java & Bedrock.
 * - Mỗi cấp có số lượng hiệu ứng ngẫu nhiên & khoảng sức mạnh riêng:
 *   + Cấp 1 (Xanh Hải Lam): 1 hiệu ứng ngẫu nhiên, sức mạnh 85% - 105%
 *   + Cấp 2 (Đỏ Huyết Ngư): 2 hiệu ứng ngẫu nhiên, sức mạnh 92% - 112%
 *   + Cấp 3 (Tím Hư Không): 3 hiệu ứng ngẫu nhiên, sức mạnh 100% - 120%
 *   + Cấp 4 (Vàng Thần Ngư - MAX): FULL toàn bộ 5/5 hiệu ứng, sức mạnh 110% - 130%
 * - Người chơi không thấy cấp độ/hiệu ứng khi đang chế; chỉ roll sau khi trừ nguyên liệu và trao thẳng vào túi đồ.
 * - Full sẵn Enchant Vanilla, khóa cứng re-trim trên Smithing Table, hỗ trợ nâng cấp Coin tối đa +10.
 */
public final class FishArmorManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    public static final int MAX_UPGRADE_LEVEL = 10;

    public enum ArmorEffect {
        ABSORPTION("absorption", "<#FACC15>❤ Hấp Thụ Đòn"),
        DAMAGE_REDUCTION("damage_reduction", "<#60A5FA>🛡 Giảm Sát Thương Cá"),
        FAST_REGEN("fast_regen", "<#F472B6>✚ Hồi Máu Nhanh"),
        KNOCKBACK_RESIST("knockback_resist", "<#34D399>⚓ Kháng Đẩy Lùi & Kéo"),
        RESISTANCE_SHRED("resistance_shred", "<#C084FC>✦ Đề Kháng & Kháng Phá Giáp");

        private final String id;
        private final String displayName;

        ArmorEffect(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public String id() { return id; }
        public String displayName() { return displayName; }

        public static ArmorEffect fromId(String s) {
            if (s == null || s.isBlank()) return null;
            for (ArmorEffect e : values()) {
                if (e.id.equalsIgnoreCase(s.trim())) return e;
            }
            return null;
        }
    }

    public enum ArmorTier {
        GREEN(1, "green", "<#4ADE80>", "Cấp 1 • Xanh Hải Lam", 0.48,
                1, 85, 105,
                0.06, 0.08, 1.0, 0.08, 600),
        RED(2, "red", "<#F87171>", "Cấp 2 • Đỏ Huyết Ngư", 0.28,
                2, 92, 112,
                0.09, 0.12, 1.5, 0.12, 850),
        PURPLE(3, "purple", "<#C084FC>", "Cấp 3 • Tím Hư Không", 0.16,
                3, 100, 120,
                0.12, 0.16, 2.0, 0.16, 1150),
        GOLD(4, "gold", "<#FACC15>", "Cấp 4 • Vàng Thần Ngư", 0.08,
                ArmorEffect.values().length, 110, 130,
                0.15, 0.20, 2.5, 0.22, 1500);

        private final int level;
        private final String id;
        private final String colorTag;
        private final String label;
        private final double rollWeight;
        private final int effectCount;
        private final int minPowerPct;
        private final int maxPowerPct;
        private final double damageReduction;
        private final double knockbackResist;
        private final double absorbHearts;
        private final double shredResist;
        private final int baseMaxDamage;

        ArmorTier(int level, String id, String colorTag, String label, double rollWeight,
                  int effectCount, int minPowerPct, int maxPowerPct,
                  double damageReduction, double knockbackResist, double absorbHearts,
                  double shredResist, int baseMaxDamage) {
            this.level = level;
            this.id = id;
            this.colorTag = colorTag;
            this.label = label;
            this.rollWeight = rollWeight;
            this.effectCount = effectCount;
            this.minPowerPct = minPowerPct;
            this.maxPowerPct = maxPowerPct;
            this.damageReduction = damageReduction;
            this.knockbackResist = knockbackResist;
            this.absorbHearts = absorbHearts;
            this.shredResist = shredResist;
            this.baseMaxDamage = baseMaxDamage;
        }

        public int level() { return level; }
        public String id() { return id; }
        public String colorTag() { return colorTag; }
        public String label() { return label; }
        public double rollWeight() { return rollWeight; }
        public int effectCount() { return effectCount; }
        public int minPowerPct() { return minPowerPct; }
        public int maxPowerPct() { return maxPowerPct; }
        public TrimMaterial trimMaterial() {
            return switch (this) {
                case GREEN -> TrimMaterial.EMERALD;
                case RED -> TrimMaterial.REDSTONE;
                case PURPLE -> TrimMaterial.AMETHYST;
                case GOLD -> TrimMaterial.GOLD;
            };
        }
        public TrimPattern trimPattern() {
            return switch (this) {
                case GREEN -> TrimPattern.TIDE;
                case RED -> TrimPattern.RIB;
                case PURPLE -> TrimPattern.EYE;
                case GOLD -> TrimPattern.SILENCE;
            };
        }
        public double damageReduction() { return damageReduction; }
        public double knockbackResist() { return knockbackResist; }
        public double absorbHearts() { return absorbHearts; }
        public double shredResist() { return shredResist; }
        public int baseMaxDamage() { return baseMaxDamage; }

        public static ArmorTier fromLevel(int lvl) {
            for (ArmorTier t : values()) {
                if (t.level == lvl) return t;
            }
            return GREEN;
        }

        public static ArmorTier fromId(String s) {
            if (s == null) return null;
            for (ArmorTier t : values()) {
                if (t.id.equalsIgnoreCase(s) || String.valueOf(t.level).equals(s)) return t;
            }
            return null;
        }

        public static ArmorTier rollRandom(double roll01) {
            double r = Math.max(0.0, Math.min(0.999999, roll01));
            double acc = 0.0;
            for (ArmorTier t : values()) {
                acc += t.rollWeight;
                if (r < acc) return t;
            }
            return GREEN;
        }
    }

    public enum ArmorSlot {
        HELMET("helmet", "Mũ Giáp Cá", Material.NETHERITE_HELMET,
                Map.of("NETHERITE_HELMET", 1, "MAT:ancient_fin", 2, "MAT:boss_fang", 2, "MAT:ocean_pearl", 1)),
        CHESTPLATE("chestplate", "Áo Giáp Cá", Material.NETHERITE_CHESTPLATE,
                Map.of("NETHERITE_CHESTPLATE", 1, "MAT:ancient_fin", 3, "MAT:boss_fang", 2, "MAT:ocean_pearl", 1, "MAT:infernal_core", 1, "MAT:void_crystal", 1)),
        LEGGINGS("leggings", "Quần Giáp Cá", Material.NETHERITE_LEGGINGS,
                Map.of("NETHERITE_LEGGINGS", 1, "MAT:ancient_fin", 2, "MAT:boss_fang", 2, "MAT:infernal_core", 1, "MAT:void_crystal", 1)),
        BOOTS("boots", "Giày Giáp Cá", Material.NETHERITE_BOOTS,
                Map.of("NETHERITE_BOOTS", 1, "MAT:ancient_fin", 2, "MAT:boss_fang", 2, "MAT:ocean_pearl", 1, "MAT:void_crystal", 1));

        private final String id;
        private final String displayName;
        private final Material material;
        private final Map<String, Integer> recipeRequirements;

        ArmorSlot(String id, String displayName, Material material, Map<String, Integer> recipeRequirements) {
            this.id = id;
            this.displayName = displayName;
            this.material = material;
            this.recipeRequirements = recipeRequirements;
        }

        public String id() { return id; }
        public String displayName() { return displayName; }
        public Material material() { return material; }
        public Map<String, Integer> recipeRequirements() { return recipeRequirements; }

        public static ArmorSlot fromId(String s) {
            if (s == null) return null;
            for (ArmorSlot slot : values()) {
                if (slot.id.equalsIgnoreCase(s)) return slot;
            }
            return null;
        }
    }

    public record ArmorStats(
            int piecesWorn,
            double damageReduction,   // 0.0 .. 0.50
            double knockbackResist,   // 0.0 .. 0.88
            double shredResist,       // 0.0 .. 0.80
            int absorptionAmplifier,  // -1 nếu không có, 0..3
            int regenAmplifier,       // -1 nếu không có, 0..2
            int resistanceAmplifier   // -1 nếu không có, 0..1
    ) {
        public static final ArmorStats NONE = new ArmorStats(0, 0.0, 0.0, 0.0, -1, -1, -1);
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final Map<UUID, Long> regenCooldowns = new ConcurrentHashMap<>();

    public FishArmorManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
    }

    /**
     * Pure helper (unit-testable): roll ngẫu nhiên đúng số hiệu ứng theo cấp giáp (Cấp 4 = FULL 5/5).
     */
    public static EnumSet<ArmorEffect> rollEffectsForTier(ArmorTier tier, Random rng) {
        ArmorTier safe = tier != null ? tier : ArmorTier.GREEN;
        int count = Math.min(ArmorEffect.values().length, Math.max(1, safe.effectCount()));
        if (count >= ArmorEffect.values().length) {
            return EnumSet.allOf(ArmorEffect.class);
        }
        List<ArmorEffect> pool = new ArrayList<>(Arrays.asList(ArmorEffect.values()));
        Collections.shuffle(pool, rng != null ? rng : ThreadLocalRandom.current());
        EnumSet<ArmorEffect> chosen = EnumSet.noneOf(ArmorEffect.class);
        for (int i = 0; i < count; i++) {
            chosen.add(pool.get(i));
        }
        return chosen;
    }

    /**
     * Pure helper (unit-testable): roll % sức mạnh ngẫu nhiên trong biên độ riêng của từng cấp.
     */
    public static int rollPowerPercent(ArmorTier tier, Random rng) {
        ArmorTier safe = tier != null ? tier : ArmorTier.GREEN;
        int lo = safe.minPowerPct();
        int hi = safe.maxPowerPct();
        if (hi <= lo) return lo;
        Random r = rng != null ? rng : ThreadLocalRandom.current();
        return lo + r.nextInt(hi - lo + 1);
    }

    public static String encodeEffects(Set<ArmorEffect> effects) {
        if (effects == null || effects.isEmpty()) return "";
        List<String> ids = new ArrayList<>();
        for (ArmorEffect e : ArmorEffect.values()) {
            if (effects.contains(e)) ids.add(e.id());
        }
        return String.join(",", ids);
    }

    public static EnumSet<ArmorEffect> decodeEffects(String csv, ArmorTier fallbackTier) {
        EnumSet<ArmorEffect> set = EnumSet.noneOf(ArmorEffect.class);
        if (csv != null && !csv.isBlank()) {
            for (String part : csv.split(",")) {
                ArmorEffect e = ArmorEffect.fromId(part);
                if (e != null) set.add(e);
            }
        }
        if (set.isEmpty()) {
            // Tương thích ngược cho giáp cũ không có tag fish_armor_effects
            ArmorTier safe = fallbackTier != null ? fallbackTier : ArmorTier.GREEN;
            ArmorEffect[] all = ArmorEffect.values();
            int n = Math.min(all.length, Math.max(1, safe.effectCount()));
            for (int i = 0; i < n; i++) set.add(all[i]);
        }
        return set;
    }

    public ItemStack createFishArmor(ArmorSlot slot, ArmorTier tier) {
        EnumSet<ArmorEffect> rolledEffects = rollEffectsForTier(tier, ThreadLocalRandom.current());
        int rolledPowerPct = rollPowerPercent(tier, ThreadLocalRandom.current());
        return createFishArmor(slot, tier, rolledEffects, rolledPowerPct);
    }

    public ItemStack createFishArmor(ArmorSlot slot, ArmorTier tier, Set<ArmorEffect> effects, int powerPct) {
        ItemStack item = new ItemStack(slot.material(), 1);
        ItemMeta meta = item.getItemMeta();

        // Full sẵn Enchant Vanilla chuẩn cho từng món
        meta.addEnchant(Enchantment.PROTECTION, 4, true);
        meta.addEnchant(Enchantment.UNBREAKING, 3, true);
        meta.addEnchant(Enchantment.MENDING, 1, true);
        switch (slot) {
            case HELMET -> {
                meta.addEnchant(Enchantment.RESPIRATION, 3, true);
                meta.addEnchant(Enchantment.AQUA_AFFINITY, 1, true);
            }
            case CHESTPLATE -> meta.addEnchant(Enchantment.THORNS, 3, true);
            case LEGGINGS -> meta.addEnchant(Enchantment.SWIFT_SNEAK, 3, true);
            case BOOTS -> {
                meta.addEnchant(Enchantment.DEPTH_STRIDER, 3, true);
                meta.addEnchant(Enchantment.FEATHER_FALLING, 4, true);
                meta.addEnchant(Enchantment.SOUL_SPEED, 3, true);
            }
        }

        // Gắn Armor Trim theo cấp màu (Xanh / Đỏ / Tím / Vàng)
        if (meta instanceof ArmorMeta armorMeta) {
            armorMeta.setTrim(new ArmorTrim(tier.trimMaterial(), tier.trimPattern()));
        }

        int clampedPower = Math.max(50, Math.min(160, powerPct));
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.fishArmorSlot, PersistentDataType.STRING, slot.id());
        pdc.set(keys.fishArmorTier, PersistentDataType.INTEGER, tier.level());
        pdc.set(keys.fishArmorEffects, PersistentDataType.STRING, encodeEffects(effects));
        pdc.set(keys.fishArmorPowerPct, PersistentDataType.INTEGER, clampedPower);
        pdc.set(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
        pdc.set(keys.upgDurability, PersistentDataType.INTEGER, 0);
        pdc.set(keys.upgStatB, PersistentDataType.INTEGER, 0);
        pdc.set(keys.upgStatC, PersistentDataType.INTEGER, 0);
        pdc.set(keys.upgStatD, PersistentDataType.INTEGER, 0);

        item.setItemMeta(meta);
        refreshArmorVisuals(item);
        return item;
    }

    public EnumSet<ArmorEffect> getArmorEffects(ItemStack item) {
        if (!isFishArmor(item)) return EnumSet.noneOf(ArmorEffect.class);
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        ArmorTier tier = ArmorTier.fromLevel(pdc.getOrDefault(keys.fishArmorTier, PersistentDataType.INTEGER, 1));
        String csv = pdc.get(keys.fishArmorEffects, PersistentDataType.STRING);
        return decodeEffects(csv, tier);
    }

    public int getArmorPowerPct(ItemStack item) {
        if (!isFishArmor(item)) return 100;
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        return Math.max(50, Math.min(160, pdc.getOrDefault(keys.fishArmorPowerPct, PersistentDataType.INTEGER, 100)));
    }

    public void refreshArmorVisuals(ItemStack item) {
        if (!isFishArmor(item)) return;
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        ArmorSlot slot = ArmorSlot.fromId(pdc.get(keys.fishArmorSlot, PersistentDataType.STRING));
        ArmorTier tier = ArmorTier.fromLevel(pdc.getOrDefault(keys.fishArmorTier, PersistentDataType.INTEGER, 1));
        if (slot == null) return;

        EnumSet<ArmorEffect> effects = decodeEffects(pdc.get(keys.fishArmorEffects, PersistentDataType.STRING), tier);
        int powerPct = Math.max(50, Math.min(160, pdc.getOrDefault(keys.fishArmorPowerPct, PersistentDataType.INTEGER, 100)));
        double powerMult = powerPct / 100.0;

        int upgTotal = pdc.getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
        int upgDur = pdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        int upgDmgRed = pdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
        int upgAbsorb = pdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
        int upgKb = pdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);

        // Khóa cứng Armor Trim đúng màu cấp giáp
        if (meta instanceof ArmorMeta armorMeta) {
            armorMeta.setTrim(new ArmorTrim(tier.trimMaterial(), tier.trimPattern()));
        }

        int maxDmg = (int) Math.round(tier.baseMaxDamage() * powerMult) + upgDur * 140;
        if (meta instanceof Damageable dmg) {
            dmg.setMaxDamage(maxDmg);
        }

        String upgBadge = upgTotal > 0 ? " <gold><bold>[+" + upgTotal + "]</bold>" : "";
        meta.displayName(MM.deserialize(tier.colorTag() + "<bold>" + slot.displayName() + " • " + tier.label() + "</bold>" + upgBadge)
                .decoration(TextDecoration.ITALIC, false));

        List<Component> lore = new ArrayList<>();
        lore.add(MM.deserialize("<gray>Phẩm chất: " + tier.colorTag() + "<bold>" + tier.label() + "</bold>  <dark_gray>│  <gray>Sức mạnh: <aqua><bold>" + powerPct + "%</bold>")
                .decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<gray>Cường hóa: <gold>" + upgTotal + "/" + MAX_UPGRADE_LEVEL + "  <dark_gray>│  <gray>Độ bền: <white>" + maxDmg)
                .decoration(TextDecoration.ITALIC, false));

        String effHeader = effects.size() >= ArmorEffect.values().length
                ? "<#FACC15><bold>★ FULL HIỆU ỨNG (" + effects.size() + "/5):</bold>"
                : "<aqua><bold>✦ Hiệu ứng ngẫu nhiên (" + effects.size() + "/5):</bold>";
        lore.add(MM.deserialize(effHeader).decoration(TextDecoration.ITALIC, false));

        if (effects.contains(ArmorEffect.DAMAGE_REDUCTION)) {
            double drPct = (tier.damageReduction() * powerMult + upgDmgRed * 0.015) * 100.0;
            lore.add(MM.deserialize(String.format("  <#60A5FA>▪ Giảm sát thương cá: <white>%.1f%%", drPct)).decoration(TextDecoration.ITALIC, false));
        }
        if (effects.contains(ArmorEffect.ABSORPTION)) {
            double absHearts = tier.absorbHearts() * powerMult + upgAbsorb * 0.4;
            lore.add(MM.deserialize(String.format("  <#FACC15>▪ Hấp thụ đòn đánh: <white>+%.1f tim vàng", absHearts)).decoration(TextDecoration.ITALIC, false));
        }
        if (effects.contains(ArmorEffect.FAST_REGEN)) {
            lore.add(MM.deserialize("  <#F472B6>▪ Hồi máu nhanh khi nhận sát thương từ cá").decoration(TextDecoration.ITALIC, false));
        }
        if (effects.contains(ArmorEffect.KNOCKBACK_RESIST)) {
            double kbPct = (tier.knockbackResist() * powerMult + upgKb * 0.025) * 100.0;
            lore.add(MM.deserialize(String.format("  <#34D399>▪ Kháng đẩy lùi & kéo dìm: <white>%.1f%%", kbPct)).decoration(TextDecoration.ITALIC, false));
        }
        if (effects.contains(ArmorEffect.RESISTANCE_SHRED)) {
            double shPct = (tier.shredResist() * powerMult + upgDur * 0.03) * 100.0;
            lore.add(MM.deserialize(String.format("  <#C084FC>▪ Đề kháng & Kháng phá giáp: <white>%.1f%%", shPct)).decoration(TextDecoration.ITALIC, false));
        }

        if (upgTotal > 0) {
            lore.add(MM.deserialize("<gray>Chỉ số cường hóa: <aqua>Bền+" + upgDur + " <gray>| <green>GiảmST+" + upgDmgRed
                    + " <gray>| <light_purple>HấpThụ+" + upgAbsorb + " <gray>| <yellow>DẻoDai+" + upgKb)
                    .decoration(TextDecoration.ITALIC, false));
        }
        lore.add(MM.deserialize("<dark_gray>🔒 Đã khóa màu trang trí (không thể đổi Trim trên Bàn Rèn)")
                .decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<#607D8B>✧ Full Enchant Vanilla • Nâng cấp bằng Coin tại /ca upgrade")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        item.setItemMeta(meta);
    }

    public boolean isFishArmor(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(keys.fishArmorSlot, PersistentDataType.STRING);
    }

    public ArmorTier getArmorTier(ItemStack item) {
        if (!isFishArmor(item)) return null;
        int lvl = item.getItemMeta().getPersistentDataContainer().getOrDefault(keys.fishArmorTier, PersistentDataType.INTEGER, 1);
        return ArmorTier.fromLevel(lvl);
    }

    /**
     * Tính tỉ lệ kháng phá giáp cho từng mảnh giáp (đồng bộ 100% giữa Lore, computeWornStats và shredPlayerArmor).
     */
    public double computePieceShredResist(ItemStack piece) {
        if (!isFishArmor(piece)) return 0.0;
        PersistentDataContainer pdc = piece.getItemMeta().getPersistentDataContainer();
        ArmorTier tier = ArmorTier.fromLevel(pdc.getOrDefault(keys.fishArmorTier, PersistentDataType.INTEGER, 1));
        EnumSet<ArmorEffect> effects = decodeEffects(pdc.get(keys.fishArmorEffects, PersistentDataType.STRING), tier);
        double powerMult = Math.max(50, Math.min(160, pdc.getOrDefault(keys.fishArmorPowerPct, PersistentDataType.INTEGER, 100))) / 100.0;
        int upgDur = pdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        double resist = effects.contains(ArmorEffect.RESISTANCE_SHRED)
                ? (tier.shredResist() * powerMult + upgDur * 0.03)
                : (upgDur * 0.025);
        return Math.min(0.80, resist);
    }

    public ArmorStats computeWornStats(Player player) {
        if (player == null) return ArmorStats.NONE;
        ItemStack[] armor = player.getInventory().getArmorContents();
        if (armor == null) return ArmorStats.NONE;

        int pieces = 0;
        double totalDr = 0.0;
        double totalKb = 0.0;
        double totalShred = 0.0;
        double totalAbsorb = 0.0;
        int absorbPieces = 0;
        int regenPieces = 0;
        int resistPieces = 0;
        int maxRegenTier = 0;
        int minRegenTier = Integer.MAX_VALUE;
        int maxResistTier = 0;
        int totalAbsorbUpg = 0;

        for (ItemStack piece : armor) {
            if (!isFishArmor(piece)) continue;
            pieces++;
            PersistentDataContainer pdc = piece.getItemMeta().getPersistentDataContainer();
            ArmorTier tier = ArmorTier.fromLevel(pdc.getOrDefault(keys.fishArmorTier, PersistentDataType.INTEGER, 1));
            EnumSet<ArmorEffect> effects = decodeEffects(pdc.get(keys.fishArmorEffects, PersistentDataType.STRING), tier);
            double powerMult = Math.max(50, Math.min(160, pdc.getOrDefault(keys.fishArmorPowerPct, PersistentDataType.INTEGER, 100))) / 100.0;

            int upgDur = pdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
            int upgDr = pdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
            int upgAbs = pdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
            int upgKb = pdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);

            if (effects.contains(ArmorEffect.DAMAGE_REDUCTION)) {
                totalDr += tier.damageReduction() * powerMult + upgDr * 0.015;
            } else if (upgDr > 0) {
                totalDr += upgDr * 0.012;
            }

            if (effects.contains(ArmorEffect.KNOCKBACK_RESIST)) {
                totalKb += tier.knockbackResist() * powerMult + upgKb * 0.025;
            } else if (upgKb > 0) {
                totalKb += upgKb * 0.020;
            }

            if (effects.contains(ArmorEffect.RESISTANCE_SHRED)) {
                totalShred += tier.shredResist() * powerMult + upgDur * 0.03;
                resistPieces++;
                if (tier.level() > maxResistTier) maxResistTier = tier.level();
            } else if (upgDur > 0) {
                totalShred += upgDur * 0.025;
            }

            if (effects.contains(ArmorEffect.ABSORPTION)) {
                totalAbsorb += tier.absorbHearts() * powerMult + upgAbs * 0.4;
                absorbPieces++;
                totalAbsorbUpg += upgAbs;
            } else if (upgAbs > 0) {
                totalAbsorb += upgAbs * 0.3;
                totalAbsorbUpg += upgAbs;
            }

            if (effects.contains(ArmorEffect.FAST_REGEN)) {
                regenPieces++;
                if (tier.level() > maxRegenTier) maxRegenTier = tier.level();
                if (tier.level() < minRegenTier) minRegenTier = tier.level();
            }
        }
        if (pieces == 0) return ArmorStats.NONE;

        int absAmp = (absorbPieces > 0)
                ? Math.min(3, Math.max(0, (int) Math.floor(totalAbsorb / 2.5)))
                : -1;

        int regAmp = -1;
        if (regenPieces > 0) {
            regAmp = (regenPieces >= 3 || maxRegenTier >= 3 || totalAbsorbUpg >= 4) ? 1 : 0;
            if (regenPieces == 4 && minRegenTier >= 4) regAmp = 2;
        }

        int resAmp = -1;
        if (resistPieces > 0) {
            resAmp = (resistPieces >= 3 && maxResistTier >= 3) ? 1 : 0;
        }

        return new ArmorStats(
                pieces,
                Math.min(0.62, totalDr),
                Math.min(0.94, totalKb),
                Math.min(0.90, totalShred),
                absAmp,
                regAmp,
                resAmp
        );
    }

    /**
     * Kích hoạt các hiệu ứng Giáp Cá mà người chơi thực sự sở hữu trên bộ giáp đang mặc khi nhận sát thương từ cá.
     */
    public void onPlayerDamagedByFish(Player player, ArmorStats stats) {
        if (player == null || stats == null || stats.piecesWorn() <= 0) return;
        if (stats.regenAmplifier() < 0 && stats.absorptionAmplifier() < 0 && stats.resistanceAmplifier() < 0) return;
        long now = System.currentTimeMillis();
        Long last = regenCooldowns.get(player.getUniqueId());
        if (last != null && (now - last) < 4500L) return;
        regenCooldowns.put(player.getUniqueId(), now);

        if (stats.regenAmplifier() >= 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 60, stats.regenAmplifier(), true, false));
        }
        if (stats.absorptionAmplifier() >= 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 160, stats.absorptionAmplifier(), true, false));
        }
        if (stats.resistanceAmplifier() >= 0) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, stats.resistanceAmplifier(), true, false));
        }
        player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_NETHERITE, 0.65f, 1.35f);
    }

    // === CHẶN TUYỆT ĐỐI TRANG TRÍ LẠI (RE-TRIM) GIÁP CÁ TRÊN BÀN RÈN (SMITHING TABLE) ===

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        regenCooldowns.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareGrindstone(PrepareGrindstoneEvent event) {
        if (isFishArmor(event.getInventory().getUpperItem()) || isFishArmor(event.getInventory().getLowerItem())) {
            event.setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareSmithing(PrepareSmithingEvent event) {
        SmithingInventory inv = event.getInventory();
        for (ItemStack slot : inv.getContents()) {
            if (isFishArmor(slot)) {
                event.setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSmithingClick(InventoryClickEvent event) {
        if (!(event.getInventory() instanceof SmithingInventory smithInv)) return;
        if (event.getRawSlot() != 3) return; // Ô kết quả Bàn Rèn
        for (int i = 0; i < 3; i++) {
            if (isFishArmor(smithInv.getItem(i))) {
                event.setCancelled(true);
                smithInv.setResult(null);
                if (event.getWhoClicked() instanceof Player p) {
                    p.sendMessage(MM.deserialize(config.prefix()
                            + "<red>Giáp Cá đã khóa màu trang trí theo cấp phẩm chất, không thể đổi Trim trên Bàn Rèn!"));
                }
                return;
            }
        }
    }

    public ArmorTier rollRandomTier() {
        return ArmorTier.rollRandom(ThreadLocalRandom.current().nextDouble());
    }
}
