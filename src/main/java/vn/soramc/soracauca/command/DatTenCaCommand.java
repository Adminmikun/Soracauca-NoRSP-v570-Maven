package vn.soramc.soracauca.command;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.FishManager;
import vn.soramc.soracauca.manager.HeldFishManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.List;
import java.util.Locale;

public final class DatTenCaCommand implements CommandExecutor, TabCompleter {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final ConfigManager config;
    private final FishManager fishManager;
    private final HeldFishManager heldFishManager;

    public DatTenCaCommand(ConfigManager config, FishManager fishManager, HeldFishManager heldFishManager) {
        this.config = config;
        this.fishManager = fishManager;
        this.heldFishManager = heldFishManager;
    }

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("soracauca.use") && !sender.hasPermission("soracauca.admin")) {
            sender.sendMessage(config.msg("no-permission"));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(config.msg("player-only"));
            return true;
        }
        ItemStack hand = player.getInventory().getItemInMainHand();
        CaughtFish fish = fishManager.parseFish(hand);
        if (fish == null) {
            player.sendMessage(config.msg("not-holding-fish"));
            return true;
        }
        if (args.length == 0) {
            player.sendMessage(MM.deserialize(config.prefix() + "<yellow>Cách dùng: <white>/datenca <tên mới> <gray>hoặc <white>/datenca reset"));
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reset")) {
            ItemStack reset = fishManager.renameFish(hand, null);
            player.getInventory().setItemInMainHand(reset);
            heldFishManager.updatePlayer(player);
            player.sendMessage(MM.deserialize(config.prefix()
                    + config.rawMessage("rename-reset").replace("{name}", MM.escapeTags(FishManager.plainTextOnly(fish.originalName())))));
            return true;
        }

        String rawName = String.join(" ", args).trim();
        boolean allowColors = player.hasPermission(config.main().getString("rename.allow-colors-permission", "soracauca.rename.color"));
        String clean = FishManager.stripLegacyAndEscape(rawName, allowColors);
        String plain = FishManager.plainTextOnly(clean);
        int maxLen = config.main().getInt("rename.max-length", 32);
        if (plain.isBlank()) {
            player.sendMessage(MM.deserialize(config.prefix() + "<red>Tên cá không được để trống!"));
            return true;
        }
        if (rawName.length() > maxLen * 3 || plain.length() > maxLen) {
            player.sendMessage(MM.deserialize(config.prefix()
                    + config.rawMessage("rename-too-long").replace("{max}", String.valueOf(maxLen))));
            return true;
        }
        String lower = plain.toLowerCase(Locale.ROOT);
        for (String blocked : config.blockedRenameWords()) {
            if (lower.contains(blocked.toLowerCase(Locale.ROOT))) {
                player.sendMessage(config.msg("rename-blocked"));
                return true;
            }
        }

        ItemStack renamed = fishManager.renameFish(hand, clean);
        player.getInventory().setItemInMainHand(renamed);
        heldFishManager.updatePlayer(player);
        player.sendMessage(MM.deserialize(config.prefix()
                + config.rawMessage("rename-success").replace("{name}", MM.escapeTags(plain))));
        return true;
    }

    @Override
    public List<String> onTabComplete(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (args.length == 1) return List.of("reset");
        return List.of();
    }
}
