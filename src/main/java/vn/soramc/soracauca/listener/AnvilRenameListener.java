package vn.soramc.soracauca.listener;

import org.bukkit.Material;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.inventory.ItemStack;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.FishManager;
import vn.soramc.soracauca.manager.RodManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.RodTier;

import java.util.Locale;
import java.util.Map;

public final class AnvilRenameListener implements Listener {
    private final ConfigManager config;
    private final FishManager fishManager;
    private final RodManager rodManager;

    public AnvilRenameListener(ConfigManager config, FishManager fishManager, RodManager rodManager) {
        this.config = config;
        this.fishManager = fishManager;
        this.rodManager = rodManager;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepareGrindstone(PrepareGrindstoneEvent event) {
        ItemStack upper = event.getInventory().getUpperItem();
        ItemStack lower = event.getInventory().getLowerItem();
        if (isProtectedFromGrindstone(upper) || isProtectedFromGrindstone(lower)) {
            event.setResult(null);
        }
    }

    private boolean isProtectedFromGrindstone(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        RodTier rod = rodManager.getRodTier(item);
        if (rod != null && rod.builtinEnchants() != null && !rod.builtinEnchants().isEmpty()) {
            return true;
        }
        var pdc = item.getItemMeta().getPersistentDataContainer();
        for (var key : pdc.getKeys()) {
            if ("fish_armor_slot".equals(key.getKey()) || "upgrade_level".equals(key.getKey())) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onAnvil(PrepareAnvilEvent event) {
        ItemStack first = event.getInventory().getFirstItem();
        ItemStack second = event.getInventory().getSecondItem();

        // Bảo vệ Cần Câu Soracauca trên Đe: cho phép ghép Sách Enchant, chặn ghép sai bậc / sửa bằng cần thường
        RodTier rod1 = rodManager.getRodTier(first);
        RodTier rod2 = rodManager.getRodTier(second);
        if (rod1 != null || rod2 != null) {
            if (second != null && second.getType() == Material.FISHING_ROD) {
                if (rod1 == null || rod2 == null || !rod1.id().equals(rod2.id())) {
                    event.setResult(null);
                    return;
                }
            }
            // Bảo toàn Enchant siêu cấp (Lure 4/5, Unbreaking 4/5, Luck of the Sea 4/5) khỏi bị vanilla Anvil kẹp về cấp 3
            ItemStack result = event.getResult();
            if (result != null && !result.getType().isAir() && first != null && rod1 != null) {
                boolean patched = false;
                ItemStack safeResult = result.clone();
                for (Map.Entry<Enchantment, Integer> e : first.getEnchantments().entrySet()) {
                    if (e.getValue() > safeResult.getEnchantmentLevel(e.getKey())) {
                        safeResult.addUnsafeEnchantment(e.getKey(), e.getValue());
                        patched = true;
                    }
                }
                if (rod2 != null && second != null) {
                    for (Map.Entry<Enchantment, Integer> e : second.getEnchantments().entrySet()) {
                        if (e.getValue() > safeResult.getEnchantmentLevel(e.getKey())) {
                            safeResult.addUnsafeEnchantment(e.getKey(), e.getValue());
                            patched = true;
                        }
                    }
                }
                if (patched) {
                    event.setResult(safeResult);
                }
            }
            return;
        }

        CaughtFish fish = fishManager.parseFish(first);
        if (fish == null) return;

        // Không cho ghép sách/item thứ 2 lên cá
        if (second != null && second.getType() != Material.AIR) {
            event.setResult(null);
            return;
        }

        String renameText = event.getView().getRenameText();
        if (renameText == null || renameText.isBlank()) {
            event.setResult(null);
            return;
        }

        // Loại bỏ đuôi [Đã Nướng] nếu có để tránh nhân bản [Đã Nướng] [Đã Nướng]
        String trimmed = renameText.replaceAll("(?i)\\[đã nướng\\]", "").trim();
        int maxLen = config.main().getInt("rename.max-length", 32);
        String clean = FishManager.stripLegacyAndEscape(trimmed, false);
        String plain = FishManager.plainTextOnly(clean);
        if (trimmed.length() > maxLen * 3 || plain.isBlank() || plain.length() > maxLen) {
            event.setResult(null);
            return;
        }
        String lower = plain.toLowerCase(Locale.ROOT);
        for (String blocked : config.blockedRenameWords()) {
            if (lower.contains(blocked.toLowerCase(Locale.ROOT))) {
                event.setResult(null);
                return;
            }
        }
        event.getView().setRepairCost(1);
        event.setResult(fishManager.renameFish(first, clean));
    }
}
