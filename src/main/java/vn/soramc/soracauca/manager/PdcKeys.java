package vn.soramc.soracauca.manager;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.Plugin;

public final class PdcKeys {
    public final NamespacedKey rodId;
    public final NamespacedKey rodUid;
    public final NamespacedKey rodBroken;
    public final NamespacedKey rodMasteryXp;
    public final NamespacedKey rodMasteryLevel;
    public final NamespacedKey fishSpecies;
    public final NamespacedKey fishOriginalName;
    public final NamespacedKey fishCustomName;
    public final NamespacedKey fishWeight;
    public final NamespacedKey fishScale;
    public final NamespacedKey fishPrice;
    public final NamespacedKey fishCatcher;
    public final NamespacedKey fishTimestamp;
    public final NamespacedKey fishCooked;
    public final NamespacedKey fishNetherStar;
    public final NamespacedKey fishMutation;
    public final NamespacedKey baitId;
    public final NamespacedKey dropMaterialId;
    public final NamespacedKey managedEntity;
    public final NamespacedKey landBoss;

    // v5.1.0: Giáp Cá & Cường hóa Cần/Giáp bằng Coin (+10)
    public final NamespacedKey fishArmorSlot;
    public final NamespacedKey fishArmorTier;
    public final NamespacedKey fishArmorEffects;
    public final NamespacedKey fishArmorPowerPct;
    public final NamespacedKey upgradeLevel;
    public final NamespacedKey upgDurability;
    public final NamespacedKey upgStatB;
    public final NamespacedKey upgStatC;
    public final NamespacedKey upgStatD;

    // v5.6.0: Rương Đắm Tàu, Chai Thư Kho Báu, Hải Sản Chế Biến, Axolotl Cưỡi Được
    public final NamespacedKey sunkenChest;
    public final NamespacedKey treasureMapWorld;
    public final NamespacedKey treasureMapX;
    public final NamespacedKey treasureMapZ;
    public final NamespacedKey seafoodDishId;
    public final NamespacedKey axolotlMountOwner;
    public final NamespacedKey axolotlMountWeight;

    public PdcKeys(Plugin plugin) {
        this.rodId = new NamespacedKey(plugin, "rod_id");
        this.rodUid = new NamespacedKey(plugin, "rod_uid");
        this.rodBroken = new NamespacedKey(plugin, "rod_broken");
        this.rodMasteryXp = new NamespacedKey(plugin, "rod_mastery_xp");
        this.rodMasteryLevel = new NamespacedKey(plugin, "rod_mastery_level");
        this.fishSpecies = new NamespacedKey(plugin, "fish_species");
        this.fishOriginalName = new NamespacedKey(plugin, "fish_original_name");
        this.fishCustomName = new NamespacedKey(plugin, "fish_custom_name");
        this.fishWeight = new NamespacedKey(plugin, "fish_weight");
        this.fishScale = new NamespacedKey(plugin, "fish_scale");
        this.fishPrice = new NamespacedKey(plugin, "fish_price");
        this.fishCatcher = new NamespacedKey(plugin, "fish_catcher");
        this.fishTimestamp = new NamespacedKey(plugin, "fish_timestamp");
        this.fishCooked = new NamespacedKey(plugin, "fish_cooked");
        this.fishNetherStar = new NamespacedKey(plugin, "fish_nether_star");
        this.fishMutation = new NamespacedKey(plugin, "fish_mutation");
        this.baitId = new NamespacedKey(plugin, "bait_id");
        this.dropMaterialId = new NamespacedKey(plugin, "drop_material_id");
        this.managedEntity = new NamespacedKey(plugin, "managed_entity");
        this.landBoss = new NamespacedKey(plugin, "land_boss");

        this.fishArmorSlot = new NamespacedKey(plugin, "fish_armor_slot");
        this.fishArmorTier = new NamespacedKey(plugin, "fish_armor_tier");
        this.fishArmorEffects = new NamespacedKey(plugin, "fish_armor_effects");
        this.fishArmorPowerPct = new NamespacedKey(plugin, "fish_armor_power_pct");
        this.upgradeLevel = new NamespacedKey(plugin, "upgrade_level");
        this.upgDurability = new NamespacedKey(plugin, "upg_durability");
        this.upgStatB = new NamespacedKey(plugin, "upg_stat_b");
        this.upgStatC = new NamespacedKey(plugin, "upg_stat_c");
        this.upgStatD = new NamespacedKey(plugin, "upg_stat_d");

        this.sunkenChest = new NamespacedKey(plugin, "sunken_chest");
        this.treasureMapWorld = new NamespacedKey(plugin, "treasure_map_world");
        this.treasureMapX = new NamespacedKey(plugin, "treasure_map_x");
        this.treasureMapZ = new NamespacedKey(plugin, "treasure_map_z");
        this.seafoodDishId = new NamespacedKey(plugin, "seafood_dish_id");
        this.axolotlMountOwner = new NamespacedKey(plugin, "axolotl_mount_owner");
        this.axolotlMountWeight = new NamespacedKey(plugin, "axolotl_mount_weight");
    }
}
