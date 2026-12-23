package vn.soramc.soracauca.manager;

import org.bukkit.event.player.PlayerQuitEvent;

import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GUI /banca 54 ô sạch sẽ (không lót kính màu ô trống, chống dupe/mất đồ tuyệt đối).
 */
public final class SellGuiManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final int SLOT_ARMOR_CRAFT = 45;
    private static final int SLOT_CODEX = 46;
    private static final int SLOT_INFO = 47;
    private static final int SLOT_CONFIRM = 49;
    private static final int SLOT_QUICK_SELL = 51;
    private static final int SLOT_BAIT_SHOP = 52;
    private static final int SLOT_UPGRADE = 53;

    private final SoracaucaPlugin plugin;
    private final ConfigManager config;
    private static final double BAIT_CONFIRM_THRESHOLD = 500_000.0;
    private static final long BAIT_CONFIRM_WINDOW_MS = 5_000L;

    private record PendingBaitConfirm(String baitId, long expiresAtMs) {}

    private final java.util.Map<java.util.UUID, Long> baitBuyCooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<java.util.UUID, PendingBaitConfirm> pendingBaitConfirms = new java.util.concurrent.ConcurrentHashMap<>();
    private final FishManager fishManager;

    public static boolean requiresTwoStepConfirm(double price, double threshold) {
        return Double.isFinite(price) && price >= threshold;
    }

    private static final class SellHolder implements InventoryHolder {
        private Inventory inv;
        private boolean processing;
        @Override public Inventory getInventory() { return inv; }
    }

    private static final class BaitShopHolder implements InventoryHolder {
        private Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    public SellGuiManager(SoracaucaPlugin plugin, ConfigManager config, FishManager fishManager) {
        this.plugin = plugin;
        this.config = config;
        this.fishManager = fishManager;
    }

    public static double sanitizeSellPrice(double unitPrice, int amount, double maxCap) {
        if (amount <= 0) return 0.0;
        double unit = FishManager.sanitizePrice(unitPrice, maxCap);
        if (unit <= 0.0) return 0.0;
        double subtotal = unit * amount;
        return Double.isFinite(subtotal) && subtotal > 0.0 ? subtotal : 0.0;
    }

    public void openGui(Player player) {
        if (plugin.sessionManager() != null && plugin.sessionManager().hasActiveSession(player.getUniqueId())) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Không thể mở chợ bán cá khi đang kéo cá khủng!"));
            return;
        }
        SellHolder holder = new SellHolder();
        Inventory inv = Bukkit.createInventory(holder, 54, MM.deserialize("<#00838F><bold>⚖ CHỢ BÁN CÁ SORACAUCA"));
        holder.inv = inv;
        refreshFooter(inv, player);
        player.openInventory(inv);
    }

    public void closeAllOnDisable() {
        baitBuyCooldowns.clear();
        pendingBaitConfirms.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            Inventory top = player.getOpenInventory().getTopInventory();
            if (top.getHolder() instanceof SellHolder) {
                for (int i = 0; i < top.getSize(); i++) {
                    if (i >= 45) continue;
                    ItemStack item = top.getItem(i);
                    if (item != null && item.getType() != Material.AIR) {
                        top.setItem(i, null);
                        if (player.isDead()) {
                            player.getWorld().dropItemNaturally(player.getLocation(), item);
                        } else {
                            Map<Integer, ItemStack> left = player.getInventory().addItem(item);
                            left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                        }
                    }
                }
                player.closeInventory();
            }
        }
    }

    
    private double computeDynamicSellUnitPrice(CaughtFish fish, double maxCap) {
        double base = FishManager.sanitizePrice(fish.price(), maxCap);
        double marketMult = plugin.dynamicMarketManager() != null ? plugin.dynamicMarketManager().getPriceMultiplier(fish) : 1.0;
        double weatherMult = plugin.weatherTimeManager() != null ? plugin.weatherTimeManager().getSellBonusMultiplier(fish) : 1.0;
        double adjusted = Math.round(base * marketMult * weatherMult);
        return Math.min(maxCap * 3.5, Math.max(0.0, adjusted));
    }

    private double getPlayerSellBonus(Player player) {
        if (player == null || plugin.statsManager() == null) return 0.0;
        return plugin.statsManager().getCodexSellBonus(player.getUniqueId(), fishManager.allSpecies().size());
    }

    private void refreshFooter(Inventory inv, Player viewer) {
        double maxCap = config.main().getDouble("economy.max-price", 20_000.0);
        double total = 0.0;
        int count = 0;
        for (int i = 0; i < 45; i++) {
            ItemStack item = inv.getItem(i);
            CaughtFish fish = fishManager.parseFish(item);
            if (fish != null && item != null) {
                double sub = computeDynamicSellUnitPrice(fish, maxCap) * item.getAmount();
                if (sub > 0.0) {
                    total += sub;
                    count += item.getAmount();
                }
            }
        }
        double codexBonus = getPlayerSellBonus(viewer);
        double finalTotal = Math.round(total * (1.0 + codexBonus));
        List<String> infoLore = new ArrayList<>();
        infoLore.add("<gray>Số cá đã đặt lên: <white>" + count + " con");
        infoLore.add("<gray>Ước tính nhận được: <green><bold>" + FishManager.formatNumber(finalTotal) + "$");
        if (codexBonus > 0.0) {
            infoLore.add("<aqua>✦ Buff Sổ Tay: <green>+" + (int) Math.round(codexBonus * 100.0) + "% giá bán");
        }
        if (plugin.dynamicMarketManager() != null) {
            infoLore.add("<gold>📈 Sốt Giá: <yellow>" + plugin.dynamicMarketManager().getFormattedSummary());
        }
        infoLore.add("<dark_gray>Đóng rương chưa bán sẽ tự trả lại cá.");
        inv.setItem(SLOT_INFO, button(Material.GOLD_INGOT,
                "<yellow><bold>Tổng Giá Trị Hiện Tại", infoLore));
        inv.setItem(SLOT_CONFIRM, button(Material.EMERALD,
                "<green><bold>✔ XÁC NHẬN BÁN CÁ",
                List.of("<gray>Bấm để bán toàn bộ cá đang đặt trong khung.")));
        inv.setItem(SLOT_CODEX, button(Material.BOOK,
                "<aqua><bold>📖 SỔ TAY CÁ & DANH HIỆU",
                List.of(
                        "<gray>Xem đủ toàn bộ loài cá, giá bán & Tag danh hiệu.",
                        "<yellow>▶ Bấm để mở Sổ Tay Cá!"
                )));
        inv.setItem(SLOT_QUICK_SELL, button(Material.CHEST,
                "<aqua><bold>⚡ BÁN NHANH TRONG TÚI",
                List.of(
                        "<gray>Bán toàn bộ cá trong túi đồ của bạn.",
                        "<yellow>Tự bảo vệ: <gray>Cá đã đặt tên & Cá Ngậm Sao Nether."
                )));
        inv.setItem(SLOT_ARMOR_CRAFT, button(Material.NETHERITE_CHESTPLATE,
                "<#4FC3F7><bold>🛡 CHẾ TẠO 4×4 (GIÁP & CẦN 16–18)",
                List.of(
                        "<gray>Rèn Giáp Cá ẩn cấp & 3 Cần Siêu Cấp 16–18 (Enchant sẵn) (Lưới 4×4).",
                        "<gray>Random 4 cấp màu Trim: <green>Xanh<gray>/<red>Đỏ<gray>/<light_purple>Tím<gray>/<gold>Vàng",
                        "<yellow>▶ Bấm để mở Bàn Chế 4×4 (/ca craft)!"
                )));
        inv.setItem(SLOT_BAIT_SHOP, button(Material.NETHER_STAR,
                "<gold><bold>🪱 MUA MỒI CÂU CAO CẤP",
                List.of(
                        "<gray>Mua trực tiếp 5 bậc mồi (500K$ – 2M$/mồi).",
                        "<gray>Tăng tốc cắn, xuất hiện Boss & tỉ lệ bắt!",
                        "<yellow>▶ Bấm để mở Shop Mồi!"
                )));
        inv.setItem(SLOT_UPGRADE, button(Material.ANVIL,
                "<gradient:#FFD54F:#FF8F00><bold>⚒ CƯỜNG HÓA CẦN & GIÁP (COIN)",
                List.of(
                        "<gray>Nâng cấp Cần Câu & Giáp Cá (Tối đa +10).",
                        "<gray>Ngẫu nhiên: <gold>2 Coin <gray>• Chỉ định: <gold>5–10 Coin",
                        "<yellow>▶ Bấm để mở Lò Cường Hóa (/ca upgrade)!"
                )));
    }

    private ItemStack button(Material mat, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        meta.lore(loreLines.stream()
                .map(s -> MM.deserialize(s).decoration(TextDecoration.ITALIC, false))
                .toList());
        item.setItemMeta(meta);
        return item;
    }

    public void openBaitShop(Player player) {
        if (plugin.sessionManager() != null && plugin.sessionManager().hasActiveSession(player.getUniqueId())) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Không thể mở Shop Mồi khi đang kéo cá khủng!"));
            return;
        }
        BaitShopHolder holder = new BaitShopHolder();
        Inventory inv = Bukkit.createInventory(holder, 36, MM.deserialize("<#B45309><bold>🪱 SHOP MỒI & CÔNG THỨC MỒI"));
        holder.inv = inv;

        int[] slots = {11, 12, 13, 14, 15};
        int[] recipeSlots = {20, 21, 22, 23, 24};
        BaitAndDropManager.BaitType[] baits = BaitAndDropManager.BaitType.values();
        for (int i = 0; i < Math.min(slots.length, baits.length); i++) {
            BaitAndDropManager.BaitType bt = baits[i];
            ItemStack display = plugin.baitAndDropManager().createBaitItem(bt, 1);
            ItemMeta meta = display.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(MM.deserialize("<green><bold>▶ Bấm để mua 1 cái (" + FishManager.formatNumber(bt.shopPrice()) + "$)")
                    .decoration(TextDecoration.ITALIC, false));
            lore.add(MM.deserialize("<gray>Chuột phải hoặc bấm Bàn Chế Tạo bên dưới để xem công thức")
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            display.setItemMeta(meta);
            inv.setItem(slots[i], display);
            inv.setItem(recipeSlots[i], button(Material.CRAFTING_TABLE, "<yellow>⚒ Công thức: " + bt.displayName(),
                    List.of("<gray>Bấm để xem lưới chế tạo 3x3")));
        }
        inv.setItem(31, button(Material.ARROW, "<yellow>◀ Quay lại Chợ Bán Cá (/banca)", List.of()));
        player.openInventory(inv);
    }

    private void handleBaitShopClick(Player player, int rawSlot, ClickType clickType) {
        if (rawSlot == 31) {
            openGui(player);
            return;
        }
        BaitAndDropManager.BaitType[] baits = BaitAndDropManager.BaitType.values();
        if (rawSlot >= 20 && rawSlot <= 24) {
            int rIdx = rawSlot - 20;
            if (rIdx >= 0 && rIdx < baits.length) {
                plugin.menuGuiManager().openBaitRecipeDetail(player, baits[rIdx]);
            }
            return;
        }
        int idx = rawSlot - 11;
        if (idx >= 0 && idx < baits.length && clickType == ClickType.RIGHT) {
            plugin.menuGuiManager().openBaitRecipeDetail(player, baits[idx]);
            return;
        }
        if (idx < 0 || idx >= baits.length) return;
        BaitAndDropManager.BaitType chosen = baits[idx];
        if (plugin.economy() == null) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Lỗi: Máy chủ chưa kết nối Vault Economy!"));
            return;
        }
        double price = chosen.shopPrice();
        if (!plugin.economy().has(player, price)) {
            pendingBaitConfirms.remove(player.getUniqueId());
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.9f, 1.0f);
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn không đủ <gold>" + FishManager.formatNumber(price) + "$ <red>để mua " + chosen.displayName() + "<red>!"));
            return;
        }
        if (requiresTwoStepConfirm(price, BAIT_CONFIRM_THRESHOLD)) {
            long nowMs = System.currentTimeMillis();
            PendingBaitConfirm pending = pendingBaitConfirms.get(player.getUniqueId());
            if (pending == null || !pending.baitId().equals(chosen.id()) || pending.expiresAtMs() < nowMs) {
                pendingBaitConfirms.put(player.getUniqueId(), new PendingBaitConfirm(chosen.id(), nowMs + BAIT_CONFIRM_WINDOW_MS));
                player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.9f, 1.25f);
                player.sendMessage(MM.deserialize(config.prefix()
                        + "<yellow><bold>⚠ XÁC NHẬN MUA:</bold> <white>Bấm lại vào " + chosen.displayName()
                        + " <white>trong <yellow>5 giây <white>để xác nhận mua với giá <gold>" + FishManager.formatNumber(price) + "$<white>!"));
                return;
            }
            pendingBaitConfirms.remove(player.getUniqueId());
        }
        var resp = plugin.economy().withdrawPlayer(player, price);
        if (resp == null || !resp.transactionSuccess()) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Giao dịch trừ tiền thất bại, vui lòng thử lại!"));
            return;
        }
        ItemStack baitItem = plugin.baitAndDropManager().createBaitItem(chosen, 1);
        Map<Integer, ItemStack> left = player.getInventory().addItem(baitItem);
        left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.3f);
        player.sendMessage(MM.deserialize(config.prefix() + "<green>Đã mua 1x " + chosen.displayName()
                + " <green>với giá <gold>" + FishManager.formatNumber(price) + "$<green>!"));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof BaitShopHolder) {
            event.setCancelled(true);
            if (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT) return;
            if (event.getWhoClicked() instanceof Player player) {
                long nowMs = System.currentTimeMillis();
                Long prev = baitBuyCooldowns.get(player.getUniqueId());
                if (prev != null && (nowMs - prev) < 250L) return;
                baitBuyCooldowns.put(player.getUniqueId(), nowMs);
                handleBaitShopClick(player, event.getRawSlot(), event.getClick());
            }
            return;
        }
        if (!(event.getInventory().getHolder() instanceof SellHolder holder)) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (holder.processing) {
            event.setCancelled(true);
            return;
        }

        int raw = event.getRawSlot();
        if (event.isShiftClick() && raw >= 54) {
            boolean hasFreeTopSlot = false;
            for (int i = 0; i < 45; i++) {
                ItemStack st = event.getInventory().getItem(i);
                if (st == null || st.getType() == Material.AIR) {
                    hasFreeTopSlot = true;
                    break;
                }
            }
            if (!hasFreeTopSlot) {
                event.setCancelled(true);
                return;
            }
        }
        if (raw >= 45 && raw < 54) {
            event.setCancelled(true);
            if (raw == SLOT_CONFIRM) {
                sellPlacedFish(player, event.getInventory(), holder);
            } else if (raw == SLOT_QUICK_SELL) {
                quickSellInventory(player, holder);
            } else if (raw == SLOT_CODEX) {
                plugin.menuGuiManager().openFishCodex(player, 0, true);
            } else if (raw == SLOT_ARMOR_CRAFT) {
                plugin.craftUpgradeGuiManager().openCraft4x4(player, true);
            } else if (raw == SLOT_BAIT_SHOP) {
                openBaitShop(player);
            } else if (raw == SLOT_UPGRADE) {
                plugin.craftUpgradeGuiManager().openUpgradeGui(player, true);
            }
            return;
        }

        // Chặn gom stack / double-click / hotbar swap / offhand swap với đồ không phải cá
        if (event.getAction() == InventoryAction.COLLECT_TO_CURSOR || event.getClick() == ClickType.DOUBLE_CLICK) {
            event.setCancelled(true);
            return;
        }
        if (raw >= 0 && raw < 45) {
            if (event.getClick() == ClickType.NUMBER_KEY) {
                int hotbar = event.getHotbarButton();
                ItemStack hbItem = hotbar >= 0 ? player.getInventory().getItem(hotbar) : null;
                if (hbItem != null && hbItem.getType() != Material.AIR && fishManager.parseFish(hbItem) == null) {
                    event.setCancelled(true);
                    return;
                }
            } else if (event.getClick() == ClickType.SWAP_OFFHAND) {
                ItemStack off = player.getInventory().getItemInOffHand();
                if (off.getType() != Material.AIR && fishManager.parseFish(off) == null) {
                    event.setCancelled(true);
                    return;
                }
            } else {
                ItemStack cursor = event.getCursor();
                if (cursor != null && cursor.getType() != Material.AIR && fishManager.parseFish(cursor) == null) {
                    event.setCancelled(true);
                    player.sendMessage(MM.deserialize(config.prefix() + "<red>Chỉ có thể đặt cá của Soracauca vào chợ bán!"));
                    return;
                }
            }
        } else if (event.isShiftClick()) {
            ItemStack clicked = event.getCurrentItem();
            if (clicked != null && clicked.getType() != Material.AIR && fishManager.parseFish(clicked) == null) {
                event.setCancelled(true);
                return;
            }
        }
        Bukkit.getScheduler().runTask(plugin, () -> refreshFooter(event.getInventory(), player));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof BaitShopHolder) {
            event.setCancelled(true);
            return;
        }
        if (!(event.getInventory().getHolder() instanceof SellHolder holder)) return;
        if (holder.processing) {
            event.setCancelled(true);
            return;
        }
        for (int slot : event.getRawSlots()) {
            if (slot >= 45 && slot < 54) {
                event.setCancelled(true);
                return;
            }
            if (slot >= 0 && slot < 45 && fishManager.parseFish(event.getOldCursor()) == null) {
                event.setCancelled(true);
                return;
            }
        }
        Player dragPlayer = event.getWhoClicked() instanceof Player p ? p : null;
        Bukkit.getScheduler().runTask(plugin, () -> refreshFooter(event.getInventory(), dragPlayer));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        baitBuyCooldowns.remove(event.getPlayer().getUniqueId());
        pendingBaitConfirms.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (!(event.getInventory().getHolder() instanceof SellHolder)) return;
        if (!(event.getPlayer() instanceof Player player)) return;

        // Luôn hoàn trả bất kỳ vật phẩm nào còn sót trong ô 0..44 (chống mất đồ vĩnh viễn & chống lách keepInventory khi chết)
        for (int i = 0; i < event.getInventory().getSize(); i++) {
            if (i >= 45) continue;
            ItemStack item = event.getInventory().getItem(i);
            if (item != null && item.getType() != Material.AIR) {
                event.getInventory().setItem(i, null);
                if (player.isDead()) {
                    player.getWorld().dropItemNaturally(player.getLocation(), item);
                } else {
                    Map<Integer, ItemStack> left = player.getInventory().addItem(item);
                    left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                }
            }
        }
    }

    private void sellPlacedFish(Player player, Inventory inv, SellHolder holder) {
        if (holder.processing) return;
        if (plugin.economy() == null) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Lỗi: Máy chủ chưa kết nối Vault Economy, không thể bán cá!"));
            return;
        }
        holder.processing = true;
        Map<Integer, ItemStack> removedBackup = new LinkedHashMap<>();
        boolean paid = false;
        try {
            double maxCap = config.main().getDouble("economy.max-price", 20_000.0);
            double total = 0.0;
            int count = 0;
            for (int i = 0; i < 45; i++) {
                ItemStack item = inv.getItem(i);
                CaughtFish fish = fishManager.parseFish(item);
                if (fish != null && item != null) {
                    double sub = computeDynamicSellUnitPrice(fish, maxCap) * item.getAmount();
                    if (sub <= 0.0) continue;
                    total += sub;
                    count += item.getAmount();
                    removedBackup.put(i, item.clone());
                    inv.setItem(i, null);
                }
            }
            if (count == 0 || !Double.isFinite(total) || total <= 0.0) {
                player.sendMessage(MM.deserialize(config.prefix() + "<yellow>Bạn chưa đặt con cá hợp lệ nào lên để bán!"));
                return;
            }
            paid = depositMoney(player, total, count);
        } finally {
            if (!paid) {
                restorePlacedItems(player, inv, removedBackup);
                holder.processing = false;
            }
        }
        if (!paid) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            holder.processing = false;
            player.closeInventory();
        });
        Bukkit.getScheduler().runTask(plugin, () -> plugin.heldFishManager().updatePlayer(player));
    }

    private void restorePlacedItems(Player player, Inventory inv, Map<Integer, ItemStack> backup) {
        boolean stillOpen = player.isOnline() && !player.isDead()
                && player.getOpenInventory().getTopInventory().equals(inv);
        for (Map.Entry<Integer, ItemStack> entry : backup.entrySet()) {
            ItemStack item = entry.getValue();
            if (item == null || item.getType() == Material.AIR) continue;
            if (stillOpen && (inv.getItem(entry.getKey()) == null || inv.getItem(entry.getKey()).getType() == Material.AIR)) {
                inv.setItem(entry.getKey(), item);
            } else if (player.isDead()) {
                player.getWorld().dropItemNaturally(player.getLocation(), item);
            } else {
                Map<Integer, ItemStack> left = player.getInventory().addItem(item);
                left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
            }
        }
    }

    private void quickSellInventory(Player player, SellHolder holder) {
        if (holder.processing) return;
        if (plugin.economy() == null) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Lỗi: Máy chủ chưa kết nối Vault Economy, không thể bán cá!"));
            return;
        }
        boolean protectRenamed = config.main().getBoolean("economy.quick-sell-protect-renamed", true);
        boolean protectStar = config.main().getBoolean("economy.quick-sell-protect-nether-star", true);
        double maxCap = config.main().getDouble("economy.max-price", 20_000.0);
        double total = 0.0;
        int count = 0;
        ItemStack[] contents = player.getInventory().getStorageContents();
        Map<Integer, ItemStack> removedStorage = new LinkedHashMap<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            CaughtFish fish = fishManager.parseFish(item);
            if (fish == null || item == null) continue;
            if (protectRenamed && fish.isRenamed()) continue;
            if (protectStar && fish.netherStar()) continue;
            double sub = computeDynamicSellUnitPrice(fish, maxCap) * item.getAmount();
            if (sub <= 0.0) continue;
            total += sub;
            count += item.getAmount();
            removedStorage.put(i, item.clone());
            contents[i] = null;
        }
        ItemStack off = player.getInventory().getItemInOffHand();
        ItemStack removedOffhand = null;
        CaughtFish offFish = fishManager.parseFish(off);
        if (offFish != null && !(protectRenamed && offFish.isRenamed()) && !(protectStar && offFish.netherStar())) {
            double sub = computeDynamicSellUnitPrice(offFish, maxCap) * off.getAmount();
            if (sub > 0.0) {
                total += sub;
                count += off.getAmount();
                removedOffhand = off.clone();
            }
        }
        if (count == 0 || !Double.isFinite(total) || total <= 0.0) {
            player.sendMessage(MM.deserialize(config.prefix() + "<yellow>Không có cá hợp lệ nào trong túi để bán nhanh."));
            return;
        }
        holder.processing = true;
        // Xóa cá khỏi túi TRƯỚC khi cộng tiền (chống dupe 100% nếu Vault/listener lỗi hoặc đóng GUI)
        player.getInventory().setStorageContents(contents);
        if (removedOffhand != null) {
            player.getInventory().setItemInOffHand(null);
        }
        boolean paid = false;
        try {
            paid = depositMoney(player, total, count);
        } finally {
            if (!paid) {
                if (player.isDead()) {
                    for (ItemStack item : removedStorage.values()) {
                        player.getWorld().dropItemNaturally(player.getLocation(), item);
                    }
                    if (removedOffhand != null) {
                        player.getWorld().dropItemNaturally(player.getLocation(), removedOffhand);
                    }
                } else {
                    ItemStack[] curStorage = player.getInventory().getStorageContents();
                    List<ItemStack> overflow = new ArrayList<>();
                    for (Map.Entry<Integer, ItemStack> e : removedStorage.entrySet()) {
                        if (curStorage[e.getKey()] == null || curStorage[e.getKey()].getType() == Material.AIR) {
                            curStorage[e.getKey()] = e.getValue();
                        } else {
                            overflow.add(e.getValue());
                        }
                    }
                    player.getInventory().setStorageContents(curStorage);
                    for (ItemStack ov : overflow) {
                        Map<Integer, ItemStack> left = player.getInventory().addItem(ov);
                        left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                    }
                    if (removedOffhand != null) {
                        ItemStack curOff = player.getInventory().getItemInOffHand();
                        if (curOff.getType() == Material.AIR) {
                            player.getInventory().setItemInOffHand(removedOffhand);
                        } else {
                            Map<Integer, ItemStack> left = player.getInventory().addItem(removedOffhand);
                            left.values().forEach(rem -> player.getWorld().dropItemNaturally(player.getLocation(), rem));
                        }
                    }
                }
            }
            holder.processing = false;
        }
        if (!paid) return;
        Bukkit.getScheduler().runTask(plugin, () -> plugin.heldFishManager().updatePlayer(player));
    }

    private boolean depositMoney(Player player, double total, int count) {
        if (!Double.isFinite(total) || total <= 0.0 || count <= 0) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Giá trị giao dịch không hợp lệ. Cá của bạn vẫn được giữ nguyên!"));
            return false;
        }
        double codexBonus = getPlayerSellBonus(player);
        double payout = Math.round(total * (1.0 + codexBonus));
        var resp = plugin.economy().depositPlayer(player, payout);
        if (resp == null || !resp.transactionSuccess()) {
            String err = resp != null && resp.errorMessage != null ? MM.escapeTags(resp.errorMessage) : "Lỗi giao dịch kinh tế";
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Không thể cộng tiền (" + err + "). Cá của bạn vẫn được giữ nguyên!"));
            return false;
        }
        String bonusNote = codexBonus > 0.0 ? " <aqua>(+" + (int) Math.round(codexBonus * 100.0) + "% Sổ Tay)" : "";
        player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
        player.sendMessage(MM.deserialize(config.prefix() + "<green>Đã bán <white>" + count + " con cá <green>và nhận <gold><bold>"
                + FishManager.formatNumber(payout) + "$<green>!" + bonusNote));
        return true;
    }
}
