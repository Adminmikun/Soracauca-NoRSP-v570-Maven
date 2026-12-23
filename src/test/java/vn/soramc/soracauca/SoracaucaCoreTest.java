package vn.soramc.soracauca;

import vn.soramc.soracauca.manager.*;
import vn.soramc.soracauca.model.*;

import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.Test;
import vn.soramc.soracauca.manager.FishManager;
import vn.soramc.soracauca.manager.FishingSessionManager;
import vn.soramc.soracauca.manager.RodManager;
import vn.soramc.soracauca.manager.BaitAndDropManager;
import vn.soramc.soracauca.manager.CraftUpgradeGuiManager;
import vn.soramc.soracauca.manager.FishArmorManager;
import vn.soramc.soracauca.manager.SellGuiManager;
import vn.soramc.soracauca.manager.StatsManager;
import vn.soramc.soracauca.manager.HeldFishManager;
import vn.soramc.soracauca.manager.TournamentManager;
import vn.soramc.soracauca.model.FishMutation;
import vn.soramc.soracauca.model.CombatMode;
import vn.soramc.soracauca.model.FishingSkill;
import vn.soramc.soracauca.model.SizeTier;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

class SoracaucaCoreTest {

    private YamlConfiguration loadResourceYaml(String name) {
        InputStream in = getClass().getClassLoader().getResourceAsStream(name);
        assertNotNull(in, "Missing resource on classpath: " + name);
        return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    @Test
    void sizeTierBoundariesAndOrdering() {
        assertEquals(SizeTier.TINY, SizeTier.fromScale(0.5));
        assertEquals(SizeTier.NORMAL, SizeTier.fromScale(1.0));
        assertEquals(SizeTier.SMALL_MOB, SizeTier.fromScale(2.0));
        assertEquals(SizeTier.MEDIUM_MOB, SizeTier.fromScale(3.5));
        assertEquals(SizeTier.COW, SizeTier.fromScale(5.0));
        assertEquals(SizeTier.GOLEM, SizeTier.fromScale(8.0));
        assertEquals(SizeTier.GHAST, SizeTier.fromScale(11.0));
        assertEquals(SizeTier.DRAGON, SizeTier.fromScale(16.0));
        assertEquals(SizeTier.DRAGON, SizeTier.fromScale(99.0));
        assertTrue(SizeTier.DRAGON.isAtLeast(SizeTier.GOLEM));
        assertFalse(SizeTier.TINY.isAtLeast(SizeTier.NORMAL));
    }

    @Test
    void combatModeAndSkillParsing() {
        assertEquals(CombatMode.TIMING, CombatMode.parse(null));
        assertEquals(CombatMode.TIMING, CombatMode.parse("unknown"));
        assertEquals(CombatMode.HIT_ON_BITE, CombatMode.parse("hit_on_bite"));
        assertEquals(CombatMode.HIT_ON_BITE, CombatMode.parse("VANILLA_BOSS"));

        assertEquals(FishingSkill.THAI_CUC, FishingSkill.fromId(null));
        assertEquals(FishingSkill.VAN_CO, FishingSkill.fromId("van_co"));
        assertEquals(FishingSkill.DINH_HAI, FishingSkill.fromId("dinh_hai"));
        assertEquals(FishingSkill.VAN_CO, FishingSkill.THAI_CUC.next());
        assertEquals(FishingSkill.DINH_HAI, FishingSkill.VAN_CO.next());
        assertEquals(FishingSkill.THAI_CUC, FishingSkill.DINH_HAI.next());
    }

    @Test
    void fishNameSanitizationAndFormatting() {
        String noColor = FishManager.stripLegacyAndEscape("&a<red>Ca <click:run_command:/op>Vip</click>", false);
        assertFalse(noColor.contains("<red>"));
        assertFalse(noColor.contains("<click:"));

        assertEquals("Thần Ngư", FishManager.plainTextOnly("<#FF5252><bold>Thần Ngư</bold>"));
        assertEquals("Cá Vàng", FishManager.plainTextOnly("&#FFD700&lCá Vàng"));
        assertTrue(FishManager.plainTextOnly("<red><bold></bold>").isBlank());
        assertTrue(FishManager.plainTextOnly("&a&l").isBlank());

        assertNotNull(FishManager.renderNameComponent("&cCá Vàng", "<white>"));
        assertNotNull(FishManager.renderNameComponent("Thần Ngư", "<gold>"));
        assertNotNull(FishManager.renderNameComponent("Tom & Jerry", "<gold>"));
    }

    @Test
    void formatNumberThreadSafety() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 200; i++) {
                final double v = 12345.67 + i;
                futures.add(pool.submit(() -> FishManager.formatNumber(v)));
            }
            for (Future<String> f : futures) {
                String out = f.get(5, TimeUnit.SECONDS);
                assertNotNull(out);
                assertFalse(out.isBlank());
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void pluginYmlFilteredAndCommandsValid() {
        YamlConfiguration pluginYml = loadResourceYaml("plugin.yml");
        assertEquals("Soracauca", pluginYml.getString("name"));
        assertEquals("vn.soramc.soracauca.SoracaucaPlugin", pluginYml.getString("main"));
        String version = pluginYml.getString("version");
        assertNotNull(version);
        assertFalse(version.contains("${"), "plugin.yml version was not filtered by Maven: " + version);
        assertEquals("5.7.0", version);

        Set<String> commands = pluginYml.getConfigurationSection("commands").getKeys(false);
        assertTrue(commands.containsAll(Set.of("soracauca", "banca", "datenca", "khoeca")));
        assertNotNull(pluginYml.getConfigurationSection("permissions.soracauca.admin"));
        assertNotNull(pluginYml.getConfigurationSection("permissions.soracauca.use"));
    }

    @Test
    void configAndContentYamlsValid() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertTrue(cfg.getBoolean("world-event.enabled"));
        assertTrue(cfg.getInt("world-event.initial-delay-minutes") > 0);
        assertTrue(cfg.getInt("world-event.interval-minutes") > 0);
        assertTrue(cfg.getDouble("held-fish.max-held-scale") <= 6.0);

        YamlConfiguration rods = loadResourceYaml("rods.yml");
        Set<String> rodIds = rods.getConfigurationSection("rods").getKeys(false);
        assertEquals(Set.of("wood", "stone", "copper", "iron", "gold", "amethyst", "emerald", "diamond", "netherite", "celestial", "void_ender", "tidecaller", "pyro_dragon", "nebula_astral", "myriad_sovereign", "abyssal_leviathan", "solar_cataclysm", "eternal_genesis", "storm_sovereign", "kraken_emperor", "sea_guardian_relic"), rodIds);
        assertTrue(rods.getBoolean("rods.netherite.can-fish-lava"));
        assertTrue(rods.getBoolean("rods.netherite.can-catch-nether-star"));
        assertTrue(rods.getBoolean("rods.void_ender.can-fish-void"));
        assertTrue(rods.getBoolean("rods.void_ender.can-fish-lava"));
        assertTrue(rods.getBoolean("rods.void_ender.can-catch-nether-star"));

        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        var species = fishes.getConfigurationSection("species");
        assertNotNull(species);
        assertEquals(67, species.getKeys(false).size(), "Expected 67 fish/monster/deity species in v5.7.0");
        assertTrue(species.getBoolean("nether_star_leviathan.nether-star"));
        assertEquals(35_000.0, species.getDouble("nether_star_leviathan.max-price"));
        assertEquals(35_000.0, species.getDouble("void_singularity_whale.max-price"));

        YamlConfiguration messages = loadResourceYaml("messages.yml");
        assertNotNull(messages.getString("prefix"));
        assertNotNull(messages.getString("no-permission"));
        assertNotNull(messages.getString("reloaded"));

        YamlConfiguration names = loadResourceYaml("names.yml");
        assertEquals(8, names.getConfigurationSection("prefixes").getKeys(false).size());
        assertFalse(names.getStringList("suffixes").isEmpty());
        YamlConfiguration skills = loadResourceYaml("skills.yml");
        assertNotNull(skills.getConfigurationSection("skills"));
    }

    @Test
    void v300RodsRecipesAndValidPaperEnums() {
        for (SizeTier tier : SizeTier.values()) {
            String lbl = tier.sizeLabel();
            assertFalse(lbl.contains("Gà") || lbl.contains("Mèo") || lbl.contains("Ngựa") || lbl.contains("Bò"),
                    "SizeTier should not contain literal mob comparison: " + lbl);
        }
        YamlConfiguration rods = loadResourceYaml("rods.yml");
        assertEquals(21, rods.getConfigurationSection("rods").getKeys(false).size());
        for (String id : rods.getConfigurationSection("rods").getKeys(false)) {
            String rType = rods.getString("rods." + id + ".recipe-type");
            assertTrue("SHAPED".equals(rType) || "CRAFT4X4".equals(rType), "Unexpected recipe-type for " + id + ": " + rType);
            assertFalse(rods.getStringList("rods." + id + ".hold-effects").isEmpty(), "Missing hold-effects for " + id);
            var ing = rods.getConfigurationSection("rods." + id + ".ingredients");
            if (ing != null) for (String k : ing.getKeys(false)) {
                String val = ing.getString(k, "");
                assertFalse(val.startsWith("ROD:"), "Rod recipe should not require another rod: " + id);
                if (!val.startsWith("TAG:") && !val.startsWith("MAT:")) {
                    assertNotNull(Material.matchMaterial(val), "Invalid Material in rod " + id + ": " + val);
                }
            }
        }

        // Verify Tier 11 The End Rod recipe (Dragon Head + Chorus Flower + End Crystal + 2x Shulker Box + End Rod + String)
        var eIng = rods.getConfigurationSection("rods.void_ender.ingredients");
        assertNotNull(eIng);
        var eVals = eIng.getValues(false).values();
        assertTrue(eVals.contains("DRAGON_HEAD"));
        assertTrue(eVals.contains("CHORUS_FLOWER"));
        assertTrue(eVals.contains("END_CRYSTAL"));
        assertTrue(eVals.contains("TAG:SHULKER_BOXES"));
        assertTrue(eVals.contains("END_ROD"));
        assertTrue(eVals.contains("STRING"));

        // Verify all 28 species use valid Paper Material & EntityType enums + vanilla food bases for Bedrock
        Set<String> validRawFoods = Set.of("COD", "SALMON", "TROPICAL_FISH", "PUFFERFISH");
        Set<String> validCookedFoods = Set.of("COOKED_COD", "COOKED_SALMON");
        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        for (String id : fishes.getConfigurationSection("species").getKeys(false)) {
            String rawMat = fishes.getString("species." + id + ".raw-material");
            String cookedMat = fishes.getString("species." + id + ".cooked-material");
            String entType = fishes.getString("species." + id + ".entity-type");
            assertTrue(validRawFoods.contains(rawMat), "Non-edible raw-material for Bedrock in " + id + ": " + rawMat);
            assertTrue(validCookedFoods.contains(cookedMat), "Invalid cooked-material in " + id + ": " + cookedMat);
            assertNotNull(Material.matchMaterial(rawMat));
            assertNotNull(Material.matchMaterial(cookedMat));
            if (!Set.of("NAUTILUS", "ZOMBIE_NAUTILUS").contains(entType)) {
                assertDoesNotThrow(() -> EntityType.valueOf(entType), "Invalid EntityType in " + id + ": " + entType);
            }
            assertFalse(fishes.getStringList("species." + id + ".eat-effects").isEmpty(), "Missing eat-effects in " + id);
        }
    }

    @Test
    void v3MechanicsDifficultyAndVoidAndMonsters() {
        // 1. Random snap chance calibrated per-pull (1.2% - 5.5%, never impossible)
        double snapCommonWood = FishingSessionManager.computeRandomSnapChance(8, false, 1.0, 0.12, 0.10);
        double snapRareWood = FishingSessionManager.computeRandomSnapChance(28, true, 1.0, 0.12, 0.10);
        double snapRareEnd = FishingSessionManager.computeRandomSnapChance(28, true, 2.2, 0.12, 0.10);
        assertTrue(snapCommonWood >= 0.003 && snapCommonWood <= 0.035, "snapCommonWood=" + snapCommonWood);
        assertTrue(snapRareWood >= 0.003 && snapRareWood <= 0.035, "snapRareWood=" + snapRareWood);
        assertTrue(snapRareEnd < snapRareWood, "snapRareEnd=" + snapRareEnd);

        // 2. Per-species click counts scale by fish rarity + Bedrock-fair timer
        int cCod = FishingSessionManager.computeRequiredClicks(7, 15.0, 1.0, false);
        int cTitan = FishingSessionManager.computeRequiredClicks(28, 50000.0, 1.0, true);
        assertTrue(cCod >= 6 && cCod <= 10, "cCod=" + cCod);
        assertTrue(cTitan >= 24 && cTitan <= 30, "cTitan=" + cTitan);
        double normalTimer = FishingSessionManager.computeTimeLimitSeconds(26, false, 0.85);
        double rareTimer = FishingSessionManager.computeTimeLimitSeconds(26, true, 0.85);
        assertTrue(rareTimer <= normalTimer, "Rare timer should be tighter than normal timer");
        assertTrue(rareTimer >= 26 * 1.22 + 4.0, "Rare timer must remain fair for Bedrock: " + rareTimer);

        // 3. Special v3.0.0 monsters & Overworld-only deity check
        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        assertTrue(fishes.getBoolean("species.ocean_deity_wrath.overworld-only"));
        assertEquals("DEITY_WRATH", fishes.getString("species.ocean_deity_wrath.special-ability"));
        assertEquals("TRIDENT_THROW", fishes.getString("species.drowned_trident_titan.special-ability"));
        assertEquals("TENTACLE_GRAB", fishes.getString("species.tentacle_octopus.special-ability"));
        assertTrue(fishes.getBoolean("species.void_singularity_whale.void-fish"));
        assertTrue(fishes.getStringList("species.void_singularity_whale.eat-effects").size() >= 4);

        // 4. v3-mechanics config keys present
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertTrue(cfg.getInt("v3-mechanics.cooked-fish-buff-cooldown-seconds") >= 10);
        assertTrue(cfg.getDouble("v3-mechanics.rod-hit-damage-percent") > 0.0);
        assertTrue(cfg.getDouble("v3-mechanics.rod-hit-boss-damage-percent") >= cfg.getDouble("v3-mechanics.rod-hit-damage-percent"));
    }

    @Test
    void rhythmClickBudgetAndAntiSpam() {
        int c50 = FishingSessionManager.computeRequiredClicks(7, 50.0, 1.4, false);
        assertTrue(c50 >= 6 && c50 <= 10, "c50=" + c50);
        double t50 = FishingSessionManager.computeTimeLimitSeconds(c50);
        assertTrue(t50 >= 10.0 && t50 <= 20.0, "t50=" + t50);

        int cBoss = FishingSessionManager.computeRequiredClicks(28, 12000.0, 2.5, true);
        assertTrue(cBoss >= 24 && cBoss <= 30, "cBoss=" + cBoss);

        assertEquals(FishingSessionManager.PullTiming.DUPLICATE_IGNORE,
                FishingSessionManager.evaluatePullInterval(60L, 120L, 750L));
        assertEquals(FishingSessionManager.PullTiming.SPAM,
                FishingSessionManager.evaluatePullInterval(350L, 120L, 750L));
        assertEquals(FishingSessionManager.PullTiming.VALID,
                FishingSessionManager.evaluatePullInterval(950L, 120L, 750L));
    }

    @Test
    void armorShredScalesWithDodgeAndUnbreaking() {
        int raw = FishingSessionManager.computeArmorShred(14, false, 0);
        int dodged = FishingSessionManager.computeArmorShred(14, true, 0);
        int unb3 = FishingSessionManager.computeArmorShred(14, false, 3);
        assertEquals(14, raw);
        assertTrue(dodged < raw && dodged >= 1);
        assertTrue(unb3 < raw && unb3 >= 1);
    }

    @Test
    void rodPullPowerScalesAcrossElevenTiers() {
        int cWood = FishingSessionManager.computeRequiredClicks(26, 12000.0, 1.0, true);
        int cDiamond = FishingSessionManager.computeRequiredClicks(26, 12000.0, 4.0, true);
        int cEnd = FishingSessionManager.computeRequiredClicks(26, 12000.0, 6.4, true);
        assertEquals(30, cWood);
        assertTrue(cDiamond < cWood);
        assertTrue(cEnd <= cDiamond && cEnd >= 20);
    }

    @Test
    void allRodHoldEffectsHaveVietnameseLabels() {
        YamlConfiguration rods = loadResourceYaml("rods.yml");
        for (String id : rods.getConfigurationSection("rods").getKeys(false)) {
            List<String> effects = rods.getStringList("rods." + id + ".hold-effects");
            String label = RodManager.formatEffectsLabel(effects);
            assertFalse(label.contains("_"), "Untranslated effect enum in rod " + id + ": " + label);
        }
    }

    @Test
    void rebalancedEconomyPriceBoundsV3() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        double minPrice = cfg.getDouble("economy.min-price");
        double maxPrice = cfg.getDouble("economy.max-price");
        double nsMin = cfg.getDouble("economy.nether-star-min-price");
        double mult = cfg.getDouble("economy.global-price-multiplier");
        assertEquals(400.0, minPrice);
        assertEquals(35_000.0, maxPrice);
        assertEquals(17_500.0, nsMin);

        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        for (String id : fishes.getConfigurationSection("species").getKeys(false)) {
            double spMax = fishes.getDouble("species." + id + ".max-price");
            assertTrue(spMax >= 1_000.0 && spMax <= 35_000.0, "Species max-price out of 1k..35k: " + id + " -> " + spMax);
        }

        // Cá thường nhỏ bán trong khung 500$ - 4,000$
        double smallCod = FishManager.computeFishPrice(15.0, 50.0, 4_000.0, SizeTier.NORMAL, false, minPrice, maxPrice, nsMin, mult);
        assertTrue(smallCod >= 250.0 && smallCod <= 2_000.0, "smallCod=" + smallCod);

        // Cá Boss / Thần Ngư / Ngậm Sao Nether: trần cứng 40,000$
        double ultraStar = FishManager.computeFishPrice(88_888.0, 15.0, 40_000.0, SizeTier.DRAGON, true, minPrice, maxPrice, nsMin, mult);
        assertTrue(ultraStar >= 20_000.0 && ultraStar <= 40_000.0, "ultraStar=" + ultraStar);

        // Tỉ lệ bóng to Play Together
        YamlConfiguration rods = loadResourceYaml("rods.yml");
        assertTrue(rods.getDouble("rods.wood.giant-chance") <= 0.03);
        assertTrue(rods.getDouble("rods.void_ender.giant-chance") <= 0.22);
        assertEquals(1, fishes.getInt("species.nether_star_leviathan.weight-chance"));
    }

    @Test
    void bossMarathonClicksAndTimerFairness() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertTrue(cfg.getDouble("v3-mechanics.boss-marathon-chance") > 0.0);
        assertEquals(65, cfg.getInt("v3-mechanics.boss-marathon-min-clicks"));
        assertEquals(90, cfg.getInt("v3-mechanics.boss-marathon-max-clicks"));

        int low = FishingSessionManager.computeBossMarathonClicks(50, 100, 12000.0, 6.0, false, 0.0);
        int mid = FishingSessionManager.computeBossMarathonClicks(50, 100, 25000.0, 3.0, true, 0.5);
        int high = FishingSessionManager.computeBossMarathonClicks(50, 100, 88888.0, 1.0, true, 1.0);
        assertTrue(low >= 50 && low <= 100, "low=" + low);
        assertTrue(mid >= 50 && mid <= 100, "mid=" + mid);
        assertTrue(high >= 85 && high <= 100, "high=" + high);

        double t100 = FishingSessionManager.computeTimeLimitSeconds(100, true, 0.85);
        assertTrue(t100 >= 100.0 && t100 <= 150.0, "100-click marathon timer must be fair: " + t100);

        double perPull100 = FishingSessionManager.computeRandomSnapChance(100, true, 1.8, 0.12, 0.10);
        double totalFightSnap = 1.0 - Math.pow(1.0 - perPull100, 95);
        assertTrue(totalFightSnap <= 0.25, "100-click marathon total snap risk too high: " + totalFightSnap);
    }

    @Test
    void adversarialAuditRegressionChecks() {
        // 1. Nested legacy color bypass must be stripped to fixed point
        String nested = FishManager.stripLegacyAndEscape("&&aa&&bb&#ff0000CaVip", false);
        assertFalse(nested.contains("&a"), "Nested color bypass leaked: " + nested);
        assertFalse(nested.contains("&#"), "Nested hex bypass leaked: " + nested);
        assertEquals("CaVip", nested);

        // 2. Read real rod stats from rods.yml (catches void_ender tension-resist regression!)
        YamlConfiguration rods = loadResourceYaml("rods.yml");
        assertTrue(rods.getDouble("rods.void_ender.tension-resist") > rods.getDouble("rods.celestial.tension-resist"),
                "void_ender tension-resist must exceed celestial");
        assertTrue(rods.getInt("rods.void_ender.max-damage") >= rods.getInt("rods.celestial.max-damage"),
                "void_ender max-damage must be >= celestial");
        assertTrue(rods.getDouble("rods.void_ender.max-safe-weight-kg") >= 1_000_000.0);
        for (String id : rods.getConfigurationSection("rods").getKeys(false)) {
            assertTrue(rods.getDouble("rods." + id + ".tension-resist") >= 1.0,
                    "Rod tension-resist < 1.0 in " + id);
            assertTrue(rods.contains("rods." + id + ".can-fish-void"),
                    "Missing explicit can-fish-void in " + id);
        }

        // 3. Validate eat-effects format (EFFECT:AMP:TICKS) and price bounds across ALL 28 species
        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        for (String id : fishes.getConfigurationSection("species").getKeys(false)) {
            List<String> eats = fishes.getStringList("species." + id + ".eat-effects");
            for (String e : eats) {
                String[] parts = e.split(":");
                assertEquals(3, parts.length, "Malformed eat-effect in " + id + ": " + e);
                assertTrue(Integer.parseInt(parts[1]) >= 0);
                assertTrue(Integer.parseInt(parts[2]) > 0);
            }
            double maxW = fishes.getDouble("species." + id + ".max-weight-kg");
            double ppk = fishes.getDouble("species." + id + ".price-per-kg");
            double spMax = fishes.getDouble("species." + id + ".max-price");
            double maxPrice = FishManager.computeFishPrice(maxW, ppk, spMax, SizeTier.DRAGON,
                    fishes.getBoolean("species." + id + ".nether-star"), 500.0, 40_000.0, 20_000.0, 1.0);
            assertTrue(maxPrice >= 500.0 && maxPrice <= Math.min(40_000.0, spMax),
                    "Price out of bounds for " + id + ": " + maxPrice);
        }

        // 4. Extreme boundary checks for computeFishPrice & evaluatePullInterval
        assertEquals(30.0, FishManager.computeFishPrice(0.0, 1.0, 30.0, SizeTier.TINY, false, 50.0, 500_000.0, 180_000.0, 1.0));
        assertEquals(FishingSessionManager.PullTiming.SPAM, FishingSessionManager.evaluatePullInterval(120L, 120L, 480L));
        assertEquals(FishingSessionManager.PullTiming.VALID, FishingSessionManager.evaluatePullInterval(480L, 120L, 480L));
    }

    @Test
    void v4MechanicsDeitiesSpamFrenzyShieldPierceAndElderGuardian() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertEquals(1.50, cfg.getDouble("v4-mechanics.other-dimension-power-multiplier"));
        assertTrue(cfg.getDouble("v4-mechanics.shield-pierce-mitigation") <= 0.40);
        assertTrue(cfg.getInt("v4-mechanics.shield-disable-ticks") >= 60);
        assertTrue(cfg.getDouble("v4-mechanics.aoe-radius") >= 6.0);
        assertEquals(500, cfg.getInt("v4-mechanics.spam-min-clicks"));
        assertEquals(10000, cfg.getInt("v4-mechanics.spam-max-clicks"));
        double deityEncounter = cfg.getDouble("v4-mechanics.deity-encounter-chance");
        assertTrue(deityEncounter >= 0.05 && deityEncounter <= 0.10, "deityEncounter=" + deityEncounter);
        assertEquals(0.25, cfg.getDouble("v4-mechanics.deity-catch-success-rate"));
        assertTrue(cfg.getBoolean("v4-mechanics.allow-hazard-pull-lava-void"));

        // 1. SPAM_FRENZY target bounds (500..5000) & timer fairness for both combo (18) and literal 1:1 (1)
        int lowSpam = FishingSessionManager.computeSpamFrenzyTarget(500, 5000, 50.0, false, 0.0);
        int highSpam = FishingSessionManager.computeSpamFrenzyTarget(500, 5000, 150000.0, true, 1.0);
        assertTrue(lowSpam >= 500 && lowSpam <= 5000, "lowSpam=" + lowSpam);
        assertTrue(highSpam >= 4500 && highSpam <= 5000, "highSpam=" + highSpam);
        assertEquals(1, FishingSessionManager.computeSpamFrenzyIncrement(1, 50));
        assertTrue(FishingSessionManager.computeSpamFrenzyIncrement(18, 20) > 18);
        double tCombo = FishingSessionManager.computeSpamTimeLimitSeconds(4000, 18, 14.0, 38.0);
        assertTrue(tCombo >= 14.0 && tCombo <= 60.0, "tCombo=" + tCombo);
        double tRaw = FishingSessionManager.computeSpamTimeLimitSeconds(1000, 1, 14.0, 38.0);
        assertTrue(tRaw >= 200.0, "Raw 1:1 1000-click timer must be fair: " + tRaw);

        // 2. +50% other-dimension multiplier & Shield-Piercing math
        assertEquals(1.50, FishingSessionManager.computeOtherDimensionPowerMultiplier(true, 1.50));
        assertEquals(1.0, FishingSessionManager.computeOtherDimensionPowerMultiplier(false, 1.50));
        double normalShield = FishingSessionManager.computeShieldPiercedDamage(20.0, true, false, 0.32);
        double piercedShield = FishingSessionManager.computeShieldPiercedDamage(20.0, true, true, 0.32);
        assertEquals(5.0, normalShield, 0.01);
        assertEquals(13.6, piercedShield, 0.01);

        // 3. Safe EnderDragon visual scale mapping (0.16..1.45)
        double babyDragon = FishingSessionManager.computeVisualEntityScale(EntityType.ENDER_DRAGON, 1.5);
        double giantDragon = FishingSessionManager.computeVisualEntityScale(EntityType.ENDER_DRAGON, 16.0);
        assertTrue(babyDragon >= 0.16 && babyDragon <= 0.35, "babyDragon=" + babyDragon);
        assertTrue(giantDragon >= 1.35 && giantDragon <= 1.45, "giantDragon=" + giantDragon);

        // 4. Tam Dai Than (World Guardian Deities) + ~1% catch rate + Elder Guardian + new requested models
        assertTrue(FishManager.isWorldDeityId("ocean_deity_wrath"));
        assertTrue(FishManager.isWorldDeityId("nether_deity_overlord"));
        assertTrue(FishManager.isWorldDeityId("end_deity_sovereign"));
        assertFalse(FishManager.isWorldDeityId("river_cod"));
        assertTrue(FishingSessionManager.rollDeityCatchSuccess(0.01, 0.005));
        assertFalse(FishingSessionManager.rollDeityCatchSuccess(0.01, 0.02));

        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        assertEquals("ENDERMAN", fishes.getString("species.end_deity_sovereign.entity-type"));
        assertEquals("WITHER_SKELETON", fishes.getString("species.nether_deity_overlord.entity-type"));
        assertEquals("ELDER_GUARDIAN", fishes.getString("species.elder_guardian_overlord.entity-type"));
        assertEquals("ENDER_DRAGON", fishes.getString("species.ender_dragon_fish.entity-type"));
        assertEquals("SHULKER", fishes.getString("species.void_pearl_clam.entity-type"));
        assertEquals("AXOLOTL", fishes.getString("species.axolotl_void_starlight.entity-type"));
        assertEquals("NAUTILUS", fishes.getString("species.nautilus_ocean.entity-type"));
        assertEquals("ZOMBIE_NAUTILUS", fishes.getString("species.nautilus_zombie.entity-type"));

        // 5. All Nether & The End species must have >= 5 eat-effects
        for (String id : fishes.getConfigurationSection("species").getKeys(false)) {
            if (fishes.getBoolean("species." + id + ".void-fish") || fishes.getBoolean("species." + id + ".lava-fish")) {
                assertTrue(fishes.getStringList("species." + id + ".eat-effects").size() >= 5,
                        "Nether/End species must have >= 5 eat-effects: " + id);
            }
        }
    }

    @Test
    void v402SecurityAndEconomyHardening() {
        // PDC fish_price sanitization: reject NaN, Infinity, negative, zero; clamp to 500k cap
        assertEquals(0.0, FishManager.sanitizePrice(Double.NaN, 500_000.0));
        assertEquals(0.0, FishManager.sanitizePrice(Double.POSITIVE_INFINITY, 500_000.0));
        assertEquals(0.0, FishManager.sanitizePrice(Double.NEGATIVE_INFINITY, 500_000.0));
        assertEquals(0.0, FishManager.sanitizePrice(-250.0, 500_000.0));
        assertEquals(0.0, FishManager.sanitizePrice(0.0, 500_000.0));
        assertEquals(500_000.0, FishManager.sanitizePrice(9_999_999.0, 500_000.0));
        assertEquals(125_000.0, FishManager.sanitizePrice(125_000.0, 500_000.0));

        // SellGuiManager subtotal sanitization
        assertEquals(0.0, SellGuiManager.sanitizeSellPrice(Double.NaN, 4, 500_000.0));
        assertEquals(0.0, SellGuiManager.sanitizeSellPrice(1000.0, 0, 500_000.0));
        assertEquals(0.0, SellGuiManager.sanitizeSellPrice(-100.0, 2, 500_000.0));
        assertEquals(1_000_000.0, SellGuiManager.sanitizeSellPrice(900_000.0, 2, 500_000.0));
        assertEquals(45_000.0, SellGuiManager.sanitizeSellPrice(15_000.0, 3, 500_000.0));
    }

    @Test
    void v500BaitsMutationsTagsLineLengthAndDirectCraftRods() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        double lineMax = cfg.getDouble("fishing.line-max-length-blocks");
        assertTrue(lineMax >= 30.0 && lineMax <= 50.0, "lineMax must be 30..50: " + lineMax);
        assertEquals(7.0, cfg.getDouble("v5-mechanics.hotbar-swap-grace-seconds"));
        assertEquals(192, cfg.getInt("v5-mechanics.chum-required-meat"));
        assertTrue(cfg.getDouble("v5-mechanics.boss-catch-success-rate") >= 0.75);
        assertTrue(cfg.getDouble("v5-mechanics.boss-power-multiplier") >= 1.25);

        // Baits priced strictly 500k .. 5M
        assertEquals(5, BaitAndDropManager.BaitType.values().length);
        for (BaitAndDropManager.BaitType bait : BaitAndDropManager.BaitType.values()) {
            assertTrue(bait.shopPrice() >= 500_000.0 && bait.shopPrice() <= 2_000_000.0,
                    "Bait price out of 500k..2M range: " + bait.id() + " -> " + bait.shopPrice());
        }
        assertEquals(5, BaitAndDropManager.DropMaterial.values().length);

        // Verify vanilla items (empty PDC drop list) CANNOT substitute for MAT:<dropId> rods or mythic bait
        var tideShape = List.of("PHT", "FAS", "P S");
        var tideIng = java.util.Map.of('P', "PRISMARINE_CRYSTALS", 'H', "HEART_OF_THE_SEA", 'T', "TRIDENT", 'F', "MAT:ancient_fin", 'A', "MAT:ocean_pearl", 'S', "STRING");
        assertFalse(BaitAndDropManager.verifyRequiredDropIds(tideShape, tideIng, List.of()), "Vanilla items must NOT craft tidecaller");
        assertFalse(BaitAndDropManager.verifyRequiredDropIds(tideShape, tideIng, List.of("ancient_fin")), "Missing ocean_pearl must NOT craft tidecaller");
        assertFalse(BaitAndDropManager.verifyRequiredDropIds(tideShape, tideIng, List.of("boss_fang", "ocean_pearl")), "Wrong drop must NOT craft tidecaller");
        assertTrue(BaitAndDropManager.verifyRequiredDropIds(tideShape, tideIng, List.of("ancient_fin", "ocean_pearl")), "Valid boss drops must craft tidecaller");
        // Repeated MAT symbol in shape must require matching count
        assertFalse(BaitAndDropManager.verifyRequiredDropIds(List.of("FF ", "   ", "   "), java.util.Map.of('F', "MAT:boss_fang"), List.of("boss_fang")));
        assertTrue(BaitAndDropManager.verifyRequiredDropIds(List.of("FF ", "   ", "   "), java.util.Map.of('F', "MAT:boss_fang"), List.of("boss_fang", "boss_fang")));

        // Verify every species biome-group is valid (catches undefined groups like COLD_SEA)
        YamlConfiguration fishesYml = loadResourceYaml("fishes.yml");
        Set<String> validBiomeGroups = new java.util.HashSet<>(fishesYml.getConfigurationSection("biome-groups").getKeys(false));
        validBiomeGroups.add("END_VOID");
        validBiomeGroups.add("SKY_CLOUD");
        for (String spId : fishesYml.getConfigurationSection("species").getKeys(false)) {
            for (String bg : fishesYml.getStringList("species." + spId + ".biome-groups")) {
                assertTrue(validBiomeGroups.contains(bg), "Undefined biome-group in " + spId + ": " + bg);
            }
        }

        // Mutations
        assertEquals(FishMutation.NONE, FishMutation.fromId("invalid"));
        assertEquals(FishMutation.GOLDEN, FishMutation.fromId("golden"));
        assertTrue(FishMutation.CURSED.priceMultiplier() > 1.0);

        // Fisher Tags progression (no XP)
        assertTrue(StatsManager.computeFisherTag(0, 0, 0, 58).contains("Tập Sự") || !StatsManager.computeFisherTag(0, 0, 0, 58).isBlank());
        assertTrue(StatsManager.computeFisherTag(10, 0, 25, 58).contains("Lão Luyện"));
        assertTrue(StatsManager.computeFisherTag(20, 3, 50, 58).contains("Thợ Săn"));
        assertTrue(StatsManager.computeFisherTag(30, 8, 80, 58).contains("Đồ Long"));
        assertTrue(StatsManager.computeFisherTag(40, 15, 150, 58).contains("Hư Không"));
        assertTrue(StatsManager.computeFisherTag(58, 30, 300, 58).contains("NGƯ THẦN"));
    }

    @Test
    void v510FishArmorUpgradesAndBaitBonuses() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertEquals(2, cfg.getInt("upgrade.random-coin-cost"));
        assertEquals(5, cfg.getInt("upgrade.targeted-min-coin-cost"));
        assertEquals(10, cfg.getInt("upgrade.targeted-max-coin-cost"));

        // 1. Baits must boost bite speed, boss encounter, and catch success rate strictly increasing by tier
        double prevBite = 0.0, prevBoss = 1.0, prevCatch = 0.0;
        for (BaitAndDropManager.BaitType bt : BaitAndDropManager.BaitType.values()) {
            assertTrue(bt.biteSpeedBonus() > prevBite, "biteSpeedBonus not increasing: " + bt.id());
            assertTrue(bt.bossEncounterBonus() > prevBoss, "bossEncounterBonus not increasing: " + bt.id());
            assertTrue(bt.catchRateBonus() > prevCatch, "catchRateBonus not increasing: " + bt.id());
            prevBite = bt.biteSpeedBonus();
            prevBoss = bt.bossEncounterBonus();
            prevCatch = bt.catchRateBonus();
        }

        // 2. Fish Armor 4 tiers (Green, Red, Purple, Gold) + rollRandom boundaries
        assertEquals(4, FishArmorManager.ArmorTier.values().length);
        assertEquals(FishArmorManager.ArmorTier.GREEN, FishArmorManager.ArmorTier.rollRandom(0.0));
        assertEquals(FishArmorManager.ArmorTier.GREEN, FishArmorManager.ArmorTier.rollRandom(0.47));
        assertEquals(FishArmorManager.ArmorTier.RED, FishArmorManager.ArmorTier.rollRandom(0.50));
        assertEquals(FishArmorManager.ArmorTier.PURPLE, FishArmorManager.ArmorTier.rollRandom(0.80));
        assertEquals(FishArmorManager.ArmorTier.GOLD, FishArmorManager.ArmorTier.rollRandom(0.95));
        assertTrue(FishArmorManager.ArmorTier.GOLD.damageReduction() > FishArmorManager.ArmorTier.GREEN.damageReduction());
        assertTrue(FishArmorManager.ArmorTier.GOLD.knockbackResist() > FishArmorManager.ArmorTier.GREEN.knockbackResist());
        assertTrue(FishArmorManager.ArmorTier.GOLD.absorbHearts() > FishArmorManager.ArmorTier.GREEN.absorbHearts());

        // 3. Fish Armor 4 slots each have valid boss-drop recipes
        assertEquals(4, FishArmorManager.ArmorSlot.values().length);
        for (FishArmorManager.ArmorSlot sl : FishArmorManager.ArmorSlot.values()) {
            assertFalse(sl.recipeRequirements().isEmpty(), "Empty recipe for " + sl.id());
            int totalSlots = sl.recipeRequirements().values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(totalSlots >= 4 && totalSlots <= 16, "4x4 recipe slots out of range for " + sl.id() + ": " + totalSlots);
        }

        // 4. Targeted Coin upgrade cost scales strictly from 5 to 10 across levels 0..9 (max level 10)
        assertEquals(10, FishArmorManager.MAX_UPGRADE_LEVEL);
        assertEquals(5, CraftUpgradeGuiManager.computeTargetedUpgradeCost(0, 5, 10));
        assertEquals(10, CraftUpgradeGuiManager.computeTargetedUpgradeCost(9, 5, 10));
        int prevCost = 5;
        for (int lvl = 0; lvl < 10; lvl++) {
            int cost = CraftUpgradeGuiManager.computeTargetedUpgradeCost(lvl, 5, 10);
            assertTrue(cost >= 5 && cost <= 10, "Cost out of 5..10 at lvl " + lvl + ": " + cost);
            assertTrue(cost >= prevCost, "Cost must be monotonic non-decreasing");
            prevCost = cost;
        }
    }

    @Test
    void v511ArmorPerTierRandomEffectsAnd4x4SuperRods() {
        java.util.Random rng = new java.util.Random(42L);

        // 1. Per-tier effect counts: Green=1, Red=2, Purple=3, Gold=FULL (5/5)
        assertEquals(5, FishArmorManager.ArmorEffect.values().length);
        assertEquals(1, FishArmorManager.rollEffectsForTier(FishArmorManager.ArmorTier.GREEN, rng).size());
        assertEquals(2, FishArmorManager.rollEffectsForTier(FishArmorManager.ArmorTier.RED, rng).size());
        assertEquals(3, FishArmorManager.rollEffectsForTier(FishArmorManager.ArmorTier.PURPLE, rng).size());
        var goldEffects = FishArmorManager.rollEffectsForTier(FishArmorManager.ArmorTier.GOLD, rng);
        assertEquals(5, goldEffects.size());
        assertTrue(goldEffects.containsAll(java.util.Arrays.asList(FishArmorManager.ArmorEffect.values())));

        // 2. Per-tier power% roll stays strictly within tier bounds and scales up by tier
        for (FishArmorManager.ArmorTier tier : FishArmorManager.ArmorTier.values()) {
            for (int i = 0; i < 30; i++) {
                int p = FishArmorManager.rollPowerPercent(tier, rng);
                assertTrue(p >= tier.minPowerPct() && p <= tier.maxPowerPct(),
                        "Power out of range for " + tier.id() + ": " + p);
            }
        }
        assertTrue(FishArmorManager.ArmorTier.GOLD.minPowerPct() > FishArmorManager.ArmorTier.GREEN.maxPowerPct());

        // 3. Effect CSV encode/decode round-trip & malformed input safety
        String csv = FishArmorManager.encodeEffects(goldEffects);
        assertEquals(5, FishArmorManager.decodeEffects(csv, FishArmorManager.ArmorTier.GREEN).size());
        assertEquals(1, FishArmorManager.decodeEffects("invalid_junk,,", FishArmorManager.ArmorTier.GREEN).size());
        assertEquals(5, FishArmorManager.decodeEffects(null, FishArmorManager.ArmorTier.GOLD).size());

        // 4. 3 Super Rods exclusively in 4x4 craft (tiers 16, 17, 18) present in rods.yml with CRAFT4X4 type
        YamlConfiguration rods = loadResourceYaml("rods.yml");
        assertEquals(21, rods.getConfigurationSection("rods").getKeys(false).size());
        assertEquals(6, CraftUpgradeGuiManager.Craft4x4RodRecipe.values().length);
        double prevPull = rods.getDouble("rods.myriad_sovereign.pull-power");
        for (CraftUpgradeGuiManager.Craft4x4RodRecipe r : CraftUpgradeGuiManager.Craft4x4RodRecipe.values()) {
            String path = "rods." + r.rodId();
            assertTrue(rods.contains(path), "Missing 4x4 rod in rods.yml: " + r.rodId());
            assertEquals("CRAFT4X4", rods.getString(path + ".recipe-type"));
            double pull = rods.getDouble(path + ".pull-power");
            assertTrue(pull > prevPull, "4x4 rod pull-power must strictly increase: " + r.rodId());
            prevPull = pull;
            int totalItems = r.requirements().values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(totalItems >= 6 && totalItems <= 16, "4x4 rod recipe slots out of 6..16: " + r.rodId() + " -> " + totalItems);
        }
    }

    @Test
    void v512ExclusiveRodBuiltinEnchantsAndLureSafety() {
        YamlConfiguration rodsYml = loadResourceYaml("rods.yml");
        String[] superRods = {"abyssal_leviathan", "solar_cataclysm", "eternal_genesis"};
        int[] expectedLure = {4, 5, 5};
        int[] expectedUnb = {4, 4, 5};
        int[] expectedLuck = {4, 5, 5};

        for (int i = 0; i < superRods.length; i++) {
            var enchSec = rodsYml.getConfigurationSection("rods." + superRods[i] + ".builtin-enchants");
            assertNotNull(enchSec, "Cần độc quyền 4x4 phải có builtin-enchants: " + superRods[i]);
            assertEquals(expectedLure[i], enchSec.getInt("lure"), "Lure của " + superRods[i]);
            assertEquals(expectedUnb[i], enchSec.getInt("unbreaking"), "Unbreaking của " + superRods[i]);
            assertEquals(expectedLuck[i], enchSec.getInt("luck_of_the_sea"), "Luck of the Sea của " + superRods[i]);
            assertEquals(1, enchSec.getInt("mending"), "Mending của " + superRods[i]);
        }

        // Kiểm tra hàm trộn Enchant không bao giờ hạ cấp Enchant sẵn của cần 4x4
        var merged = CraftUpgradeGuiManager.mergeEnchantLevels(
                java.util.Map.of("lure", 5, "unbreaking", 5, "luck_of_the_sea", 5, "mending", 1),
                java.util.Map.of("lure", 3, "unbreaking", 3, "luck_of_the_sea", 3, "vanishing_curse", 1)
        );
        assertEquals(5, merged.get("lure"));
        assertEquals(5, merged.get("unbreaking"));
        assertEquals(5, merged.get("luck_of_the_sea"));
        assertEquals(1, merged.get("mending"));
        assertEquals(1, merged.get("vanishing_curse"));

        // Kiểm tra công thức Lure 4/5 trên nước không bao giờ bị âm tick hoặc min >= max
        int[] w0 = vn.soramc.soracauca.listener.FishingListener.computeWaterWaitTicks(100, 600, 0.0, 0.0, 0, 0);
        int[] w5 = vn.soramc.soracauca.listener.FishingListener.computeWaterWaitTicks(100, 600, 0.70, 0.45, 10, 5);
        assertTrue(w5[0] >= 12 && w5[1] > w5[0], "Wait ticks Lure V phải dương và hợp lệ");
        assertTrue(w5[1] < w0[1], "Lure V + cần bậc 18 phải cắn câu nhanh hơn hẳn cần thường");

        // Kiểm tra format label Enchant sẵn
        String label = RodManager.formatBuiltinEnchantsLabel(java.util.Map.of("lure", 5, "unbreaking", 5, "luck_of_the_sea", 5, "mending", 1));
        assertTrue(label.contains("Lure V") && label.contains("Unbreaking V") && label.contains("May Mắn Biển V") && label.contains("Mending"));
    }

    @Test
    void v513SkillsExclusiveTo4x4AndNetheritePlusLineToughness() {
        YamlConfiguration rodsYml = loadResourceYaml("rods.yml");
        var rodsSec = rodsYml.getConfigurationSection("rods");
        assertNotNull(rodsSec);
        int skillRods = 0;
        for (String id : rodsSec.getKeys(false)) {
            int tier = rodsSec.getInt(id + ".tier");
            String rType = rodsSec.getString(id + ".recipe-type", "SHAPED");
            boolean canSkill = rodsSec.getBoolean(id + ".can-use-skills", false);
            if ("CRAFT4X4".equalsIgnoreCase(rType)) {
                assertTrue(canSkill, "Cần 4x4 phải mở khóa Điếu Pháp: " + id);
                assertTrue(tier >= 16, "Cần 4x4 phải từ bậc 16 trở lên: " + id);
                skillRods++;
            } else {
                assertFalse(canSkill, "Cần bàn 3x3 không được có Điếu Pháp: " + id);
            }
        }
        assertEquals(6, skillRods, "Chỉ đúng 6 cây cần 4x4 mở khóa Điếu Pháp");

        // Kiểm tra chiều dài dây câu: bậc 1-8 giữ nguyên 42m, bậc 9+ tăng dần
        assertEquals(42.0, FishingSessionManager.computeEffectiveMaxLineLength(42.0, 1), 0.01);
        assertEquals(42.0, FishingSessionManager.computeEffectiveMaxLineLength(42.0, 8), 0.01);
        assertEquals(52.0, FishingSessionManager.computeEffectiveMaxLineLength(42.0, 9), 0.01);
        assertTrue(FishingSessionManager.computeEffectiveMaxLineLength(42.0, 18) > 70.0);

        // Kiểm tra giảm tỉ lệ đứt cước: bậc 1-8 = 1.0, bậc 9 = 0.65, bậc 18 = 0.30
        assertEquals(1.0, FishingSessionManager.computeTierSnapMitigation(8), 0.001);
        assertEquals(0.65, FishingSessionManager.computeTierSnapMitigation(9), 0.001);
        assertEquals(0.30, FishingSessionManager.computeTierSnapMitigation(18), 0.001);
    }

    @Test
    void v514AuditHardeningOverTensionAndBounds() {
        // Kiểm tra stepOverTensionTicks không còn bị dead-code do trừ relaxRate trước
        int ot = 0;
        for (int i = 0; i < 15; i++) {
            ot = FishingSessionManager.stepOverTensionTicks(98.5, ot);
        }
        assertEquals(15, ot, "Giữ căng >= 96% trong 15 chu kỳ phải chạm ngưỡng đứt cước");
        assertEquals(14, FishingSessionManager.stepOverTensionTicks(80.0, ot), "Thả căng xuống < 96% phải hồi dần overTensionTicks");

        // Kiểm tra biên computeEffectiveMaxLineLength & computeTierSnapMitigation
        assertEquals(30.0, FishingSessionManager.computeEffectiveMaxLineLength(10.0, 1), 0.01);
        assertEquals(80.0, FishingSessionManager.computeEffectiveMaxLineLength(50.0, 18), 0.01);
        assertEquals(1.0, FishingSessionManager.computeTierSnapMitigation(0), 0.001);
        assertEquals(0.30, FishingSessionManager.computeTierSnapMitigation(25), 0.001);
    }

    @Test
    void v520BossDifficultyClickDamageMythic100AndCoop() {
        // 1. Mồi Thần Thoại 2M$: 100% Boss ở mọi thế giới & +3 Dame kéo/click
        assertEquals(2_000_000.0, BaitAndDropManager.BaitType.MYTHIC.shopPrice());
        assertTrue(BaitAndDropManager.BaitType.MYTHIC.guaranteedBoss());
        assertEquals(3, BaitAndDropManager.BaitType.MYTHIC.pullDamageBonus());
        assertFalse(BaitAndDropManager.BaitType.BASIC.guaranteedBoss());
        assertEquals(0, BaitAndDropManager.BaitType.BASIC.pullDamageBonus());
        assertEquals(1, BaitAndDropManager.BaitType.FRESH_MEAT.pullDamageBonus());
        assertEquals(1, BaitAndDropManager.BaitType.LAVA.pullDamageBonus());
        assertEquals(2, BaitAndDropManager.BaitType.VOID.pullDamageBonus());

        // 2. Dame kéo mỗi click (RHYTHM_SINGLE): thường = 1, nâng cấp/phù phép = 2..3+, thêm mồi = 4..8
        assertEquals(1, FishingSessionManager.computeRhythmClickDamage(0, 0, 0, 0));
        assertEquals(2, FishingSessionManager.computeRhythmClickDamage(3, 0, 0, 0));
        assertEquals(3, FishingSessionManager.computeRhythmClickDamage(7, 0, 0, 0));
        assertEquals(2, FishingSessionManager.computeRhythmClickDamage(0, 4, 0, 0));
        assertEquals(3, FishingSessionManager.computeRhythmClickDamage(0, 5, 5, 0));
        assertEquals(4, FishingSessionManager.computeRhythmClickDamage(0, 0, 0, 3));
        assertEquals(8, FishingSessionManager.computeRhythmClickDamage(10, 5, 5, 3));

        // 3. Dame kéo chế độ SPAM_FRENZY tăng mạnh với cường hóa + phù phép + mồi
        int baseSpam = FishingSessionManager.computeSpamClickDamage(18, 10, 0, 0, 0, 0);
        int buffedSpam = FishingSessionManager.computeSpamClickDamage(18, 10, 7, 5, 5, 3);
        assertTrue(buffedSpam >= baseSpam * 2, "Buffed spam click damage should scale strongly for 10k Boss");

        // 4. Độ khó Boss đạt tới 10,000 điểm (SPAM) hoặc 90 nhịp (RHYTHM)
        int maxSpamBoss = FishingSessionManager.computeSpamFrenzyTarget(4500, 10000, 25000.0, true, 1.0);
        assertEquals(10000, maxSpamBoss);
        int maxMarathonBoss = FishingSessionManager.computeBossMarathonClicks(65, 90, 25000.0, 1.0, true, 1.0);
        assertEquals(90, maxMarathonBoss);

        // 5. Tỉ lệ bắt Boss thành công cao hơn rõ rệt & cộng thưởng Co-op
        double soloBase = FishingSessionManager.computeBossCatchSuccessRate(0.80, 9, 0.0, 0, 0);
        double coopMythic = FishingSessionManager.computeBossCatchSuccessRate(0.80, 18, 0.20, 5, 3);
        assertTrue(soloBase >= 0.80, "Boss catch rate should be >= 80% base");
        assertTrue(coopMythic > soloBase && coopMythic <= 0.98, "Co-op + Mythic + upgrades should boost Boss catch rate up to 98%");
    }

    @Test
    void v530CoopBossAoeAndCrocodileLandBoss() {
        // 1. Cá Sấu Cổ Đại tồn tại trong fishes.yml với mô hình Ravager & năng lực CROCODILE_LAND_BOSS
        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        assertNotNull(fishes.getConfigurationSection("species.giant_crocodile"), "giant_crocodile missing from fishes.yml");
        assertEquals("RAVAGER", fishes.getString("species.giant_crocodile.entity-type"));
        assertEquals("CROCODILE_LAND_BOSS", fishes.getString("species.giant_crocodile.special-ability"));

        // 2. Cấu hình Cá Sấu 2,000 HP, cắn xuyên giáp đau, ném lên trời 100 block
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertEquals(2000.0, cfg.getDouble("v5-mechanics.crocodile-max-health"));
        assertTrue(cfg.getDouble("v5-mechanics.crocodile-bite-damage") >= 10.0);
        assertEquals(100, cfg.getInt("v5-mechanics.crocodile-sky-toss-blocks"));

        // 3. Công thức Levitation ném lên trời ~100 block (Vulcan-safe)
        int[] lev = FishingSessionManager.computeSkyTossLevitation(100);
        double estBlocks = 0.9 * (lev[0] + 1) * (lev[1] / 20.0);
        assertTrue(estBlocks >= 95.0 && estBlocks <= 105.0, "Expected ~100 blocks, got " + estBlocks);
    }

    @Test
    void v531CrocodileSwallowBypassesTotem() {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertTrue(cfg.getBoolean("v5-mechanics.crocodile-swallow-enabled"));
        assertEquals(5.0, cfg.getDouble("v5-mechanics.crocodile-swallow-range"));
        assertTrue(cfg.getDouble("v5-mechanics.crocodile-swallow-cooldown-seconds") >= 10.0);
        assertTrue(cfg.getDouble("v5-mechanics.crocodile-swallow-heal") >= 0.0);

        // Kiểm tra ngưỡng tầm hàm nuốt chửng
        assertTrue(FishingSessionManager.isWithinSwallowRange(4.0 * 4.0, 5.0));
        assertTrue(FishingSessionManager.isWithinSwallowRange(5.0 * 5.0, 5.0));
        assertFalse(FishingSessionManager.isWithinSwallowRange(5.2 * 5.2, 5.0));
    }

    @Test
    void v532NoCrocodileBiteSpamAndCleanChatMessages() throws Exception {
        // 1. Cooldown cắn của Cá Sấu chặn spam hit/chat dưới 900ms
        assertTrue(FishingSessionManager.canLandBossBiteNow(0L, 1000L, FishingSessionManager.CROCODILE_BITE_COOLDOWN_MS));
        assertFalse(FishingSessionManager.canLandBossBiteNow(1000L, 1200L, FishingSessionManager.CROCODILE_BITE_COOLDOWN_MS));
        assertFalse(FishingSessionManager.canLandBossBiteNow(1000L, 1899L, FishingSessionManager.CROCODILE_BITE_COOLDOWN_MS));
        assertTrue(FishingSessionManager.canLandBossBiteNow(1000L, 1900L, FishingSessionManager.CROCODILE_BITE_COOLDOWN_MS));

        // 2. Không còn câu thừa "(bỏ qua cả Totem)" hay "(Bỏ qua cả Totem)" trong FishingSessionManager
        String src = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/FishingSessionManager.java"));
        assertFalse(src.contains("(bỏ qua cả Totem)"), "Clunky parenthetical totem text must be removed");
        assertFalse(src.contains("(Bỏ qua cả Totem)"), "Clunky parenthetical totem text must be removed");
        assertFalse(src.contains("(Chết bỏ qua cả Totem!)"), "Clunky parenthetical totem text must be removed");
        assertFalse(src.contains("Chùy (Mace)"), "Clunky parenthetical Mace text must be removed");
        assertFalse(src.contains("(Hao -"), "Dev-note durability parenthetical must be removed");
        assertFalse(src.contains("p.setHealth(0.0)"), "Swallow must not bypass WorldGuard/SafeZone via forced setHealth(0.0)");
        assertTrue(src.contains("inLandBossDamage"), "Re-entrancy guard must exist to prevent recursive bite spam");
        assertTrue(src.contains("lastDisplayedHp"), "BossBar HP cache must exist to prevent 10x/sec packet spam");

        String eplSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/listener/EntityProtectListener.java"));
        assertTrue(eplSrc.contains("@EventHandler(ignoreCancelled = true)"), "onDamageByManaged must respect cancelled protection events");
    }

    @Test
    void v540SwarmAuditFixesAndBalance() throws Exception {
        // 1. Balance config checks
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertEquals(24, cfg.getInt("world-event.radius-blocks"));
        assertEquals(0.06, cfg.getDouble("v3-mechanics.random-snap-base-chance"), 1e-6);
        assertEquals(40, cfg.getInt("v3-mechanics.cooked-fish-buff-cooldown-seconds"));
        assertEquals(1.50, cfg.getDouble("v4-mechanics.other-dimension-power-multiplier"), 1e-6);
        assertEquals(7.0, cfg.getDouble("v5-mechanics.hotbar-swap-grace-seconds"), 1e-6);
        assertEquals(10.0, cfg.getDouble("v5-mechanics.crocodile-bite-damage"), 1e-6);
        assertEquals(60.0, cfg.getDouble("v5-mechanics.crocodile-swallow-heal"), 1e-6);

        // 2. CURSED rarest mutation must sell strictly higher than GOLDEN & ALBINO
        assertTrue(FishMutation.CURSED.priceMultiplier() > FishMutation.GOLDEN.priceMultiplier());
        assertTrue(FishMutation.CURSED.priceMultiplier() > FishMutation.ALBINO.priceMultiplier());

        // 3. Regression guards for P0/P1 fixes
        String fsmSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/FishingSessionManager.java"));
        assertFalse(fsmSrc.contains("if (trackedRod == null) trackedRod = player.getInventory().getItemInMainHand();"),
                "failSession must never damage an unrelated main-hand item");
        assertTrue(fsmSrc.contains("hasAnyBossSession()"), "FishingListener optimization helper must exist");

        String baitSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/BaitAndDropManager.java"));
        assertFalse(baitSrc.contains("megalodon_ancient"), "Dead species ID megalodon_ancient must be replaced");

        String armorSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/FishArmorManager.java"));
        assertTrue(armorSrc.contains("Math.min(0.62, totalDr)"), "GOLD armor DR cap should be raised to 62%");

        String statsSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/StatsManager.java"));
        assertTrue(statsSrc.contains("allUsers.addAll(bossKills.keySet())"), "buildSnapshot must include all stat keySets");
    }

    @Test
    void v550BrokenRodRepairAndSeparateSkillTrigger() throws Exception {
        // 1. Chi phí sửa cần hỏng tính bằng tiền Vault ($) tăng dần từ 250,000$ (bậc 1) đến 1,000,000$ (bậc 18)
        assertEquals(250_000.0, RodManager.computeRepairCost(1, 250_000.0, 1_000_000.0), 1e-6);
        assertEquals(1_000_000.0, RodManager.computeRepairCost(18, 250_000.0, 1_000_000.0), 1e-6);
        double midRepair = RodManager.computeRepairCost(10, 250_000.0, 1_000_000.0);
        assertTrue(midRepair > 600_000.0 && midRepair < 700_000.0, "midRepair=" + midRepair);

        // 2. Bỏ cuộc không còn xóa vĩnh viễn cần (inv[i] = null), chuyển sang markRodBroken
        String fsmSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/FishingSessionManager.java"));
        assertFalse(fsmSrc.contains("inv[i] = null;"), "Abandon forfeit must never permanently delete a rod");
        assertTrue(fsmSrc.contains("rodManager.markRodBroken(inv[i])"), "Abandon forfeit must mark rod as broken instead of deleting");

        // 3. Double-Shift window 450ms & phím F kích hoạt Điếu Pháp trực tiếp
        assertFalse(FishingSessionManager.isDoubleTapWithinWindow(0L, 1000L, 450L));
        assertTrue(FishingSessionManager.isDoubleTapWithinWindow(1000L, 1300L, 450L));
        assertTrue(FishingSessionManager.isDoubleTapWithinWindow(1000L, 1450L, 450L));
        assertFalse(FishingSessionManager.isDoubleTapWithinWindow(1000L, 1451L, 450L));

        String flSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/listener/FishingListener.java"));
        assertTrue(flSrc.contains("rodManager.isBrokenRod(hand)"), "Broken rod must be blocked from casting");
        assertTrue(flSrc.contains("handlePlayerSkillTrigger(player, true)"), "Swap-hand (F) must trigger Fishing Skill");
    }

    @Test
    void v550CodexMilestonesAndZeroCoinTournament() throws Exception {
        // 1. Codex Milestones: 25% (+3% sell), 50% (+6% sell, +5% drop), 100% (+10% sell, +10% drop, +10% mutation)
        assertEquals(0.0, StatsManager.computeCodexSellBonus(10, 59), 1e-6);
        assertEquals(0.03, StatsManager.computeCodexSellBonus(15, 59), 1e-6);
        assertEquals(0.06, StatsManager.computeCodexSellBonus(30, 59), 1e-6);
        assertEquals(0.10, StatsManager.computeCodexSellBonus(59, 59), 1e-6);

        assertEquals(0.0, StatsManager.computeCodexDropBonus(29, 59), 1e-6);
        assertEquals(0.05, StatsManager.computeCodexDropBonus(30, 59), 1e-6);
        assertEquals(0.10, StatsManager.computeCodexDropBonus(59, 59), 1e-6);

        assertEquals(0.0, StatsManager.computeCodexMutationBonus(58, 59), 1e-6);
        assertEquals(0.10, StatsManager.computeCodexMutationBonus(59, 59), 1e-6);

        // 2. Giải đấu xếp hạng giảm dần & TUYỆT ĐỐI KHÔNG CẤP COIN
        var e1 = new TournamentManager.Entry(java.util.UUID.randomUUID(), "Alice", 450.5, "Cá Sấu Cổ Đại");
        var e2 = new TournamentManager.Entry(java.util.UUID.randomUUID(), "Bob", 1200.0, "Thủy Thần Biển Khơi");
        var e3 = new TournamentManager.Entry(java.util.UUID.randomUUID(), "Charlie", 88.0, "Cá Hồi");
        var ranked = TournamentManager.rankEntries(java.util.List.of(e1, e2, e3), 3);
        assertEquals("Bob", ranked.get(0).playerName());
        assertEquals("Alice", ranked.get(1).playerName());
        assertEquals("Charlie", ranked.get(2).playerName());

        for (int rank = 1; rank <= 3; rank++) {
            String desc = TournamentManager.describeRankReward(rank, 300_000.0).toLowerCase(java.util.Locale.ROOT);
            assertFalse(desc.contains("coin"), "Tournament reward must NEVER award Coin (rank " + rank + ")");
        }
        String tmSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/TournamentManager.java"));
        assertFalse(tmSrc.contains("playerPointsHook"), "TournamentManager must never touch PlayerPoints/Coin");

        YamlConfiguration cfg = loadResourceYaml("config.yml");
        assertTrue(cfg.getBoolean("tournament.enabled"));
        assertEquals(60, cfg.getInt("tournament.interval-minutes"));
        assertEquals(15, cfg.getInt("tournament.duration-minutes"));
        assertTrue(cfg.getDouble("tournament.top1-money") > cfg.getDouble("tournament.top2-money"));
        assertTrue(cfg.getDouble("tournament.top2-money") > cfg.getDouble("tournament.top3-money"));
        assertFalse(cfg.contains("tournament.top1-coins"), "Config must not define Coin rewards for tournament");
    }

    @Test
    void v550AsyncSqliteHeldFishOptAndTwoStepBaitConfirm() throws Exception {
        // 1. HeldFishManager: skip teleport when stationary, trigger on move or yaw turn > 1.5 deg
        assertFalse(HeldFishManager.shouldTeleportDisplay(10.0, 64.0, 10.0, 90.0f, 10.01, 64.0, 10.01, 90.5f));
        assertTrue(HeldFishManager.shouldTeleportDisplay(10.0, 64.0, 10.0, 90.0f, 10.2, 64.0, 10.0, 90.0f));
        assertTrue(HeldFishManager.shouldTeleportDisplay(10.0, 64.0, 10.0, 90.0f, 10.0, 64.0, 10.0, 95.0f));
        assertFalse(HeldFishManager.shouldTeleportDisplay(10.0, 64.0, 10.0, 359.5f, 10.0, 64.0, 10.0, 0.2f));

        // 2. SellGuiManager: 2-step confirmation threshold for high-value baits (>= $500,000)
        assertFalse(SellGuiManager.requiresTwoStepConfirm(499_999.0, 500_000.0));
        assertTrue(SellGuiManager.requiresTwoStepConfirm(500_000.0, 500_000.0));
        assertTrue(SellGuiManager.requiresTwoStepConfirm(2_000_000.0, 500_000.0));

        // 3. StatsManager: Async SQLite WAL mode + auto-migration guard
        String statsSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/StatsManager.java"));
        assertTrue(statsSrc.contains("PRAGMA journal_mode=WAL;"), "StatsManager must configure SQLite WAL mode");
        assertTrue(statsSrc.contains("CREATE TABLE IF NOT EXISTS player_stats"), "StatsManager must create SQLite table");
        assertTrue(statsSrc.contains("ON CONFLICT(uuid) DO UPDATE"), "StatsManager must use per-UUID SQLite upserts");
    }

    @Test
    void v560MegaUpdateFeaturesAndZeroCoinGuarantee() throws Exception {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        YamlConfiguration fishesYml = loadResourceYaml("fishes.yml");

        // 1. Kinh tế giảm 1 nửa tránh lạm phát khi có Chợ Cá Biến Động
        assertEquals(400.0, cfg.getDouble("economy.min-price"), 1e-6);
        assertEquals(35000.0, cfg.getDouble("economy.max-price"), 1e-6);
        assertEquals(17500.0, cfg.getDouble("economy.nether-star-min-price"), 1e-6);
        assertTrue(fishesYml.contains("species.abyssal_axolotl"));
        assertTrue(fishesYml.contains("species.cloud_sky_fish"));
        assertTrue(fishesYml.contains("species.sky_cloud_dragon"));
        assertEquals(67, fishesYml.getConfigurationSection("species").getKeys(false).size());

        // 2. Dynamic Market: +40%..+80% thường, +80%..+200% Nether/End (cap 3.0x)
        assertEquals(1.0, DynamicMarketManager.computeEffectiveMultiplier(0.0, 0.0), 1e-6);
        assertEquals(1.6, DynamicMarketManager.computeEffectiveMultiplier(0.6, 0.4), 1e-6);
        assertEquals(3.0, DynamicMarketManager.computeEffectiveMultiplier(0.5, 2.0), 1e-6);
        assertEquals(3.0, DynamicMarketManager.computeEffectiveMultiplier(5.0, 5.0), 1e-6);

        // 3. Weather & Blood Moon sell multiplier
        assertEquals(1.0, WeatherTimeManager.computeBloodMoonSellMultiplier(false, false, 0.40), 1e-6);
        assertEquals(1.2, WeatherTimeManager.computeBloodMoonSellMultiplier(false, true, 0.40), 1e-6);
        assertEquals(1.4, WeatherTimeManager.computeBloodMoonSellMultiplier(true, true, 0.40), 1e-6);

        // 4. Rod Mastery: XP scaling, speed bonus (+1.2%/lv), durability save (+1.5%/lv)
        assertEquals(100, RodManager.computeMasteryRequiredXp(0));
        assertEquals(1100, RodManager.computeMasteryRequiredXp(10));
        assertEquals(0.0, RodManager.computeMasterySpeedBonus(0), 1e-6);
        assertEquals(0.24, RodManager.computeMasterySpeedBonus(20), 1e-6);
        assertEquals(0.30, RodManager.computeMasteryDurabilitySaveChance(20), 1e-6);

        // 5. Duel 1v1 payout with 5% tax
        assertEquals(95_000.0, DuelManager.computeWinnerPayout(50_000.0, 0.05), 1e-6);
        assertEquals(0.0, DuelManager.computeWinnerPayout(-100.0, 0.05), 1e-6);

        // 6. Axolotl Mount: càng to (kg càng lớn) tốc độ càng chậm!
        double smallSpd = AxolotlMountManager.computeMountSpeed(15.0, 0.13, 0.42);
        double midSpd = AxolotlMountManager.computeMountSpeed(300.0, 0.13, 0.42);
        double giantSpd = AxolotlMountManager.computeMountSpeed(4500.0, 0.13, 0.42);
        assertEquals(0.42, smallSpd, 1e-4);
        assertEquals(0.13, giantSpd, 1e-4);
        assertTrue(smallSpd > midSpd && midSpd > giantSpd, "Heavier Axolotl must be strictly slower");
        assertTrue(AxolotlMountManager.computeMountScale(4500.0) > AxolotlMountManager.computeMountScale(15.0));

        // 7. Fish Arena power & Seafood Dishes
        var smallFish = new CaughtFish("river_cod", "Cá Tuyết", "", 10.0, 1.0, SizeTier.NORMAL, 500.0, "A", 0L, false, false, FishMutation.NONE);
        var bossFish = new CaughtFish("sky_cloud_dragon", "Rồng Mây", "", 10000.0, 8.0, SizeTier.DRAGON, 20000.0, "B", 0L, false, true, FishMutation.CURSED);
        assertTrue(FishArenaManager.computeFishPower(bossFish) > FishArenaManager.computeFishPower(smallFish));
        assertEquals(5, SeafoodCookingGuiManager.SeafoodDish.values().length);

        // 8. Titles & PAPI
        assertTrue(TitleManager.computeTitleLegacy(true, 10, 5, 50, 62).contains("Vua Kỷ Lục"));
        assertTrue(TitleManager.computeTitleLegacy(false, 62, 5, 50, 62).contains("Toàn Tri Đại Dương"));
        assertTrue(TitleManager.computeTitleLegacy(false, 20, 50, 50, 62).contains("Sát Thủ Thủy Quái"));

        // 9. TUYỆT ĐỐI KHÔNG CẤP COIN trong mọi manager v5.6.0
        for (String cls : List.of("DynamicMarketManager.java", "WeatherTimeManager.java", "ChaosCatchManager.java",
                "TreasureManager.java", "DuelManager.java", "FishArenaManager.java", "AxolotlMountManager.java",
                "SeafoodCookingGuiManager.java", "OffshoreBoatManager.java", "TitleManager.java")) {
            String src = java.nio.file.Files.readString(
                    java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/" + cls));
            assertFalse(src.contains("playerPointsHook"), cls + " must NEVER award or touch PlayerPoints Coins");
        }
    }

    @Test
    void v570UpdatePricesEventTop3ArenaHitCustomRodRepairNewBossesAndSeaGuardianRaid() throws Exception {
        YamlConfiguration cfg = loadResourceYaml("config.yml");
        YamlConfiguration fishes = loadResourceYaml("fishes.yml");
        YamlConfiguration rods = loadResourceYaml("rods.yml");

        // 1. Tăng giá bán cá & thưởng Event Top 1/2/3 (0 Coin)
        assertEquals(400.0, cfg.getDouble("economy.min-price"), 1e-6);
        assertEquals(35000.0, cfg.getDouble("economy.max-price"), 1e-6);
        assertEquals(17500.0, cfg.getDouble("economy.nether-star-min-price"), 1e-6);
        assertEquals(500000.0, cfg.getDouble("tournament.top1-money"), 1e-6);
        assertEquals(300000.0, cfg.getDouble("tournament.top2-money"), 1e-6);
        assertEquals(150000.0, cfg.getDouble("tournament.top3-money"), 1e-6);
        assertEquals(400000.0, cfg.getDouble("world-event.top1-money"), 1e-6);
        assertEquals(250000.0, cfg.getDouble("world-event.top2-money"), 1e-6);
        assertEquals(120000.0, cfg.getDouble("world-event.top3-money"), 1e-6);

        var we1 = new WorldEventManager.EventCatchEntry(java.util.UUID.randomUUID(), "PlayerA", 300.0, "Cá Sấu");
        var we2 = new WorldEventManager.EventCatchEntry(java.util.UUID.randomUUID(), "PlayerB", 950.0, "Kraken");
        var we3 = new WorldEventManager.EventCatchEntry(java.util.UUID.randomUUID(), "PlayerC", 120.0, "Cá Hồi");
        var weTop = WorldEventManager.rankEntries(List.of(we1, we2, we3), 3);
        assertEquals("PlayerB", weTop.get(0).playerName());
        assertEquals("PlayerA", weTop.get(1).playerName());
        assertEquals("PlayerC", weTop.get(2).playerName());
        for (int rank = 1; rank <= 3; rank++) {
            assertFalse(WorldEventManager.describeEventRankReward(rank, 400_000.0).toLowerCase(java.util.Locale.ROOT).contains("coin"));
        }

        // 2. Animation dính đòn cho Chọi Cá (EntityEffect.HURT + DAMAGE_INDICATOR + hit nameplate)
        String hitTag = FishArenaManager.formatHitNameTag("Alice", 120, 200, 35);
        assertTrue(hitTag.contains("-35!"), "Hit tag should display damage burst: " + hitTag);
        String faSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/FishArenaManager.java"));
        assertTrue(faSrc.contains("playHurtAnimation"), "FishArenaManager must play hurt animation");
        assertTrue(faSrc.contains("Particle.DAMAGE_INDICATOR"), "FishArenaManager must spawn DAMAGE_INDICATOR particles");

        // 3. Cần làm từ item custom KHÔNG bị mất khi hỏng + sửa bằng nguyên liệu Boss
        var woodRod = new RodTier("wood", "Gỗ", 1, 64, 50, 1.0, 1.0, 0.01, 0.0, false, false, false, false,
                null, List.of(), "SHAPED", List.of(), java.util.Map.of('A', "STICK"), null, null, null, java.util.Map.of());
        var customRod12 = new RodTier("tidecaller", "Hải Triều", 12, 2000, 100000, 5.0, 2.5, 0.15, 0.4, true, true, true, true,
                null, List.of(), "SHAPED", List.of(), java.util.Map.of('F', "MAT:ancient_fin"), null, null, null, java.util.Map.of());
        var relicRod21 = new RodTier("sea_guardian_relic", "Thánh Vật", 21, 22000, 120000000, 15.0, 8.0, 0.45, 0.82, true, true, true, true,
                null, List.of(), "CRAFT4X4", List.of(), java.util.Map.of(), null, null, null, java.util.Map.of());
        assertFalse(RodManager.isCustomMaterialRod(woodRod));
        assertTrue(RodManager.isCustomMaterialRod(customRod12));
        assertTrue(RodManager.isCustomMaterialRod(relicRod21));
        assertNull(RodManager.getRepairBossMaterial(woodRod));
        assertEquals(BaitAndDropManager.DropMaterial.ANCIENT_FIN, RodManager.getRepairBossMaterial(customRod12));
        assertEquals(BaitAndDropManager.DropMaterial.VOID_CRYSTAL, RodManager.getRepairBossMaterial(relicRod21));
        assertEquals(3, RodManager.getRepairBossMaterialAmount(relicRod21));
        assertTrue(RodManager.computeRepairCost(21, 250_000.0, 1_000_000.0) > 1_000_000.0);

        // 4. 5 Boss mới có skill đặc biệt riêng + tấn công vật lý
        for (String id : List.of("abyssal_kraken", "thunder_eel_king", "frost_leviathan", "magma_shark_titan", "sea_guardian_sovereign")) {
            assertTrue(fishes.contains("species." + id), "Missing new boss species: " + id);
            assertNotNull(fishes.getString("species." + id + ".special-ability"), "Missing special-ability for " + id);
            assertTrue(fishes.getBoolean("species." + id + ".aggressive"), "New boss must be aggressive: " + id);
        }

        // 5. Đội Quân Người Canh Giữ Biển Khơi (Drowned 100% sét + Evoker + Skeleton full giáp Power 8)
        assertEquals(8, SeaGuardianRaidManager.resolveBowPowerLevel(cfg.getInt("sea-guardian-raid.skeleton-bow-power", 8)));
        assertTrue(SeaGuardianRaidManager.shouldStrikeLightningOnTridentHit(true));
        assertFalse(SeaGuardianRaidManager.shouldStrikeLightningOnTridentHit(false));
        String raidSrc = java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/java/vn/soramc/soracauca/manager/SeaGuardianRaidManager.java"));
        assertTrue(raidSrc.contains("Enchantment.POWER"), "Skeleton horseman must use Power VIII bow");
        assertTrue(raidSrc.contains("strikeLightningEffect"), "Drowned trident must strike lightning 100%");
        assertTrue(raidSrc.contains("Evoker.class"), "Sea Guardian raid must spawn Evoker");
        assertTrue(raidSrc.contains("SkeletonHorse.class"), "Sea Guardian raid must spawn SkeletonHorse");
        assertFalse(raidSrc.contains("playerPointsHook"), "SeaGuardianRaidManager must NEVER award Coin");
        assertTrue(cfg.getBoolean("sea-guardian-raid.reward-rod-enabled"));
        List<String> raidRodPool = cfg.getStringList("sea-guardian-raid.reward-rod-pool");
        assertFalse(raidRodPool.isEmpty(), "Sea Guardian raid reward rod pool must not be empty");
        for (String rid : raidRodPool) {
            assertTrue(rods.contains("rods." + rid), "Raid reward rod missing in rods.yml: " + rid);
        }
        assertEquals(raidRodPool.get(0), SeaGuardianRaidManager.rollRaidRewardRodId(raidRodPool, 0.0));
        assertEquals(raidRodPool.get(raidRodPool.size() - 1), SeaGuardianRaidManager.rollRaidRewardRodId(raidRodPool, 0.99));

        // 6. 3 Cần câu mới Bậc 19, 20, 21
        assertEquals(19, rods.getInt("rods.storm_sovereign.tier"));
        assertEquals(20, rods.getInt("rods.kraken_emperor.tier"));
        assertEquals(21, rods.getInt("rods.sea_guardian_relic.tier"));
        assertNotNull(CraftUpgradeGuiManager.Craft4x4RodRecipe.fromRodId("storm_sovereign"));
        assertNotNull(CraftUpgradeGuiManager.Craft4x4RodRecipe.fromRodId("kraken_emperor"));
        assertNotNull(CraftUpgradeGuiManager.Craft4x4RodRecipe.fromRodId("sea_guardian_relic"));
    }
}
