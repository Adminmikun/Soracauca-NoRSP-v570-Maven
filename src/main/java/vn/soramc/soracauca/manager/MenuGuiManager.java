package vn.soramc.soracauca.manager;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.model.FishSpecies;
import vn.soramc.soracauca.model.FishingSkill;
import vn.soramc.soracauca.model.RodTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Hệ thống GUI tương tác sạch sẽ (không lót kính màu ô trống, 1 chạm thân thiện Java & Bedrock):
 * - Menu chính (/ca)
 * - Công thức chế tạo 11 bậc cần (/ca recipe) kèm lưới 3x3 trực quan
 * - Sổ tay các loài cá & Biome (/ca fish)
 * - Chọn Chiêu Thức Điếu Pháp (/ca skill)
 */
public final class MenuGuiManager implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;

    private enum GuiType { HUB, RECIPE_LIST, RECIPE_DETAIL, FISH_CODEX, SKILL_PICKER }

    private static final class MenuHolder implements InventoryHolder {
        final GuiType type;
        final int page;
        final boolean returnToSellGui;
        Inventory inv;
        MenuHolder(GuiType type) { this(type, 0, false); }
        MenuHolder(GuiType type, int page, boolean returnToSellGui) {
            this.type = type;
            this.page = page;
            this.returnToSellGui = returnToSellGui;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    public MenuGuiManager(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
    }

    public void openHub(Player player) {
        MenuHolder holder = new MenuHolder(GuiType.HUB);
        Inventory inv = Bukkit.createInventory(holder, 27, MM.deserialize("<#00838F><bold>⚓ MENU CÂU CÁ VẠN CÂN"));
        holder.inv = inv;

        inv.setItem(10, icon(Material.CRAFTING_TABLE, "<gold><bold>⚒ Công Thức Chế Cần", List.of(
                "<gray>Xem công thức 18 bậc cần câu (gồm 3 cần 4×4):",
                "<white>Gỗ → Thần Khí (3×3) → Thủy Đế / Hỏa Thần / Sáng Thế (4×4)",
                "<yellow>Bấm để mở bảng công thức 3×3 & 4×4!"
        )));
        inv.setItem(11, icon(Material.TROPICAL_FISH, "<aqua><bold>📖 Sổ Tay Loài Cá & Biome", List.of(
                "<gray>Xem toàn bộ loài cá, vùng nước xuất hiện,",
                "<gray>kích thước tối đa, giá bán và buff khi nướng.",
                "<yellow>Bấm để xem!"
        )));
        inv.setItem(12, icon(Material.BOOK, "<green><bold>📜 Hướng Dẫn Câu & Đấu Cá", List.of(
                "<gray>Xem hướng dẫn chi tiết cách kéo cá khủng,",
                "<gray>dùng Điếu Pháp, né cá cắn & thoát dìm oxy.",
                "<yellow>Bấm để in hướng dẫn lên chat!"
        )));
        inv.setItem(14, icon(Material.TRIDENT, "<#4FC3F7><bold>✦ Chọn Chiêu Điếu Pháp", List.of(
                "<gray>Đang trang bị: <white>" + plugin.statsManager().getSkill(player.getUniqueId()).defaultDisplayName(),
                "<gray>Nhấn <aqua>Shift</aqua> khi đấu cá <yellow>(Độc quyền 3 Cần 4×4 Bậc 16–18)</yellow>.",
                "<yellow>Bấm để đổi chiêu!"
        )));
        inv.setItem(15, icon(Material.EMERALD, "<green><bold>⚖ Chợ Bán Cá (/banca)", List.of(
                "<gray>Bán cá lấy tiền từ <green>50$ → 500.000$",
                "<yellow>Bấm để mở chợ!"
        )));
        inv.setItem(16, icon(Material.NETHER_STAR, "<gold><bold>⚡ Sự Kiện Cá Khủng", List.of(
                "<gray>Trạng thái: " + (plugin.worldEventManager().isEventActive() ? "<green>ĐANG DIỄN RA" : "<yellow>Sắp diễn ra"),
                "<gray>Khu vực: <aqua>" + plugin.worldEventManager().activeCoordsSummary(),
                "<gray>Tổng cân đã câu: <white>" + FishManager.formatNumber(plugin.statsManager().getTotalKg(player.getUniqueId())) + " kg"
        )));
        inv.setItem(21, icon(Material.NETHERITE_CHESTPLATE, "<#4FC3F7><bold>🛡 Chế Tạo 4×4 (Giáp Cá & Cần 16–18)", List.of(
                "<gray>Rèn 4 món Giáp Cá (ẩn cấp) & 3 Cần Siêu Cấp 16–18 (Enchant sẵn 4–5).",
                "<gray>Giáp Cá random 4 cấp: <green>Xanh (1 eff) <gray>• <red>Đỏ (2) <gray>• <light_purple>Tím (3) <gray>• <gold>Vàng (5/5)",
                "<yellow>Bấm để mở (/ca craft)!"
        )));
        inv.setItem(23, icon(Material.ANVIL, "<gradient:#FFD54F:#FF8F00><bold>⚒ Cường Hóa Cần & Giáp (Coin)", List.of(
                "<gray>Dùng PlayerPoints (Coin) nâng cấp tối đa +10.",
                "<gray>Ngẫu nhiên: <gold>2 Coin <gray>• Chỉ định: <gold>5–10 Coin",
                "<yellow>Bấm để mở (/ca upgrade)!"
        )));

        player.openInventory(inv);
    }

    public void openRecipeList(Player player) {
        MenuHolder holder = new MenuHolder(GuiType.RECIPE_LIST);
        Inventory inv = Bukkit.createInventory(holder, 45, MM.deserialize("<#E65100><bold>⚒ CÔNG THỨC " + plugin.rodManager().allRods().size() + " BẬC CẦN CÂU"));
        holder.inv = inv;

        int[] slots = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34};
        int idx = 0;
        for (RodTier rod : plugin.rodManager().allRods()) {
            if (idx >= slots.length) break;
            ItemStack preview = plugin.rodManager().createRodItem(rod);
            ItemMeta meta = preview.getItemMeta();
            List<Component> lore = meta.lore() != null ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.add(MM.deserialize("<yellow>▶ Bấm để xem công thức chế tạo!").decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            preview.setItemMeta(meta);
            inv.setItem(slots[idx++], preview);
        }
        inv.setItem(40, icon(Material.ARROW, "<yellow>◀ Quay lại Menu chính", List.of()));
        player.openInventory(inv);
    }

    public void openRecipeDetail(Player player, RodTier rod) {
        MenuHolder holder = new MenuHolder(GuiType.RECIPE_DETAIL);
        Inventory inv = Bukkit.createInventory(holder, 45, MM.deserialize("<#E65100><bold>Công thức: " + rod.displayName()));
        holder.inv = inv;

        if ("CRAFT4X4".equalsIgnoreCase(rod.recipeType())) {
            CraftUpgradeGuiManager.Craft4x4RodRecipe r4 = CraftUpgradeGuiManager.Craft4x4RodRecipe.fromRodId(rod.id());
            if (r4 != null) {
                int[] slots4 = {10, 11, 12, 19, 20, 21, 28, 29, 30};
                int idx = 0;
                for (Map.Entry<String, Integer> e : r4.requirements().entrySet()) {
                    if (idx >= slots4.length) break;
                    ItemStack disp = resolveDisplayIngredient(e.getKey());
                    disp.setAmount(Math.max(1, Math.min(64, e.getValue())));
                    inv.setItem(slots4[idx++], disp);
                }
            }
            inv.setItem(22, icon(Material.ANVIL, "<gold><bold>⚒ Chế tạo tại Bàn Chế 4×4", List.of(
                    "<gray>Cần siêu cấp chỉ chế được trong GUI <aqua>/ca craft<gray>!",
                    "<yellow>▶ Bấm để mở thẳng Bàn Chế 4×4!"
            )));
            inv.setItem(24, plugin.rodManager().createRodItem(rod));
        } else if ("SMITHING".equalsIgnoreCase(rod.recipeType())) {
            // Hiển thị 3 ô Bàn Rèn (Template + Base Rod + Addition -> Result)
            inv.setItem(11, icon(Material.NETHERITE_UPGRADE_SMITHING_TEMPLATE, "<gold>Khuôn Nâng Cấp Netherite", List.of("<gray>Đặt vào ô 1 trên Bàn Rèn")));
            RodTier base = plugin.rodManager().getById(rod.baseRodId());
            inv.setItem(12, base != null ? plugin.rodManager().createRodItem(base) : new ItemStack(Material.FISHING_ROD));
            inv.setItem(13, icon(Material.NETHERITE_INGOT, "<#FF7043>Phôi Netherite", List.of("<gray>Đặt vào ô 3 trên Bàn Rèn")));
            inv.setItem(15, icon(Material.SMITHING_TABLE, "<yellow>Rèn trên Bàn Rèn (Smithing Table)", List.of("<gray>Giữ nguyên toàn bộ Enchantment!")));
            inv.setItem(24, plugin.rodManager().createRodItem(rod));
        } else {
            // Lưới 3x3 chuẩn Crafting Table (cột 1-3, hàng 1-3 -> slots 10,11,12 / 19,20,21 / 28,29,30)
            int[][] grid = {{10, 11, 12}, {19, 20, 21}, {28, 29, 30}};
            List<String> shape = rod.shape();
            for (int r = 0; r < Math.min(3, shape.size()); r++) {
                String row = shape.get(r);
                for (int c = 0; c < Math.min(3, row.length()); c++) {
                    char ch = row.charAt(c);
                    if (ch == ' ') continue;
                    String ing = rod.ingredients().get(ch);
                    if (ing == null) continue;
                    inv.setItem(grid[r][c], resolveDisplayIngredient(ing));
                }
            }
            inv.setItem(22, icon(Material.CRAFTING_TABLE, "<yellow>Chế tạo trên Bàn Chế Tạo 3x3", List.of("<gray>Xếp đúng vị trí như bên trái")));
            inv.setItem(24, plugin.rodManager().createRodItem(rod));
        }

        inv.setItem(40, icon(Material.ARROW, "<yellow>◀ Quay lại Danh sách Cần", List.of()));
        player.openInventory(inv);
    }

    public void openBaitRecipeDetail(Player player, BaitAndDropManager.BaitType bait) {
        MenuHolder holder = new MenuHolder(GuiType.RECIPE_DETAIL, 0, true);
        Inventory inv = Bukkit.createInventory(holder, 45, MM.deserialize("<#E65100><bold>Công thức Mồi: " + bait.displayName()));
        holder.inv = inv;

        int[][] grid = {{10, 11, 12}, {19, 20, 21}, {28, 29, 30}};
        String[] shape = bait.shape();
        for (int r = 0; r < Math.min(3, shape.length); r++) {
            String row = shape[r];
            for (int c = 0; c < Math.min(3, row.length()); c++) {
                char ch = row.charAt(c);
                if (ch == ' ') continue;
                String matSpec = bait.ingredients().get(ch);
                if (matSpec != null) {
                    inv.setItem(grid[r][c], resolveDisplayIngredient(matSpec));
                }
            }
        }
        inv.setItem(22, icon(Material.CRAFTING_TABLE, "<yellow>Chế tạo trên Bàn Chế Tạo 3x3",
                List.of("<gray>Hoặc mua nhanh trong <gold>/banca", "<gray>Giá mua nhanh: <gold>" + FishManager.formatNumber(bait.shopPrice()) + "$")));
        inv.setItem(24, plugin.baitAndDropManager().createBaitItem(bait, 1));
        inv.setItem(40, icon(Material.ARROW, "<yellow>◀ Quay lại Shop Mồi (/banca)", List.of()));
        player.openInventory(inv);
    }

    private ItemStack resolveDisplayIngredient(String raw) {
        if (raw.startsWith("ROD:")) {
            RodTier prev = plugin.rodManager().getById(raw.substring(4));
            if (prev != null) return plugin.rodManager().createRodItem(prev);
            return new ItemStack(Material.FISHING_ROD);
        }
        if ("TAG:PLANKS".equalsIgnoreCase(raw)) {
            return icon(Material.OAK_PLANKS, "<yellow>Bất kỳ Ván Gỗ nào (Planks)", List.of("<gray>Sồi, Bạch Dương, Vân Sam, Anh Đào..."));
        }
        if ("TAG:SHULKER_BOXES".equalsIgnoreCase(raw)) {
            return icon(Material.SHULKER_BOX, "<#C084FC>Hộp Shulker RỖNG (Mọi màu)", List.of("<gray>Bắt buộc lấy hết đồ ra trước khi chế tạo!"));
        }
        if (raw.startsWith("MAT:")) {
            var dm = BaitAndDropManager.DropMaterial.fromId(raw.substring(4));
            if (dm != null) return plugin.baitAndDropManager().createDropItem(dm, 1);
        }
        Material mat = plugin.rodManager().resolveMaterialPublic(raw);
        return new ItemStack(mat != null ? mat : Material.BARRIER);
    }

    public void openFishCodex(Player player) {
        openFishCodex(player, 0, false);
    }

    public void openFishCodex(Player player, int page, boolean returnToSellGui) {
        List<FishSpecies> all = new ArrayList<>(plugin.fishManager().allSpecies());
        int pageSize = 28;
        int totalPages = Math.max(1, (int) Math.ceil(all.size() / (double) pageSize));
        int safePage = Math.max(0, Math.min(page, totalPages - 1));

        MenuHolder holder = new MenuHolder(GuiType.FISH_CODEX, safePage, returnToSellGui);
        Inventory inv = Bukkit.createInventory(holder, 54,
                MM.deserialize("<#00695C><bold>📖 SỔ TAY " + all.size() + " LOÀI CÁ <gray>(" + (safePage + 1) + "/" + totalPages + ")"));
        holder.inv = inv;

        int[] slots = {
                10, 11, 12, 13, 14, 15, 16,
                19, 20, 21, 22, 23, 24, 25,
                28, 29, 30, 31, 32, 33, 34,
                37, 38, 39, 40, 41, 42, 43
        };
        int start = safePage * pageSize;
        int end = Math.min(all.size(), start + pageSize);
        for (int i = start; i < end; i++) {
            FishSpecies sp = all.get(i);
            boolean caught = plugin.statsManager().hasDiscovered(player.getUniqueId(), sp.id());
            List<String> lore = new ArrayList<>();
            lore.add(caught ? "<green>✔ Đã sưu tập" : "<dark_gray>✖ Chưa từng câu được");
            lore.add("<gray>Vùng: <aqua>" + String.join(", ", sp.biomeGroups()));
            lore.add("<gray>Nặng: <white>" + FishManager.formatNumber(sp.minWeightKg()) + "–" + FishManager.formatNumber(sp.maxWeightKg()) + " kg <gray>• Giá: <green>" + FishManager.formatNumber(sp.maxPrice()) + "$");
            if (sp.lavaFish()) lore.add("<#FF7043>✦ Cá Dung Nham Nether");
            if (sp.voidFish()) lore.add("<#C084FC>✦ Cá Hư Không The Void");
            if (sp.netherStar()) lore.add("<gold><bold>★ ĐỘC BẢN NGẬM SAO NETHER!");
            if (sp.aggressive()) lore.add("<red>⚠ Hung dữ • Boss/Quái chiến đấu");
            inv.setItem(slots[i - start], icon(sp.rawMaterial(),
                    (caught ? (sp.netherStar() ? "<gold><bold>★ " : "<aqua><bold>") : "<gray>") + sp.baseName(), lore));
        }

        if (safePage > 0) {
            inv.setItem(45, icon(Material.SPECTRAL_ARROW, "<yellow>◀ Trang trước (" + safePage + "/" + totalPages + ")", List.of()));
        }
        String tag = plugin.statsManager().getFisherTag(player.getUniqueId(), all.size());
        int disc = plugin.statsManager().getDiscoveredCount(player.getUniqueId());
        int bosses = plugin.statsManager().getBossKills(player.getUniqueId());
        int sellPct = (int) Math.round(plugin.statsManager().getCodexSellBonus(player.getUniqueId(), all.size()) * 100.0);
        int dropPct = (int) Math.round(plugin.statsManager().getCodexDropBonus(player.getUniqueId(), all.size()) * 100.0);
        int mutPct = (int) Math.round(plugin.statsManager().getCodexMutationBonus(player.getUniqueId(), all.size()) * 100.0);
        inv.setItem(47, icon(Material.NAME_TAG, "<gold><bold>🏅 Danh Hiệu & Mốc Sổ Tay", List.of(
                "<gray>Tag hiện tại: " + tag,
                "<gray>Đã sưu tập: <aqua>" + disc + "/" + all.size() + " loài <gray>(" + String.format("%.0f%%", StatsManager.computeCodexPercent(disc, all.size())) + ")",
                "<gray>Boss đã hạ: <red>" + bosses + " con",
                "<green>✦ Buff đang hưởng: +" + sellPct + "% bán cá • +" + dropPct + "% rơi đồ Boss • +" + mutPct + "% đột biến",
                "<dark_gray>Mốc thưởng: 25% (+3% bán) • 50% (+6% bán, +5% drop) • 100% (+10% tất cả)"
        )));
        inv.setItem(49, icon(Material.ARROW,
                returnToSellGui ? "<yellow>◀ Quay lại Chợ Bán Cá (/banca)" : "<yellow>◀ Quay lại Menu chính", List.of()));
        if (safePage + 1 < totalPages) {
            inv.setItem(53, icon(Material.SPECTRAL_ARROW, "<yellow>Trang sau (" + (safePage + 2) + "/" + totalPages + ") ▶", List.of()));
        }
        player.openInventory(inv);
    }

    public void openSkillPicker(Player player) {
        MenuHolder holder = new MenuHolder(GuiType.SKILL_PICKER);
        Inventory inv = Bukkit.createInventory(holder, 27, MM.deserialize("<#0277BD><bold>✦ CHỌN CHIÊU THỨC ĐIẾU PHÁP"));
        holder.inv = inv;

        FishingSkill current = plugin.statsManager().getSkill(player.getUniqueId());
        Map<FishingSkill, Integer> slotMap = Map.of(
                FishingSkill.THAI_CUC, 11,
                FishingSkill.VAN_CO, 13,
                FishingSkill.DINH_HAI, 15
        );
        Map<FishingSkill, Material> matMap = Map.of(
                FishingSkill.THAI_CUC, Material.HEART_OF_THE_SEA,
                FishingSkill.VAN_CO, Material.TRIDENT,
                FishingSkill.DINH_HAI, Material.BLAZE_ROD
        );

        for (FishingSkill skill : FishingSkill.values()) {
            String name = config.skills().getString("skills." + skill.id() + ".name", skill.defaultDisplayName());
            String desc = config.skills().getString("skills." + skill.id() + ".description", "");
            int cd = config.skills().getInt("skills." + skill.id() + ".cooldown-seconds", skill.defaultCooldownSeconds());
            boolean equipped = skill == current;
            inv.setItem(slotMap.get(skill), icon(matMap.get(skill), name, List.of(
                    "<gray>" + desc,
                    "<gray>Hồi chiêu: <white>" + cd + " giây",
                    equipped ? "<green><bold>✔ ĐANG TRANG BỊ" : "<yellow>▶ Bấm để chọn chiêu này!"
            )));
        }

        inv.setItem(22, icon(Material.ARROW, "<yellow>◀ Quay lại Menu chính", List.of()));
        player.openInventory(inv);
    }

    public void sendFullGuideChat(Player player) {
        player.sendMessage(MM.deserialize("<#00ACC1><bold>========== HƯỚNG DẪN CÂU CÁ VẠN CÂN =========="));
        player.sendMessage(MM.deserialize("<gold>1. Chế Cần & Mồi: <white>Gõ <aqua>/ca recipe <white>để xem 18 bậc cần (15 bậc bàn 3×3 + 3 Cần Siêu Cấp bậc 16–18 độc quyền bàn 4×4 /ca craft). Để mồi trong túi đồ hoặc ném 3 stack thịt sống xuống nước để thả thính!"));
        player.sendMessage(MM.deserialize("<gold>2. Câu & Đấu Cá: <white>Cá < 20kg câu như bình thường. Cá lớn hơn sẽ mở BossBar:"));
        player.sendMessage(MM.deserialize("  <gray>• <yellow>Chế độ Căng Dây: <white>Bấm Chuột Phải đúng vùng xanh (hồng tâm), thả tay khi thanh căng đỏ, nhấn <aqua>Shift <white>tung Điếu Pháp."));
        player.sendMessage(MM.deserialize("  <gray>• <yellow>Chế độ Giật Nhịp: <white>Đợi báo <green>VÀO ĂN! <white>rồi nhấn Chuột Phải 1 phát trừ máu boss."));
        player.sendMessage(MM.deserialize("<gold>3. Cá Phản Công & Dìm Oxy: <white>Khi thấy <red>⚠ CÁ CHUẨN BỊ TÁP <white>hãy giơ Khiên, lùi xa hoặc nhấn Shift. Nếu bị lôi xuống nước rút oxy, bấm <yellow>Nhảy / Chuột Phải liên tục <white>để vùng thoát!"));
        player.sendMessage(MM.deserialize("<gold>4. Khoe, Đổi Tên, Nấu & Bán Cá: <white>Cầm cá trên tay để phóng to kiểu <light_purple>Play Together<white>. Dùng <aqua>/khoeca<white>, <aqua>/datenca <tên><white>, <aqua>/banca <white>(50$ → 500.000$), hoặc bỏ vào Lò Nung/Lửa Trại nướng lấy Buff!"));
        player.sendMessage(MM.deserialize("<gold>5. Event Cá Khủng: <white>Tự động mở định kỳ trên Biển / Dung Nham Nether (xem tọa độ bằng <aqua>/ca event info<white>)."));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof MenuHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof MenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;

        int slot = event.getRawSlot();
        switch (holder.type) {
            case HUB -> {
                if (slot == 10) openRecipeList(player);
                else if (slot == 11) openFishCodex(player);
                else if (slot == 12) {
                    player.closeInventory();
                    sendFullGuideChat(player);
                } else if (slot == 14) openSkillPicker(player);
                else if (slot == 15) plugin.sellGuiManager().openGui(player);
                else if (slot == 16) {
                    player.closeInventory();
                    player.sendMessage(MM.deserialize(config.prefix() + "<gold>Event Cá Khủng: <aqua>" + plugin.worldEventManager().activeCoordsSummary()));
                } else if (slot == 21) {
                    plugin.craftUpgradeGuiManager().openCraft4x4(player, false);
                } else if (slot == 23) {
                    plugin.craftUpgradeGuiManager().openUpgradeGui(player, false);
                }
            }
            case RECIPE_LIST -> {
                if (slot == 40) {
                    openHub(player);
                    return;
                }
                ItemStack clicked = event.getCurrentItem();
                RodTier rod = plugin.rodManager().getRodTier(clicked);
                if (rod != null) {
                    openRecipeDetail(player, rod);
                }
            }
            case RECIPE_DETAIL -> {
                if (slot == 22 && event.getCurrentItem() != null && event.getCurrentItem().getType() == Material.ANVIL) {
                    plugin.craftUpgradeGuiManager().openCraft4x4(player, false);
                } else if (slot == 40) {
                    if (holder.returnToSellGui) plugin.sellGuiManager().openBaitShop(player);
                    else openRecipeList(player);
                }
            }
            case FISH_CODEX -> {
                if (slot == 45 && holder.page > 0) {
                    openFishCodex(player, holder.page - 1, holder.returnToSellGui);
                } else if (slot == 53 && event.getCurrentItem() != null && event.getCurrentItem().getType() != Material.AIR) {
                    openFishCodex(player, holder.page + 1, holder.returnToSellGui);
                } else if (slot == 49) {
                    if (holder.returnToSellGui) plugin.sellGuiManager().openGui(player);
                    else openHub(player);
                }
            }
            case SKILL_PICKER -> {
                if (slot == 22) {
                    openHub(player);
                    return;
                }
                FishingSkill chosen = switch (slot) {
                    case 11 -> FishingSkill.THAI_CUC;
                    case 13 -> FishingSkill.VAN_CO;
                    case 15 -> FishingSkill.DINH_HAI;
                    default -> null;
                };
                if (chosen != null) {
                    plugin.statsManager().setSkill(player.getUniqueId(), chosen);
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1.0f, 1.25f);
                    openSkillPicker(player);
                }
            }
        }
    }

    private ItemStack icon(Material mat, String name, List<String> loreLines) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(MM.deserialize(name).decoration(TextDecoration.ITALIC, false));
        if (!loreLines.isEmpty()) {
            meta.lore(loreLines.stream()
                    .map(s -> MM.deserialize(s).decoration(TextDecoration.ITALIC, false))
                    .toList());
        }
        item.setItemMeta(meta);
        return item;
    }
}
