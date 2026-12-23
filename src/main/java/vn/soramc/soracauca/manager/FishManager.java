package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Biome;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.*;

import java.text.DecimalFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class FishManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final java.util.regex.Pattern LEGACY_COLOR_PAT = java.util.regex.Pattern.compile("&[0-9a-fk-orA-FK-OR]|&#[0-9a-fA-F]{6}");
    private static final ThreadLocal<DecimalFormat> NUM_FMT = ThreadLocal.withInitial(() -> new DecimalFormat("#,##0.##"));
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(ZoneId.of("Asia/Ho_Chi_Minh"));

    private final ConfigManager config;
    private final PdcKeys keys;
    private final Map<String, Set<String>> biomeGroups = new HashMap<>();
    private final Map<String, FishSpecies> speciesMap = new LinkedHashMap<>();

    public FishManager(ConfigManager config, PdcKeys keys) {
        this.config = config;
        this.keys = keys;
        reload();
    }

    public void reload() {
        biomeGroups.clear();
        speciesMap.clear();

        ConfigurationSection bgSec = config.fishes().getConfigurationSection("biome-groups");
        if (bgSec != null) {
            for (String group : bgSec.getKeys(false)) {
                Set<String> biomes = new HashSet<>();
                for (String b : bgSec.getStringList(group)) {
                    biomes.add(b.toUpperCase(Locale.ROOT));
                }
                biomeGroups.put(group.toUpperCase(Locale.ROOT), biomes);
            }
        }

        ConfigurationSection spSec = config.fishes().getConfigurationSection("species");
        if (spSec != null) {
            for (String id : spSec.getKeys(false)) {
                ConfigurationSection s = spSec.getConfigurationSection(id);
                if (s == null) continue;
                EntityType entityType = parseEntityType(s.getString("entity-type", "COD"));
                Material rawMat = Optional.ofNullable(Material.matchMaterial(s.getString("raw-material", "COD"))).orElse(Material.COD);
                Material cookedMat = Optional.ofNullable(Material.matchMaterial(s.getString("cooked-material", "COOKED_COD"))).orElse(Material.COOKED_COD);
                Set<String> groups = new HashSet<>();
                for (String g : s.getStringList("biome-groups")) {
                    groups.add(g.toUpperCase(Locale.ROOT));
                }
                FishSpecies species = new FishSpecies(
                        id.toLowerCase(Locale.ROOT),
                        s.getString("base-name", id),
                        entityType,
                        rawMat,
                        cookedMat,
                        s.getString("item-model", "fish_cod_custom"),
                        s.getString("cooked-model", "fish_cod_cooked"),
                        groups,
                        Math.max(1, s.getInt("weight-chance", 10)),
                        s.getDouble("min-weight-kg", 1.0),
                        s.getDouble("max-weight-kg", 100.0),
                        s.getDouble("min-scale", 0.6),
                        s.getDouble("max-scale", 4.0),
                        s.getDouble("price-per-kg", 500.0),
                        s.getDouble("max-price", 20000.0),
                        Math.max(6, Math.min(30, s.getInt("base-clicks", 10))),
                        s.getBoolean("aggressive", false),
                        s.getBoolean("lava-fish", false),
                        s.getBoolean("void-fish", false),
                        s.getBoolean("nether-star", false),
                        s.getBoolean("overworld-only", false),
                        s.getString("special-ability", "NONE").toUpperCase(Locale.ROOT),
                        CombatMode.parse(s.getString("combat-mode", "TIMING")),
                        s.getStringList("eat-effects")
                );
                speciesMap.put(species.id(), species);
            }
        }
    }

    private EntityType parseEntityType(String name) {
        try {
            return EntityType.valueOf(name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return EntityType.COD;
        }
    }

    public static boolean isWorldDeityId(String speciesId) {
        return "ocean_deity_wrath".equals(speciesId)
                || "nether_deity_overlord".equals(speciesId)
                || "end_deity_sovereign".equals(speciesId);
    }

    public FishSpecies getSpecies(String id) {
        return id == null ? null : speciesMap.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<FishSpecies> allSpecies() {
        return Collections.unmodifiableCollection(speciesMap.values());
    }

    public String resolveBiomeGroup(Location loc, boolean isLava) {
        return resolveBiomeGroup(loc, isLava, false);
    }

    public String resolveBiomeGroup(Location loc, boolean isLava, boolean isVoid) {
        if (isVoid || loc.getWorld().getEnvironment() == org.bukkit.World.Environment.THE_END) return "END_VOID";
        if (isLava) return "NETHER_LAVA";
        Biome biome = loc.getBlock().getBiome();
        String biomeKey = biome.getKey().getKey().toUpperCase(Locale.ROOT);
        for (Map.Entry<String, Set<String>> entry : biomeGroups.entrySet()) {
            if (entry.getValue().contains(biomeKey)) {
                return entry.getKey();
            }
        }
        return "FRESHWATER";
    }

    public boolean isOpenWater(Location center, boolean lava) {
        if (!config.main().getBoolean("fishing.open-water-check", true)) return true;
        int radius = Math.max(1, config.main().getInt("fishing.min-open-water-radius", 3));
        Material target = lava ? Material.LAVA : Material.WATER;
        int baseY = center.getBlockY();
        if (center.getWorld().getBlockAt(center.getBlockX(), baseY, center.getBlockZ()).getType() != target
                && center.getWorld().getBlockAt(center.getBlockX(), baseY - 1, center.getBlockZ()).getType() == target) {
            baseY--;
        }
        int liquidBlocks = 0;
        int totalChecked = 0;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                totalChecked++;
                Block b = center.getWorld().getBlockAt(center.getBlockX() + dx, baseY, center.getBlockZ() + dz);
                if (b.getType() == target || center.getWorld().getBlockAt(center.getBlockX() + dx, baseY - 1, center.getBlockZ() + dz).getType() == target) {
                    liquidBlocks++;
                }
            }
        }
        return liquidBlocks >= (totalChecked * 0.65);
    }

    public CaughtFish rollCatch(Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean inWorldEvent) {
        return rollCatch(hookLoc, rod, catcherName, isLava, inWorldEvent, 0);
    }

    public CaughtFish rollCatch(Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean inWorldEvent, int luckLevel) {
        return rollCatch(hookLoc, rod, catcherName, isLava, false, inWorldEvent, luckLevel);
    }

    public CaughtFish rollCatch(Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean isVoid, boolean inWorldEvent, int luckLevel) {
        return rollCatch(hookLoc, rod, catcherName, isLava, isVoid, inWorldEvent, luckLevel, null, false);
    }

    public CaughtFish rollCatch(Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean isVoid,
                                boolean inWorldEvent, int luckLevel, BaitAndDropManager.BaitType bait, boolean inChumZone) {
        return rollCatch(hookLoc, rod, catcherName, isLava, isVoid, inWorldEvent, luckLevel, bait, inChumZone, 0.0);
    }

    public CaughtFish rollCatch(Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean isVoid,
                                boolean inWorldEvent, int luckLevel, BaitAndDropManager.BaitType bait, boolean inChumZone,
                                double codexMutationBonus) {
        if (speciesMap.isEmpty()) return null;
        String biomeGroup = resolveBiomeGroup(hookLoc, isLava, isVoid);
        boolean guaranteedBoss = bait != null && bait.guaranteedBoss();
        boolean openWater = isVoid || guaranteedBoss || isOpenWater(hookLoc, isLava);
        boolean isOverworld = hookLoc.getWorld().getEnvironment() == org.bukkit.World.Environment.NORMAL;

        List<FishSpecies> pool = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        int totalWeight = 0;
        double baitRareMult = bait != null ? bait.rareMult() : 1.0;
        double baitBossMult = bait != null ? bait.bossEncounterBonus() : 1.0;
        double chumBossMult = inChumZone ? config.main().getDouble("v5-mechanics.chum-boss-multiplier", 1.8) : 1.0;
        double nsMult = (inWorldEvent ? config.main().getDouble("world-event.nether-star-chance-multiplier", 4.0) : 1.0)
                * (1.0 + Math.max(0, Math.min(8, luckLevel)) * 0.12) * baitRareMult * baitBossMult * chumBossMult;

        // Cơ chế Thần Cai Quản 3 Thế Giới: thả cần có 5% - 10% (mặc định 7.5%), được tăng thêm nhờ Mồi Câu & Vùng Thả Thính!
        FishSpecies forcedDeity = null;
        if (openWater) {
            String deityId = isVoid ? "end_deity_sovereign"
                    : (isLava ? "nether_deity_overlord" : (isOverworld ? "ocean_deity_wrath" : "ocean_deity_wrath"));
            FishSpecies deitySp = deityId != null ? speciesMap.get(deityId) : null;
            double deityBase = config.main().getDouble("v4-mechanics.deity-encounter-chance", 0.075);
            double deityChance = Math.max(0.0, Math.min(0.38, deityBase * baitBossMult * (inChumZone ? 1.35 : 1.0)));
            if (deitySp != null && ThreadLocalRandom.current().nextDouble() < deityChance) {
                forcedDeity = deitySp;
            }
        }

        if (guaranteedBoss) {
            // v5.2.0: Mồi Thần Thoại (2M$) — 100% xuất hiện Boss ở MỌI thế giới và MỌI vùng câu!
            for (FishSpecies sp : speciesMap.values()) {
                boolean isBossSpecies = isWorldDeityId(sp.id()) || sp.netherStar() || sp.baseClicks() >= 20 || sp.weightChance() <= 20;
                if (!isBossSpecies) continue;
                if (isWorldDeityId(sp.id())) continue;
                if (sp.voidFish() != isVoid) continue;
                if (!isVoid && sp.lavaFish() != isLava && !sp.netherStar()) continue;
                if (sp.overworldOnly() && !isOverworld) continue;
                int w = Math.max(1, (int) Math.round(sp.weightChance() * (sp.netherStar() ? nsMult : baitBossMult * chumBossMult)));
                pool.add(sp);
                weights.add(w);
                totalWeight += w;
            }
            // Fallback cho world tùy chỉnh (Skyblock / Resource / nước ở Nether-End): lấy toàn bộ loài Boss hiện có
            if (pool.isEmpty()) {
                for (FishSpecies sp : speciesMap.values()) {
                    if (isWorldDeityId(sp.id()) || sp.netherStar() || sp.baseClicks() >= 20 || sp.weightChance() <= 20) {
                        int w = Math.max(1, sp.weightChance());
                        pool.add(sp);
                        weights.add(w);
                        totalWeight += w;
                    }
                }
            }
        } else {
            for (FishSpecies sp : speciesMap.values()) {
                if (isWorldDeityId(sp.id())) continue; // Thần được roll riêng với tỉ lệ chuẩn 5-10%
                if (sp.voidFish() != isVoid) continue;
                if (!isVoid && sp.lavaFish() != isLava && !sp.netherStar()) continue;
                if (sp.overworldOnly() && !isOverworld) continue;
                if (sp.netherStar() && (!rod.canCatchNetherStar() || !openWater)) continue;
                if (!sp.biomeGroups().contains(biomeGroup)) continue;
                int w = sp.weightChance();
                if (sp.netherStar()) {
                    w = Math.max(1, (int) Math.round(w * nsMult));
                } else if (sp.baseClicks() >= 20 || sp.weightChance() <= 20) {
                    w = Math.max(1, (int) Math.round(w * baitBossMult * chumBossMult));
                }
                pool.add(sp);
                weights.add(w);
                totalWeight += w;
            }
        }

        if (pool.isEmpty()) {
            for (FishSpecies sp : speciesMap.values()) {
                if (sp.netherStar() && (!rod.canCatchNetherStar() || !openWater)) continue;
                if (sp.voidFish() == isVoid && sp.lavaFish() == isLava && (!sp.overworldOnly() || isOverworld)) {
                    pool.add(sp);
                    weights.add(sp.weightChance());
                    totalWeight += sp.weightChance();
                }
            }
        }
        if (pool.isEmpty()) {
            pool.add(speciesMap.values().iterator().next());
            weights.add(1);
            totalWeight = 1;
        }

        FishSpecies chosen = forcedDeity;
        if (chosen == null) {
            int roll = ThreadLocalRandom.current().nextInt(Math.max(1, totalWeight));
            chosen = pool.get(0);
            int cursor = 0;
            for (int i = 0; i < pool.size(); i++) {
                cursor += weights.get(i);
                if (roll < cursor) {
                    chosen = pool.get(i);
                    break;
                }
            }
        }

        double luckMult = 1.0 + Math.max(0, Math.min(8, luckLevel)) * 0.08;
        double baitGiantMult = bait != null ? bait.giantMult() : 1.0;
        double giantChance = rod.giantChance() * luckMult * baitGiantMult * (inChumZone ? 1.45 : 1.0)
                * (inWorldEvent ? config.main().getDouble("world-event.giant-chance-multiplier", 2.5) : 1.0);
        boolean rollGiant = openWater && (guaranteedBoss || chosen.netherStar() || ThreadLocalRandom.current().nextDouble() < Math.min(0.85, giantChance));

        double progress;
        if (isWorldDeityId(chosen.id())) {
            // Đã là Thần Cai Quản thì model luôn siêu khủng siêu to!
            progress = 0.72 + ThreadLocalRandom.current().nextDouble() * 0.28;
        } else if (guaranteedBoss) {
            // Mồi Thần Thoại 2M$: luôn đảm bảo tiến độ kích cỡ Boss Đại Thủy Quái trở lên
            progress = 0.62 + ThreadLocalRandom.current().nextDouble() * 0.38;
        } else if (chosen.netherStar()) {
            progress = 0.5 + ThreadLocalRandom.current().nextDouble() * 0.5;
        } else if (rollGiant) {
            // Biased curve toward big -> huge -> dragon
            progress = 0.35 + Math.pow(ThreadLocalRandom.current().nextDouble(), 2.2) * 0.65;
        } else if (!openWater) {
            progress = ThreadLocalRandom.current().nextDouble() * 0.12;
        } else {
            progress = Math.pow(ThreadLocalRandom.current().nextDouble(), 2.4) * 0.35;
        }

        double minAllowedScale = openWater ? chosen.minScale() : Math.min(1.0, chosen.minScale());
        double maxAllowedScale = openWater ? chosen.maxScale() : Math.max(minAllowedScale, Math.min(1.4, chosen.maxScale()));
        double scale = round2(minAllowedScale + (maxAllowedScale - minAllowedScale) * progress);
        if (guaranteedBoss) {
            scale = Math.max(scale, SizeTier.GOLEM.minScale() + 0.3);
        }
        scale = Math.max(0.5, Math.min(16.0, scale));

        double weightKg = round2(chosen.minWeightKg() + (chosen.maxWeightKg() - chosen.minWeightKg()) * Math.pow(progress, 1.8));
        if (guaranteedBoss) {
            double bossMinKg = config.main().getDouble("fishing.boss-min-weight-kg", 20.0);
            weightKg = Math.max(weightKg, Math.max(25.0, bossMinKg + 5.0));
        } else if (!openWater) {
            weightKg = Math.min(weightKg, 18.0);
        }

        SizeTier tier = SizeTier.fromScale(scale);
        double baseMutChance = config.main().getDouble("v5-mechanics.mutation-base-chance", 0.08) + Math.max(0.0, codexMutationBonus);
        double mutMult = (bait != null ? bait.mutationMult() : 1.0)
                * (inChumZone ? config.main().getDouble("v5-mechanics.chum-mutation-multiplier", 2.2) : 1.0)
                * (inWorldEvent ? 1.5 : 1.0);
        FishMutation mutation = FishMutation.rollMutation(baseMutChance, mutMult);

        double maxCap = config.main().getDouble("economy.max-price", 35000.0);
        double finalPrice = computeFishPrice(
                weightKg, chosen.pricePerKg(), chosen.maxPrice(), tier, chosen.netherStar(),
                config.main().getDouble("economy.min-price", 400.0),
                maxCap,
                config.main().getDouble("economy.nether-star-min-price", 17500.0),
                config.main().getDouble("economy.global-price-multiplier", 1.0)
        );
        if (mutation.isMutated()) {
            finalPrice = Math.round(Math.min(maxCap, finalPrice * mutation.priceMultiplier()));
        }

        String generatedName = generateAutoName(chosen, tier);
        return new CaughtFish(
                chosen.id(),
                generatedName,
                null,
                weightKg,
                scale,
                tier,
                finalPrice,
                catcherName,
                Instant.now().getEpochSecond(),
                false,
                chosen.netherStar(),
                mutation
        );
    }


    public static double computeFishPrice(double weightKg, double pricePerKg, double speciesMaxPrice,
                                          SizeTier tier, boolean netherStar,
                                          double minPrice, double globalMaxPrice,
                                          double netherStarMinPrice, double globalMultiplier) {
        double safeMult = Math.max(0.05, globalMultiplier);
        double computed = Math.pow(Math.max(0.1, weightKg), 0.62) * pricePerKg * tier.priceMultiplier() * safeMult;
        if (netherStar) {
            computed = Math.max(netherStarMinPrice * safeMult, computed);
        }
        double cap = Math.min(globalMaxPrice, speciesMaxPrice);
        double effectiveMin = Math.min(minPrice, cap);
        return Math.round(Math.max(effectiveMin, Math.min(cap, computed)));
    }

    public CaughtFish createAdminFish(FishSpecies sp, String catcherName, double customWeightKg, boolean cooked) {
        double weight = customWeightKg > 0 ? customWeightKg : round2((sp.minWeightKg() + sp.maxWeightKg()) / 2.0);
        double ratio = sp.maxWeightKg() <= sp.minWeightKg() ? 0.5
                : Math.max(0.0, Math.min(1.0, (weight - sp.minWeightKg()) / (sp.maxWeightKg() - sp.minWeightKg())));
        double scale = round2(Math.max(0.5, Math.min(16.0, sp.minScale() + (sp.maxScale() - sp.minScale()) * Math.pow(ratio, 0.55))));
        SizeTier tier = SizeTier.fromScale(scale);
        double finalPrice = computeFishPrice(
                weight, sp.pricePerKg(), sp.maxPrice(), tier, sp.netherStar(),
                config.main().getDouble("economy.min-price", 400.0),
                config.main().getDouble("economy.max-price", 35000.0),
                config.main().getDouble("economy.nether-star-min-price", 17500.0),
                config.main().getDouble("economy.global-price-multiplier", 1.0)
        );
        String name = generateAutoName(sp, tier);
        return new CaughtFish(sp.id(), name, null, weight, scale, tier, finalPrice, catcherName,
                Instant.now().getEpochSecond(), cooked, sp.netherStar());
    }

    public String generateAutoName(FishSpecies species, SizeTier tier) {
        if (species.netherStar()) {
            List<String> titles = config.names().getStringList("nether-star-titles");
            if (!titles.isEmpty()) {
                return titles.get(ThreadLocalRandom.current().nextInt(titles.size()));
            }
            return "Thần Ngư Ngậm Sao Nether";
        }
        List<String> prefixes = config.names().getStringList("prefixes." + tier.name());
        String prefix = prefixes.isEmpty() ? tier.title() : prefixes.get(ThreadLocalRandom.current().nextInt(prefixes.size()));

        StringBuilder sb = new StringBuilder();
        sb.append(prefix).append(" ").append(species.baseName());

        if (tier.isAtLeast(SizeTier.MEDIUM_MOB)) {
            List<String> suffixes = config.names().getStringList("suffixes");
            if (!suffixes.isEmpty() && ThreadLocalRandom.current().nextDouble() < 0.70) {
                sb.append(" ").append(suffixes.get(ThreadLocalRandom.current().nextInt(suffixes.size())));
            }
        }
        return sb.toString();
    }

    public ItemStack createFishItem(CaughtFish fish) {
        FishSpecies sp = getSpecies(fish.speciesId());
        Material mat = sp == null
                ? (fish.cooked() ? Material.COOKED_COD : Material.COD)
                : (fish.cooked() ? sp.cookedMaterial() : sp.rawMaterial());

        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setMaxStackSize(1);
        if (config.isResourcePackEnabled() && sp != null) {
            String modelKey = fish.cooked() ? sp.cookedModel() : sp.itemModel();
            meta.setItemModel(new NamespacedKey(config.resourcePackNamespace(), modelKey));
        }
        String titleColor = fish.netherStar() ? "<gradient:#FFD54F:#FF7043><bold>" : fish.sizeTier().colorTag();
        String cookedTag = fish.cooked() ? " <gold>[Đã Nướng]" : "";
        Component nameComp = LEGACY_COLOR_PAT.matcher(fish.effectiveName()).find()
                ? LegacyComponentSerializer.builder().character('&').hexColors().build().deserialize(fish.effectiveName())
                : MM.deserialize(titleColor + escapeMini(fish.effectiveName()));
        meta.displayName(nameComp.append(MM.deserialize(cookedTag)).decoration(TextDecoration.ITALIC, false));

        List<Component> lore = buildFishLore(fish, sp);
        meta.lore(lore);

        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keys.fishSpecies, PersistentDataType.STRING, fish.speciesId());
        pdc.set(keys.fishOriginalName, PersistentDataType.STRING, fish.originalName());
        if (fish.customName() != null && !fish.customName().isBlank()) {
            pdc.set(keys.fishCustomName, PersistentDataType.STRING, fish.customName());
        } else {
            pdc.remove(keys.fishCustomName);
        }
        pdc.set(keys.fishWeight, PersistentDataType.DOUBLE, fish.weightKg());
        pdc.set(keys.fishScale, PersistentDataType.DOUBLE, fish.scale());
        pdc.set(keys.fishPrice, PersistentDataType.DOUBLE, fish.price());
        pdc.set(keys.fishCatcher, PersistentDataType.STRING, fish.catcherName());
        pdc.set(keys.fishTimestamp, PersistentDataType.LONG, fish.caughtEpochSec());
        pdc.set(keys.fishCooked, PersistentDataType.BYTE, (byte) (fish.cooked() ? 1 : 0));
        pdc.set(keys.fishNetherStar, PersistentDataType.BYTE, (byte) (fish.netherStar() ? 1 : 0));
        pdc.set(keys.fishMutation, PersistentDataType.STRING, fish.mutation().id());

        item.setItemMeta(meta);
        return item;
    }

    private List<Component> buildFishLore(CaughtFish fish, FishSpecies sp) {
        List<Component> lore = new ArrayList<>();
        String tierDisplay = fish.netherStar()
                ? "<gradient:#FFD54F:#FF6F00><bold>TỐI THƯỢNG ★</bold></gradient>"
                : fish.sizeTier().colorTag() + "<bold>" + fish.sizeTier().title() + "</bold>";
        String baseName = sp != null ? sp.baseName() : fish.speciesId();

        lore.add(MM.deserialize("<#78909C>▪ <gray>Hạng " + tierDisplay + "  <dark_gray>│  <gray>Loài <#ECEFF1>" + baseName)
                .decoration(TextDecoration.ITALIC, false));
        if (fish.isRenamed()) {
            lore.add(MM.deserialize("<#78909C>▪ <gray>Tên gốc <#90A4AE>" + escapeMini(fish.originalName()))
                    .decoration(TextDecoration.ITALIC, false));
        }
        lore.add(MM.deserialize("<#78909C>▪ <gray>Nặng <#40C4FF><bold>" + formatNumber(fish.weightKg()) + " kg</bold>"
                + "  <dark_gray>│  <gray>Dài <#CE93D8>~" + formatNumber(fish.scale() * 0.85) + "m <dark_gray>(x" + formatNumber(fish.scale()) + ")")
                .decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<#78909C>▪ <gray>Giá bán <#69F0AE><bold>" + formatNumber(fish.price()) + "$</bold>")
                .decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize("<#78909C>▪ <gray>Ngư dân <#FFD54F>" + escapeMini(fish.catcherName())
                + " <dark_gray>• " + DATE_FMT.format(Instant.ofEpochSecond(fish.caughtEpochSec())))
                .decoration(TextDecoration.ITALIC, false));

        if (fish.mutation().isMutated()) {
            lore.add(MM.deserialize(fish.mutation().colorTag() + "<bold>✦ BIẾN DỊ: " + fish.mutation().label().toUpperCase() + "</bold>")
                    .decoration(TextDecoration.ITALIC, false));
        }
        if (fish.netherStar()) {
            lore.add(MM.deserialize("<gradient:#FFD54F:#FF6F00><bold>★ ĐỘC BẢN NGẬM SAO NETHER ★</bold></gradient>")
                    .decoration(TextDecoration.ITALIC, false));
        }
        if (fish.cooked()) {
            lore.add(MM.deserialize("<#FFAB40>✦ Đã nướng chín — Ăn để nhận Buff đặc biệt!")
                    .decoration(TextDecoration.ITALIC, false));
        } else {
            lore.add(MM.deserialize("<#607D8B>✧ Cầm tay khoe cá • /banca • /khoeca • /datenca")
                    .decoration(TextDecoration.ITALIC, false));
        }
        return lore;
    }

    public static double sanitizePrice(double rawPrice, double maxCap) {
        if (!Double.isFinite(rawPrice) || rawPrice <= 0.0) return 0.0;
        double safeCap = (Double.isFinite(maxCap) && maxCap > 0.0) ? maxCap : 20_000.0;
        return Math.min(rawPrice, safeCap);
    }

    /**
     * Cơ chế "Cá Lớn Nuốt Cá Bé" (Predator Ambush): chọn 1 con cá/quái khỏe hơn, to hơn trong cùng thế giới để cướp mồi!
     */
    public CaughtFish rollPredatorUpgrade(CaughtFish current, Location hookLoc, RodTier rod, String catcherName, boolean isLava, boolean isVoid) {
        if (current == null || speciesMap.isEmpty()) return null;
        boolean isOverworld = hookLoc != null && hookLoc.getWorld() != null
                && hookLoc.getWorld().getEnvironment() == org.bukkit.World.Environment.NORMAL;
        List<FishSpecies> candidates = new ArrayList<>();
        for (FishSpecies sp : speciesMap.values()) {
            if (sp.id().equalsIgnoreCase(current.speciesId())) continue;
            if (isWorldDeityId(sp.id())) continue;
            if (sp.voidFish() != isVoid) continue;
            if (!isVoid && sp.lavaFish() != isLava) continue;
            if (sp.overworldOnly() && !isOverworld) continue;
            if (sp.netherStar() && (rod == null || !rod.canCatchNetherStar())) continue;
            if (sp.maxWeightKg() > Math.max(current.weightKg() * 1.35, 120.0) && sp.aggressive()) {
                candidates.add(sp);
            }
        }
        if (candidates.isEmpty()) return null;
        FishSpecies predator = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        double progress = 0.55 + ThreadLocalRandom.current().nextDouble() * 0.45;
        double scale = round2(Math.max(current.scale() + 1.2, predator.minScale() + (predator.maxScale() - predator.minScale()) * progress));
        scale = Math.max(2.5, Math.min(16.0, scale));
        double weightKg = round2(Math.max(current.weightKg() * 1.65, predator.minWeightKg() + (predator.maxWeightKg() - predator.minWeightKg()) * progress));
        weightKg = Math.min(predator.maxWeightKg(), weightKg);
        SizeTier tier = SizeTier.fromScale(scale);
        FishMutation mut = current.mutation().isMutated() ? current.mutation()
                : FishMutation.rollMutation(config.main().getDouble("v5-mechanics.mutation-base-chance", 0.08), 1.8);
        double maxCap = config.main().getDouble("economy.max-price", 35000.0);
        double finalPrice = computeFishPrice(
                weightKg, predator.pricePerKg(), predator.maxPrice(), tier, predator.netherStar(),
                config.main().getDouble("economy.min-price", 400.0),
                maxCap,
                config.main().getDouble("economy.nether-star-min-price", 17500.0),
                config.main().getDouble("economy.global-price-multiplier", 1.0)
        );
        if (mut.isMutated()) {
            finalPrice = Math.round(Math.min(maxCap, finalPrice * mut.priceMultiplier()));
        }
        return new CaughtFish(
                predator.id(),
                generateAutoName(predator, tier),
                null,
                weightKg,
                scale,
                tier,
                finalPrice,
                catcherName,
                Instant.now().getEpochSecond(),
                false,
                predator.netherStar(),
                mut
        );
    }

    public CaughtFish parseFish(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        String speciesId = pdc.get(keys.fishSpecies, PersistentDataType.STRING);
        if (speciesId == null) return null;

        String orig = pdc.getOrDefault(keys.fishOriginalName, PersistentDataType.STRING, speciesId);
        String custom = pdc.get(keys.fishCustomName, PersistentDataType.STRING);
        double rawWeight = pdc.getOrDefault(keys.fishWeight, PersistentDataType.DOUBLE, 1.0);
        double weight = (Double.isFinite(rawWeight) && rawWeight > 0.0) ? rawWeight : 1.0;
        double rawScale = pdc.getOrDefault(keys.fishScale, PersistentDataType.DOUBLE, 1.0);
        double scale = (Double.isFinite(rawScale) && rawScale > 0.0) ? rawScale : 1.0;
        double rawPrice = pdc.getOrDefault(keys.fishPrice, PersistentDataType.DOUBLE, 2000.0);
        double maxPriceCap = config.main().getDouble("economy.max-price", 20_000.0);
        double price = sanitizePrice(rawPrice, maxPriceCap);
        String catcher = pdc.getOrDefault(keys.fishCatcher, PersistentDataType.STRING, "Ẩn danh");
        long ts = pdc.getOrDefault(keys.fishTimestamp, PersistentDataType.LONG, Instant.now().getEpochSecond());
        boolean cooked = pdc.getOrDefault(keys.fishCooked, PersistentDataType.BYTE, (byte) 0) == 1;
        boolean netherStar = pdc.getOrDefault(keys.fishNetherStar, PersistentDataType.BYTE, (byte) 0) == 1;
        FishMutation mutation = FishMutation.fromId(pdc.get(keys.fishMutation, PersistentDataType.STRING));

        return new CaughtFish(speciesId, orig, custom, weight, scale, SizeTier.fromScale(scale), price, catcher, ts, cooked, netherStar, mutation);
    }

    public ItemStack renameFish(ItemStack item, String newCustomName) {
        CaughtFish fish = parseFish(item);
        if (fish == null) return item;
        String clean = (newCustomName == null || newCustomName.isBlank()) ? null : newCustomName.trim();
        CaughtFish updated = new CaughtFish(
                fish.speciesId(),
                fish.originalName(),
                clean,
                fish.weightKg(),
                fish.scale(),
                fish.sizeTier(),
                fish.price(),
                fish.catcherName(),
                fish.caughtEpochSec(),
                fish.cooked(),
                fish.netherStar(),
                fish.mutation()
        );
        return createFishItem(updated);
    }

    public ItemStack cookFish(ItemStack rawItem) {
        CaughtFish fish = parseFish(rawItem);
        if (fish == null || fish.cooked()) return null;
        CaughtFish cooked = new CaughtFish(
                fish.speciesId(),
                fish.originalName(),
                fish.customName(),
                fish.weightKg(),
                fish.scale(),
                fish.sizeTier(),
                fish.price(),
                fish.catcherName(),
                fish.caughtEpochSec(),
                true,
                fish.netherStar(),
                fish.mutation()
        );
        return createFishItem(cooked);
    }

    public static String formatNumber(double value) {
        return NUM_FMT.get().format(value);
    }

    public static String stripLegacyAndEscape(String raw, boolean allowColors) {
        String noMini = raw == null ? "" : raw.replace("<", "").replace(">", "").replace("§", "");
        if (!allowColors) {
            String prev;
            do {
                prev = noMini;
                noMini = noMini.replaceAll("&#[0-9a-fA-F]{6}", "").replaceAll("&[0-9a-fk-orA-FK-OR]", "");
            } while (!noMini.equals(prev));
        }
        return noMini;
    }

    public static String plainTextOnly(String raw) {
        if (raw == null) return "";
        String stripped = MM.stripTags(raw);
        return stripped.replaceAll("&#[0-9a-fA-F]{6}", "").replaceAll("[&§][0-9a-fk-orA-FK-OR]", "").replace("<", "").replace(">", "");
    }

    public static Component renderNameComponent(String name, String fallbackColorTag) {
        if (name == null || name.isBlank()) return Component.empty();
        if (LEGACY_COLOR_PAT.matcher(name).find()) {
            return LegacyComponentSerializer.builder().character('&').hexColors().build().deserialize(name);
        }
        return MM.deserialize(fallbackColorTag + MM.escapeTags(plainTextOnly(name)));
    }

    private static String escapeMini(String text) {
        return text.replace("<", "").replace(">", "");
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    public CaughtFish rollSkyCatch(Location hookLoc, RodTier rod, String catcherName, int luckLevel, double extraGiantBonus, double extraMutBonus) {
        List<FishSpecies> skyPool = new ArrayList<>();
        for (FishSpecies sp : speciesMap.values()) {
            if (sp.biomeGroups().contains("SKY_CLOUD")) skyPool.add(sp);
        }
        if (skyPool.isEmpty()) return null;
        int totalWeight = skyPool.stream().mapToInt(FishSpecies::weightChance).sum();
        int r = ThreadLocalRandom.current().nextInt(Math.max(1, totalWeight));
        FishSpecies picked = skyPool.get(0);
        for (FishSpecies sp : skyPool) {
            r -= sp.weightChance();
            if (r < 0) { picked = sp; break; }
        }
        double giantFactor = Math.min(0.95, Math.max(0.05, rod.giantChance() + luckLevel * 0.04 + extraGiantBonus));
        double norm = Math.pow(ThreadLocalRandom.current().nextDouble(), Math.max(0.45, 2.1 - giantFactor * 1.4));
        double kg = Math.round((picked.minWeightKg() + (picked.maxWeightKg() - picked.minWeightKg()) * norm) * 100.0) / 100.0;
        double scale = Math.round((picked.minScale() + (picked.maxScale() - picked.minScale()) * norm) * 100.0) / 100.0;
        SizeTier st = SizeTier.fromScale(scale);
        FishMutation mut = FishMutation.NONE;
        double mutChance = Math.min(0.65, config.main().getDouble("v5-mechanics.mutation-base-chance", 0.08) + extraMutBonus);
        if (ThreadLocalRandom.current().nextDouble() < mutChance) {
            FishMutation[] mArr = {FishMutation.GOLDEN, FishMutation.ANCIENT, FishMutation.ALBINO, FishMutation.CURSED};
            mut = mArr[ThreadLocalRandom.current().nextInt(mArr.length)];
        }
        double minPrice = config.main().getDouble("economy.min-price", 400.0);
        double maxCap = config.main().getDouble("economy.max-price", 35000.0);
        double globalMult = config.main().getDouble("economy.global-price-multiplier", 1.0);
        double starMin = config.main().getDouble("economy.nether-star-min-price", 17500.0);
        double finalPrice = computeFishPrice(kg, picked.pricePerKg(), picked.maxPrice(), st, picked.netherStar(), minPrice, maxCap, starMin, globalMult);
        finalPrice = sanitizePrice(finalPrice * mut.priceMultiplier(), maxCap);
        String autoName = generateAutoName(picked, st);
        return new CaughtFish(picked.id(), autoName, "", kg, scale, st, finalPrice, catcherName,
                System.currentTimeMillis(), false, picked.netherStar(), mut);
    }

}
