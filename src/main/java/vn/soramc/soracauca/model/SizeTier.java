package vn.soramc.soracauca.model;

public enum SizeTier {
    TINY("Tí Hon", "Cỡ Siêu Nhỏ", "<gray>", 0.5, 0.8, 0.8),
    NORMAL("Bình Thường", "Cỡ Thường", "<white>", 0.8, 1.4, 1.0),
    SMALL_MOB("Cỡ Nhỏ+", "Cỡ Nhỏ+", "<green>", 1.4, 2.5, 1.15),
    MEDIUM_MOB("Cỡ Trung", "Cỡ Trung", "<aqua>", 2.5, 4.0, 1.35),
    COW("Cỡ Lớn", "Cỡ Lớn", "<yellow>", 4.0, 6.5, 1.6),
    GOLEM("Đại Thủy Quái", "Cỡ Khổng Lồ", "<gold>", 6.5, 9.5, 1.9),
    GHAST("Cự Ngư", "Cỡ Cự Ngư", "<light_purple>", 9.5, 12.5, 2.3),
    DRAGON("Vạn Cân", "Cỡ Thần Thú Vạn Cân", "<#FF5252><bold>", 12.5, 16.0, 2.8);

    private final String title;
    private final String sizeLabel;
    private final String colorTag;
    private final double minScale;
    private final double maxScale;
    private final double priceMultiplier;

    SizeTier(String title, String sizeLabel, String colorTag, double minScale, double maxScale, double priceMultiplier) {
        this.title = title;
        this.sizeLabel = sizeLabel;
        this.colorTag = colorTag;
        this.minScale = minScale;
        this.maxScale = maxScale;
        this.priceMultiplier = priceMultiplier;
    }

    public String title() { return title; }
    public String mobComparison() { return sizeLabel; }
    public String sizeLabel() { return sizeLabel; }
    public String colorTag() { return colorTag; }
    public double minScale() { return minScale; }
    public double maxScale() { return maxScale; }
    public double priceMultiplier() { return priceMultiplier; }

    public static SizeTier fromScale(double scale) {
        for (SizeTier tier : values()) {
            if (scale <= tier.maxScale) {
                return tier;
            }
        }
        return DRAGON;
    }

    public boolean isAtLeast(SizeTier other) {
        return this.ordinal() >= other.ordinal();
    }
}
