package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.List;

/**
 * v5.6.0: Chế Biến Hải Sản lấy Buff Survival (/ca nauan).
 * Ghép cá hiếm + nguyên liệu Boss Drop thành 5 món ăn đặc biệt cộng buff thực chiến 15–30 phút.
 */
public final class SeafoodCookingGuiManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    public enum SeafoodDish {
        SASHIMI_OCEAN("sashimi_ocean", "<aqua><bold>🍣 Sashimi Cá Biển Sâu", Material.COOKED_SALMON,
                50.0, BaitAndDropManager.DropMaterial.OCEAN_PEARL, 20,
                "Thở Dưới Nước + Tầm Nhìn Đêm (20 phút)"),
        SHARK_FIN_SOUP("shark_fin_soup", "<gold><bold>🍲 Súp Vây Cá Thượng Hạng", Material.RABBIT_STEW,
                200.0, BaitAndDropManager.DropMaterial.ANCIENT_FIN, 20,
                "Đào Nhanh II (Haste II) + Tốc Độ I (20 phút)"),
        CROC_HOTPOT("croc_hotpot", "<red><bold>🔥 Lẩu Cá Sấu Cay Nồng", Material.BEETROOT_SOUP,
                500.0, BaitAndDropManager.DropMaterial.BOSS_FANG, 15,
                "Sức Mạnh II (Strength II) + Hấp Thụ II (15 phút)"),
        LAVA_GRILL("lava_grill", "<#FF6D00><bold>🌋 Cá Nướng Dung Nham", Material.COOKED_COD,
                150.0, BaitAndDropManager.DropMaterial.INFERNAL_CORE, 30,
                "Kháng Lửa + Hồi Phục I (30 phút)"),
        VOID_FEAST("void_feast", "<light_purple><bold>✨ Tiệc Hải Sản Hư Không", Material.GOLDEN_CARROT,
                800.0, BaitAndDropManager.DropMaterial.VOID_CRYSTAL, 25,
                "Kháng Sát Thương I + Haste II + Speed II (25 phút)");

        private final String id;
        private final String displayName;
        private final Material material;
        private final double minFishKg;
        private final BaitAndDropManager.DropMaterial requiredDrop;
        private final int durationMinutes;
        private final String buffSummary;

        SeafoodDish(String id, String displayName, Material material, double minFishKg,
                    BaitAndDropManager.DropMaterial requiredDrop, int durationMinutes, String buffSummary) {
            this.id = id;
            this.displayName = displayName;
            this.material = material;
            this.minFishKg = minFishKg;
            this.requiredDrop = requiredDrop;
            this.durationMinutes = durationMinutes;
            this.buffSummary = buffSummary;
        }

        public String id() { return id; }
        public String displayName() { return displayName; }
        public Material material() { return material; }
        public double minFishKg() { return minFishKg; }
        public BaitAndDropManager.DropMaterial requiredDrop() { return requiredDrop; }
        public int durationMinutes() { return durationMinutes; }
        public String buffSummary() { return buffSummary; }

        public static SeafoodDish fromId(String id) {
            if (id == null) return null;
            for (SeafoodDish d : values()) {
                if (d.id.equalsIgnoreCase(id)) return d;
            }
            return null;
        }
    }

    private static final class CookHolder implements InventoryHolder {
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private final PdcKeys keys;
    private final FishManager fishManager;

    public SeafoodCookingGuiManager(SoracaucaPlugin plugin, ConfigManager config, PdcKeys keys, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.keys = keys;
        this.fishManager = fishManager;
    }

    public void openGui(Player player) {
        CookHolder holder = new CookHolder();
        Inventory inv = Bukkit.createInventory(holder, 27, MM.deserialize("<#D84315><bold>🍳 BẾP CHẾ BIẾN HẢI SẢN"));
        holder.inv = inv;

        int[] slots = {11, 12, 13, 14, 15};
        SeafoodDish[] dishes = SeafoodDish.values();
        for (int i = 0; i < dishes.length; i++) {
            inv.setItem(slots[i], createRecipeIcon(dishes[i]));
        }
        player.openInventory(inv);
    }

    private ItemStack createRecipeIcon(SeafoodDish dish) {
        ItemStack item = new ItemStack(dish.material());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(dish.displayName()).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                MM.deserialize("<gray>Nguyên liệu cần trong túi:").decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<white>• 1x Cá bất kỳ >= <aqua>" + FishManager.formatNumber(dish.minFishKg()) + " kg").decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<white>• 1x " + dish.requiredDrop().displayName()).decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<gold>✦ Buff khi ăn: <green>" + dish.buffSummary()).decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<yellow>▶ Bấm để chế biến ngay!").decoration(TextDecoration.ITALIC, false)
        ));
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack createDishItem(SeafoodDish dish) {
        ItemStack item = new ItemStack(dish.material());
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(dish.displayName()).decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                MM.deserialize("<gray>Món ăn đặc sản Soracauca.").decoration(TextDecoration.ITALIC, false),
                MM.deserialize("<gold>✦ Buff Survival: <green>" + dish.buffSummary()).decoration(TextDecoration.ITALIC, false)
        ));
        meta.getPersistentDataContainer().set(keys.seafoodDishId, PersistentDataType.STRING, dish.id());
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof CookHolder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        int slot = event.getRawSlot();
        int idx = slot - 11;
        SeafoodDish[] dishes = SeafoodDish.values();
        if (idx < 0 || idx >= dishes.length) return;

        SeafoodDish dish = dishes[idx];
        int fishSlot = findQualifyingFishSlot(player, dish.minFishKg());
        int matSlot = findDropMaterialSlot(player, dish.requiredDrop());
        if (fishSlot < 0 || matSlot < 0) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn thiếu nguyên liệu! Cần 1 con cá >= <aqua>"
                    + FishManager.formatNumber(dish.minFishKg()) + " kg <red>và 1x " + dish.requiredDrop().displayName() + "<red>."));
            return;
        }

        consumeOne(player, fishSlot);
        consumeOne(player, matSlot);
        ItemStack result = createDishItem(dish);
        player.getInventory().addItem(result).values()
                .forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
        player.playSound(player.getLocation(), Sound.BLOCK_BREWING_STAND_BREW, 1.0f, 1.2f);
        player.sendMessage(MM.deserialize(config.prefix() + "<green><bold>✔ ĐÃ CHẾ BIẾN:</bold> " + dish.displayName()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onConsumeDish(PlayerItemConsumeEvent event) {
        ItemStack item = event.getItem();
        if (item == null || !item.hasItemMeta()) return;
        String id = item.getItemMeta().getPersistentDataContainer().get(keys.seafoodDishId, PersistentDataType.STRING);
        SeafoodDish dish = SeafoodDish.fromId(id);
        if (dish == null) return;

        Player player = event.getPlayer();
        int ticks = dish.durationMinutes() * 60 * 20;
        switch (dish) {
            case SASHIMI_OCEAN -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, ticks, 0));
                player.addPotionEffect(new PotionEffect(PotionEffectType.NIGHT_VISION, ticks, 0));
            }
            case SHARK_FIN_SOUP -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, ticks, 1));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 0));
            }
            case CROC_HOTPOT -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, ticks, 1));
                player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, ticks, 1));
            }
            case LAVA_GRILL -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, ticks, 0));
                player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, ticks, 0));
            }
            case VOID_FEAST -> {
                player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, ticks, 0));
                player.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, ticks, 1));
                player.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, 1));
            }
        }
        player.setFoodLevel(20);
        player.setSaturation(20f);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, 1.0f, 1.05f);
        player.sendMessage(MM.deserialize(config.prefix() + "<gold>✦ Thưởng thức " + dish.displayName()
                + " <gold>— nhận buff: <green>" + dish.buffSummary()));
    }

    private int findQualifyingFishSlot(Player player, double minKg) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            CaughtFish cf = fishManager.parseFish(contents[i]);
            if (cf != null && cf.weightKg() >= minKg && !cf.netherStar() && !cf.cooked() && !cf.isRenamed() && !AxolotlMountManager.AXOLOTL_SPECIES_ID.equalsIgnoreCase(cf.speciesId())) {
                return i;
            }
        }
        return -1;
    }

    private int findDropMaterialSlot(Player player, BaitAndDropManager.DropMaterial target) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || !it.hasItemMeta()) continue;
            String id = it.getItemMeta().getPersistentDataContainer().get(keys.dropMaterialId, PersistentDataType.STRING);
            if (id != null && id.equalsIgnoreCase(target.id())) return i;
        }
        return -1;
    }

    private static void consumeOne(Player player, int slot) {
        ItemStack it = player.getInventory().getItem(slot);
        if (it == null) return;
        if (it.getAmount() <= 1) player.getInventory().setItem(slot, null);
        else it.setAmount(it.getAmount() - 1);
    }
}
