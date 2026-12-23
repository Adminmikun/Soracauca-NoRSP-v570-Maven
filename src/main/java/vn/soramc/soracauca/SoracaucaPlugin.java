package vn.soramc.soracauca;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import vn.soramc.soracauca.command.BanCaCommand;
import vn.soramc.soracauca.command.DatTenCaCommand;
import vn.soramc.soracauca.command.KhoeCaCommand;
import vn.soramc.soracauca.command.SoraCaucaCommand;
import vn.soramc.soracauca.config.ConfigManager;
import vn.soramc.soracauca.hook.PlayerPointsHook;
import vn.soramc.soracauca.hook.SoraCaucaExpansion;
import vn.soramc.soracauca.listener.AnvilRenameListener;
import vn.soramc.soracauca.listener.EntityProtectListener;
import vn.soramc.soracauca.listener.FishingListener;
import vn.soramc.soracauca.manager.*;

public final class SoracaucaPlugin extends JavaPlugin {
    private ConfigManager configManager;
    private PdcKeys pdcKeys;
    private RodManager rodManager;
    private FishManager fishManager;
    private StatsManager statsManager;
    private HeldFishManager heldFishManager;
    private FishingSessionManager sessionManager;
    private SellGuiManager sellGuiManager;
    private MenuGuiManager menuGuiManager;
    private CookingManager cookingManager;
    private WorldEventManager worldEventManager;
    private TournamentManager tournamentManager;
    private BaitAndDropManager baitAndDropManager;
    private PlayerPointsHook playerPointsHook;
    private FishArmorManager fishArmorManager;
    private CraftUpgradeGuiManager craftUpgradeGuiManager;

    // v5.6.0 Mega Update Managers
    private DynamicMarketManager dynamicMarketManager;
    private WeatherTimeManager weatherTimeManager;
    private OffshoreBoatManager offshoreBoatManager;
    private ChaosCatchManager chaosCatchManager;
    private TreasureManager treasureManager;
    private DuelManager duelManager;
    private FishArenaManager fishArenaManager;
    private AxolotlMountManager axolotlMountManager;
    private SeafoodCookingGuiManager seafoodCookingGuiManager;
    private TitleManager titleManager;
    private SeaGuardianRaidManager seaGuardianRaidManager;

    private Economy economy;
    private SoraCaucaExpansion papiExpansion;

    @Override
    public void onEnable() {
        this.configManager = new ConfigManager(this);
        this.pdcKeys = new PdcKeys(this);
        this.rodManager = new RodManager(this, configManager, pdcKeys);
        this.fishManager = new FishManager(configManager, pdcKeys);
        this.statsManager = new StatsManager(this);
        this.heldFishManager = new HeldFishManager(this, configManager, pdcKeys, fishManager, statsManager);
        this.sessionManager = new FishingSessionManager(this, configManager, pdcKeys, rodManager, fishManager, statsManager);
        this.sellGuiManager = new SellGuiManager(this, configManager, fishManager);
        this.menuGuiManager = new MenuGuiManager(this, configManager);
        this.cookingManager = new CookingManager(this, configManager, fishManager);
        this.worldEventManager = new WorldEventManager(this, configManager);
        this.tournamentManager = new TournamentManager(this, configManager);
        this.baitAndDropManager = new BaitAndDropManager(this, configManager, pdcKeys);
        this.playerPointsHook = new PlayerPointsHook();
        this.fishArmorManager = new FishArmorManager(this, configManager, pdcKeys);
        this.craftUpgradeGuiManager = new CraftUpgradeGuiManager(this, configManager, pdcKeys);

        // v5.6.0
        this.dynamicMarketManager = new DynamicMarketManager(this, configManager, fishManager);
        this.weatherTimeManager = new WeatherTimeManager(this, configManager);
        this.offshoreBoatManager = new OffshoreBoatManager(configManager);
        this.chaosCatchManager = new ChaosCatchManager(this, configManager, pdcKeys, fishManager);
        this.treasureManager = new TreasureManager(this, configManager, pdcKeys);
        this.duelManager = new DuelManager(this, configManager);
        this.fishArenaManager = new FishArenaManager(this, configManager, pdcKeys, fishManager);
        this.axolotlMountManager = new AxolotlMountManager(this, configManager, pdcKeys, fishManager);
        this.seafoodCookingGuiManager = new SeafoodCookingGuiManager(this, configManager, pdcKeys, fishManager);
        this.titleManager = new TitleManager(statsManager, fishManager);
        this.seaGuardianRaidManager = new SeaGuardianRaidManager(this, configManager, pdcKeys);

        setupVault();
        playerPointsHook.refresh();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            setupVault();
            playerPointsHook.refresh();
            if (this.economy != null) {
                getLogger().info("Đã kết nối Vault Economy: " + this.economy.getName());
            } else {
                getLogger().warning("Chưa tìm thấy Economy provider qua Vault! Lệnh /banca sẽ tự kiểm tra lại khi người chơi mở.");
            }
            if (playerPointsHook.isAvailable()) {
                getLogger().info("Đã kết nối PlayerPoints (Coin cường hóa Cần & Giáp Cá).");
            }
        }, 1L);
        setupPlaceholderApi();
        rodManager.startHoldEffectTask();
        registerListeners();
        registerCommands();

        for (Player p : Bukkit.getOnlinePlayers()) {
            statsManager.updatePlayerName(p.getUniqueId(), p.getName());
            rodManager.discoverAllFor(p);
            baitAndDropManager.discoverAllFor(p);
        }

        getLogger().info("Soracauca v" + getPluginMeta().getVersion() + " [" + configManager.main().getString("edition", "NO_RSP")
                + "] đã khởi động! Lưu trữ: " + (statsManager.isSqliteEnabled() ? "SQLite (WAL)" : "YAML")
                + " • Công thức đã nạp: " + rodManager.registeredRecipeCount());
    }

    @Override
    public void onDisable() {
        if (sellGuiManager != null) sellGuiManager.closeAllOnDisable();
        if (craftUpgradeGuiManager != null) craftUpgradeGuiManager.closeAllOnDisable();
        if (sessionManager != null) sessionManager.shutdown();
        if (heldFishManager != null) heldFishManager.shutdown();
        if (worldEventManager != null) worldEventManager.shutdown();
        if (tournamentManager != null) tournamentManager.shutdown();
        if (dynamicMarketManager != null) dynamicMarketManager.shutdown();
        if (weatherTimeManager != null) weatherTimeManager.shutdown();
        if (chaosCatchManager != null) chaosCatchManager.shutdown();
        if (treasureManager != null) treasureManager.shutdown();
        if (duelManager != null) duelManager.shutdown();
        if (fishArenaManager != null) fishArenaManager.shutdown();
        if (axolotlMountManager != null) axolotlMountManager.shutdown();
        if (seaGuardianRaidManager != null) seaGuardianRaidManager.shutdown();
        if (baitAndDropManager != null) baitAndDropManager.shutdown();
        if (rodManager != null) rodManager.shutdown();
        if (papiExpansion != null) {
            try { papiExpansion.unregister(); } catch (Throwable ignored) {}
        }
        if (statsManager != null) statsManager.saveSync();
    }

    public void reloadAll() {
        configManager.reloadAll();
        rodManager.reload();
        fishManager.reload();
        if (worldEventManager != null) worldEventManager.reload();
        if (tournamentManager != null) tournamentManager.reload();
        if (dynamicMarketManager != null) dynamicMarketManager.reload();
        if (playerPointsHook != null) playerPointsHook.refresh();
        for (Player p : Bukkit.getOnlinePlayers()) {
            rodManager.discoverAllFor(p);
            baitAndDropManager.discoverAllFor(p);
        }
    }

    private void setupVault() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) return;
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp != null) {
            this.economy = rsp.getProvider();
        }
    }

    private void setupPlaceholderApi() {
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") != null) {
            this.papiExpansion = new SoraCaucaExpansion(this);
            this.papiExpansion.register();
        }
    }

    private void registerListeners() {
        var pm = getServer().getPluginManager();
        pm.registerEvents(new FishingListener(this, configManager, rodManager, fishManager,
                sessionManager, heldFishManager, worldEventManager, statsManager), this);
        pm.registerEvents(new AnvilRenameListener(configManager, fishManager, rodManager), this);
        pm.registerEvents(new EntityProtectListener(pdcKeys, sessionManager), this);
        pm.registerEvents(sellGuiManager, this);
        pm.registerEvents(menuGuiManager, this);
        pm.registerEvents(cookingManager, this);
        pm.registerEvents(baitAndDropManager, this);
        pm.registerEvents(fishArmorManager, this);
        pm.registerEvents(craftUpgradeGuiManager, this);
        // v5.6.0 Listeners
        pm.registerEvents(chaosCatchManager, this);
        pm.registerEvents(treasureManager, this);
        pm.registerEvents(duelManager, this);
        pm.registerEvents(fishArenaManager, this);
        pm.registerEvents(axolotlMountManager, this);
        pm.registerEvents(seafoodCookingGuiManager, this);
        pm.registerEvents(seaGuardianRaidManager, this);
    }

    private void registerCommands() {
        SoraCaucaCommand mainCmd = new SoraCaucaCommand(this, configManager);
        PluginCommand ca = getCommand("soracauca");
        if (ca != null) {
            ca.setExecutor(mainCmd);
            ca.setTabCompleter(mainCmd);
        }
        PluginCommand banca = getCommand("banca");
        if (banca != null) {
            banca.setExecutor(new BanCaCommand(configManager, sellGuiManager));
        }
        PluginCommand khoeca = getCommand("khoeca");
        if (khoeca != null) {
            khoeca.setExecutor(new KhoeCaCommand(configManager, fishManager));
        }
        PluginCommand datenca = getCommand("datenca");
        if (datenca != null) {
            DatTenCaCommand dt = new DatTenCaCommand(configManager, fishManager, heldFishManager);
            datenca.setExecutor(dt);
            datenca.setTabCompleter(dt);
        }
    }

    public Economy economy() {
        if (this.economy == null) {
            setupVault();
        }
        return this.economy;
    }
    public PdcKeys pdcKeys() { return pdcKeys; }
    public RodManager rodManager() { return rodManager; }
    public FishManager fishManager() { return fishManager; }
    public StatsManager statsManager() { return statsManager; }
    public HeldFishManager heldFishManager() { return heldFishManager; }
    public FishingSessionManager sessionManager() { return sessionManager; }
    public SellGuiManager sellGuiManager() { return sellGuiManager; }
    public MenuGuiManager menuGuiManager() { return menuGuiManager; }
    public WorldEventManager worldEventManager() { return worldEventManager; }
    public TournamentManager tournamentManager() { return tournamentManager; }
    public BaitAndDropManager baitAndDropManager() { return baitAndDropManager; }
    public PlayerPointsHook playerPointsHook() { return playerPointsHook; }
    public FishArmorManager fishArmorManager() { return fishArmorManager; }
    public CraftUpgradeGuiManager craftUpgradeGuiManager() { return craftUpgradeGuiManager; }
    public DynamicMarketManager dynamicMarketManager() { return dynamicMarketManager; }
    public WeatherTimeManager weatherTimeManager() { return weatherTimeManager; }
    public OffshoreBoatManager offshoreBoatManager() { return offshoreBoatManager; }
    public ChaosCatchManager chaosCatchManager() { return chaosCatchManager; }
    public TreasureManager treasureManager() { return treasureManager; }
    public DuelManager duelManager() { return duelManager; }
    public FishArenaManager fishArenaManager() { return fishArenaManager; }
    public AxolotlMountManager axolotlMountManager() { return axolotlMountManager; }
    public SeafoodCookingGuiManager seafoodCookingGuiManager() { return seafoodCookingGuiManager; }
    public TitleManager titleManager() { return titleManager; }
    public SeaGuardianRaidManager seaGuardianRaidManager() { return seaGuardianRaidManager; }
}
