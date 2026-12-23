package vn.soramc.soracauca.model;

public enum CombatMode {
    TIMING,
    HIT_ON_BITE;

    public static CombatMode parse(String raw) {
        if (raw == null) return TIMING;
        return switch (raw.trim().toUpperCase()) {
            case "HIT_ON_BITE", "VANILLA_BOSS", "BITE" -> HIT_ON_BITE;
            default -> TIMING;
        };
    }
}
