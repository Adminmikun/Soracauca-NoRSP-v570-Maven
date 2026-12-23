package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishSpecies;
import vn.soramc.soracauca.model.SizeTier;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Quản lý Mồi Vật Lý (5 bậc, tự động trừ từ túi đồ trên cả Java & Bedrock),
 * Nguyên Liệu Boss Rơi (Răng, Vây, Ngọc, Lõi, Tinh Thạch),
 * và cơ chế Thả Thính (ném 3 stack = 192 thịt sống xuống nơi muốn câu).
 */
public final class BaitAndDropManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    public static final int CHUM_REQUIRED_ITEMS = 192; // 3 stacks (3 x 64)

    private static final Set<Material> RAW_CHUM_MEATS = Set.of(
            Material.BEEF, Material.PORKCHOP, Material.CHICKEN, Material.MUTTON, Material.RABBIT,
            Material.COD, Material.SALMON, Material.TROPICAL_FISH, Material.PUFFERFISH, Material.ROTTEN_FLESH
    );

    public enum DropMaterial {
        BOSS_FANG("boss_fang", "Răng Thủy Quái", "<#F1F5F9><bold>🦷 Răng Thủy Quái",
                Material.BONE, "drop_boss_fang",
                List.of("<gray>Chiến lợi phẩm sắc lẹm rơi từ thủy quái & boss biển.",
                        "<#4FC3F7>✦ Dùng chế tạo Cần Hải Triều, Cần Hỏa Long & Mồi Cao Cấp.")),
        ANCIENT_FIN("ancient_fin", "Vây Cổ Đại", "<#A78BFA><bold>◈ Vây Cổ Đại",
                Material.DISC_FRAGMENT_5, "drop_ancient_fin",
                List.of("<gray>Mảnh vây hóa thạch rơi từ cá cổ đại & cá biến dị.",
                        "<#C084FC>✦ Dùng chế tạo Cần Hải Triều, Cần Tinh Vân & Mồi Thần Thoại.")),
        OCEAN_PEARL("ocean_pearl", "Ngọc Hải Thần", "<#38BDF8><bold>✦ Ngọc Hải Thần",
                Material.HEART_OF_THE_SEA, "drop_ocean_pearl",
                List.of("<gray>Bảo vật kết tinh từ Hải Thần & Boss Biển Sâu.",
                        "<#38BDF8>✦ Nguyên liệu chế Cần Hải Triều & Cần Vạn Ngư Thần Khí.")),
        INFERNAL_CORE("infernal_core", "Lõi Hỏa Ngục", "<#FF7043><bold>🔥 Lõi Hỏa Ngục",
                Material.BLAZE_POWDER, "drop_infernal_core",
                List.of("<gray>Trái tim dung nham rơi từ Hỏa Thần & Boss Nether.",
                        "<#FF7043>✦ Nguyên liệu chế Cần Hỏa Long & Cần Vạn Ngư Thần Khí.")),
        VOID_CRYSTAL("void_crystal", "Tinh Thạch Hư Không", "<#E879F9><bold>🌌 Tinh Thạch Hư Không",
                Material.ECHO_SHARD, "drop_void_crystal",
                List.of("<gray>Mảnh không gian rơi từ Thần Hư Không & Boss The End.",
                        "<#E879F9>✦ Nguyên liệu chế Cần Tinh Vân & Cần Vạn Ngư Thần Khí."));

        private final String id;
        private final String plainName;
        private final String displayName;
        private final Material material;
        private final String itemModel;
        private final List<String> lore;

        DropMaterial(String id, String plainName, String displayName, Material material, String itemModel, List<String> lore) {
            this.id = id;
            this.plainName = plainName;
            this.displayName = displayName;
            this.material = material;
            this.itemModel = itemModel;
            this.lore = lore;
        }

        public String id() { return id; }
        public String plainName() { return plainName; }
        public String displayName() { return displayName; }
        public Material material() { return material; }
        public String itemModel() { return itemModel; }
        public List<String> lore() { return lore; }

        public static DropMaterial fromId(String id) {
            if (id == null || id.isBlank()) return null;
            for (DropMaterial dm : values()) {
                if (dm.id.equalsIgnoreCase(id.trim())) return dm;
            }
            return null;
        }
    }

    public enum BaitType {
        BASIC("basic_bait", "Mồi Sơ Cấp", "<#A3E635><bold>🪱 Mồi Sơ Cấp",
                Material.ROTTEN_FLESH, "bait_basic", 500_000.0, 1,
                1.25, 1.25, 0.04, 1.05, 0.12, 1.18, 0.05, 0, false, false, false,
                new String[]{"RW ", "WB ", " C "},
                Map.of('R', "ROTTEN_FLESH", 'W', "WHEAT", 'B', "BREAD", 'C', "COD"),
                List.of("<gray>Chế từ thịt thối, lúa, bánh mì và cá nhỏ.",
                        "<#69F0AE>▪ +12% tốc độ cắn • +18% xuất hiện Boss • +5% tỉ lệ câu thành công",
                        "<#94A3B8>✧ Chỉ cần để trong túi đồ — tự dùng khi cá cắn!")),
        FRESH_MEAT("fresh_meat_bait", "Mồi Thịt Tươi", "<#FB7185><bold>🥩 Mồi Thịt Tươi",
                Material.BEEF, "bait_fresh_meat", 800_000.0, 2,
                1.42, 1.45, 0.15, 1.30, 0.18, 1.35, 0.08, 1, false, false, false,
                new String[]{"BP ", "SK ", "   "},
                Map.of('B', "BEEF", 'P', "PORKCHOP", 'S', "SALMON", 'K', "KELP"),
                List.of("<gray>Mùi máu tươi kích thích thủy quái săn mồi.",
                        "<#69F0AE>▪ +18% tốc độ cắn • +35% xuất hiện Boss • +8% tỉ lệ bắt",
                        "<#FBBF24>▪ +1 Dame kéo/click <gray>(tăng mạnh lực kéo cần khi đấu cá)",
                        "<#FB7185>▪ +15% kích hoạt <red>Cá Lớn Nuốt Cá Bé",
                        "<#94A3B8>✧ Chỉ cần để trong túi đồ — tự dùng khi cá cắn!")),
        LAVA("lava_bait", "Mồi Dung Nham", "<#FF7043><bold>🔥 Mồi Dung Nham",
                Material.MAGMA_CREAM, "bait_lava", 1_200_000.0, 3,
                1.60, 1.75, 0.14, 1.50, 0.24, 1.55, 0.12, 1, false, true, false,
                new String[]{"MB ", "FG ", "   "},
                Map.of('M', "MAGMA_CREAM", 'B', "BLAZE_POWDER", 'F', "MAT:boss_fang", 'G', "GOLD_INGOT"),
                List.of("<gray>Mồi chịu nhiệt chuyên dụ Boss & Cá Dung Nham Nether.",
                        "<#FF7043>▪ +24% tốc độ cắn • +55% xuất hiện Boss Nether • +12% tỉ lệ bắt",
                        "<#FBBF24>▪ +1 Dame kéo/click <gray>(tăng mạnh lực kéo cần khi đấu cá)",
                        "<#94A3B8>✧ Chỉ cần để trong túi đồ — tự dùng khi cá cắn!")),
        VOID("void_bait", "Mồi Hư Không", "<#C084FC><bold>🌌 Mồi Hư Không",
                Material.CHORUS_FRUIT, "bait_void", 1_500_000.0, 4,
                1.68, 1.85, 0.16, 1.65, 0.28, 1.65, 0.14, 2, false, false, true,
                new String[]{"CE ", "FA ", "   "},
                Map.of('C', "CHORUS_FRUIT", 'E', "ENDER_PEARL", 'F', "MAT:ancient_fin", 'A', "AMETHYST_SHARD"),
                List.of("<gray>Mồi không gian chuyên dụ Quái Vật The End.",
                        "<#C084FC>▪ +28% tốc độ cắn • +65% xuất hiện Boss End • +14% tỉ lệ bắt",
                        "<#FBBF24>▪ +2 Dame kéo/click <gray>(tăng mạnh lực kéo cần khi đấu cá)",
                        "<#94A3B8>✧ Chỉ cần để trong túi đồ — tự dùng khi cá cắn!")),
        MYTHIC("mythic_bait", "Mồi Thần Thoại", "<gradient:#FFD54F:#FF6F00><bold>★ Mồi Thần Thoại ★</bold></gradient>",
                Material.NETHER_STAR, "bait_mythic", 2_000_000.0, 5,
                1.95, 2.40, 0.24, 2.40, 0.38, 2.00, 0.20, 3, true, true, true,
                new String[]{"GFG", "AH ", "   "},
                Map.of('G', "GOLD_BLOCK", 'F', "MAT:boss_fang", 'A', "MAT:ancient_fin", 'H', "HEART_OF_THE_SEA"),
                List.of("<gray>Chế từ Răng Thủy Quái + Vây Cổ Đại + Trái Tim Biển Cả + Khối Vàng.",
                        "<#FFD54F><bold>★ 100% XUẤT HIỆN BOSS Ở MỌI THẾ GIỚI & MỌI VÙNG CÂU!</bold>",
                        "<#FBBF24>▪ +3 Dame kéo/click • +38% tốc độ cắn • +20% tỉ lệ bắt Boss",
                        "<#94A3B8>✧ Chỉ cần để trong túi đồ — tự dùng khi cá cắn!"));

        private final String id;
        private final String plainName;
        private final String displayName;
        private final Material material;
        private final String itemModel;
        private final double shopPrice;
        private final int priority;
        private final double giantMult;
        private final double rareMult;
        private final double ambushBonus;
        private final double mutationMult;
        private final double biteSpeedBonus;
        private final double bossEncounterBonus;
        private final double catchRateBonus;
        private final int pullDamageBonus;
        private final boolean guaranteedBoss;
        private final boolean lavaPreferred;
        private final boolean voidPreferred;
        private final String[] shape;
        private final Map<Character, String> ingredients;
        private final List<String> lore;

        BaitType(String id, String plainName, String displayName, Material material, String itemModel,
                 double shopPrice, int priority, double giantMult, double rareMult, double ambushBonus,
                 double mutationMult, double biteSpeedBonus, double bossEncounterBonus, double catchRateBonus,
                 int pullDamageBonus, boolean guaranteedBoss, boolean lavaPreferred, boolean voidPreferred,
                 String[] shape, Map<Character, String> ingredients, List<String> lore) {
            this.id = id;
            this.plainName = plainName;
            this.displayName = displayName;
            this.material = material;
            this.itemModel = itemModel;
            this.shopPrice = shopPrice;
            this.priority = priority;
            this.giantMult = giantMult;
            this.rareMult = rareMult;
            this.ambushBonus = ambushBonus;
            this.mutationMult = mutationMult;
            this.biteSpeedBonus = biteSpeedBonus;
            this.bossEncounterBonus = bossEncounterBonus;
            this.catchRateBonus = catchRateBonus;
            this.pullDamageBonus = pullDamageBonus;
            this.guaranteedBoss = guaranteedBoss;
            this.lavaPreferred = lavaPreferred;
            this.voidPreferred = voidPreferred;
            this.shape = shape;
            this.ingredients = ingredients;
            this.lore = lore;
        }

        public String id() { return id; }
        public String plainName() { return plainName; }
        public String displayName() { return displayName; }
        public Material material() { return material; }
        public String itemModel() { return itemModel; }
        public double shopPrice() { return shopPrice; }
        public int priority() { return priority; }
        public double giantMult() { return giantMult; }
        public double rareMult() { return rareMult; }
        public double ambushBonus() { return ambushBonus; }
        public double mutationMult() { return mutationMult; }
        public double biteSpeedBonus() { return biteSpeedBonus; }
        public double bossEncounterBonus() { return bossEncounterBonus; }
        public double catchRateBonus() { return catchRateBonus; }
        public int pullDamageBonus() { return pullDamageBonus; }
        public boolean guaranteedBoss() { return guaranteedBoss; }
        public boolean lavaPreferred() { return lavaPreferred; }
        public boolean voidPreferred() { return voidPreferred; }
        public String[] shape() { return shape; }
        public Map<Character, String> ingredients() { return ingredients; }
        public List<String> lore() { return lore; }

        public boolean suitableFor(boolean isLava, boolean isVoid) {
            if (this == MYTHIC) return true;
            if (isVoid) return voidPreferred;
            if (isLava) return lavaPreferred;
            return !lavaPreferred && !voidPreferred;
        }

        public static BaitType fromId(String id) {
            if (id == null || id.isBlank()) return null;
            for (BaitType bt : values()) {
                if (bt.id.equalsIgnoreCase(id.trim())) return bt;
            }
            return null;
        }
    }

    private static final class PendingChum {
        Location center;
        int totalAmount;
        long lastDropMs;
        final List<UUID> itemEntities = new ArrayList<>();
    }

    private static final class ChumZone {
        final Location center;
        final UUID ownerId;
        final long expiresAtMs;

        ChumZone(Location center, UUID ownerId, long expiresAtMs) {
            this.center = center;
            this.ownerId = ownerId;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final List<NamespacedKey> registeredRecipes = new ArrayList<>();
    private final Map<UUID, PendingChum> pendingChums = new ConcurrentHashMap<>();
    private final List<ChumZone> activeChumZones = new ArrayList<>();
    private BukkitTask chumTask;

    public BaitAndDropManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        registerBaitRecipes();
        this.chumTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickChumZones, 20L, 20L);
    }

    public void shutdown() {
        if (chumTask != null) {
            chumTask.cancel();
            chumTask = null;
        }
        activeChumZones.clear();
        pendingChums.clear();
    }

    public void discoverAllFor(Player player) {
        if (player != null && !registeredRecipes.isEmpty()) {
            player.discoverRecipes(registeredRecipes);
        }
    }

    private void registerBaitRecipes() {
        for (NamespacedKey k : registeredRecipes) {
            Bukkit.removeRecipe(k);
        }
        registeredRecipes.clear();
        for (BaitType bt : BaitType.values()) {
            NamespacedKey key = new NamespacedKey(plugin, "recipe_" + bt.id());
            try {
                ShapedRecipe recipe = new ShapedRecipe(key, createBaitItem(bt, 1));
                recipe.shape(bt.shape()[0], bt.shape()[1], bt.shape()[2]);
                String joined = String.join("", bt.shape());
                boolean valid = true;
                for (Map.Entry<Character, String> e : bt.ingredients().entrySet()) {
                    if (joined.indexOf(e.getKey()) < 0) continue;
                    String val = e.getValue();
                    Material mat;
                    if (val.startsWith("MAT:")) {
                        DropMaterial dm = DropMaterial.fromId(val.substring(4));
                        mat = dm != null ? dm.material() : null;
                    } else {
                        mat = Material.matchMaterial(val);
                    }
                    if (mat == null) {
                        valid = false;
                        break;
                    }
                    recipe.setIngredient(e.getKey(), mat);
                }
                if (valid) {
                    Bukkit.addRecipe(recipe);
                    registeredRecipes.add(key);
                }
            } catch (IllegalArgumentException ex) {
                plugin.getLogger().warning("Không thể đăng ký công thức mồi " + bt.id() + ": " + ex.getMessage());
            }
        }
    }

    public DropMaterial getDropMaterial(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(keys.dropMaterialId, PersistentDataType.STRING);
        return DropMaterial.fromId(id);
    }

    public ItemStack createDropItem(DropMaterial dm, int amount) {
        ItemStack item = new ItemStack(dm.material(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(dm.displayName()).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String line : dm.lore()) {
            lore.add(MM.deserialize(line).decoration(TextDecoration.ITALIC, false));
        }
        meta.lore(lore);
        meta.addEnchant(Enchantment.UNBREAKING, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        if (config.isResourcePackEnabled()) {
            meta.setItemModel(new NamespacedKey(config.resourcePackNamespace(), dm.itemModel()));
        }
        meta.getPersistentDataContainer().set(keys.dropMaterialId, PersistentDataType.STRING, dm.id());
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack createBaitItem(BaitType bt, int amount) {
        ItemStack item = new ItemStack(bt.material(), Math.max(1, amount));
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(bt.displayName()).decoration(TextDecoration.ITALIC, false));
        List<Component> lore = new ArrayList<>();
        for (String line : bt.lore()) {
            lore.add(MM.deserialize(line).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(MM.deserialize("<gray>Giá shop /banca: <gold>" + FishManager.formatNumber(bt.shopPrice()) + "$")
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        meta.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        if (config.isResourcePackEnabled()) {
            meta.setItemModel(new NamespacedKey(config.resourcePackNamespace(), bt.itemModel()));
        }
        meta.getPersistentDataContainer().set(keys.baitId, PersistentDataType.STRING, bt.id());
        item.setItemMeta(meta);
        return item;
    }

    public String getDropId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        return item.getItemMeta().getPersistentDataContainer().get(keys.dropMaterialId, PersistentDataType.STRING);
    }

    public BaitType getBaitType(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(keys.baitId, PersistentDataType.STRING);
        return BaitType.fromId(id);
    }

    /**
     * Quét túi đồ (ưu tiên hotbar 0..8 trước, sau đó túi chính 9..35) và tự trừ 1 mồi phù hợp xịn nhất.
     * Hoạt động giống hệt nhau trên cả Java & Bedrock (không yêu cầu cầm tay phụ).
     */
    public BaitType peekBestBait(Player player, boolean isLava, boolean isVoid) {
        if (player == null) return null;
        ItemStack[] contents = player.getInventory().getStorageContents();
        BaitType bestBait = null;
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 0 : 9;
            int end = pass == 0 ? Math.min(9, contents.length) : contents.length;
            for (int i = start; i < end; i++) {
                BaitType bt = getBaitType(contents[i]);
                if (bt == null || !bt.suitableFor(isLava, isVoid)) continue;
                if (bestBait == null || bt.priority() > bestBait.priority()) {
                    bestBait = bt;
                }
            }
        }
        return bestBait;
    }

    public BaitType consumeBestBait(Player player, boolean isLava, boolean isVoid) {
        if (player == null) return null;
        ItemStack[] contents = player.getInventory().getStorageContents();
        int bestSlot = -1;
        BaitType bestBait = null;
        // Quét hotbar 0..8 trước, sau đó 9..35
        for (int pass = 0; pass < 2; pass++) {
            int start = pass == 0 ? 0 : 9;
            int end = pass == 0 ? Math.min(9, contents.length) : contents.length;
            for (int i = start; i < end; i++) {
                ItemStack it = contents[i];
                BaitType bt = getBaitType(it);
                if (bt == null) continue;
                if (!bt.suitableFor(isLava, isVoid)) continue;
                if (bestBait == null || bt.priority() > bestBait.priority()) {
                    bestBait = bt;
                    bestSlot = i;
                }
            }
        }
        if (bestSlot < 0 || bestBait == null) return null;
        ItemStack chosen = contents[bestSlot];
        if (chosen.getAmount() <= 1) {
            contents[bestSlot] = null;
        } else {
            chosen.setAmount(chosen.getAmount() - 1);
        }
        player.getInventory().setStorageContents(contents);
        return bestBait;
    }

    /**
     * Kiểm tra nguyên liệu MAT:<dropId> trong lưới chế tạo (dùng chung cho Cần Câu & Mồi Câu).
     */
    public boolean verifyRequiredDropMaterials(List<String> shape, Map<Character, String> ingredients, ItemStack[] matrix) {
        List<String> presentIds = new ArrayList<>();
        if (matrix != null) {
            for (ItemStack slot : matrix) {
                String id = getDropId(slot);
                if (id != null && !id.isBlank()) {
                    presentIds.add(id.toLowerCase(Locale.ROOT));
                }
            }
        }
        return verifyRequiredDropIds(shape, ingredients, presentIds);
    }

    public static boolean verifyRequiredDropIds(List<String> shape, Map<Character, String> ingredients, List<String> presentDropIds) {
        if (ingredients == null || ingredients.isEmpty()) return true;
        Map<String, Integer> needed = new LinkedHashMap<>();
        if (shape != null && !shape.isEmpty()) {
            for (String row : shape) {
                if (row == null) continue;
                for (int i = 0; i < row.length(); i++) {
                    String val = ingredients.get(row.charAt(i));
                    if (val != null && val.toUpperCase(Locale.ROOT).startsWith("MAT:")) {
                        String dropId = val.substring(4).trim().toLowerCase(Locale.ROOT);
                        needed.merge(dropId, 1, Integer::sum);
                    }
                }
            }
        } else {
            for (String val : ingredients.values()) {
                if (val != null && val.toUpperCase(Locale.ROOT).startsWith("MAT:")) {
                    String dropId = val.substring(4).trim().toLowerCase(Locale.ROOT);
                    needed.merge(dropId, 1, Integer::sum);
                }
            }
        }
        if (needed.isEmpty()) return true;
        Map<String, Integer> found = new LinkedHashMap<>();
        if (presentDropIds != null) {
            for (String id : presentDropIds) {
                if (id != null && !id.isBlank()) {
                    found.merge(id.toLowerCase(Locale.ROOT), 1, Integer::sum);
                }
            }
        }
        for (Map.Entry<String, Integer> req : needed.entrySet()) {
            if (found.getOrDefault(req.getKey(), 0) < req.getValue()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Rơi nguyên liệu Boss / Cá khủng sau khi câu thành công.
     */
    public void rollBossDrop(Player player, CaughtFish fish, FishSpecies species) {
        if (player == null || fish == null || species == null) return;
        double codexDropBonus = (plugin.statsManager() != null && plugin.fishManager() != null)
                ? plugin.statsManager().getCodexDropBonus(player.getUniqueId(), plugin.fishManager().allSpecies().size())
                : 0.0;
        double mutMult = fish.mutation().dropRateMultiplier() * (1.0 + codexDropBonus);
        List<DropMaterial> awarded = new ArrayList<>();

        if (FishManager.isWorldDeityId(species.id())) {
            // Thần Cai Quản rơi chắc chắn bảo vật thế giới của mình (chống cày 7000 lần vô vọng)
            if ("ocean_deity_wrath".equalsIgnoreCase(species.id())) awarded.add(DropMaterial.OCEAN_PEARL);
            else if ("nether_deity_overlord".equalsIgnoreCase(species.id())) awarded.add(DropMaterial.INFERNAL_CORE);
            else if ("end_deity_sovereign".equalsIgnoreCase(species.id())) awarded.add(DropMaterial.VOID_CRYSTAL);
        } else if (fish.netherStar() || fish.sizeTier().isAtLeast(SizeTier.GOLEM)) {
            double fangChance = Math.min(0.85, 0.32 * mutMult);
            if (ThreadLocalRandom.current().nextDouble() < fangChance) {
                awarded.add(DropMaterial.BOSS_FANG);
            }
            double finChance = Math.min(0.75, (fish.mutation().isMutated() ? 0.45 : 0.20) * mutMult);
            if (ThreadLocalRandom.current().nextDouble() < finChance) {
                awarded.add(DropMaterial.ANCIENT_FIN);
            }
            if (species.voidFish() && ThreadLocalRandom.current().nextDouble() < Math.min(0.55, 0.22 * mutMult)) {
                awarded.add(DropMaterial.VOID_CRYSTAL);
            } else if (species.lavaFish() && ThreadLocalRandom.current().nextDouble() < Math.min(0.55, 0.22 * mutMult)) {
                awarded.add(DropMaterial.INFERNAL_CORE);
            } else if ((species.id().equals("maelstrom_shark_tyrant") || species.id().equals("giant_crocodile") || species.id().equals("elder_guardian_overlord"))
                    && ThreadLocalRandom.current().nextDouble() < Math.min(0.55, 0.25 * mutMult)) {
                awarded.add(DropMaterial.OCEAN_PEARL);
            }
        } else if (fish.mutation().isMutated() && ThreadLocalRandom.current().nextDouble() < 0.35) {
            awarded.add(DropMaterial.ANCIENT_FIN);
        }

        for (DropMaterial dm : awarded) {
            ItemStack item = createDropItem(dm, 1);
            Map<Integer, ItemStack> left = player.getInventory().addItem(item);
            left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.85f, 1.35f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<gold><bold>🎁 RƠI NGUYÊN LIỆU HIẾM:</bold> " + dm.displayName()
                    + " <gray>(dùng chế cần xịn hoặc mồi siêu cấp!)"));
        }
    }

    public boolean isInsideChumZone(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        long now = System.currentTimeMillis();
        double radius = Math.max(6.0, config.main().getDouble("v5-mechanics.chum-zone-radius", 12.0));
        double rSq = radius * radius;
        for (ChumZone zone : activeChumZones) {
            if (zone.expiresAtMs <= now) continue;
            if (zone.center.getWorld() != null && zone.center.getWorld().equals(loc.getWorld())
                    && zone.center.distanceSquared(loc) <= rSq) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDropRawMeatForChum(PlayerDropItemEvent event) {
        Item dropped = event.getItemDrop();
        ItemStack stack = dropped.getItemStack();
        if (!RAW_CHUM_MEATS.contains(stack.getType())) return;
        // Không tính cá của plugin hoặc mồi của plugin vào thính thịt sống
        if (stack.hasItemMeta()) {
            var pdc = stack.getItemMeta().getPersistentDataContainer();
            if (pdc.has(keys.fishSpecies, PersistentDataType.STRING) || pdc.has(keys.baitId, PersistentDataType.STRING)) {
                return;
            }
        }
        Player player = event.getPlayer();
        int required = Math.max(64, config.main().getInt("v5-mechanics.chum-required-meat", CHUM_REQUIRED_ITEMS));
        long now = System.currentTimeMillis();

        PendingChum pc = pendingChums.computeIfAbsent(player.getUniqueId(), k -> new PendingChum());
        if (pc.center == null || !pc.center.getWorld().equals(player.getWorld())
                || pc.center.distanceSquared(player.getLocation()) > 144.0
                || (now - pc.lastDropMs) > 45_000L) {
            pc.center = player.getLocation().clone();
            pc.totalAmount = 0;
            pc.itemEntities.clear();
        }
        pc.lastDropMs = now;
        pc.itemEntities.add(dropped.getUniqueId());

        // Tính tổng số thịt sống THỰC SỰ còn nằm trên mặt đất/nước (chống nhặt lại/hopper để kích hoạt miễn phí)
        int liveTotal = 0;
        List<Item> liveItems = new ArrayList<>();
        Iterator<UUID> eidIt = pc.itemEntities.iterator();
        while (eidIt.hasNext()) {
            UUID eid = eidIt.next();
            var ent = Bukkit.getEntity(eid);
            if (ent instanceof Item itemEnt && itemEnt.isValid() && !itemEnt.isDead()) {
                ItemStack is = itemEnt.getItemStack();
                if (RAW_CHUM_MEATS.contains(is.getType()) && is.getAmount() > 0) {
                    liveTotal += is.getAmount();
                    liveItems.add(itemEnt);
                    continue;
                }
            }
            eidIt.remove();
        }
        pc.totalAmount = liveTotal;

        if (pc.totalAmount >= required) {
            Location zoneLoc = dropped.getLocation().clone();
            pendingChums.remove(player.getUniqueId());

            // Khóa không cho bất kỳ ai hay hopper nhặt lại, rồi xóa sạch đúng số thịt đã hiến tế
            int remainingToConsume = required;
            for (Item itemEnt : liveItems) {
                if (remainingToConsume <= 0) break;
                int amt = itemEnt.getItemStack().getAmount();
                if (amt <= remainingToConsume) {
                    remainingToConsume -= amt;
                    itemEnt.setPickupDelay(Integer.MAX_VALUE);
                    itemEnt.setCanMobPickup(false);
                    itemEnt.remove();
                } else {
                    ItemStack leftover = itemEnt.getItemStack().clone();
                    leftover.setAmount(amt - remainingToConsume);
                    itemEnt.setItemStack(leftover);
                    remainingToConsume = 0;
                }
            }

            long durationSec = Math.max(60, config.main().getLong("v5-mechanics.chum-zone-duration-seconds", 240));
            activeChumZones.add(new ChumZone(zoneLoc, player.getUniqueId(), now + durationSec * 1000L));
            player.playSound(player.getLocation(), Sound.ENTITY_DOLPHIN_SPLASH, 1.0f, 0.8f);
            player.playSound(player.getLocation(), Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 0.7f, 1.2f);
            player.sendMessage(MM.deserialize(config.prefix()
                    + "<#F43F5E><bold>🩸 KÍCH HOẠT VÙNG THÍNH HUYẾT TẾ!</bold> <white>Đã hiến tế 3 stack thịt sống — tăng mạnh tỉ lệ <gold>Cá Biến Dị & Boss</gold> trong <yellow>"
                    + (durationSec / 60) + " phút</yellow>!"));
        } else if (pc.totalAmount >= 64 && pc.totalAmount % 64 < stack.getAmount()) {
            player.sendActionBar(MM.deserialize("<#F43F5E>🩸 Thả thính: <white>" + pc.totalAmount + "/" + required + " thịt sống"));
        }
    }

    private void tickChumZones() {
        long now = System.currentTimeMillis();
        Iterator<ChumZone> it = activeChumZones.iterator();
        while (it.hasNext()) {
            ChumZone z = it.next();
            if (z.expiresAtMs <= now || z.center.getWorld() == null) {
                it.remove();
                continue;
            }
            z.center.getWorld().spawnParticle(Particle.CRIMSON_SPORE, z.center.clone().add(0, 0.4, 0), 12, 3.0, 0.3, 3.0, 0.02);
            z.center.getWorld().spawnParticle(Particle.BUBBLE_POP, z.center.clone().add(0, 0.2, 0), 8, 2.5, 0.2, 2.5, 0.03);
        }
        pendingChums.entrySet().removeIf(e -> (now - e.getValue().lastDropMs) > 50_000L);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareBaitCraft(PrepareItemCraftEvent event) {
        CraftingInventory inv = event.getInventory();
        ItemStack res = inv.getResult();
        if (res == null && event.getRecipe() != null) res = event.getRecipe().getResult();
        BaitType bt = getBaitType(res);
        if (bt == null) return;
        if (!verifyRequiredDropMaterials(Arrays.asList(bt.shape()), bt.ingredients(), inv.getMatrix())) {
            inv.setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCraftBait(CraftItemEvent event) {
        ItemStack res = event.getCurrentItem();
        if (res == null && event.getRecipe() != null) res = event.getRecipe().getResult();
        BaitType bt = getBaitType(res);
        if (bt == null) return;
        if (!verifyRequiredDropMaterials(Arrays.asList(bt.shape()), bt.ingredients(), event.getInventory().getMatrix())) {
            event.setCancelled(true);
            event.getInventory().setResult(null);
            if (event.getWhoClicked() instanceof Player p) {
                p.sendMessage(MM.deserialize(config.prefix()
                        + "<red>Cần đúng nguyên liệu Boss rơi ra (Răng Thủy Quái / Vây Cổ Đại...), không thể dùng vật phẩm Vanilla thường!"));
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCrafterBaitCraft(CrafterCraftEvent event) {
        BaitType bt = getBaitType(event.getResult());
        if (bt == null) return;
        ItemStack[] matrix = (event.getBlock().getState() instanceof org.bukkit.block.Crafter crafter)
                ? crafter.getInventory().getContents()
                : new ItemStack[0];
        if (!verifyRequiredDropMaterials(Arrays.asList(bt.shape()), bt.ingredients(), matrix)) {
            event.setCancelled(true);
        }
    }
}
