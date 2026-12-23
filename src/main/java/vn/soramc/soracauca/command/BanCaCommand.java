package vn.soramc.soracauca.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.SellGuiManager;

public final class BanCaCommand implements CommandExecutor {
    private final ConfigManager config;
    private final SellGuiManager sellGuiManager;

    public BanCaCommand(ConfigManager config, SellGuiManager sellGuiManager) {
        this.config = config;
        this.sellGuiManager = sellGuiManager;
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
        sellGuiManager.openGui(player);
        return true;
    }
}
