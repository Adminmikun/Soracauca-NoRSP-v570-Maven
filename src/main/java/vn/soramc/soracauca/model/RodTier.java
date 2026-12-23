package vn.soramc.soracauca.model;

import java.util.List;
import java.util.Map;

public record RodTier(
        String id,
        String displayName,
        int tier,
        int maxDamage,
        double maxSafeWeightKg,
        double pullPower,
        double tensionResist,
        double giantChance,
        double biteSpeedBonus,
        boolean canFishLava,
        boolean canFishVoid,
        boolean canUseSkills,
        boolean canCatchNetherStar,
        String itemModel,
        List<String> holdEffects,
        String recipeType,
        List<String> shape,
        Map<Character, String> ingredients,
        String baseRodId,
        String smithingAddition,
        String smithingTemplate,
        Map<String, Integer> builtinEnchants
) {}
