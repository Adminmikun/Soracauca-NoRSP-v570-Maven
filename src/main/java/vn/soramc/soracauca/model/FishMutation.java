package vn.soramc.soracauca.model;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Hệ thống 4 Biến Dị Cá (100% metadata-driven, tương thích hoàn hảo Java + Bedrock/Geyser v2 + NoRSP/RSP).
 */
public enum FishMutation {
    NONE("none", "", "", 1.0, 1.0),
    GOLDEN("golden", "Hoàng Kim", "<#FFD54F>", 1.25, 1.25),
    ANCIENT("ancient", "Cổ Đại", "<#A78BFA>", 1.15, 1.50),
    ALBINO("albino", "Bạch Tạng", "<#F8FAFC>", 1.20, 1.40),
    CURSED("cursed", "Nguyền Rủa", "<#F43F5E>", 1.35, 2.00);

    private final String id;
    private final String label;
    private final String colorTag;
    private final double priceMultiplier;
    private final double dropRateMultiplier;

    FishMutation(String id, String label, String colorTag, double priceMultiplier, double dropRateMultiplier) {
        this.id = id;
        this.label = label;
        this.colorTag = colorTag;
        this.priceMultiplier = priceMultiplier;
        this.dropRateMultiplier = dropRateMultiplier;
    }

    public String id() { return id; }
    public String label() { return label; }
    public String colorTag() { return colorTag; }
    public double priceMultiplier() { return priceMultiplier; }
    public double dropRateMultiplier() { return dropRateMultiplier; }
    public boolean isMutated() { return this != NONE; }

    public String formattedBadge() {
        return isMutated() ? colorTag + "<bold>[" + label + "]</bold>" : "";
    }

    public static FishMutation fromId(String id) {
        if (id == null || id.isBlank()) return NONE;
        for (FishMutation m : values()) {
            if (m.id.equalsIgnoreCase(id.trim())) return m;
        }
        return NONE;
    }

    public static FishMutation rollMutation(double baseChance, double multiplier) {
        double chance = Math.max(0.0, Math.min(0.65, baseChance * Math.max(0.1, multiplier)));
        if (ThreadLocalRandom.current().nextDouble() >= chance) return NONE;
        double r = ThreadLocalRandom.current().nextDouble();
        if (r < 0.40) return GOLDEN;
        if (r < 0.70) return ANCIENT;
        if (r < 0.88) return ALBINO;
        return CURSED;
    }
}
