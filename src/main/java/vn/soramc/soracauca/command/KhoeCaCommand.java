package vn.soramc.soracauca.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.manager.FishManager;
import vn.soramc.soracauca.model.CaughtFish;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class KhoeCaCommand implements CommandExecutor {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final ConfigManager config;
    private final FishManager fishManager;
    private final Map<UUID, Long> cooldowns = new ConcurrentHashMap<>();

    public KhoeCaCommand(ConfigManager config, FishManager fishManager) {
        this.config = config;
        this.fishManager = fishManager;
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

        long now = System.currentTimeMillis();
        long cdSec = config.main().getLong("showcase.cooldown-seconds", 60L);
        long readyAt = cooldowns.getOrDefault(player.getUniqueId(), 0L);
        if (now < readyAt && !player.hasPermission("soracauca.admin")) {
            long left = (readyAt - now + 999) / 1000;
            player.sendMessage(MM.deserialize(config.prefix()
                    + config.rawMessage("showcase-cooldown").replace("{seconds}", String.valueOf(left))));
            return true;
        }
        cooldowns.entrySet().removeIf(e -> e.getValue() < now);
        cooldowns.put(player.getUniqueId(), now + cdSec * 1000L);

        String tierLabel = fish.netherStar() ? "<gold><bold>TỐI THƯỢNG ★" : fish.sizeTier().colorTag() + fish.sizeTier().title();
        String mutBadge = fish.mutation().isMutated() ? " " + fish.mutation().formattedBadge() : "";
        String msg = config.rawMessage("showcase-broadcast")
                .replace("{player}", MM.escapeTags(player.getName()))
                .replace("{name}", MM.escapeTags(FishManager.plainTextOnly(fish.effectiveName())) + mutBadge)
                .replace("{tier}", tierLabel)
                .replace("{weight}", FishManager.formatNumber(fish.weightKg()))
                .replace("{size_label}", fish.sizeTier().mobComparison());

        Component broadcast = MM.deserialize(config.prefix() + msg + " <dark_gray>(<green>$" + FishManager.formatNumber(fish.price()) + "<dark_gray>)")
                .hoverEvent(hand.asHoverEvent());
        Bukkit.broadcast(broadcast);
        return true;
    }
}
