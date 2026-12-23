package vn.soramc.soracauca.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;

public final class ConfigManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private final JavaPlugin plugin;

    private FileConfiguration rodsConfig;
    private FileConfiguration fishesConfig;
    private FileConfiguration namesConfig;
    private FileConfiguration skillsConfig;
    private FileConfiguration messagesConfig;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        reloadAll();
    }

    public void reloadAll() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        rodsConfig = loadYaml("rods.yml");
        fishesConfig = loadYaml("fishes.yml");
        namesConfig = loadYaml("names.yml");
        skillsConfig = loadYaml("skills.yml");
        messagesConfig = loadYaml("messages.yml");
    }

    private FileConfiguration loadYaml(String fileName) {
        File file = new File(plugin.getDataFolder(), fileName);
        if (!file.exists()) {
            plugin.saveResource(fileName, false);
        }
        return YamlConfiguration.loadConfiguration(file);
    }

    public FileConfiguration main() { return plugin.getConfig(); }
    public FileConfiguration rods() { return rodsConfig; }
    public FileConfiguration fishes() { return fishesConfig; }
    public FileConfiguration names() { return namesConfig; }
    public FileConfiguration skills() { return skillsConfig; }
    public FileConfiguration messages() { return messagesConfig; }

    public boolean isResourcePackEnabled() {
        return main().getBoolean("resource-pack.enabled", false);
    }

    public String resourcePackNamespace() {
        return main().getString("resource-pack.namespace", "soracauca");
    }

    public Component msg(String key) {
        String prefix = messagesConfig.getString("prefix", "<#4DD0E1>[SoraCauCa] ");
        String body = messagesConfig.getString(key, key);
        return MM.deserialize(prefix + body);
    }

    public Component msgRaw(String miniMessage) {
        return MM.deserialize(miniMessage);
    }

    public String rawMessage(String key) {
        return messagesConfig.getString(key, key);
    }

    public String prefix() {
        return messagesConfig.getString("prefix", "<#4DD0E1>[SoraCauCa] ");
    }

    public List<String> blockedRenameWords() {
        return main().getStringList("rename.blocked-words");
    }
}
