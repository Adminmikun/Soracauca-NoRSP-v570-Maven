package vn.soramc.soracauca.model;

public record CaughtFish(
        String speciesId,
        String originalName,
        String customName,
        double weightKg,
        double scale,
        SizeTier sizeTier,
        double price,
        String catcherName,
        long caughtEpochSec,
        boolean cooked,
        boolean netherStar,
        FishMutation mutation
) {
    public CaughtFish(
            String speciesId,
            String originalName,
            String customName,
            double weightKg,
            double scale,
            SizeTier sizeTier,
            double price,
            String catcherName,
            long caughtEpochSec,
            boolean cooked,
            boolean netherStar
    ) {
        this(speciesId, originalName, customName, weightKg, scale, sizeTier, price,
                catcherName, caughtEpochSec, cooked, netherStar, FishMutation.NONE);
    }

    public CaughtFish {
        if (mutation == null) mutation = FishMutation.NONE;
    }

    public String effectiveName() {
        return (customName != null && !customName.isBlank()) ? customName : originalName;
    }

    public boolean isRenamed() {
        return customName != null && !customName.isBlank() && !customName.equals(originalName);
    }
}
