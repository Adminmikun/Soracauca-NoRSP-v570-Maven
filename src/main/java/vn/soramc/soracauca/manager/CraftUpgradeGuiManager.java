package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.RodTier;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * GUI Chế Tạo Giáp Cá 4x4 (/ca craft) & GUI Nâng Cấp Cần/Giáp bằng PlayerPoints (/ca upgrade).
 * - Chế tạo Giáp Cá 4x4: bỏ đủ nguyên liệu Boss (PDC thật) + phôi Netherite vào lưới 16 ô -> nhận Giáp Cá random 4 màu (Xanh/Đỏ/Tím/Vàng).
 * - Nâng cấp Cần & Giáp (max 10 cấp):
 *   + Random thuộc tính: 2 Coin (PlayerPoints)
 *   + Chọn đúng thuộc tính mong muốn: 5 - 10 Coin (tăng dần theo cấp hiện tại, chỉnh được trong config.yml)
 */
public final class CraftUpgradeGuiManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    // 16 ô lưới 4x4 ở phía trái GUI 54 ô (cột 0..3, hàng 0..3)
    private static final int[] GRID_4X4 = {
            0, 1, 2, 3,
            9, 10, 11, 12,
            18, 19, 20, 21,
            27, 28, 29, 30
    };
    private static final Set<Integer> GRID_4X4_SET = Set.of(
            0, 1, 2, 3, 9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30
    );

    private static final int SLOT_CRAFT_BUTTON = 23;
    private static final int SLOT_CRAFT_BACK = 49;

    // GUI Nâng Cấp 45 ô
    private static final int SLOT_UPG_ITEM = 13;
    private static final int SLOT_UPG_RANDOM = 22;
    private static final int SLOT_UPG_STAT_A = 28; // Khó hỏng hơn (Durability)
    private static final int SLOT_UPG_STAT_B = 30; // Cần: Dễ câu | Giáp: Giảm sát thương
    private static final int SLOT_UPG_STAT_C = 32; // Cần: Dame to / Boss | Giáp: Hấp thụ & Hồi máu
    private static final int SLOT_UPG_STAT_D = 34; // Cần: Dẻo dai | Giáp: Kháng đẩy lùi
    private static final int SLOT_UPG_BACK = 40;

    private static Map<String, Integer> orderedReq(Object... kv) {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put((String) kv[i], (Integer) kv[i + 1]);
        }
        return Collections.unmodifiableMap(map);
    }

    public enum Craft4x4RodRecipe {
        ABYSSAL_LEVIATHAN("abyssal_leviathan", "<#38BDF8><bold>Cần Thâm Hải Thủy Đế (Bậc 16)",
                orderedReq("ROD:myriad_sovereign", 1, "MAT:ocean_pearl", 3, "MAT:ancient_fin", 3,
                        "MAT:boss_fang", 2, "HEART_OF_THE_SEA", 2, "NETHER_STAR", 1)),
        SOLAR_CATACLYSM("solar_cataclysm", "<#FB923C><bold>Cần Nhật Thực Hỏa Thần (Bậc 17)",
                orderedReq("ROD:abyssal_leviathan", 1, "MAT:infernal_core", 3, "MAT:boss_fang", 3,
                        "MAT:ocean_pearl", 2, "NETHERITE_BLOCK", 2, "NETHER_STAR", 2)),
        ETERNAL_GENESIS("eternal_genesis", "<#FACC15><bold>★ Cần Sáng Thế Vạn Ngư ★ (Bậc 18)",
                orderedReq("ROD:solar_cataclysm", 1, "MAT:ocean_pearl", 3, "MAT:infernal_core", 3,
                        "MAT:void_crystal", 3, "MAT:ancient_fin", 2, "MAT:boss_fang", 2, "NETHER_STAR", 1)),
        STORM_SOVEREIGN("storm_sovereign", "<#38BDF8><bold>Cần Lôi Đế Cuồng Phong (Bậc 19)",
                orderedReq("ROD:eternal_genesis", 1, "MAT:ocean_pearl", 4, "MAT:void_crystal", 3,
                        "MAT:ancient_fin", 3, "HEART_OF_THE_SEA", 2, "NETHER_STAR", 2)),
        KRAKEN_EMPEROR("kraken_emperor", "<#A855F7><bold>Cần Thâm Hải Bạch Tuộc Đế (Bậc 20)",
                orderedReq("ROD:storm_sovereign", 1, "MAT:ocean_pearl", 4, "MAT:boss_fang", 4,
                        "MAT:infernal_core", 3, "MAT:void_crystal", 3, "NETHER_STAR", 1)),
        SEA_GUARDIAN_RELIC("sea_guardian_relic", "<#FACC15><bold>★ Cần Thánh Vật Hải Thần ★ (Bậc 21)",
                orderedReq("ROD:kraken_emperor", 1, "MAT:ocean_pearl", 4, "MAT:infernal_core", 3,
                        "MAT:void_crystal", 4, "MAT:ancient_fin", 2, "MAT:boss_fang", 1, "NETHER_STAR", 1));

        private final String rodId;
        private final String displayName;
        private final Map<String, Integer> requirements;

        Craft4x4RodRecipe(String rodId, String displayName, Map<String, Integer> requirements) {
            this.rodId = rodId;
            this.displayName = displayName;
            this.requirements = requirements;
        }

        public String rodId() { return rodId; }
        public String displayName() { return displayName; }
        public Map<String, Integer> requirements() { return requirements; }

        public static Craft4x4RodRecipe fromRodId(String id) {
            if (id == null) return null;
            for (Craft4x4RodRecipe r : values()) {
                if (r.rodId.equalsIgnoreCase(id)) return r;
            }
            return null;
        }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final Map<UUID, Long> craftCooldowns = new java.util.concurrent.ConcurrentHashMap<>();

    public CraftUpgradeGuiManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
    }

    // ==================== 1. GUI CHẾ TẠO GIÁP CÁ 4x4 ====================

    public void openCraft4x4(Player player, boolean returnToSellGui) {
        Craft4x4Holder holder = new Craft4x4Holder(returnToSellGui);
        Inventory inv = Bukkit.createInventory(holder, 54, MM.deserialize("<#0284C7><bold>⚒ CHẾ TẠO 4×4 (GIÁP CÁ & CẦN 16–21)"));
        holder.inv = inv;

        ItemStack border = icon(Material.GRAY_STAINED_GLASS_PANE, "<dark_gray>▪", List.of());
        for (int i = 0; i < 54; i++) {
            if (!GRID_4X4_SET.contains(i)) {
                inv.setItem(i, border);
            }
        }

        inv.setItem(SLOT_CRAFT_BUTTON, icon(Material.ANVIL, "<green><bold>⚒ RÈN TRANG BỊ 4×4 (BÍ ẨN)", List.of(
                "<gray>Đặt đủ nguyên liệu vào lưới <aqua>4×4 bên trái<gray> rồi bấm!",
                "<yellow>▪ Giáp Cá (Ẩn cấp): <white>Chỉ biết Cấp, Hiệu ứng & Sức mạnh sau khi nhận vào túi!",
                "<gray>  • <#4ADE80>Xanh (1 eff) <gray>| <#F87171>Đỏ (2 eff) <gray>| <#C084FC>Tím (3 eff) <gray>| <#FACC15>Vàng (FULL 5/5)",
                "<aqua>▪ Cần Siêu Cấp (Bậc 16–21): <white>Giữ nguyên Enchant & Cường Hóa Coin từ cần cũ!"
        )));

        // 4 thẻ công thức Giáp Cá (cột 6) + 3 thẻ công thức Cần Siêu Cấp 4x4 (cột 7)
        inv.setItem(6, recipeCard(FishArmorManager.ArmorSlot.HELMET));
        inv.setItem(15, recipeCard(FishArmorManager.ArmorSlot.CHESTPLATE));
        inv.setItem(24, recipeCard(FishArmorManager.ArmorSlot.LEGGINGS));
        inv.setItem(33, recipeCard(FishArmorManager.ArmorSlot.BOOTS));

        inv.setItem(7, rodRecipeCard(Craft4x4RodRecipe.ABYSSAL_LEVIATHAN));
        inv.setItem(16, rodRecipeCard(Craft4x4RodRecipe.SOLAR_CATACLYSM));
        inv.setItem(25, rodRecipeCard(Craft4x4RodRecipe.ETERNAL_GENESIS));
        inv.setItem(8, rodRecipeCard(Craft4x4RodRecipe.STORM_SOVEREIGN));
        inv.setItem(17, rodRecipeCard(Craft4x4RodRecipe.KRAKEN_EMPEROR));
        inv.setItem(26, rodRecipeCard(Craft4x4RodRecipe.SEA_GUARDIAN_RELIC));

        inv.setItem(SLOT_CRAFT_BACK, icon(Material.ARROW,
                returnToSellGui ? "<yellow>◀ Quay lại Chợ Bán Cá (/banca)" : "<yellow>◀ Quay lại Menu chính (/ca)", List.of()));
        player.openInventory(inv);
    }

    private ItemStack recipeCard(FishArmorManager.ArmorSlot slot) {
        List<String> lore = new ArrayList<>();
        lore.add("<gray>Đặt vào lưới 4×4 bên trái:");
        for (Map.Entry<String, Integer> e : slot.recipeRequirements().entrySet()) {
            lore.add("<yellow>• " + e.getValue() + "x <white>" + formatReqName(e.getKey()));
        }
        lore.add("<dark_gray>(Bắt buộc nguyên liệu Boss rơi ra, không nhận đồ Vanilla)");
        return icon(slot.material(), "<aqua><bold>Công thức " + slot.displayName(), lore);
    }

    private ItemStack rodRecipeCard(Craft4x4RodRecipe recipe) {
        List<String> lore = new ArrayList<>();
        lore.add("<gray>Đặt vào lưới 4×4 bên trái:");
        for (Map.Entry<String, Integer> e : recipe.requirements().entrySet()) {
            lore.add("<yellow>• " + e.getValue() + "x <white>" + formatReqName(e.getKey()));
        }
        RodTier rt = plugin.rodManager().getById(recipe.rodId());
        if (rt != null && rt.builtinEnchants() != null && !rt.builtinEnchants().isEmpty()) {
            lore.add("<#FACC15>★ Enchant sẵn: <#FDE047>" + RodManager.formatBuiltinEnchantsLabel(rt.builtinEnchants()));
        }
        lore.add("<#4FC3F7>⚡ Độc quyền mở khóa kỹ năng Điếu Pháp (/ca skill)!");
        lore.add("<#69F0AE>✦ Kế thừa Enchant (lấy cấp cao hơn) & Cường Hóa Coin từ cần cũ!");
        lore.add("<dark_gray>(Độc quyền Bàn Chế 4×4 — Không chế được ở bàn 3×3)");
        return icon(Material.FISHING_ROD, "<gold><bold>Công thức " + recipe.displayName(), lore);
    }

    private String formatReqName(String key) {
        if (key.startsWith("MAT:")) {
            BaitAndDropManager.DropMaterial dm = BaitAndDropManager.DropMaterial.fromId(key.substring(4));
            return dm != null ? dm.plainName() : key;
        }
        if (key.startsWith("ROD:")) {
            RodTier rt = plugin.rodManager().getById(key.substring(4));
            return rt != null ? FishManager.plainTextOnly(rt.displayName()) : key;
        }
        return switch (key) {
            case "NETHERITE_HELMET" -> "Mũ Netherite";
            case "NETHERITE_CHESTPLATE" -> "Áo Netherite";
            case "NETHERITE_LEGGINGS" -> "Quần Netherite";
            case "NETHERITE_BOOTS" -> "Giày Netherite";
            case "HEART_OF_THE_SEA" -> "Trái Tim Biển Cả";
            case "NETHER_STAR" -> "Sao Nether";
            case "NETHERITE_BLOCK" -> "Khối Netherite";
            default -> key;
        };
    }

    private void tryCraftArmorFromGrid(Player player, Inventory inv) {
        long now = System.currentTimeMillis();
        Long prev = craftCooldowns.get(player.getUniqueId());
        if (prev != null && (now - prev) < 350L) return;
        craftCooldowns.put(player.getUniqueId(), now);

        // 1. Ưu tiên kiểm tra 3 công thức Cần Siêu Cấp 4x4 (Bậc 16-18) trước
        Craft4x4RodRecipe matchedRod = findMatchingRodRecipe(inv);
        if (matchedRod != null) {
            RodTier targetTier = plugin.rodManager().getById(matchedRod.rodId());
            if (targetTier == null) return;
            int chosenRodSlot = findBestMatchingRodSlot(inv, matchedRod.requirements());
            Map<org.bukkit.enchantments.Enchantment, Integer> inheritedEnchants = Map.of();
            int upgLvl = 0, upgDur = 0, upgB = 0, upgC = 0, upgD = 0;
            if (chosenRodSlot >= 0) {
                ItemStack srcRod = inv.getItem(chosenRodSlot);
                if (srcRod != null) {
                    if (!srcRod.getEnchantments().isEmpty()) {
                        inheritedEnchants = new LinkedHashMap<>(srcRod.getEnchantments());
                    }
                    if (srcRod.hasItemMeta()) {
                        PersistentDataContainer srcPdc = srcRod.getItemMeta().getPersistentDataContainer();
                        upgLvl = srcPdc.getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
                        upgDur = srcPdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
                        upgB = srcPdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
                        upgC = srcPdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
                        upgD = srcPdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);
                    }
                }
            }
            if (!consumeRequirementsFromGrid(inv, matchedRod.requirements(), chosenRodSlot)) {
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
                return;
            }
            ItemStack newRod = plugin.rodManager().createRodItem(targetTier);
            if (!inheritedEnchants.isEmpty()) {
                for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> e : inheritedEnchants.entrySet()) {
                    int existing = newRod.getEnchantmentLevel(e.getKey());
                    if (e.getValue() > existing) {
                        newRod.addUnsafeEnchantment(e.getKey(), e.getValue());
                    }
                }
            }
            if (upgLvl > 0 && newRod.hasItemMeta()) {
                ItemMeta newMeta = newRod.getItemMeta();
                PersistentDataContainer dstPdc = newMeta.getPersistentDataContainer();
                dstPdc.set(keys.upgradeLevel, PersistentDataType.INTEGER, upgLvl);
                dstPdc.set(keys.upgDurability, PersistentDataType.INTEGER, upgDur);
                dstPdc.set(keys.upgStatB, PersistentDataType.INTEGER, upgB);
                dstPdc.set(keys.upgStatC, PersistentDataType.INTEGER, upgC);
                dstPdc.set(keys.upgStatD, PersistentDataType.INTEGER, upgD);
                newRod.setItemMeta(newMeta);
                refreshUpgradedRodVisuals(newRod, targetTier);
            }
            Map<Integer, ItemStack> left = player.getInventory().addItem(newRod);
            left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
            player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 1.0f, 1.1f);
            player.playSound(player.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.15f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<gold><bold>⚒ RÈN THÀNH CÔNG CẦN SIÊU CẤP!</bold> <white>Bạn đã rèn ra "
                    + targetTier.displayName() + "<white>!"));
            if (matchedRod == Craft4x4RodRecipe.ETERNAL_GENESIS) {
                Bukkit.broadcast(MM.deserialize(config.prefix()
                        + "<#FACC15><bold>★ HUYỀN THOẠI RA ĐỜI! </bold><white>" + player.getName()
                        + " <gray>vừa rèn thành công " + targetTier.displayName() + " <gray>(Bậc 18 Tối Thượng)!"));
            }
            return;
        }

        // 2. Kiểm tra 4 công thức Giáp Cá — Ẩn hoàn toàn cấp & hiệu ứng, chỉ roll SAU khi trừ nguyên liệu và đưa thẳng vào túi đồ
        FishArmorManager.ArmorSlot matched = findMatchingArmorSlot(inv);
        if (matched == null) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<red>Chưa đủ nguyên liệu hợp lệ trong lưới 4×4! Hãy xem 7 thẻ công thức bên phải (bắt buộc đúng nguyên liệu Boss/Cần thật)."));
            return;
        }
        // Tiêu thụ nguyên liệu trước khi roll để không thể soi trước cấp độ hay chọn lại
        if (!consumeRequirementsFromGrid(inv, matched.recipeRequirements(), -1)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            return;
        }

        FishArmorManager.ArmorTier rolledTier = plugin.fishArmorManager().rollRandomTier();
        ItemStack armor = plugin.fishArmorManager().createFishArmor(matched, rolledTier);
        int powerPct = plugin.fishArmorManager().getArmorPowerPct(armor);

        Map<Integer, ItemStack> left = player.getInventory().addItem(armor);
        left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));

        player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.95f, 1.15f);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 1.25f);
        // Không tiết lộ cấp độ/hiệu ứng qua chat — người chơi mở túi đồ mới biết phẩm chất thật
        player.sendMessage(MM.deserialize(config.prefix()
                + "<green><bold>⚒ RÈN GIÁP CÁ THÀNH CÔNG!</bold> <white>Món <aqua>" + matched.displayName()
                + " <white>bí ẩn đã vào túi đồ — hãy mở túi để khám phá Cấp độ, Màu Trim & Hiệu ứng!"));
        if (rolledTier == FishArmorManager.ArmorTier.GOLD) {
            final String pName = player.getName();
            final String slotName = matched.displayName();
            Bukkit.getScheduler().runTaskLater(plugin, () -> Bukkit.broadcast(MM.deserialize(config.prefix()
                    + "<#FACC15><bold>★ CHÚC MỪNG! </bold><white>" + pName
                    + " <gray>vừa rèn ra <#FACC15><bold>" + slotName
                    + " Cấp 4 Vàng Thần Ngư (FULL 5/5 Hiệu Ứng • " + powerPct + "%)</bold><gray>!")), 60L);
        }
    }

    private Craft4x4RodRecipe findMatchingRodRecipe(Inventory inv) {
        // Kiểm tra từ bậc cao xuống thấp
        Craft4x4RodRecipe[] vals = Craft4x4RodRecipe.values();
        for (int i = vals.length - 1; i >= 0; i--) {
            if (hasAllRequirements(inv, vals[i].requirements())) {
                return vals[i];
            }
        }
        return null;
    }

    private int findBestMatchingRodSlot(Inventory inv, Map<String, Integer> reqs) {
        String neededRodId = null;
        for (String key : reqs.keySet()) {
            if (key.startsWith("ROD:")) {
                neededRodId = key.substring(4);
                break;
            }
        }
        if (neededRodId == null) return -1;
        int bestSlot = -1;
        int bestScore = -1;
        for (int s : GRID_4X4) {
            ItemStack it = inv.getItem(s);
            RodTier rt = plugin.rodManager().getRodTier(it);
            if (rt == null || !rt.id().equalsIgnoreCase(neededRodId) || it == null) continue;
            int upg = it.hasItemMeta()
                    ? it.getItemMeta().getPersistentDataContainer().getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0)
                    : 0;
            int score = upg * 100 + it.getEnchantments().size();
            if (score > bestScore) {
                bestScore = score;
                bestSlot = s;
            }
        }
        return bestSlot;
    }

    private FishArmorManager.ArmorSlot findMatchingArmorSlot(Inventory inv) {
        for (FishArmorManager.ArmorSlot slot : FishArmorManager.ArmorSlot.values()) {
            if (hasAllRequirements(inv, slot.recipeRequirements())) {
                return slot;
            }
        }
        return null;
    }

    private boolean hasAllRequirements(Inventory inv, Map<String, Integer> reqs) {
        Map<String, Integer> counts = new HashMap<>();
        for (int s : GRID_4X4) {
            ItemStack it = inv.getItem(s);
            if (it == null || it.getType().isAir()) continue;
            String dropId = plugin.baitAndDropManager().getDropId(it);
            RodTier rt = plugin.rodManager().getRodTier(it);
            if (dropId != null) {
                counts.merge("MAT:" + dropId.toLowerCase(Locale.ROOT), it.getAmount(), Integer::sum);
            } else if (rt != null) {
                counts.merge("ROD:" + rt.id().toLowerCase(Locale.ROOT), it.getAmount(), Integer::sum);
            } else if (!plugin.fishArmorManager().isFishArmor(it)) {
                counts.merge(it.getType().name(), it.getAmount(), Integer::sum);
            }
        }
        for (Map.Entry<String, Integer> req : reqs.entrySet()) {
            if (counts.getOrDefault(req.getKey(), 0) < req.getValue()) {
                return false;
            }
        }
        return true;
    }

    private boolean consumeRequirementsFromGrid(Inventory inv, Map<String, Integer> reqs, int preferredRodSlot) {
        if (!hasAllRequirements(inv, reqs)) return false;
        for (Map.Entry<String, Integer> req : reqs.entrySet()) {
            int remaining = req.getValue();
            String key = req.getKey();
            boolean isMat = key.startsWith("MAT:");
            boolean isRod = key.startsWith("ROD:");
            String targetId = (isMat || isRod) ? key.substring(4).toLowerCase(Locale.ROOT) : key;

            // Tiêu thụ đúng cây cần đã chọn trích xuất Enchant/Cường Hóa (chống dupe Enchant)
            if (isRod && preferredRodSlot >= 0 && remaining > 0) {
                ItemStack pref = inv.getItem(preferredRodSlot);
                RodTier prt = plugin.rodManager().getRodTier(pref);
                if (pref != null && prt != null && prt.id().equalsIgnoreCase(targetId)) {
                    int take = Math.min(remaining, pref.getAmount());
                    remaining -= take;
                    if (pref.getAmount() <= take) {
                        inv.setItem(preferredRodSlot, null);
                    } else {
                        pref.setAmount(pref.getAmount() - take);
                        inv.setItem(preferredRodSlot, pref);
                    }
                }
            }

            for (int s : GRID_4X4) {
                if (remaining <= 0) break;
                ItemStack it = inv.getItem(s);
                if (it == null || it.getType().isAir()) continue;
                boolean matches;
                if (isMat) {
                    String dropId = plugin.baitAndDropManager().getDropId(it);
                    matches = dropId != null && dropId.equalsIgnoreCase(targetId);
                } else if (isRod) {
                    RodTier rt = plugin.rodManager().getRodTier(it);
                    matches = rt != null && rt.id().equalsIgnoreCase(targetId);
                } else {
                    matches = !plugin.fishArmorManager().isFishArmor(it)
                            && plugin.rodManager().getRodTier(it) == null
                            && plugin.baitAndDropManager().getDropId(it) == null
                            && it.getType().name().equals(targetId);
                }
                if (!matches) continue;
                int take = Math.min(remaining, it.getAmount());
                remaining -= take;
                if (it.getAmount() <= take) {
                    inv.setItem(s, null);
                } else {
                    it.setAmount(it.getAmount() - take);
                    inv.setItem(s, it);
                }
            }
        }
        return true;
    }

    // ==================== 2. GUI NÂNG CẤP CẦN & GIÁP (PLAYERPOINTS) ====================

    public static Map<String, Integer> mergeEnchantLevels(Map<String, Integer> builtIn, Map<String, Integer> inherited) {
        Map<String, Integer> merged = new LinkedHashMap<>();
        if (builtIn != null) merged.putAll(builtIn);
        if (inherited != null) {
            for (Map.Entry<String, Integer> e : inherited.entrySet()) {
                merged.merge(e.getKey().toLowerCase(Locale.ROOT), e.getValue(), Math::max);
            }
        }
        return merged;
    }

    public static int computeTargetedUpgradeCost(int currentLevel, int minCost, int maxCost) {
        int lo = Math.max(1, Math.min(minCost, maxCost));
        int hi = Math.max(lo, maxCost);
        int clamped = Math.max(0, Math.min(FishArmorManager.MAX_UPGRADE_LEVEL - 1, currentLevel));
        double ratio = clamped / (double) (FishArmorManager.MAX_UPGRADE_LEVEL - 1);
        return (int) Math.round(lo + (hi - lo) * ratio);
    }

    public int getRandomUpgradeCost() {
        return Math.max(1, config.main().getInt("upgrade.random-coin-cost", 2));
    }

    public int getTargetedUpgradeCost(int currentLevel) {
        int minC = config.main().getInt("upgrade.targeted-min-coin-cost", 5);
        int maxC = config.main().getInt("upgrade.targeted-max-coin-cost", 10);
        return computeTargetedUpgradeCost(currentLevel, minC, maxC);
    }

    public void openUpgradeGui(Player player, boolean returnToSellGui) {
        UpgradeHolder holder = new UpgradeHolder(returnToSellGui);
        Inventory inv = Bukkit.createInventory(holder, 45, MM.deserialize("<#7C3AED><bold>✦ CƯỜNG HÓA CẦN & GIÁP (COIN)"));
        holder.inv = inv;

        ItemStack pane = icon(Material.BLACK_STAINED_GLASS_PANE, "<dark_gray>▪", List.of());
        for (int i = 0; i < 45; i++) {
            if (i != SLOT_UPG_ITEM) inv.setItem(i, pane);
        }
        refreshUpgradeButtons(player, inv);
        inv.setItem(SLOT_UPG_BACK, icon(Material.ARROW,
                returnToSellGui ? "<yellow>◀ Quay lại Chợ Bán Cá (/banca)" : "<yellow>◀ Quay lại Menu chính (/ca)", List.of()));
        player.openInventory(inv);
    }

    private void refreshUpgradeButtons(Player player, Inventory inv) {
        ItemStack target = inv.getItem(SLOT_UPG_ITEM);
        boolean isRod = plugin.rodManager().getRodTier(target) != null;
        boolean isArmor = plugin.fishArmorManager().isFishArmor(target);
        int coins = plugin.playerPointsHook().isAvailable() ? plugin.playerPointsHook().look(player.getUniqueId()) : 0;

        if (!isRod && !isArmor) {
            inv.setItem(4, icon(Material.SUNFLOWER, "<gold>Số dư Coin (PlayerPoints): <yellow>" + coins + " Coin",
                    List.of("<gray>Đặt <aqua>Cần Câu Soracauca <gray>hoặc <green>Giáp Cá <gray>vào ô giữa!")));
            inv.setItem(SLOT_UPG_RANDOM, icon(Material.NETHER_STAR, "<light_purple><bold>🎲 Nâng Cấp Ngẫu Nhiên (" + getRandomUpgradeCost() + " Coin)",
                    List.of("<gray>Đặt Cần hoặc Giáp vào ô giữa để mở khóa")));
            inv.setItem(SLOT_UPG_STAT_A, icon(Material.IRON_INGOT, "<gray>Thuộc tính 1 (5–10 Coin)", List.of("<gray>Đặt vật phẩm vào ô giữa")));
            inv.setItem(SLOT_UPG_STAT_B, icon(Material.FEATHER, "<gray>Thuộc tính 2 (5–10 Coin)", List.of("<gray>Đặt vật phẩm vào ô giữa")));
            inv.setItem(SLOT_UPG_STAT_C, icon(Material.BLAZE_POWDER, "<gray>Thuộc tính 3 (5–10 Coin)", List.of("<gray>Đặt vật phẩm vào ô giữa")));
            inv.setItem(SLOT_UPG_STAT_D, icon(Material.SHIELD, "<gray>Thuộc tính 4 (5–10 Coin)", List.of("<gray>Đặt vật phẩm vào ô giữa")));
            return;
        }

        PersistentDataContainer pdc = target.getItemMeta().getPersistentDataContainer();
        int curLvl = pdc.getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
        int uA = pdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        int uB = pdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
        int uC = pdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
        int uD = pdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);

        int randCost = getRandomUpgradeCost();
        int targCost = getTargetedUpgradeCost(curLvl);
        boolean maxed = curLvl >= FishArmorManager.MAX_UPGRADE_LEVEL;

        inv.setItem(4, icon(Material.SUNFLOWER, "<gold>Số dư Coin: <yellow>" + coins + " Coin",
                List.of("<gray>Cấp hiện tại: <gold>" + curLvl + "/" + FishArmorManager.MAX_UPGRADE_LEVEL,
                        maxed ? "<green><bold>★ ĐÃ ĐẠT CẤP TỐI ĐA!" : "<gray>Chọn nâng ngẫu nhiên hoặc chọn đúng thuộc tính bên dưới")));

        inv.setItem(SLOT_UPG_RANDOM, icon(Material.NETHER_STAR,
                maxed ? "<green>★ ĐÃ MAX CẤP 10" : "<light_purple><bold>🎲 Nâng Cấp Ngẫu Nhiên (" + randCost + " Coin)",
                List.of("<gray>Cộng +1 cấp vào 1 trong 4 thuộc tính ngẫu nhiên",
                        "<yellow>Giá rẻ nhất: <gold>" + randCost + " Coin (PlayerPoints)")));

        if (isRod) {
            inv.setItem(SLOT_UPG_STAT_A, icon(Material.ANVIL, "<aqua><bold>🛡 Khó Hỏng Hơn (+" + uA + ") — " + targCost + " Coin",
                    List.of("<gray>+12% độ bền tối đa & giảm mòn cần khi bị cá đánh")));
            inv.setItem(SLOT_UPG_STAT_B, icon(Material.FISHING_ROD, "<green><bold>🎣 Dễ Câu Hơn (+" + uB + ") — " + targCost + " Coin",
                    List.of("<gray>Tăng lực kéo & giảm số lần click cần thiết")));
            inv.setItem(SLOT_UPG_STAT_C, icon(Material.NETHERITE_SWORD, "<red><bold>⚔ Dame To / Săn Boss (+" + uC + ") — " + targCost + " Coin",
                    List.of("<gray>+4% tỉ lệ khuất phục Boss & tăng sát thương kéo")));
            inv.setItem(SLOT_UPG_STAT_D, icon(Material.STRING, "<yellow><bold>🌀 Dẻo Dai (+" + uD + ") — " + targCost + " Coin",
                    List.of("<gray>Tăng kháng căng dây & giảm tỉ lệ đứt cước")));
        } else {
            inv.setItem(SLOT_UPG_STAT_A, icon(Material.ANVIL, "<aqua><bold>🛡 Khó Hỏng Hơn (+" + uA + ") — " + targCost + " Coin",
                    List.of("<gray>+140 độ bền tối đa & +3% kháng phá giáp")));
            inv.setItem(SLOT_UPG_STAT_B, icon(Material.IRON_CHESTPLATE, "<green><bold>💎 Giảm Sát Thương (+" + uB + ") — " + targCost + " Coin",
                    List.of("<gray>+1.5% giảm sát thương trực tiếp từ cá & thủy quái")));
            inv.setItem(SLOT_UPG_STAT_C, icon(Material.GOLDEN_APPLE, "<light_purple><bold>❤ Hấp Thụ & Hồi Máu (+" + uC + ") — " + targCost + " Coin",
                    List.of("<gray>+0.4 tim Hấp Thụ & tăng cường độ Hồi Máu nhanh")));
            inv.setItem(SLOT_UPG_STAT_D, icon(Material.SHIELD, "<yellow><bold>⚓ Kháng Đẩy Lùi & Dẻo Dai (+" + uD + ") — " + targCost + " Coin",
                    List.of("<gray>+2.5% kháng đẩy lùi & giảm lực lôi xuống nước/lava/void")));
        }
    }

    private void executeUpgrade(Player player, Inventory inv, int statChoice) {
        long now = System.currentTimeMillis();
        if (now - craftCooldowns.getOrDefault(player.getUniqueId(), 0L) < 300L) {
            return;
        }
        craftCooldowns.put(player.getUniqueId(), now);
        ItemStack target = inv.getItem(SLOT_UPG_ITEM);
        RodTier rod = plugin.rodManager().getRodTier(target);
        boolean isRod = rod != null;
        boolean isArmor = plugin.fishArmorManager().isFishArmor(target);
        if (!isRod && !isArmor) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Hãy đặt Cần Câu Soracauca hoặc Giáp Cá vào ô giữa trước!"));
            return;
        }
        if (target.getAmount() != 1) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Chỉ đặt duy nhất 1 vật phẩm vào ô cường hóa!"));
            return;
        }
        if (!plugin.playerPointsHook().isAvailable()) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Máy chủ chưa cài hoặc chưa bật plugin PlayerPoints!"));
            return;
        }

        ItemMeta meta = target.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        int curLvl = pdc.getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
        if (curLvl >= FishArmorManager.MAX_UPGRADE_LEVEL) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<yellow>Vật phẩm này đã đạt cấp tối đa (" + FishArmorManager.MAX_UPGRADE_LEVEL + "/10)!"));
            return;
        }

        boolean isRandom = (statChoice == 0);
        int cost = isRandom ? getRandomUpgradeCost() : getTargetedUpgradeCost(curLvl);
        if (plugin.playerPointsHook().look(player.getUniqueId()) < cost) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không đủ <gold>" + cost + " Coin (PlayerPoints)<red> để nâng cấp!"));
            return;
        }
        if (!plugin.playerPointsHook().take(player.getUniqueId(), cost)) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Trừ Coin thất bại, vui lòng thử lại!"));
            return;
        }

        int picked = isRandom ? ThreadLocalRandom.current().nextInt(1, 5) : statChoice;
        org.bukkit.NamespacedKey statKey = switch (picked) {
            case 1 -> keys.upgDurability;
            case 2 -> keys.upgStatB;
            case 3 -> keys.upgStatC;
            default -> keys.upgStatD;
        };
        int newLvl = curLvl + 1;
        int newStat = pdc.getOrDefault(statKey, PersistentDataType.INTEGER, 0) + 1;
        pdc.set(keys.upgradeLevel, PersistentDataType.INTEGER, newLvl);
        pdc.set(statKey, PersistentDataType.INTEGER, newStat);
        target.setItemMeta(meta);

        if (isArmor) {
            plugin.fishArmorManager().refreshArmorVisuals(target);
        } else {
            refreshUpgradedRodVisuals(target, rod);
        }
        inv.setItem(SLOT_UPG_ITEM, target);
        refreshUpgradeButtons(player, inv);

        String statName = isRod
                ? switch (picked) { case 1 -> "Khó Hỏng Hơn"; case 2 -> "Dễ Câu Hơn"; case 3 -> "Dame To / Săn Boss"; default -> "Dẻo Dai"; }
                : switch (picked) { case 1 -> "Khó Hỏng Hơn"; case 2 -> "Giảm Sát Thương"; case 3 -> "Hấp Thụ & Hồi Máu"; default -> "Kháng Đẩy Lùi"; };

        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.95f, 1.35f);
        player.sendMessage(MM.deserialize(config.prefix()
                + "<green><bold>✦ CƯỜNG HÓA THÀNH CÔNG! </bold><white>Lên cấp <gold>+" + newLvl + "/" + FishArmorManager.MAX_UPGRADE_LEVEL
                + " <gray>(+1 <aqua>" + statName + "<gray>) • Đã trừ <gold>" + cost + " Coin<gray>."));
    }

    public void refreshUpgradedRodVisuals(ItemStack rodItem, RodTier rod) {
        if (rodItem == null || rod == null || !rodItem.hasItemMeta()) return;
        ItemMeta meta = rodItem.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        int lvl = pdc.getOrDefault(keys.upgradeLevel, PersistentDataType.INTEGER, 0);
        int uDur = pdc.getOrDefault(keys.upgDurability, PersistentDataType.INTEGER, 0);
        int uEasy = pdc.getOrDefault(keys.upgStatB, PersistentDataType.INTEGER, 0);
        int uDmg = pdc.getOrDefault(keys.upgStatC, PersistentDataType.INTEGER, 0);
        int uRes = pdc.getOrDefault(keys.upgStatD, PersistentDataType.INTEGER, 0);

        int newMaxDmg = (int) Math.round(rod.maxDamage() * (1.0 + uDur * 0.12));
        if (meta instanceof Damageable dmg) {
            dmg.setMaxDamage(newMaxDmg);
        }
        String badge = lvl > 0 ? " <gold><bold>[+" + lvl + "]</bold>" : "";
        meta.displayName(MM.deserialize(rod.displayName() + badge).decoration(TextDecoration.ITALIC, false));

        List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.removeIf(c -> net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c).startsWith("✦ Cường hóa"));
        if (lvl > 0) {
            lore.add(MM.deserialize("<gold>✦ Cường hóa +" + lvl + "/10: <aqua>Bền+" + uDur
                    + " <gray>| <green>DễCâu+" + uEasy
                    + " <gray>| <red>Dame+" + uDmg
                    + " <gray>| <yellow>DẻoDai+" + uRes).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        rodItem.setItemMeta(meta);
    }

    // ==================== 3. SỰ KIỆN GUI AN TOÀN CHỐNG DUPE ====================

    @EventHandler(priority = EventPriority.HIGH)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory top = event.getView().getTopInventory();

        if (top.getHolder() instanceof Craft4x4Holder holder) {
            if (event.getClick() == ClickType.DOUBLE_CLICK) {
                event.setCancelled(true);
                return;
            }
            int raw = event.getRawSlot();
            if (raw < top.getSize()) {
                if (GRID_4X4_SET.contains(raw)) {
                    return; // Cho phép đặt/lấy nguyên liệu trong 16 ô lưới 4x4
                }
                event.setCancelled(true);
                if (raw == SLOT_CRAFT_BUTTON) {
                    tryCraftArmorFromGrid(player, top);
                } else if (raw == SLOT_CRAFT_BACK) {
                    returnGridItems(player, top);
                    if (holder.returnToSellGui) plugin.sellGuiManager().openGui(player);
                    else plugin.menuGuiManager().openHub(player);
                }
            }
            return;
        }

        if (top.getHolder() instanceof UpgradeHolder holder) {
            if (event.getClick() == ClickType.DOUBLE_CLICK) {
                event.setCancelled(true);
                return;
            }
            int raw = event.getRawSlot();
            if (raw < top.getSize()) {
                if (raw == SLOT_UPG_ITEM) {
                    // Cho phép đặt/lấy Cần hoặc Giáp vào ô 13 rồi cập nhật nút sau 1 tick
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (player.getOpenInventory().getTopInventory() == top) {
                            refreshUpgradeButtons(player, top);
                        }
                    });
                    return;
                }
                event.setCancelled(true);
                if (raw == SLOT_UPG_BACK) {
                    returnUpgradeItem(player, top);
                    if (holder.returnToSellGui) plugin.sellGuiManager().openGui(player);
                    else plugin.menuGuiManager().openHub(player);
                } else if (raw == SLOT_UPG_RANDOM) {
                    executeUpgrade(player, top, 0);
                } else if (raw == SLOT_UPG_STAT_A) {
                    executeUpgrade(player, top, 1);
                } else if (raw == SLOT_UPG_STAT_B) {
                    executeUpgrade(player, top, 2);
                } else if (raw == SLOT_UPG_STAT_C) {
                    executeUpgrade(player, top, 3);
                } else if (raw == SLOT_UPG_STAT_D) {
                    executeUpgrade(player, top, 4);
                }
            } else if (event.isShiftClick()
                    || event.getClick() == ClickType.DOUBLE_CLICK
                    || event.getClick() == ClickType.NUMBER_KEY
                    || event.getClick() == ClickType.SWAP_OFFHAND) {
                // Nếu shift-click / double-click / phím số từ túi đồ, cập nhật nút sau 1 tick
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.getOpenInventory().getTopInventory() == top) {
                        refreshUpgradeButtons(player, top);
                    }
                });
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder() instanceof Craft4x4Holder) {
            for (int raw : event.getRawSlots()) {
                if (raw < top.getSize() && !GRID_4X4_SET.contains(raw)) {
                    event.setCancelled(true);
                    return;
                }
            }
        } else if (top.getHolder() instanceof UpgradeHolder) {
            for (int raw : event.getRawSlots()) {
                if (raw < top.getSize() && raw != SLOT_UPG_ITEM) {
                    event.setCancelled(true);
                    return;
                }
            }
            if (event.getWhoClicked() instanceof Player player) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (player.getOpenInventory().getTopInventory() == top) {
                        refreshUpgradeButtons(player, top);
                    }
                });
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        craftCooldowns.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Inventory inv = event.getInventory();
        if (inv.getHolder() instanceof Craft4x4Holder) {
            returnGridItems(player, inv);
        } else if (inv.getHolder() instanceof UpgradeHolder) {
            returnUpgradeItem(player, inv);
        }
    }

    public void closeAllOnDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Inventory top = p.getOpenInventory().getTopInventory();
            if (top.getHolder() instanceof Craft4x4Holder) {
                returnGridItems(p, top);
                p.closeInventory();
            } else if (top.getHolder() instanceof UpgradeHolder) {
                returnUpgradeItem(p, top);
                p.closeInventory();
            }
        }
    }

    private void returnGridItems(Player player, Inventory inv) {
        for (int s : GRID_4X4) {
            ItemStack it = inv.getItem(s);
            if (it != null && !it.getType().isAir()) {
                inv.setItem(s, null);
                Map<Integer, ItemStack> left = player.getInventory().addItem(it);
                left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
            }
        }
    }

    private void returnUpgradeItem(Player player, Inventory inv) {
        ItemStack it = inv.getItem(SLOT_UPG_ITEM);
        if (it != null && !it.getType().isAir()) {
            inv.setItem(SLOT_UPG_ITEM, null);
            Map<Integer, ItemStack> left = player.getInventory().addItem(it);
            left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
        }
    }

    private ItemStack icon(Material mat, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        meta.lore(loreLines.stream().map(s -> MM.deserialize(s).decoration(TextDecoration.ITALIC, false)).toList());
        item.setItemMeta(meta);
        return item;
    }

    private static final class Craft4x4Holder implements InventoryHolder {
        final boolean returnToSellGui;
        Inventory inv;
        Craft4x4Holder(boolean returnToSellGui) { this.returnToSellGui = returnToSellGui; }
        @Override public @NotNull Inventory getInventory() { return inv; }
    }

    private static final class UpgradeHolder implements InventoryHolder {
        final boolean returnToSellGui;
        Inventory inv;
        UpgradeHolder(boolean returnToSellGui) { this.returnToSellGui = returnToSellGui; }
        @Override public @NotNull Inventory getInventory() { return inv; }
    }
}
