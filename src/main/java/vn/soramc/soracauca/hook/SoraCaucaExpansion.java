package vn.soramc.soracauca.hook;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import vn.soramc.soracauca.SoracaucaPlugin;
import vn.soramc.soracauca.manager.FishManager;

public final class SoraCaucaExpansion extends PlaceholderExpansion {
    private final SoracaucaPlugin plugin;

    public SoraCaucaExpansion(SoracaucaPlugin plugin) {
        this.plugin = plugin;
    }

    @Override public @NotNull String getIdentifier() { return "soracauca"; }
    @Override public @NotNull String getAuthor() { return "SoraMC"; }
    @Override public @NotNull String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, @NotNull String params) {
        if (params.equalsIgnoreCase("event_active")) {
            return plugin.worldEventManager().isEventActive() ? "Có" : "Không";
        }
        if (params.equalsIgnoreCase("event_coords")) {
            return plugin.worldEventManager().activeCoordsSummary();
        }
        if (params.equalsIgnoreCase("tournament_active")) {
            return (plugin.tournamentManager() != null && plugin.tournamentManager().isActive()) ? "Có" : "Không";
        }
        if (params.equalsIgnoreCase("tournament_time")) {
            return plugin.tournamentManager() != null ? plugin.tournamentManager().getFormattedTimeLeft() : "Chưa diễn ra";
        }
        if (params.equalsIgnoreCase("market_info")) {
            return plugin.dynamicMarketManager() != null ? plugin.dynamicMarketManager().getFormattedSummary() : "Ổn định";
        }
        if (params.equalsIgnoreCase("blood_moon")) {
            return (plugin.weatherTimeManager() != null && plugin.weatherTimeManager().isBloodMoonActive()) ? "Có" : "Không";
        }
        if (params.equalsIgnoreCase("server_record_holder")) {
            var top = plugin.titleManager() != null ? plugin.titleManager().getServerRecordHolder() : null;
            return top != null ? top.name() : "Chưa có";
        }
        if (params.equalsIgnoreCase("server_record_kg")) {
            var top = plugin.titleManager() != null ? plugin.titleManager().getServerRecordHolder() : null;
            return top != null ? FishManager.formatNumber(top.score()) : "0";
        }
        if (player == null) return "";
        int totalSpecies = plugin.fishManager().allSpecies().size();
        return switch (params.toLowerCase()) {
            case "total_kg" -> FishManager.formatNumber(plugin.statsManager().getTotalKg(player.getUniqueId()));
            case "record_kg" -> FishManager.formatNumber(plugin.statsManager().getRecordKg(player.getUniqueId()));
            case "record_name" -> plugin.statsManager().getRecordName(player.getUniqueId());
            case "catches" -> String.valueOf(plugin.statsManager().getTotalCatches(player.getUniqueId()));
            case "boss_kills" -> String.valueOf(plugin.statsManager().getBossKills(player.getUniqueId()));
            case "discovered" -> plugin.statsManager().getDiscoveredCount(player.getUniqueId())
                    + "/" + totalSpecies;
            case "codex_sell_bonus" -> String.valueOf((int) Math.round(plugin.statsManager().getCodexSellBonus(player.getUniqueId(), totalSpecies) * 100.0));
            case "codex_drop_bonus" -> String.valueOf((int) Math.round(plugin.statsManager().getCodexDropBonus(player.getUniqueId(), totalSpecies) * 100.0));
            case "codex_mut_bonus" -> String.valueOf((int) Math.round(plugin.statsManager().getCodexMutationBonus(player.getUniqueId(), totalSpecies) * 100.0));
            case "tag" -> FishManager.plainTextOnly(
                    plugin.statsManager().getFisherTag(player.getUniqueId(), totalSpecies));
            case "title" -> plugin.titleManager() != null ? plugin.titleManager().getLegacyTitle(player.getUniqueId()) : "";
            case "title_plain" -> FishManager.plainTextOnly(
                    plugin.titleManager() != null ? plugin.titleManager().getMiniMessageTitle(player.getUniqueId()) : "");
            case "skill" -> plugin.statsManager().getSkill(player.getUniqueId()).id();
            default -> null;
        };
    }
}
