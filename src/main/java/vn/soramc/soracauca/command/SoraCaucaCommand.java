package vn.soramc.soracauca.command;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.BaitAndDropManager;
import vn.soramc.soracauca.manager.FishManager;
import vn.soramc.soracauca.model.CaughtFish;
import vn.soramc.soracauca.model.FishSpecies;
import vn.soramc.soracauca.model.RodTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

public final class SoraCaucaCommand implements CommandExecutor, TabCompleter {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final SoracaucaPlugin plugin;
    private final ConfigManager config;

    public SoraCaucaCommand(SoracaucaPlugin plugin, ConfigManager config) {
        this.plugin = plugin;
        this.config = config;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("soracauca.use") && !sender.hasPermission("soracauca.admin")) {
            sender.sendMessage(config.msg("no-permission"));
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player player) {
                plugin.menuGuiManager().openHub(player);
            } else {
                sendAdminHelp(sender);
            }
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "menu" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.menuGuiManager().openHub(p);
            }
            case "recipe", "congthuc" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.menuGuiManager().openRecipeList(p);
            }
            case "craft", "chegiap", "giapca" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.craftUpgradeGuiManager().openCraft4x4(p, false);
            }
            case "upgrade", "cuonghoa", "nangcap" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.craftUpgradeGuiManager().openUpgradeGui(p, false);
            }
            case "fish", "sotay" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.menuGuiManager().openFishCodex(p);
            }
            case "guide", "help", "huongdan" -> {
                if (sender instanceof Player p) {
                    plugin.menuGuiManager().sendFullGuideChat(p);
                } else {
                    sendAdminHelp(sender);
                }
            }
            case "skill" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.menuGuiManager().openSkillPicker(p);
            }
            case "view" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                boolean def = config.main().getBoolean("held-fish.default-hide-from-self", false);
                boolean hidden = plugin.statsManager().toggleHideHeldSelf(p.getUniqueId(), def);
                plugin.heldFishManager().updatePlayer(p);
                p.sendMessage(MM.deserialize(config.prefix() + (hidden
                        ? "<yellow>Đã ẩn cá phóng to ở góc nhìn của bạn (người khác vẫn thấy bình thường)."
                        : "<green>Đã bật hiện cá phóng to ở góc nhìn của bạn.")));
            }
            case "stats" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                var st = plugin.statsManager();
                p.sendMessage(MM.deserialize(config.prefix() + "<gold>Thống kê Ngư Dân <yellow>" + p.getName()));
                p.sendMessage(MM.deserialize("<gray>• Tổng số cá đã câu: <white>" + st.getTotalCatches(p.getUniqueId())));
                p.sendMessage(MM.deserialize("<gray>• Tổng cân nặng: <aqua>" + FishManager.formatNumber(st.getTotalKg(p.getUniqueId())) + " kg"));
                p.sendMessage(MM.deserialize("<gray>• Kỷ lục nặng nhất: <light_purple>" + MM.escapeTags(FishManager.plainTextOnly(st.getRecordName(p.getUniqueId())))
                        + " <gray>(" + FishManager.formatNumber(st.getRecordKg(p.getUniqueId())) + " kg)"));
                int totalSp = plugin.fishManager().allSpecies().size();
                int disc = st.getDiscoveredCount(p.getUniqueId());
                int sellPct = (int) Math.round(st.getCodexSellBonus(p.getUniqueId(), totalSp) * 100.0);
                int dropPct = (int) Math.round(st.getCodexDropBonus(p.getUniqueId(), totalSp) * 100.0);
                int mutPct = (int) Math.round(st.getCodexMutationBonus(p.getUniqueId(), totalSp) * 100.0);
                p.sendMessage(MM.deserialize("<gray>• Danh hiệu: " + st.getFisherTag(p.getUniqueId(), totalSp)
                        + " <dark_gray>| <gray>Bộ sưu tập: <yellow>" + disc + "/" + totalSp
                        + " <dark_gray>| <gray>Boss: <red>" + st.getBossKills(p.getUniqueId())));
                p.sendMessage(MM.deserialize("<gray>• Buff Mốc Sổ Tay: <green>+" + sellPct + "% bán cá <dark_gray>• <gold>+"
                        + dropPct + "% rơi đồ Boss <dark_gray>• <light_purple>+" + mutPct + "% đột biến"));
            }
            case "suacan", "repair", "sua" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                ItemStack hand = p.getInventory().getItemInMainHand();
                RodTier rod = plugin.rodManager().getRodTier(hand);
                if (rod == null) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<red>Hãy cầm Cần Câu Soracauca trên tay chính để sửa!"));
                    return true;
                }
                if (!plugin.rodManager().isBrokenRod(hand)) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cần câu này chưa bị hỏng!"));
                    return true;
                }
                if (plugin.economy() == null) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<red>Lỗi: Máy chủ chưa kết nối Vault Economy!"));
                    return true;
                }
                double repairCost = vn.soramc.soracauca.manager.RodManager.computeRepairCost(rod.tier(),
                        config.main().getDouble("v5-mechanics.broken-rod-repair-min-cost", 250_000.0),
                        config.main().getDouble("v5-mechanics.broken-rod-repair-max-cost", 1_000_000.0));
                BaitAndDropManager.DropMaterial reqMat = vn.soramc.soracauca.manager.RodManager.getRepairBossMaterial(rod);
                int reqMatAmt = vn.soramc.soracauca.manager.RodManager.getRepairBossMaterialAmount(rod);
                if (reqMat != null && reqMatAmt > 0) {
                    int ownedMat = 0;
                    for (ItemStack it : p.getInventory().getContents()) {
                        if (plugin.baitAndDropManager().getDropMaterial(it) == reqMat) {
                            ownedMat += it.getAmount();
                        }
                    }
                    if (ownedMat < reqMatAmt) {
                        p.sendMessage(MM.deserialize(config.prefix() + "<red>Cần câu vật phẩm đặc biệt cần <aqua>" + reqMatAmt + "x "
                                + reqMat.displayName() + " <red>(rơi từ Boss) và <gold>" + FishManager.formatNumber(repairCost)
                                + "$ <red>để sửa! Bạn hiện có <white>" + ownedMat + "/" + reqMatAmt + "<red>."));
                        return true;
                    }
                }
                if (!plugin.economy().has(p, repairCost)) {
                    String extra = (reqMat != null && reqMatAmt > 0) ? " + <aqua>" + reqMatAmt + "x " + reqMat.displayName() : "";
                    p.sendMessage(MM.deserialize(config.prefix() + "<red>Bạn cần <gold>" + FishManager.formatNumber(repairCost)
                            + "$" + extra + " <red>để sửa " + rod.displayName() + "<red>!"));
                    return true;
                }
                var resp = plugin.economy().withdrawPlayer(p, repairCost);
                if (resp == null || !resp.transactionSuccess()) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<red>Giao dịch trừ tiền thất bại, vui lòng thử lại!"));
                    return true;
                }
                if (reqMat != null && reqMatAmt > 0) {
                    int remaining = reqMatAmt;
                    ItemStack[] contents = p.getInventory().getContents();
                    for (int i = 0; i < contents.length && remaining > 0; i++) {
                        ItemStack it = contents[i];
                        if (plugin.baitAndDropManager().getDropMaterial(it) == reqMat) {
                            int take = Math.min(remaining, it.getAmount());
                            it.setAmount(it.getAmount() - take);
                            if (it.getAmount() <= 0) p.getInventory().setItem(i, null);
                            remaining -= take;
                        }
                    }
                }
                plugin.rodManager().repairBrokenRod(hand);
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_USE, 0.9f, 1.15f);
                String matPaid = (reqMat != null && reqMatAmt > 0) ? " + <aqua>" + reqMatAmt + "x " + reqMat.displayName() : "";
                p.sendMessage(MM.deserialize(config.prefix() + "<green><bold>✔ ĐÃ SỬA CẦN THÀNH CÔNG!</bold> <white>Chi phí: <gold>"
                        + FishManager.formatNumber(repairCost) + "$" + matPaid + " <gray>(giữ nguyên toàn bộ Enchant & Cường Hóa)."));
            }
            case "cho", "market", "sotgia" -> {
                var dm = plugin.dynamicMarketManager();
                if (dm == null) return true;
                sender.sendMessage(MM.deserialize("<gold><bold>========== 📈 CHỢ CÁ BIẾN ĐỘNG =========="));
                sender.sendMessage(MM.deserialize("<gray>• Khu vực đang sốt giá: <aqua>" + dm.getFormattedSummary()
                        + " <dark_gray>(Đổi sau: <white>" + dm.getRemainingTimeLabel() + "<dark_gray>)"));
                for (var entry : dm.hotSpeciesBonus().entrySet()) {
                    FishSpecies sp = plugin.fishManager().getSpecies(entry.getKey());
                    String spName = sp != null ? sp.baseName() : entry.getKey();
                    int pct = (int) Math.round(entry.getValue() * 100.0);
                    sender.sendMessage(MM.deserialize("<gray>• Loài sốt giá: <yellow>" + spName + " <green>(+" + pct + "%)"));
                }
                if (plugin.weatherTimeManager() != null && plugin.weatherTimeManager().isBloodMoonActive()) {
                    sender.sendMessage(MM.deserialize("<dark_red>• 🩸 Đêm Trăng Máu đang diễn ra: Cá Nguyền Rủa bán được giá cao hơn!"));
                }
            }
            case "thachdau", "duel" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                if (args.length < 2) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cách dùng: <white>/ca thachdau <tên_người_chơi> <tiền_cược> <gray>| <white>/ca thachdau accept/deny"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("accept")) {
                    plugin.duelManager().acceptInvite(p);
                } else if (args[1].equalsIgnoreCase("deny")) {
                    plugin.duelManager().denyInvite(p);
                } else {
                    if (args.length < 3) {
                        p.sendMessage(MM.deserialize(config.prefix() + "<red>Thiếu số tiền cược! Ví dụ: <yellow>/ca thachdau " + args[1] + " 50000"));
                        return true;
                    }
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) { p.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi " + args[1])); return true; }
                    try {
                        double bet = Double.parseDouble(args[2]);
                        plugin.duelManager().sendInvite(p, target, bet);
                    } catch (NumberFormatException ex) {
                        p.sendMessage(MM.deserialize(config.prefix() + "<red>Số tiền cược không hợp lệ!"));
                    }
                }
            }
            case "choida", "dauca", "arena" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                if (args.length < 2) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cách dùng: <white>/ca choida <tên_người_chơi> <gray>| <white>/ca choida accept"));
                    return true;
                }
                if (args[1].equalsIgnoreCase("accept")) {
                    plugin.fishArenaManager().acceptArena(p);
                } else {
                    Player target = Bukkit.getPlayerExact(args[1]);
                    if (target == null) { p.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi " + args[1])); return true; }
                    plugin.fishArenaManager().inviteArena(p, target);
                }
            }
            case "cuoc", "bet" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                if (args.length < 3) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cách dùng: <white>/ca cuoc <tên_đấu_thủ> <số_tiền>"));
                    return true;
                }
                try {
                    double amt = Double.parseDouble(args[2]);
                    plugin.fishArenaManager().placeBet(p, args[1], amt);
                } catch (NumberFormatException ex) {
                    p.sendMessage(MM.deserialize(config.prefix() + "<red>Số tiền cược không hợp lệ!"));
                }
            }
            case "nauan", "cook", "haisan" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                plugin.seafoodCookingGuiManager().openGui(p);
            }
            case "danhieu", "title" -> {
                if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                String myTitle = plugin.titleManager().getMiniMessageTitle(p.getUniqueId());
                var rec = plugin.titleManager().getServerRecordHolder();
                p.sendMessage(MM.deserialize(config.prefix() + "<gold>Danh hiệu hiện tại của bạn: " + myTitle));
                if (rec != null) {
                    p.sendMessage(MM.deserialize("<gray>• Kỷ lục cá nặng nhất server: <yellow>" + rec.name()
                            + " <gray>(" + FishManager.formatNumber(rec.score()) + " kg)"));
                }
                p.sendMessage(MM.deserialize("<gray>• Placeholder LPC-Pro: <aqua>%soracauca_title%"));
            }
            case "trangmau", "bloodmoon" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (plugin.weatherTimeManager().isBloodMoonActive()) {
                    plugin.weatherTimeManager().stopBloodMoon();
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Đã tắt Đêm Trăng Máu."));
                } else {
                    plugin.weatherTimeManager().activateBloodMoon(true);
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Đã kích hoạt Đêm Trăng Máu!"));
                }
            }
            case "raid", "seaguardian" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player pl ? pl : null);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca raid <player>"));
                    return true;
                }
                if (plugin.seaGuardianRaidManager().triggerRaid(target, target.getLocation())) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã triệu hồi Đội Quân Người Canh Giữ Biển Khơi tấn công <yellow>" + target.getName() + "<green>!"));
                } else {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Người chơi này đang có một đợt Đội Quân Biển Khơi hoạt động rồi."));
                }
            }
                        case "top", "bxh", "leaderboard" -> {
                String cat = args.length >= 2 ? args[1].toLowerCase() : "kg";
                String title = switch (cat) {
                    case "record", "kyluc" -> "KỶ LỤC CÁ NẶNG NHẤT (KG)";
                    case "boss", "bosses" -> "SĂN BOSS THỦY QUÁI";
                    case "codex", "sotay" -> "BỘ SƯU TẬP SỔ TAY CÁ";
                    default -> "TỔNG CÂN NẶNG ĐÃ CÂU (KG)";
                };
                var topList = plugin.statsManager().getTopEntries(cat, 10);
                sender.sendMessage(MM.deserialize("<gold><bold>========== 🏆 BXH NGƯ DÂN: " + title + " =========="));
                if (topList.isEmpty()) {
                    sender.sendMessage(MM.deserialize("<gray>Chưa có dữ liệu bảng xếp hạng."));
                } else {
                    int totalSp = plugin.fishManager().allSpecies().size();
                    for (int i = 0; i < topList.size(); i++) {
                        var e = topList.get(i);
                        String rankColor = i == 0 ? "<gold><bold>" : (i == 1 ? "<white><bold>" : (i == 2 ? "<#CD7F32><bold>" : "<gray>"));
                        String valText = switch (cat) {
                            case "record", "kyluc" -> "<aqua>" + FishManager.formatNumber(e.score()) + " kg <gray>(" + MM.escapeTags(e.detail()) + ")";
                            case "boss", "bosses" -> "<red>" + (int) e.score() + " Boss";
                            case "codex", "sotay" -> "<yellow>" + (int) e.score() + "/" + totalSp + " loài";
                            default -> "<aqua>" + FishManager.formatNumber(e.score()) + " kg <gray>(" + e.detail() + ")";
                        };
                        sender.sendMessage(MM.deserialize(rankColor + "#" + (i + 1) + " <yellow>" + MM.escapeTags(e.name()) + " <dark_gray>— " + valText));
                    }
                }
                sender.sendMessage(MM.deserialize("<dark_gray>Xem các mục khác: <gray>/ca top <kg|record|boss|codex>"));
            }
            case "tour", "tournament", "giaidau" -> {
                var tm = plugin.tournamentManager();
                if (tm == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Hệ thống Giải Đấu chưa được khởi tạo!"));
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("start")) {
                    if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                    if (!tm.startTournament()) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Giải Đấu Câu Cá đang diễn ra rồi!"));
                    }
                    return true;
                }
                if (args.length >= 2 && args[1].equalsIgnoreCase("stop")) {
                    if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                    if (!tm.isActive()) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Hiện không có Giải Đấu nào đang chạy."));
                    } else {
                        tm.stopTournament(true);
                    }
                    return true;
                }
                if (!tm.isActive()) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Hiện chưa có Giải Đấu Câu Cá nào diễn ra. Giải đấu tự mở mỗi <white>"
                            + config.main().getLong("tournament.interval-minutes", 60L) + " phút<yellow>!"));
                    return true;
                }
                sender.sendMessage(MM.deserialize("<gold><bold>========== 🏆 GIẢI ĐẤU CÂU CÁ (Còn " + tm.getFormattedTimeLeft() + ") =========="));
                var standings = tm.getTopStandings(5);
                if (standings.isEmpty()) {
                    sender.sendMessage(MM.deserialize("<gray>Chưa có ai ghi điểm! Quăng cần ngay để lên Top 1!"));
                } else {
                    for (int i = 0; i < standings.size(); i++) {
                        var e = standings.get(i);
                        sender.sendMessage(MM.deserialize("<gold>#" + (i + 1) + " <yellow>" + MM.escapeTags(e.playerName())
                                + " <dark_gray>— <aqua>" + FishManager.formatNumber(e.weightKg()) + " kg <gray>(" + MM.escapeTags(e.fishName()) + ")"));
                    }
                }
            }
            case "admin" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                sendAdminHelp(sender);
            }
            case "give", "giverod" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args.length < 3) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca giverod <player> <loại_cần: wood..eternal_genesis> [số lượng]"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                RodTier rod = plugin.rodManager().getById(args[2]);
                if (target == null || rod == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi hoặc loại cần!"));
                    return true;
                }
                int amt = 1;
                if (args.length >= 4) {
                    try { amt = Math.max(1, Math.min(16, Integer.parseInt(args[3]))); } catch (NumberFormatException ignored) {}
                }
                for (int i = 0; i < amt; i++) {
                    giveOrDrop(target, plugin.rodManager().createRodItem(rod));
                }
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao <white>" + amt + "x " + rod.displayName() + " <green>cho <white>" + target.getName()));
            }
            case "giveall" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                Player target = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : (sender instanceof Player p ? p : null);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca giveall <player>"));
                    return true;
                }
                for (RodTier rod : plugin.rodManager().allRods()) {
                    giveOrDrop(target, plugin.rodManager().createRodItem(rod));
                }
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao trọn bộ " + plugin.rodManager().allRods().size() + " bậc cần câu cho <white>" + target.getName()));
            }
            case "givebait", "givemoi" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args.length < 3) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca givebait <player> <loại_mồi|all> [số_lượng]"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi!"));
                    return true;
                }
                int amt = 1;
                if (args.length >= 4) {
                    try {
                        amt = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
                    } catch (NumberFormatException e) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<red>Số lượng không hợp lệ: <white>" + MM.escapeTags(args[3])));
                        return true;
                    }
                }
                if ("all".equalsIgnoreCase(args[2])) {
                    for (BaitAndDropManager.BaitType bt : BaitAndDropManager.BaitType.values()) {
                        giveOrDrop(target, plugin.baitAndDropManager().createBaitItem(bt, amt));
                    }
                    sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao trọn bộ <white>" + amt + "x <green>5 loại mồi cho <white>" + target.getName()));
                    return true;
                }
                BaitAndDropManager.BaitType bait = BaitAndDropManager.BaitType.fromId(args[2]);
                if (bait == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy loại mồi '<white>" + MM.escapeTags(args[2]) + "<red>'!"));
                    return true;
                }
                giveOrDrop(target, plugin.baitAndDropManager().createBaitItem(bait, amt));
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao <white>" + amt + "x " + bait.displayName() + " <green>cho <white>" + target.getName()));
            }
            case "givedrop", "givemat" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args.length < 3) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca givedrop <player> <vật_phẩm_boss|all> [số_lượng]"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi!"));
                    return true;
                }
                int amt = 1;
                if (args.length >= 4) {
                    try {
                        amt = Math.max(1, Math.min(64, Integer.parseInt(args[3])));
                    } catch (NumberFormatException e) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<red>Số lượng không hợp lệ: <white>" + MM.escapeTags(args[3])));
                        return true;
                    }
                }
                if ("all".equalsIgnoreCase(args[2])) {
                    for (BaitAndDropManager.DropMaterial dm : BaitAndDropManager.DropMaterial.values()) {
                        giveOrDrop(target, plugin.baitAndDropManager().createDropItem(dm, amt));
                    }
                    sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao trọn bộ <white>" + amt + "x <green>5 vật phẩm Boss cho <white>" + target.getName()));
                    return true;
                }
                BaitAndDropManager.DropMaterial dm = BaitAndDropManager.DropMaterial.fromId(args[2]);
                if (dm == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy vật phẩm Boss '<white>" + MM.escapeTags(args[2]) + "<red>'!"));
                    return true;
                }
                giveOrDrop(target, plugin.baitAndDropManager().createDropItem(dm, amt));
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao <white>" + amt + "x " + dm.displayName() + " <green>cho <white>" + target.getName()));
            }
            case "givearmor", "givegiap" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args.length < 3) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca givearmor <player> <helmet|chestplate|leggings|boots|full> [1|2|3|4|random]"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi!"));
                    return true;
                }
                vn.soramc.soracauca.manager.FishArmorManager.ArmorTier forcedTier = null;
                if (args.length >= 4 && !"random".equalsIgnoreCase(args[3])) {
                    forcedTier = vn.soramc.soracauca.manager.FishArmorManager.ArmorTier.fromId(args[3]);
                    if (forcedTier == null) {
                        try {
                            forcedTier = vn.soramc.soracauca.manager.FishArmorManager.ArmorTier.fromLevel(Integer.parseInt(args[3]));
                        } catch (NumberFormatException ignored) {}
                    }
                }
                if ("full".equalsIgnoreCase(args[2])) {
                    for (vn.soramc.soracauca.manager.FishArmorManager.ArmorSlot sl : vn.soramc.soracauca.manager.FishArmorManager.ArmorSlot.values()) {
                        vn.soramc.soracauca.manager.FishArmorManager.ArmorTier t = forcedTier != null ? forcedTier : plugin.fishArmorManager().rollRandomTier();
                        giveOrDrop(target, plugin.fishArmorManager().createFishArmor(sl, t));
                    }
                    sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao trọn bộ 4 món Giáp Cá cho <white>" + target.getName()));
                    return true;
                }
                vn.soramc.soracauca.manager.FishArmorManager.ArmorSlot sl = vn.soramc.soracauca.manager.FishArmorManager.ArmorSlot.fromId(args[2]);
                if (sl == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy món giáp '<white>" + MM.escapeTags(args[2]) + "<red>' (helmet|chestplate|leggings|boots|full)!"));
                    return true;
                }
                vn.soramc.soracauca.manager.FishArmorManager.ArmorTier t = forcedTier != null ? forcedTier : plugin.fishArmorManager().rollRandomTier();
                giveOrDrop(target, plugin.fishArmorManager().createFishArmor(sl, t));
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao " + t.colorTag() + sl.displayName() + " [" + t.label() + "] <green>cho <white>" + target.getName()));
            }
            case "givefish" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args.length < 3) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>/ca givefish <player> <species_id|random> [weight_kg] [cooked:true|false]"));
                    return true;
                }
                Player target = Bukkit.getPlayerExact(args[1]);
                if (target == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy người chơi!"));
                    return true;
                }
                FishSpecies sp;
                if ("random".equalsIgnoreCase(args[2])) {
                    List<FishSpecies> allSp = new ArrayList<>(plugin.fishManager().allSpecies());
                    sp = allSp.isEmpty() ? null : allSp.get(ThreadLocalRandom.current().nextInt(allSp.size()));
                } else {
                    sp = plugin.fishManager().getSpecies(args[2]);
                }
                if (sp == null) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<red>Không tìm thấy loài cá '" + MM.escapeTags(args[2]) + "'!"));
                    return true;
                }
                double weight = -1;
                if (args.length >= 4) {
                    try {
                        double parsed = Double.parseDouble(args[3]);
                        if (!Double.isFinite(parsed) || parsed <= 0) {
                            sender.sendMessage(MM.deserialize(config.prefix() + "<red>Cân nặng phải là số dương hợp lệ!"));
                            return true;
                        }
                        weight = Math.min(parsed, 1_000_000.0);
                    } catch (NumberFormatException e) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<red>Cân nặng không hợp lệ: <white>" + MM.escapeTags(args[3])));
                        return true;
                    }
                }
                boolean cooked = args.length >= 5 && Boolean.parseBoolean(args[4]);
                CaughtFish created = plugin.fishManager().createAdminFish(sp, target.getName(), weight, cooked);
                giveOrDrop(target, plugin.fishManager().createFishItem(created));
                sender.sendMessage(MM.deserialize(config.prefix() + "<green>Đã trao cá <white>" + MM.escapeTags(FishManager.plainTextOnly(created.effectiveName()))
                        + " <gray>(" + FishManager.formatNumber(created.weightKg()) + " kg • " + created.sizeTier().mobComparison()
                        + ") <green>cho <white>" + target.getName()));
            }
            case "event" -> {
                if (args.length == 1 || args[1].equalsIgnoreCase("info")) {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<gold>Event Cá Khủng: <aqua>" + plugin.worldEventManager().activeCoordsSummary()));
                    return true;
                }
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                if (args[1].equalsIgnoreCase("stop")) {
                    if (!plugin.worldEventManager().isEventActive()) {
                        sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Hiện không có Event Cá Khủng nào đang chạy."));
                    } else {
                        plugin.worldEventManager().stopEvent();
                    }
                } else if (args[1].equalsIgnoreCase("tp")) {
                    if (!(sender instanceof Player p)) { sender.sendMessage(config.msg("player-only")); return true; }
                    Location loc = plugin.worldEventManager().getEventCenter();
                    if (loc == null) {
                        p.sendMessage(MM.deserialize(config.prefix() + "<yellow>Hiện không có Event Cá Khủng nào đang diễn ra!"));
                    } else {
                        Location safeLoc = loc.clone().add(0, 2, 0);
                        if ((safeLoc.getWorld() != null ? safeLoc.getWorld().getEnvironment() : null) == org.bukkit.World.Environment.NETHER) {
                            p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE, 200, 0, true, false));
                        }
                        p.teleport(safeLoc);
                        p.sendMessage(MM.deserialize(config.prefix() + "<green>Đã dịch chuyển tới tâm Event Cá Khủng!"));
                    }
                } else if (args[1].equalsIgnoreCase("start")) {
                    String mode = args.length >= 3 ? args[2] : "random";
                    Location forced = (sender instanceof Player p) ? p.getLocation() : null;
                    plugin.worldEventManager().startEvent(mode, forced);
                } else {
                    sender.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cách dùng: /ca event <start [ocean|nether|here]|stop|info|tp>"));
                }
            }
            case "reload" -> {
                if (!sender.hasPermission("soracauca.admin")) { sender.sendMessage(config.msg("no-permission")); return true; }
                plugin.reloadAll();
                sender.sendMessage(config.msg("reloaded"));
            }
            default -> {
                if (sender instanceof Player p) plugin.menuGuiManager().openHub(p);
                else sendAdminHelp(sender);
            }
        }
        return true;
    }

    private void giveOrDrop(Player target, ItemStack item) {
        Map<Integer, ItemStack> left = target.getInventory().addItem(item);
        left.values().forEach(rem -> target.getWorld().dropItemNaturally(target.getLocation(), rem));
    }

    private void sendAdminHelp(CommandSender sender) {
        sender.sendMessage(MM.deserialize("<gold><bold>========== LỆNH ADMIN SORACAUCA =========="));
        sender.sendMessage(MM.deserialize("<aqua>/ca giverod <player> <loại_cần> [sl] <gray>- Trao cần câu (18 bậc: wood → eternal_genesis)"));
        sender.sendMessage(MM.deserialize("<aqua>/ca givebait <player> <loại_mồi|all> [sl] <gray>- Trao mồi vật lý (basic_bait → mythic_bait)"));
        sender.sendMessage(MM.deserialize("<aqua>/ca givedrop <player> <vật_phẩm|all> [sl] <gray>- Trao nguyên liệu Boss để chế tạo bàn Vanilla"));
        sender.sendMessage(MM.deserialize("<aqua>/ca givearmor <player> <helmet|chestplate|leggings|boots|full> [1..4|random] <gray>- Trao Giáp Cá 4 cấp Trim"));
        sender.sendMessage(MM.deserialize("<aqua>/ca giveall <player> <gray>- Trao trọn bộ 18 bậc cần câu"));
        sender.sendMessage(MM.deserialize("<aqua>/ca givefish <player> <loài> [kg] [cooked] <gray>- Tạo cá test (VD: nether_star_leviathan 50000)"));
        sender.sendMessage(MM.deserialize("<aqua>/ca event start [ocean|nether|here] <gray>- Mở Event ngay lập tức"));
        sender.sendMessage(MM.deserialize("<aqua>/ca event stop | info | tp <gray>- Dừng / Xem / Dịch chuyển tới Event"));
        sender.sendMessage(MM.deserialize("<aqua>/ca tour start | stop | info <gray>- Mở / Kết thúc / Xem Giải Đấu Câu Cá"));
        sender.sendMessage(MM.deserialize("<aqua>/ca reload <gray>- Tải lại toàn bộ file cấu hình YAML"));
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) {
            List<String> list = new ArrayList<>(List.of("menu", "recipe", "craft", "upgrade", "fish", "guide", "skill", "view", "stats", "suacan", "top", "tour", "cho", "thachdau", "choida", "cuoc", "nauan", "danhieu", "event"));
            if (sender.hasPermission("soracauca.admin")) {
                list.addAll(List.of("giverod", "givebait", "givedrop", "givearmor", "givefish", "giveall", "admin", "reload"));
            }
            return list.stream().filter(s -> s.startsWith(args[0].toLowerCase())).toList();
        }
        String cur = args[args.length - 1].toLowerCase();
        boolean isAdmin = sender.hasPermission("soracauca.admin");
        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("thachdau") || args[0].equalsIgnoreCase("duel")) {
                List<String> opts = new ArrayList<>(List.of("accept", "deny"));
                Bukkit.getOnlinePlayers().forEach(pl -> opts.add(pl.getName()));
                return opts.stream().filter(s -> s.toLowerCase().startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("choida") || args[0].equalsIgnoreCase("dauca") || args[0].equalsIgnoreCase("arena")) {
                List<String> opts = new ArrayList<>(List.of("accept"));
                Bukkit.getOnlinePlayers().forEach(pl -> opts.add(pl.getName()));
                return opts.stream().filter(s -> s.toLowerCase().startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("cuoc") || args[0].equalsIgnoreCase("bet")) {
                return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(s -> s.toLowerCase().startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("event")) {
                List<String> opts = isAdmin ? List.of("start", "stop", "info", "tp") : List.of("info");
                return opts.stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("top") || args[0].equalsIgnoreCase("bxh") || args[0].equalsIgnoreCase("leaderboard")) {
                return List.of("kg", "record", "boss", "codex").stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("tour") || args[0].equalsIgnoreCase("tournament") || args[0].equalsIgnoreCase("giaidau")) {
                List<String> opts = isAdmin ? List.of("info", "start", "stop") : List.of("info");
                return opts.stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (isAdmin && (args[0].equalsIgnoreCase("giverod") || args[0].equalsIgnoreCase("give")
                    || args[0].equalsIgnoreCase("givebait") || args[0].equalsIgnoreCase("givemoi")
                    || args[0].equalsIgnoreCase("givedrop") || args[0].equalsIgnoreCase("givemat")
                    || args[0].equalsIgnoreCase("givearmor") || args[0].equalsIgnoreCase("givegiap")
                    || args[0].equalsIgnoreCase("givefish") || args[0].equalsIgnoreCase("giveall"))) {
                return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                        .filter(s -> s.toLowerCase().startsWith(cur)).toList();
            }
        }
        if (args.length == 3 && isAdmin) {
            if (args[0].equalsIgnoreCase("giverod") || args[0].equalsIgnoreCase("give")) {
                return plugin.rodManager().allRods().stream().map(RodTier::id).toList().stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("givebait") || args[0].equalsIgnoreCase("givemoi")) {
                List<String> bs = new ArrayList<>();
                for (BaitAndDropManager.BaitType bt : BaitAndDropManager.BaitType.values()) bs.add(bt.id());
                bs.add("all");
                return bs.stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("givedrop") || args[0].equalsIgnoreCase("givemat")) {
                List<String> ds = new ArrayList<>();
                for (BaitAndDropManager.DropMaterial dm : BaitAndDropManager.DropMaterial.values()) ds.add(dm.id());
                ds.add("all");
                return ds.stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("givearmor") || args[0].equalsIgnoreCase("givegiap")) {
                return List.of("helmet", "chestplate", "leggings", "boots", "full").stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("givefish")) {
                List<String> sp = new ArrayList<>(plugin.fishManager().allSpecies().stream().map(FishSpecies::id).toList());
                sp.add("random");
                return sp.stream().filter(s -> s.startsWith(cur)).toList();
            }
            if (args[0].equalsIgnoreCase("event") && args[1].equalsIgnoreCase("start")) {
                return List.of("ocean", "nether", "here").stream().filter(s -> s.startsWith(cur)).toList();
            }
        }
        if (args.length == 4 && isAdmin && (args[0].equalsIgnoreCase("givebait") || args[0].equalsIgnoreCase("givemoi")
                || args[0].equalsIgnoreCase("givedrop") || args[0].equalsIgnoreCase("givemat"))) {
            return List.of("1", "8", "16", "32", "64").stream().filter(s -> s.startsWith(cur)).toList();
        }
        if (args.length == 4 && isAdmin && (args[0].equalsIgnoreCase("givearmor") || args[0].equalsIgnoreCase("givegiap"))) {
            return List.of("random", "1", "2", "3", "4").stream().filter(s -> s.startsWith(cur)).toList();
        }
        if (args.length == 4 && isAdmin && (args[0].equalsIgnoreCase("giverod") || args[0].equalsIgnoreCase("give"))) {
            return List.of("1", "2", "4").stream().filter(s -> s.startsWith(cur)).toList();
        }
        if (args.length == 4 && isAdmin && args[0].equalsIgnoreCase("givefish")) {
            return List.of("10", "500", "5000", "25000", "50000").stream().filter(s -> s.startsWith(cur)).toList();
        }
        if (args.length == 5 && isAdmin && args[0].equalsIgnoreCase("givefish")) {
            return List.of("false", "true").stream().filter(s -> s.startsWith(cur)).toList();
        }
        return List.of();
    }
}
