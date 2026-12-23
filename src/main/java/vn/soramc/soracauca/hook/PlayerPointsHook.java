package vn.soramc.soracauca.hook;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * Tích hợp PlayerPoints an toàn qua Reflection (softdepend, không cần JAR ngoài khi build Maven).
 */
public final class PlayerPointsHook {
    private Object api;
    private Method lookMethod;
    private Method takeMethod;
    private Method giveMethod;

    public PlayerPointsHook() {
        refresh();
    }

    public void refresh() {
        this.api = null;
        this.lookMethod = null;
        this.takeMethod = null;
        this.giveMethod = null;
        try {
            Plugin pp = Bukkit.getPluginManager().getPlugin("PlayerPoints");
            if (pp == null || !pp.isEnabled()) return;
            Method getApi = pp.getClass().getMethod("getAPI");
            Object resolved = getApi.invoke(pp);
            if (resolved == null) return;
            this.lookMethod = resolved.getClass().getMethod("look", UUID.class);
            this.takeMethod = resolved.getClass().getMethod("take", UUID.class, int.class);
            this.giveMethod = resolved.getClass().getMethod("give", UUID.class, int.class);
            this.api = resolved;
        } catch (Throwable ignored) {
            this.api = null;
        }
    }

    public boolean isAvailable() {
        return api != null && lookMethod != null && takeMethod != null;
    }

    public int look(UUID playerId) {
        if (!isAvailable() || playerId == null) return 0;
        try {
            Object res = lookMethod.invoke(api, playerId);
            return (res instanceof Number n) ? Math.max(0, n.intValue()) : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    public boolean take(UUID playerId, int amount) {
        if (!isAvailable() || playerId == null || amount <= 0) return false;
        try {
            Object res = takeMethod.invoke(api, playerId, amount);
            return (res instanceof Boolean b) && b;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public boolean give(UUID playerId, int amount) {
        if (!isAvailable() || playerId == null || amount <= 0 || giveMethod == null) return false;
        try {
            Object res = giveMethod.invoke(api, playerId, amount);
            return (res instanceof Boolean b) && b;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
