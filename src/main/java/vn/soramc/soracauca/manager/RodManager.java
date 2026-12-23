package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Tag;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.SmithingTransformRecipe;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.RodTier;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class RodManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final Map<String, RodTier> rods = new LinkedHashMap<>();
    private final List<NamespacedKey> registeredRecipes = new ArrayList<>();
    private BukkitTask holdEffectTask;

    public RodManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        loadRods();
    }

    public void reload() {
        unregisterRecipes();
        rods.clear();
        loadRods();
    }

    private void unregisterRecipes() {
        for (NamespacedKey key : registeredRecipes) {
            Bukkit.removeRecipe(key);
        }
        registeredRecipes.clear();
    }

    private void loadRods() {
        ConfigurationSection section = config.rods().getConfigurationSection("rods");
        if (section == null) return;

        for (String id : section.getKeys(false)) {
            ConfigurationSection s = section.getConfigurationSection(id);
            if (s == null) continue;

            Map<Character, String> ing = new HashMap<>();
            ConfigurationSection ingSec = s.getConfigurationSection("ingredients");
            if (ingSec != null) {
                for (String k : ingSec.getKeys(false)) {
                    if (!k.isEmpty()) {
                        ing.put(k.charAt(0), ingSec.getString(k, "AIR"));
                    }
                }
            }

            Map<String, Integer> builtinEnch = new LinkedHashMap<>();
            ConfigurationSection enchSec = s.getConfigurationSection("builtin-enchants");
            if (enchSec != null) {
                for (String ek : enchSec.getKeys(false)) {
                    int lvl = enchSec.getInt(ek, 0);
                    if (lvl > 0) {
                        builtinEnch.put(ek.toLowerCase(Locale.ROOT), lvl);
                    }
                }
            }

            RodTier rod = new RodTier(
                    id.toLowerCase(Locale.ROOT),
                    s.getString("display-name", id),
                    s.getInt("tier", 1),
                    Math.max(10, s.getInt("max-damage", 64)),
                    s.getDouble("max-safe-weight-kg", 50.0),
                    s.getDouble("pull-power", 1.0),
                    s.getDouble("tension-resist", 1.0),
                    s.getDouble("giant-chance", 0.05),
                    s.getDouble("bite-speed-bonus", 0.0),
                    s.getBoolean("can-fish-lava", false),
                    s.getBoolean("can-fish-void", false),
                    s.getBoolean("can-use-skills", false),
                    s.getBoolean("can-catch-nether-star", false),
                    s.getString("item-model", "rod_" + id.toLowerCase(Locale.ROOT)),
                    s.getStringList("hold-effects"),
                    s.getString("recipe-type", "SHAPED"),
                    s.getStringList("shape"),
                    ing,
                    s.getString("base-rod", ""),
                    s.getString("addition", "NETHERITE_INGOT"),
                    s.getString("template", "NETHERITE_UPGRADE_SMITHING_TEMPLATE"),
                    Collections.unmodifiableMap(builtinEnch)
            );
            rods.put(rod.id(), rod);
        }
        registerRecipes();
    }

    public void discoverAllFor(Player player) {
        for (NamespacedKey key : registeredRecipes) {
            player.discoverRecipe(key);
        }
    }

    public int registeredRecipeCount() {
        return registeredRecipes.size();
    }

    public Material resolveMaterialPublic(String raw) {
        return resolveMaterial(raw);
    }

    private Material resolveMaterial(String raw) {
        if (raw == null) return null;
        Material mat = Material.matchMaterial(raw);
        if (mat != null) return mat;
        // Fallback tương thích 1.21.4 <-> 1.21.9–26.2 (CHAIN đổi tên thành IRON_CHAIN)
        if ("CHAIN".equalsIgnoreCase(raw)) {
            return Material.matchMaterial("IRON_CHAIN");
        }
        if ("IRON_CHAIN".equalsIgnoreCase(raw)) {
            return Material.matchMaterial("CHAIN");
        }
        return null;
    }

    private void registerRecipes() {
        for (RodTier rod : rods.values()) {
            NamespacedKey recipeKey = new NamespacedKey(plugin, "recipe_rod_" + rod.id());
            if ("SMITHING".equalsIgnoreCase(rod.recipeType())) {
                RodTier base = rods.get(rod.baseRodId());
                Material addMat = resolveMaterial(rod.smithingAddition());
                Material tplMat = resolveMaterial(rod.smithingTemplate());
                if (base == null || addMat == null || tplMat == null) {
                    plugin.getLogger().warning("Bỏ qua công thức Smithing cho cần " + rod.id() + " do thiếu nguyên liệu.");
                    continue;
                }

                // copyDataComponents = false để không bị đè ngược rod_id/MAX_DAMAGE từ Cần Kim Cương
                SmithingTransformRecipe recipe = new SmithingTransformRecipe(
                        recipeKey,
                        createRodItem(rod),
                        new RecipeChoice.MaterialChoice(tplMat),
                        new RecipeChoice.MaterialChoice(Material.FISHING_ROD),
                        new RecipeChoice.MaterialChoice(addMat),
                        false
                );
                Bukkit.addRecipe(recipe);
                registeredRecipes.add(recipeKey);
            } else if ("SHAPED".equalsIgnoreCase(rod.recipeType()) && rod.shape().size() == 3) {
                try {
                    ShapedRecipe shaped = new ShapedRecipe(recipeKey, createRodItem(rod));
                    shaped.shape(rod.shape().get(0), rod.shape().get(1), rod.shape().get(2));
                    String joinedShape = String.join("", rod.shape());
                    boolean valid = true;
                    for (Map.Entry<Character, String> entry : rod.ingredients().entrySet()) {
                        if (joinedShape.indexOf(entry.getKey()) < 0) continue;
                        String val = entry.getValue();
                        if (val.startsWith("ROD:")) {
                            shaped.setIngredient(entry.getKey(), Material.FISHING_ROD);
                        } else if (val.startsWith("MAT:")) {
                            var dm = BaitAndDropManager.DropMaterial.fromId(val.substring(4));
                            if (dm == null) {
                                plugin.getLogger().warning("Không tìm thấy nguyên liệu boss '" + val + "' cho cần " + rod.id());
                                valid = false;
                                break;
                            }
                            shaped.setIngredient(entry.getKey(), dm.material());
                        } else if ("TAG:PLANKS".equalsIgnoreCase(val)) {
                            shaped.setIngredient(entry.getKey(), new RecipeChoice.MaterialChoice(Tag.PLANKS));
                        } else if ("TAG:SHULKER_BOXES".equalsIgnoreCase(val)) {
                            shaped.setIngredient(entry.getKey(), new RecipeChoice.MaterialChoice(Tag.SHULKER_BOXES));
                        } else {
                            Material mat = resolveMaterial(val);
                            if (mat == null) {
                                plugin.getLogger().warning("Không tìm thấy vật liệu '" + val + "' cho công thức cần " + rod.id());
                                valid = false;
                                break;
                            }
                            shaped.setIngredient(entry.getKey(), mat);
                        }
                    }
                    if (valid) {
                        Bukkit.addRecipe(shaped);
                        registeredRecipes.add(recipeKey);
                    }
                } catch (IllegalArgumentException ex) {
                    plugin.getLogger().warning("Lỗi đăng ký công thức cần " + rod.id() + ": " + ex.getMessage());
                }
            }
        }
    }

    public ItemStack createRodItem(RodTier rod) {
        ItemStack item = new ItemStack(Material.FISHING_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta instanceof Damageable dmg) {
            dmg.setMaxDamage(rod.maxDamage());
            dmg.setDamage(0);
        }
        if (config.isResourcePackEnabled()) {
            meta.setItemModel(new NamespacedKey(config.resourcePackNamespace(), rod.itemModel()));
        }
        meta.displayName(MM.deserialize(rod.displayName()).decoration(TextDecoration.ITALIC, false));

        String safeText = rod.maxSafeWeightKg() >= 999999.0
                ? "<gradient:#FFD54F:#FF8F00><bold>Vô Hạn</bold></gradient>"
                : String.format("<#4DD0E1>%.0f kg", rod.maxSafeWeightKg());

        List<Component> lore = new ArrayList<>();
        lore.add(MM.deserialize("<#78909C>▪ <gray>Bậc <#FFD54F><bold>Cấp " + rod.tier() + "</bold>  <dark_gray>│  <gray>Độ bền <#ECEFF1>" + rod.maxDamage())
                .decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize(String.format("<#78909C>▪ <gray>Tải trọng %s  <dark_gray>│  <gray>Cá lớn <#FFD54F>%.0f%%",
                safeText, rod.giantChance() * 100.0)).decoration(TextDecoration.ITALIC, false));
        lore.add(MM.deserialize(String.format("<#78909C>▪ <gray>Lực kéo <#69F0AE>%.1fx  <dark_gray>│  <gray>Kháng căng <#80DEEA>%.2fx",
                rod.pullPower(), rod.tensionResist())).decoration(TextDecoration.ITALIC, false));

        if (rod.holdEffects() != null && !rod.holdEffects().isEmpty()) {
            lore.add(MM.deserialize("<#81C784>✦ <gray>Nội tại: <#C8E6C9>" + formatEffectsLabel(rod.holdEffects()))
                    .decoration(TextDecoration.ITALIC, false));
        }

        List<String> perks = new ArrayList<>();
        if (rod.canUseSkills()) perks.add("<#4FC3F7>⚡ Điếu Pháp (Độc Quyền 4×4)");
        if (rod.tier() >= 9) {
            int extraLen = (int) Math.round(10.0 + (rod.tier() - 9) * 2.5);
            int antiSnapPct = (int) Math.round((1.0 - FishingSessionManager.computeTierSnapMitigation(rod.tier())) * 100.0);
            perks.add("<#A7F3D0>〰 Dây +" + extraLen + "m • Khó đứt +" + antiSnapPct + "%");
        }
        if (rod.canCatchNetherStar()) perks.add("<#FFD54F>★ Sao Nether");
        if (rod.canFishLava()) perks.add("<#FF7043>🔥 Câu Lava");
        if (rod.canFishVoid()) perks.add("<#C084FC>🌌 Câu The Void");
        if (!perks.isEmpty()) {
            lore.add(MM.deserialize(String.join("  <dark_gray>•  ", perks)).decoration(TextDecoration.ITALIC, false));
        }

        if (rod.builtinEnchants() != null && !rod.builtinEnchants().isEmpty()) {
            for (Map.Entry<String, Integer> e : rod.builtinEnchants().entrySet()) {
                Enchantment ench = resolveBuiltinEnchant(e.getKey());
                if (ench != null && e.getValue() > 0) {
                    meta.addEnchant(ench, e.getValue(), true);
                }
            }
            lore.add(MM.deserialize("<#FACC15>★ <gray>Enchant sẵn: <#FDE047>" + formatBuiltinEnchantsLabel(rod.builtinEnchants()))
                    .decoration(TextDecoration.ITALIC, false));
        }

        lore.add(MM.deserialize("<#607D8B>✧ Hỗ trợ Enchant • /ca skill • /ca recipe")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        meta.getPersistentDataContainer().set(keys.rodId, PersistentDataType.STRING, rod.id());
        meta.getPersistentDataContainer().set(keys.rodUid, PersistentDataType.STRING, UUID.randomUUID().toString());
        item.setItemMeta(meta);
        return item;
    }

    public String getRodUid(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(keys.rodUid, PersistentDataType.STRING);
    }

    public String ensureRodUid(ItemStack item) {
        if (item == null || item.getType() != Material.FISHING_ROD || !item.hasItemMeta()) return null;
        ItemMeta meta = item.getItemMeta();
        String uid = meta.getPersistentDataContainer().get(keys.rodUid, PersistentDataType.STRING);
        if (uid == null || uid.isBlank()) {
            uid = UUID.randomUUID().toString();
            meta.getPersistentDataContainer().set(keys.rodUid, PersistentDataType.STRING, uid);
            item.setItemMeta(meta);
        }
        return uid;
    }

    public ItemStack findRodByUid(Player player, String uid) {
        if (uid == null || player == null) return null;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == Material.FISHING_ROD && item.hasItemMeta()) {
                String found = item.getItemMeta().getPersistentDataContainer().get(keys.rodUid, PersistentDataType.STRING);
                if (uid.equals(found)) {
                    return item;
                }
            }
        }
        return null;
    }

    public RodTier getRodTier(ItemStack item) {
        if (item == null || item.getType() != Material.FISHING_ROD || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(keys.rodId, PersistentDataType.STRING);
        return id != null ? rods.get(id) : null;
    }

    /**
     * Pure helper (unit-testable): chi phí sửa cần hỏng tính bằng tiền Vault ($) tăng dần từ bậc 1 (250,000$) tới bậc 18 (1,000,000$) — KHÔNG dùng Coin.
     */
    public static double computeRepairCost(int tier, double minCost, double maxCost) {
        double safeMin = Math.max(10_000.0, minCost);
        double safeMax = Math.max(safeMin, maxCost);
        if (tier > 18) {
            int extra = Math.min(21, tier) - 18;
            return Math.round((safeMax + extra * 150_000.0) / 1_000.0) * 1_000.0;
        }
        int clampedTier = Math.max(1, Math.min(18, tier));
        double ratio = (clampedTier - 1) / 17.0;
        double raw = safeMin + (safeMax - safeMin) * ratio;
        return Math.round(raw / 1_000.0) * 1_000.0;
    }

    /**
     * v5.7.0: Kiểm tra cần câu có chế tạo từ item custom của plugin (MAT:... / CRAFT4X4 / bậc >= 12) hay không.
     * Các cần này KHÔNG BAO GIỜ bị xóa mất khi hết độ bền, chỉ chuyển sang trạng thái [HỎNG] để sửa bằng /ca suacan + nguyên liệu Boss.
     */
    public static boolean isCustomMaterialRod(RodTier rod) {
        if (rod == null) return false;
        if ("CRAFT4X4".equalsIgnoreCase(rod.recipeType())) return true;
        if (rod.tier() >= 12) return true;
        if (rod.smithingAddition() != null && rod.smithingAddition().toUpperCase(Locale.ROOT).startsWith("MAT:")) return true;
        if (rod.ingredients() != null) {
            for (String v : rod.ingredients().values()) {
                if (v != null && v.toUpperCase(Locale.ROOT).startsWith("MAT:")) return true;
            }
        }
        return false;
    }

    public static BaitAndDropManager.DropMaterial getRepairBossMaterial(RodTier rod) {
        if (!isCustomMaterialRod(rod)) return null;
        int t = rod.tier();
        if (t >= 19) return BaitAndDropManager.DropMaterial.VOID_CRYSTAL;
        if (t >= 16) return BaitAndDropManager.DropMaterial.INFERNAL_CORE;
        if (t >= 14) return BaitAndDropManager.DropMaterial.OCEAN_PEARL;
        if (t >= 12) return BaitAndDropManager.DropMaterial.ANCIENT_FIN;
        return BaitAndDropManager.DropMaterial.BOSS_FANG;
    }

    public static int getRepairBossMaterialAmount(RodTier rod) {
        if (!isCustomMaterialRod(rod)) return 0;
        int t = rod.tier();
        if (t >= 19) return 3;
        if (t >= 14) return 2;
        return 1;
    }

    public boolean isBrokenRod(ItemStack item) {
        if (item == null || item.getType() != Material.FISHING_ROD || !item.hasItemMeta()) return false;
        Byte flag = item.getItemMeta().getPersistentDataContainer().get(keys.rodBroken, PersistentDataType.BYTE);
        return flag != null && flag == (byte) 1;
    }

    public boolean markRodBroken(ItemStack item) {
        if (item == null || item.getType() != Material.FISHING_ROD || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        if (pdc.getOrDefault(keys.rodBroken, PersistentDataType.BYTE, (byte) 0) == (byte) 1) {
            return true;
        }
        pdc.set(keys.rodBroken, PersistentDataType.BYTE, (byte) 1);
        if (meta instanceof Damageable dmg) {
            int maxD = dmg.hasMaxDamage() ? dmg.getMaxDamage() : item.getType().getMaxDurability();
            if (maxD > 1) {
                dmg.setDamage(maxD - 1);
            }
        }
        Component curName = meta.displayName();
        String plain = curName != null ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(curName) : "";
        if (!plain.contains("[HỎNG]")) {
            Component prefix = MM.deserialize("<dark_red><bold>[HỎNG] </bold>").decoration(TextDecoration.ITALIC, false);
            meta.displayName(curName != null ? prefix.append(curName) : prefix);
        }
        List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.add(MM.deserialize("<red>✖ Cần đã bị hỏng! Gõ <yellow>/ca suacan <red>để sửa (giữ nguyên Enchant & Cường Hóa).")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        item.setItemMeta(meta);
        return true;
    }

    public boolean repairBrokenRod(ItemStack item) {
        if (!isBrokenRod(item)) return false;
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return false;
        meta.getPersistentDataContainer().remove(keys.rodBroken);
        if (meta instanceof Damageable dmg) {
            dmg.setDamage(0);
        }
        RodTier rod = getRodTier(item);
        if (rod != null) {
            int upgLvl = meta.getPersistentDataContainer().getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
            String suffix = upgLvl > 0 ? " <gold><bold>+" + upgLvl + "</bold>" : "";
            meta.displayName(MM.deserialize(rod.displayName() + suffix).decoration(TextDecoration.ITALIC, false));
        }
        if (meta.lore() != null) {
            List<Component> cleaned = new ArrayList<>();
            for (Component line : meta.lore()) {
                String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(line);
                if (!plain.contains("/ca suacan")) {
                    cleaned.add(line);
                }
            }
            meta.lore(cleaned);
        }
        item.setItemMeta(meta);
        return true;
    }

    public RodTier getById(String id) {
        return id == null ? null : rods.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<RodTier> allRods() {
        return Collections.unmodifiableCollection(rods.values());
    }

    public int applyCatchDurabilityLoss(Player player, ItemStack rodItem, double weightKg, boolean failed) {
        int masteryLv = getMasteryLevel(rodItem);
        if (!failed && masteryLv > 0 && ThreadLocalRandom.current().nextDouble() < computeMasteryDurabilitySaveChance(masteryLv)) {
            return 0;
        }
        if (rodItem == null || rodItem.getType() != Material.FISHING_ROD) return 0;
        ItemMeta meta = rodItem.getItemMeta();
        if (!(meta instanceof Damageable dmg) || meta.isUnbreakable() || !dmg.hasMaxDamage()) return 0;
        int maxDamage = dmg.getMaxDamage();
        if (maxDamage <= 0) return 0;

        int rawCost;
        if (weightKg < 20.0) {
            rawCost = 2;
        } else if (weightKg < 200.0) {
            rawCost = 10 + (int) Math.round(weightKg / 18.0);
        } else if (weightKg < 1500.0) {
            rawCost = 35 + (int) Math.round((weightKg - 200.0) / 28.0);
        } else if (weightKg < 10000.0) {
            rawCost = 85 + (int) Math.round((weightKg - 1500.0) / 85.0);
        } else {
            rawCost = 180 + (int) Math.min(170, Math.round((weightKg - 10000.0) / 180.0));
        }

        if (failed) {
            rawCost = Math.max(2, (int) Math.round(rawCost * 0.40));
        }

        int upgDur = meta.getPersistentDataContainer().getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        if (upgDur > 0) {
            rawCost = Math.max(1, (int) Math.round(rawCost * Math.max(0.40, 1.0 - upgDur * 0.06)));
        }

        int unbreaking = rodItem.getEnchantmentLevel(Enchantment.UNBREAKING);
        int finalLoss = 0;
        for (int i = 0; i < rawCost; i++) {
            if (unbreaking <= 0 || ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) {
                finalLoss++;
            }
        }
        if (finalLoss <= 0) return 0;

        int currentDamage = dmg.hasDamage() ? dmg.getDamage() : 0;
        int nextDamage = currentDamage + finalLoss;
        if (nextDamage >= maxDamage) {
            RodTier rt = getRodTier(rodItem);
            if (isCustomMaterialRod(rt)) {
                dmg.setDamage(Math.max(1, maxDamage - 1));
                rodItem.setItemMeta(meta);
                markRodBroken(rodItem);
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 1.0f, 0.9f);
                var reqMat = getRepairBossMaterial(rt);
                int reqAmt = getRepairBossMaterialAmount(rt);
                String matInfo = reqMat != null ? " + <aqua>" + reqAmt + "x " + reqMat.displayName() : "";
                player.sendMessage(MM.deserialize(config.prefix()
                        + "<dark_red><bold>⚠ CẦN ĐÃ HỎNG!</bold> <red>Cần câu vật phẩm đặc biệt không bị mất! Gõ <yellow>/ca suacan <red>(cần tiền" + matInfo + "<red>) để sửa."));
            } else {
                rodItem.setAmount(0);
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 1.0f, 0.9f);
                player.sendMessage(MM.deserialize(config.prefix() + "<red>Cần câu của bạn đã gãy vỡ vì sức kéo quá lớn!"));
            }
        } else {
            dmg.setDamage(nextDamage);
            rodItem.setItemMeta(meta);
        }
        return finalLoss;
    }


    /**
     * Cá khủng/thủy quái tấn công trúng sẽ gặm/giật làm hỏng độ bền cần câu mạnh hơn.
     * Trả về true nếu cần câu bị gãy vỡ ngay trong trận.
     */
    public boolean applyFishAttackRodDamage(Player player, ItemStack rodItem, double fractionOfMax) {
        if (rodItem == null || rodItem.getType() != Material.FISHING_ROD || fractionOfMax <= 0.0) return false;
        if (player.getGameMode() == org.bukkit.GameMode.CREATIVE || player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return false;
        ItemMeta meta = rodItem.getItemMeta();
        if (!(meta instanceof Damageable dmg) || meta.isUnbreakable()) return false;
        int maxDamage = dmg.hasMaxDamage() ? dmg.getMaxDamage() : rodItem.getType().getMaxDurability();
        if (maxDamage <= 0) return false;

        int rawLoss = Math.max(4, (int) Math.round(maxDamage * Math.min(0.40, fractionOfMax)));
        int upgDur = meta.getPersistentDataContainer().getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        if (upgDur > 0) {
            rawLoss = Math.max(1, (int) Math.round(rawLoss * Math.max(0.40, 1.0 - upgDur * 0.06)));
        }
        int unbreaking = rodItem.getEnchantmentLevel(Enchantment.UNBREAKING);
        int finalLoss = 0;
        for (int i = 0; i < rawLoss; i++) {
            if (unbreaking <= 0 || ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) {
                finalLoss++;
            }
        }
        if (finalLoss <= 0) return false;

        int cur = dmg.hasDamage() ? dmg.getDamage() : 0;
        int next = cur + finalLoss;
        if (next >= maxDamage) {
            RodTier rt = getRodTier(rodItem);
            if (isCustomMaterialRod(rt)) {
                dmg.setDamage(Math.max(1, maxDamage - 1));
                rodItem.setItemMeta(meta);
                markRodBroken(rodItem);
                player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 0.9f, 0.75f);
                var reqMat = getRepairBossMaterial(rt);
                int reqAmt = getRepairBossMaterialAmount(rt);
                String matInfo = reqMat != null ? " + <aqua>" + reqAmt + "x " + reqMat.displayName() : "";
                player.sendMessage(MM.deserialize(config.prefix()
                        + "<dark_red><bold>💥 CẦN ĐÃ HỎNG!</bold> <red>Thủy quái đã làm hỏng cần nhưng vật phẩm đặc biệt không bị mất! Dùng <yellow>/ca suacan <red>(tiền" + matInfo + "<red>) để sửa."));
                return true;
            }
            rodItem.setAmount(0);
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_ITEM_BREAK, 0.9f, 0.75f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<dark_red><bold>💥 GÃY CẦN!</bold> <red>Thủy quái đã làm hỏng gãy hoàn toàn cần câu của bạn!"));
            return true;
        }
        dmg.setDamage(next);
        rodItem.setItemMeta(meta);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<gold>⚠ Cần câu bị cá làm hư hại mạnh! <gray>(-" + finalLoss + " độ bền)"));
        return false;
    }

    public void startHoldEffectTask() {
        shutdown();
        this.holdEffectTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickHoldEffects, 40L, 40L);
    }

    public void shutdown() {
        if (holdEffectTask != null) {
            holdEffectTask.cancel();
            holdEffectTask = null;
        }
    }

    private void tickHoldEffects() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            // Chỉ kích hoạt nội tại khi cầm cần ở tay chính (chống exploit cầm tay phụ đi PvP lấy Strength II)
            ItemStack mainHand = player.getInventory().getItemInMainHand();
            if (isBrokenRod(mainHand)) continue;
            RodTier rod = getRodTier(mainHand);
            if (rod == null || rod.holdEffects() == null || rod.holdEffects().isEmpty()) continue;
            for (String spec : rod.holdEffects()) {
                String[] parts = spec.split(":");
                NamespacedKey key = NamespacedKey.fromString("minecraft:" + parts[0].trim().toLowerCase(Locale.ROOT));
                if (key == null) continue;
                PotionEffectType type = Registry.MOB_EFFECT.get(key);
                if (type == null) continue;
                int amp = 0;
                if (parts.length >= 2) {
                    try { amp = Math.max(0, Integer.parseInt(parts[1].trim())); } catch (NumberFormatException ignored) {}
                }
                player.addPotionEffect(new PotionEffect(type, 70, amp, true, false, true));
            }
        }
    }

    private static Enchantment resolveBuiltinEnchant(String key) {
        if (key == null) return null;
        return switch (key.toLowerCase(Locale.ROOT)) {
            case "lure" -> Enchantment.LURE;
            case "unbreaking" -> Enchantment.UNBREAKING;
            case "luck_of_the_sea" -> Enchantment.LUCK_OF_THE_SEA;
            case "mending" -> Enchantment.MENDING;
            case "vanishing_curse" -> Enchantment.VANISHING_CURSE;
            default -> io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.ENCHANTMENT)
                    .get(NamespacedKey.minecraft(key.toLowerCase(Locale.ROOT)));
        };
    }

    public static String formatBuiltinEnchantsLabel(Map<String, Integer> enchants) {
        if (enchants == null || enchants.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : enchants.entrySet()) {
            String name = switch (e.getKey().toLowerCase(Locale.ROOT)) {
                case "lure" -> "Lure";
                case "unbreaking" -> "Unbreaking";
                case "luck_of_the_sea" -> "May Mắn Biển";
                case "mending" -> "Mending";
                default -> e.getKey();
            };
            String roman = switch (e.getValue()) {
                case 1 -> "I";
                case 2 -> "II";
                case 3 -> "III";
                case 4 -> "IV";
                case 5 -> "V";
                default -> String.valueOf(e.getValue());
            };
            parts.add(e.getKey().equalsIgnoreCase("mending") ? name : name + " " + roman);
        }
        return String.join(" • ", parts);
    }

    public static String formatEffectsLabel(List<String> effects) {
        List<String> labels = new ArrayList<>();
        for (String spec : effects) {
            String[] parts = spec.split(":");
            String key = parts[0].trim().toUpperCase(Locale.ROOT);
            int lvl = 1;
            if (parts.length >= 2) {
                try { lvl = Integer.parseInt(parts[1].trim()) + 1; } catch (NumberFormatException ignored) {}
            }
            String vn = switch (key) {
                case "SPEED" -> "Tốc Độ";
                case "HASTE" -> "Đào Nhanh";
                case "RESISTANCE" -> "Kháng Cự";
                case "LUCK" -> "May Mắn";
                case "STRENGTH" -> "Sức Mạnh";
                case "DOLPHINS_GRACE" -> "Ân Huệ Cá Heo";
                case "FIRE_RESISTANCE" -> "Kháng Lửa";
                case "WATER_BREATHING" -> "Thở Dưới Nước";
                case "NIGHT_VISION" -> "Nhìn Trong Đêm";
                case "HERO_OF_THE_VILLAGE" -> "Anh Hùng Làng";
                case "REGENERATION" -> "Hồi Phục";
                case "CONDUIT_POWER" -> "Sức Mạnh Ống Dẫn";
                case "SLOW_FALLING" -> "Rơi Chậm";
                case "ABSORPTION" -> "Hấp Thụ";
                case "LEVITATION" -> "Bay Lơ Lửng";
                default -> key;
            };
            labels.add(vn + " " + lvl);
        }
        return String.join(", ", labels);
    }

    // ==================== v5.6.0: ĐỘ THÀNH THẠO CẦN CÂU (ROD MASTERY) ====================
    public static final int MAX_MASTERY_LEVEL = 20;

    public static int computeMasteryRequiredXp(int currentLevel) {
        return Math.max(100, (Math.max(0, currentLevel) + 1) * 100);
    }

    public static double computeMasterySpeedBonus(int level) {
        int lv = Math.max(0, Math.min(MAX_MASTERY_LEVEL, level));
        return Math.round(lv * 0.012 * 1000.0) / 1000.0; // tối đa +24%
    }

    public static double computeMasteryDurabilitySaveChance(int level) {
        int lv = Math.max(0, Math.min(MAX_MASTERY_LEVEL, level));
        return Math.round(lv * 0.015 * 1000.0) / 1000.0; // tối đa 30%
    }

    public int getMasteryLevel(ItemStack rodItem) {
        if (rodItem == null || !rodItem.hasItemMeta()) return 0;
        return Math.max(0, Math.min(MAX_MASTERY_LEVEL,
                rodItem.getItemMeta().getPersistentDataContainer().getOrDefault(keys.rodMasteryLevel, PersistentDataType.INTEGER, 0)));
    }

    public int getMasteryXp(ItemStack rodItem) {
        if (rodItem == null || !rodItem.hasItemMeta()) return 0;
        return Math.max(0, rodItem.getItemMeta().getPersistentDataContainer().getOrDefault(keys.rodMasteryXp, PersistentDataType.INTEGER, 0));
    }

    public int addMasteryXp(Player player, ItemStack rodItem, int xpGain) {
        if (rodItem == null || !rodItem.hasItemMeta() || xpGain <= 0) return 0;
        if (getRodTier(rodItem) == null) return 0;
        ensureRodUid(rodItem);
        ItemMeta meta = rodItem.getItemMeta();
        var pdc = meta.getPersistentDataContainer();
        int lv = Math.max(0, Math.min(MAX_MASTERY_LEVEL, pdc.getOrDefault(keys.rodMasteryLevel, PersistentDataType.INTEGER, 0)));
        long xpLong = (long) Math.max(0, pdc.getOrDefault(keys.rodMasteryXp, PersistentDataType.INTEGER, 0)) + xpGain;
        int xp = (int) Math.min(Integer.MAX_VALUE / 2, xpLong);
        boolean leveledUp = false;
        while (lv < MAX_MASTERY_LEVEL) {
            int req = computeMasteryRequiredXp(lv);
            if (xp < req) break;
            xp -= req;
            lv++;
            leveledUp = true;
        }
        pdc.set(keys.rodMasteryLevel, PersistentDataType.INTEGER, lv);
        pdc.set(keys.rodMasteryXp, PersistentDataType.INTEGER, xp);

        // Cập nhật dòng lore Thành Thạo sạch sẽ
        List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.removeIf(c -> FishManager.plainTextOnly(MM.serialize(c)).contains("Thành Thạo:"));
        int speedPct = (int) Math.round(computeMasterySpeedBonus(lv) * 100.0);
        int savePct = (int) Math.round(computeMasteryDurabilitySaveChance(lv) * 100.0);
        String nextLabel = lv >= MAX_MASTERY_LEVEL ? "MAX" : (xp + "/" + computeMasteryRequiredXp(lv) + " XP");
        lore.add(MM.deserialize("<aqua>✦ Thành Thạo: <gold>Lv." + lv + " <gray>(" + nextLabel
                + " • +" + speedPct + "% tốc độ • " + savePct + "% giữ bền)").decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        rodItem.setItemMeta(meta);

        if (leveledUp && player != null && player.isOnline()) {
            player.playSound(player.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.85f, 1.35f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<gold><bold>⭐ THĂNG CẤP THÀNH THẠO CẦN CÂU!</bold> <yellow>Đạt <aqua>Lv." + lv
                    + " <gray>(+" + speedPct + "% tốc độ kéo, " + savePct + "% miễn hao độ bền)."));
        }
        return lv;
    }

    public void playMasteryCastEffect(Player player, ItemStack rodItem) {
        if (player == null || rodItem == null) return;
        int lv = getMasteryLevel(rodItem);
        if (lv < 5) return;
        org.bukkit.Location loc = player.getEyeLocation().add(player.getLocation().getDirection().multiply(1.1));
        if (lv >= 20) {
            loc.getWorld().spawnParticle(org.bukkit.Particle.TOTEM_OF_UNDYING, loc, 10, 0.3, 0.3, 0.3, 0.05);
            player.playSound(loc, org.bukkit.Sound.BLOCK_BEACON_ACTIVATE, 0.45f, 1.6f);
        } else if (lv >= 15) {
            loc.getWorld().spawnParticle(org.bukkit.Particle.SOUL_FIRE_FLAME, loc, 8, 0.25, 0.25, 0.25, 0.02);
            player.playSound(loc, org.bukkit.Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.6f, 1.4f);
        } else if (lv >= 10) {
            loc.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, loc, 6, 0.25, 0.25, 0.25, 0.02);
            player.playSound(loc, org.bukkit.Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.5f, 1.2f);
        } else {
            loc.getWorld().spawnParticle(org.bukkit.Particle.ENCHANT, loc, 8, 0.3, 0.3, 0.3, 0.1);
        }
    }

}
