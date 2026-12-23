package vn.soramc.soracauca.model;

public enum FishingSkill {
    THAI_CUC("thai_cuc", "<#4FC3F7>Thái Cực Điếu Pháp", 12),
    VAN_CO("van_co", "<#FF8A65>Vạn Cổ Tiệt Thương", 15),
    DINH_HAI("dinh_hai", "<#FFD54F>Định Hải Thần Châm", 14);

    private final String id;
    private final String defaultDisplayName;
    private final int defaultCooldownSeconds;

    FishingSkill(String id, String defaultDisplayName, int defaultCooldownSeconds) {
        this.id = id;
        this.defaultDisplayName = defaultDisplayName;
        this.defaultCooldownSeconds = defaultCooldownSeconds;
    }

    public String id() { return id; }
    public String defaultDisplayName() { return defaultDisplayName; }
    public int defaultCooldownSeconds() { return defaultCooldownSeconds; }

    public static FishingSkill fromId(String id) {
        if (id == null) return THAI_CUC;
        for (FishingSkill skill : values()) {
            if (skill.id.equalsIgnoreCase(id)) {
                return skill;
            }
        }
        return THAI_CUC;
    }

    public FishingSkill next() {
        FishingSkill[] all = values();
        return all[(this.ordinal() + 1) % all.length];
    }
}
