package vn.soramc.soracauca.model;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import java.util.List;
import java.util.Set;

public record FishSpecies(
        String id,
        String baseName,
        EntityType entityType,
        Material rawMaterial,
        Material cookedMaterial,
        String itemModel,
        String cookedModel,
        Set<String> biomeGroups,
        int weightChance,
        double minWeightKg,
        double maxWeightKg,
        double minScale,
        double maxScale,
        double pricePerKg,
        double maxPrice,
        int baseClicks,
        boolean aggressive,
        boolean lavaFish,
        boolean voidFish,
        boolean netherStar,
        boolean overworldOnly,
        String specialAbility,
        CombatMode combatMode,
        List<String> eatEffects
) {}
