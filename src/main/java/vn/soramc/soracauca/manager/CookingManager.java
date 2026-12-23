package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.inventory.FurnaceBurnEvent;
import org.bukkit.event.inventory.FurnaceSmeltEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.CampfireRecipe;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishSpecies;
import vn.soramc.soracauca.model.SizeTier;

/**
 * Đăng ký công thức nướng cho TROPICAL_FISH và PUFFERFISH trên Furnace/Smoker/Campfire
 * để MỌI loài cá đều nướng được và giữ nguyên tên + PDC + nhận buff khi ăn.
 */
public final class CookingManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final ConfigManager config;
    private final FishManager fishManager;
    private final java.util.Map<java.util.UUID, Long> buffCooldowns = new java.util.concurrent.ConcurrentHashMap<>();

    public CookingManager(SoracaucaPlugin plugin, ConfigManager config, FishManager fishManager) {
        this.config = config;
        this.fishManager = fishManager;
        registerExtraCookRecipes(plugin);
    }

    private void registerExtraCookRecipes(SoracaucaPlugin plugin) {
        java.util.Set<Material> registered = new java.util.HashSet<>();
        registered.add(Material.COD);
        registered.add(Material.SALMON);
        for (FishSpecies sp : fishManager.allSpecies()) {
            Material rawMat = sp.rawMaterial();
            if (rawMat != null && registered.add(rawMat)) {
                Material outMat = sp.cookedMaterial() != null ? sp.cookedMaterial() : Material.COOKED_COD;
                addCookTriplet(plugin, "cook_" + rawMat.name().toLowerCase(java.util.Locale.ROOT), rawMat, outMat);
            }
        }
        if (registered.add(Material.TROPICAL_FISH)) addCookTriplet(plugin, "cook_tropical", Material.TROPICAL_FISH, Material.COOKED_SALMON);
        if (registered.add(Material.PUFFERFISH)) addCookTriplet(plugin, "cook_puffer", Material.PUFFERFISH, Material.COOKED_COD);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFurnaceBurn(FurnaceBurnEvent event) {
        if (event.getBlock().getState() instanceof org.bukkit.block.Furnace furnace) {
            ItemStack src = furnace.getInventory().getSmelting();
            ItemStack res = furnace.getInventory().getResult();
            if (fishManager.parseFish(src) != null && res != null && res.getType() != Material.AIR) {
                event.setCancelled(true); // Không đốt nhiên liệu vô ích khi ô kết quả đang có cá chín
            }
        }
    }

    private void addCookTriplet(SoracaucaPlugin plugin, String keyPrefix, Material input, Material output) {
        ItemStack out = new ItemStack(output);
        Bukkit.addRecipe(new FurnaceRecipe(new NamespacedKey(plugin, keyPrefix + "_furnace"), out, input, 0.35f, 200));
        Bukkit.addRecipe(new SmokingRecipe(new NamespacedKey(plugin, keyPrefix + "_smoker"), out, input, 0.35f, 100));
        Bukkit.addRecipe(new CampfireRecipe(new NamespacedKey(plugin, keyPrefix + "_campfire"), out, input, 0.35f, 600));
    }

    @EventHandler(ignoreCancelled = true)
    public void onFurnaceSmelt(FurnaceSmeltEvent event) {
        ItemStack cooked = fishManager.cookFish(event.getSource());
        if (cooked != null) {
            if (event.getBlock().getState() instanceof org.bukkit.block.Furnace furnace) {
                ItemStack existing = furnace.getInventory().getResult();
                if (existing != null && existing.getType() != Material.AIR) {
                    event.setCancelled(true); // Chống mất cá khi ô kết quả đang chứa cá chín khác
                    return;
                }
            }
            event.setResult(cooked);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCampfireCook(BlockCookEvent event) {
        if (event instanceof FurnaceSmeltEvent) return; // Đã xử lý ở onFurnaceSmelt
        ItemStack cooked = fishManager.cookFish(event.getSource());
        if (cooked != null) {
            event.setResult(cooked);
        }
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onEatFish(PlayerItemConsumeEvent event) {
        CaughtFish fish = fishManager.parseFish(event.getItem());
        if (fish == null) return;

        Player player = event.getPlayer();
        FishSpecies sp = fishManager.getSpecies(fish.speciesId());

        int bonusFood = fish.cooked() ? (fish.sizeTier().isAtLeast(SizeTier.COW) ? 10 : 4) : 1;
        player.setFoodLevel(Math.min(20, player.getFoodLevel() + bonusFood));
        player.setSaturation(Math.min(20f, player.getSaturation() + (fish.cooked() ? 8.0f : 2.0f)));

        if (fish.cooked() && sp != null && !sp.eatEffects().isEmpty()) {
            long now = System.currentTimeMillis();
            long cdSec = Math.max(0L, config.main().getLong("v3-mechanics.cooked-fish-buff-cooldown-seconds", 15L));
            long readyAt = buffCooldowns.getOrDefault(player.getUniqueId(), 0L);
            if (cdSec > 0 && now < readyAt) {
                long left = (readyAt - now + 999) / 1000;
                player.sendActionBar(MM.deserialize("<yellow>Bạn vẫn no bụng — hồi buff cá nướng còn <white>" + left + "s"));
                return;
            }
            buffCooldowns.entrySet().removeIf(e -> e.getValue() < now);
            if (cdSec > 0) buffCooldowns.put(player.getUniqueId(), now + cdSec * 1000L);
            for (String raw : sp.eatEffects()) {
                String[] parts = raw.split(":");
                if (parts.length < 3) continue;
                NamespacedKey effKey = NamespacedKey.fromString("minecraft:" + parts[0].trim().toLowerCase(java.util.Locale.ROOT));
                PotionEffectType type = effKey != null ? Registry.MOB_EFFECT.get(effKey) : null;
                if (type == null) continue;
                try {
                    int amp = Math.max(0, Integer.parseInt(parts[1].trim()));
                    int dur = Math.max(1, Integer.parseInt(parts[2].trim()));
                    player.addPotionEffect(new PotionEffect(type, dur, amp));
                } catch (NumberFormatException ignored) {}
            }
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_BURP, 1.0f, 1.1f);
            player.sendMessage(MM.deserialize(config.prefix() + "<gold>✦ Bạn đã thưởng thức <white>"
                    + fish.effectiveName().replace("<", "").replace(">", "") + " <gold>và nhận buff đặc biệt!"));
        }
    }
}
