package dev.glitchmace;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

public final class GlitchMacePlugin extends JavaPlugin implements Listener, TabExecutor {

    private YamlConfiguration data;
    private File dataFile;
    private Altars altars;
    private BlueScreen event;
    private MaceListener mace;
    private Fragments fragments;
    private final Set<UUID> packLoaded = new HashSet<>();
    private long lastEventEnd = System.currentTimeMillis();

    /** True if this player has the Glitch Mace resource pack (needed for full-screen textures). */
    public boolean hasPack(Player p) {
        return getConfig().getBoolean("resource-pack.assume-loaded", false) || packLoaded.contains(p.getUniqueId());
    }

    /** Config files from 1.0.0 are upgraded: new mace numbers are applied, the admin's own settings are kept. */
    private void upgradeConfig() {
        if (getConfig().getInt("config-version", 1) >= 2) return;
        File cfgFile = new File(getDataFolder(), "config.yml");
        if (!cfgFile.exists()) return;
        YamlConfiguration old = YamlConfiguration.loadConfiguration(cfgFile);
        File backup = new File(getDataFolder(), "config.v1.yml");
        if (backup.exists()) backup.delete();
        cfgFile.renameTo(backup);
        saveResource("config.yml", true);
        reloadConfig();
        for (String sec : new String[]{"resource-pack", "event", "auto-event", "forge", "altars"}) {
            ConfigurationSection cs = old.getConfigurationSection(sec);
            if (cs == null) continue;
            for (String k : cs.getKeys(true)) {
                if (!cs.isConfigurationSection(k)) getConfig().set(sec + "." + k, cs.get(k));
            }
        }
        saveConfig();
        getLogger().info("config.yml upgraded to version 2 (your old file was saved as config.v1.yml).");
    }

    public YamlConfiguration data() {
        return data;
    }

    public Altars altars() {
        return altars;
    }

    public BlueScreen event() {
        return event;
    }

    public void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("Could not save data.yml: " + e.getMessage());
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        upgradeConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        Items.init(this);
        Cutscene.init(this);

        altars = new Altars(this);
        event = new BlueScreen(this);
        mace = new MaceListener(this);
        fragments = new Fragments(this);
        Bukkit.getPluginManager().registerEvents(altars, this);
        Bukkit.getPluginManager().registerEvents(event, this);
        Bukkit.getPluginManager().registerEvents(mace, this);
        Bukkit.getPluginManager().registerEvents(fragments, this);
        Bukkit.getPluginManager().registerEvents(new Cutscene.Quit(), this);
        Bukkit.getPluginManager().registerEvents(this, this);

        for (String name : new String[]{"glitchmace", "bluescreen"}) {
            var cmd = getCommand(name);
            if (cmd != null) {
                cmd.setExecutor(this);
                cmd.setTabCompleter(this);
            }
        }
        // forge entities are persistent; re-attach once worlds are up
        Bukkit.getScheduler().runTaskLater(this, altars::restoreForge, 40L);

        // optional automatic scheduling
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!getConfig().getBoolean("auto-event.enabled", false)) return;
            if (event.state() != BlueScreen.State.IDLE) {
                lastEventEnd = System.currentTimeMillis();
                return;
            }
            long every = getConfig().getLong("auto-event.interval-minutes", 180) * 60_000L;
            if (System.currentTimeMillis() - lastEventEnd >= every
                    && Bukkit.getOnlinePlayers().size() >= getConfig().getInt("auto-event.min-players", 1)) {
                event.start();
            }
        }, 1200L, 1200L);
    }

    @Override
    public void onDisable() {
        Cutscene.releaseAll();
        if (event != null) event.shutdown();
        if (mace != null) mace.shutdown();
        saveData();
    }

    // -------------------------------------------------------------- resource pack

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        sendPack(e.getPlayer());
    }

    @EventHandler
    public void onPackStatus(PlayerResourcePackStatusEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (e.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) packLoaded.add(id);
        else if (e.getStatus() == PlayerResourcePackStatusEvent.Status.DECLINED
                || e.getStatus() == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD
                || e.getStatus() == PlayerResourcePackStatusEvent.Status.FAILED_RELOAD) packLoaded.remove(id);
    }

    @EventHandler
    public void onQuitPack(PlayerQuitEvent e) {
        packLoaded.remove(e.getPlayer().getUniqueId());
    }

    private void sendPack(Player p) {
        String url = getConfig().getString("resource-pack.url", "");
        if (url == null || url.isBlank()) return;
        String sha1 = getConfig().getString("resource-pack.sha1", "");
        try {
            byte[] hash = null;
            if (sha1 != null && sha1.length() == 40) {
                hash = new byte[20];
                for (int i = 0; i < 20; i++) hash[i] = (byte) Integer.parseInt(sha1.substring(i * 2, i * 2 + 2), 16);
            }
            p.setResourcePack(UUID.nameUUIDFromBytes("glitchmace-pack".getBytes()), url, hash,
                    Component.text("The Glitch Mace texture pack makes the glitch visible."),
                    getConfig().getBoolean("resource-pack.force", false));
        } catch (Exception ex) {
            getLogger().warning("Could not send resource pack: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ commands

    private void msg(CommandSender s, String t) {
        s.sendMessage(Items.line(t, 0x6FA8FF));
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("bluescreen")) {
            if (a.length > 0 && a[0].equalsIgnoreCase("enter")) {
                if (!(s instanceof Player p)) return true;
                event.enter(p);
            } else {
                msg(s, "Blue Screen: " + event.state() + (event.state() == BlueScreen.State.OPEN
                        ? " (" + event.secondsLeft() + "s left, /bluescreen enter)" : ""));
            }
            return true;
        }

        if (a.length == 0) {
            msg(s, "/glitchmace event <start|stop|status> | forge <set|place|remove|unlock|status> | give <mace|fragment> | pack | reload");
            return true;
        }
        if (!s.hasPermission("glitchmace.admin")) {
            s.sendMessage(Items.line("No permission.", 0xFF5555));
            return true;
        }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "event" -> {
                String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "status";
                switch (sub) {
                    case "start" -> msg(s, event.start() ? "Blue Screen event started." : "An event is already running (or the world failed to build).");
                    case "stop" -> {
                        event.close(true);
                        lastEventEnd = System.currentTimeMillis();
                        msg(s, "Event stopped.");
                    }
                    default -> msg(s, "State: " + event.state());
                }
            }
            case "forge" -> forge(s, a);
            case "give" -> give(s, a);
            case "pack" -> {
                if (s instanceof Player p) sendPack(p);
            }
            case "reload" -> {
                reloadConfig();
                msg(s, "Config reloaded.");
            }
            default -> msg(s, "Unknown subcommand.");
        }
        return true;
    }

    private void forge(CommandSender s, String[] a) {
        String sub = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "status";
        switch (sub) {
            case "set" -> {
                if (!(s instanceof Player p)) return;
                Block b = p.getTargetBlockExact(6);
                Location l = b != null ? b.getLocation() : p.getLocation().getBlock().getLocation();
                data.set("forge.world", l.getWorld().getName());
                data.set("forge.x", l.getBlockX());
                data.set("forge.y", l.getBlockY());
                data.set("forge.z", l.getBlockZ());
                saveData();
                msg(s, "Forge location saved at " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ()
                        + " (" + l.getWorld().getName() + "). Look at the Rift Forge block when running this.");
            }
            case "place" -> msg(s, altars.placeForge() ? "Glitch Altar placed." : "No forge location saved. Use /glitchmace forge set.");
            case "remove" -> {
                altars.removeForge();
                msg(s, "Glitch Altar removed and the original block restored.");
            }
            case "unlock" -> {
                data.set("forge.unlocked", true);
                saveData();
                msg(s, "Forge unlocked (it is placed automatically when the event ends).");
            }
            default -> {
                Location l = altars.forgeLocation();
                msg(s, "Forge unlocked: " + data.getBoolean("forge.unlocked") + ", location: "
                        + (l == null ? "not set" : l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ())
                        + ", maces forged: " + data.getInt("forge.crafted"));
            }
        }
    }

    private void give(CommandSender s, String[] a) {
        if (a.length < 2) {
            msg(s, "/glitchmace give mace [player] | give fragment <1-8> [player]");
            return;
        }
        Player target = null;
        org.bukkit.inventory.ItemStack stack;
        if (a[1].equalsIgnoreCase("mace")) {
            stack = Items.mace(0);
            if (a.length > 2) target = Bukkit.getPlayer(a[2]);
            else if (s instanceof Player p) target = p;
        } else if (a[1].equalsIgnoreCase("fragment") && a.length > 2) {
            int n;
            try {
                n = Integer.parseInt(a[2]);
            } catch (NumberFormatException ex) {
                n = 0;
            }
            if (n < 1 || n > 8) {
                msg(s, "Fragment number must be 1-8.");
                return;
            }
            stack = Items.fragment(n);
            if (a.length > 3) target = Bukkit.getPlayer(a[3]);
            else if (s instanceof Player p) target = p;
        } else {
            msg(s, "/glitchmace give mace [player] | give fragment <1-8> [player]");
            return;
        }
        if (target == null) {
            msg(s, "Player not found.");
            return;
        }
        final Player t = target;
        t.getInventory().addItem(stack).values().forEach(r -> t.getWorld().dropItem(t.getLocation(), r));
        msg(s, "Given.");
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("bluescreen")) return a.length == 1 ? List.of("enter") : List.of();
        if (a.length == 1) return List.of("event", "forge", "give", "pack", "reload");
        if (a.length == 2) {
            return switch (a[0].toLowerCase(Locale.ROOT)) {
                case "event" -> List.of("start", "stop", "status");
                case "forge" -> List.of("set", "place", "remove", "unlock", "status");
                case "give" -> List.of("mace", "fragment");
                default -> List.of();
            };
        }
        if (a.length == 3 && a[0].equalsIgnoreCase("give") && a[1].equalsIgnoreCase("fragment")) {
            return List.of("1", "2", "3", "4", "5", "6", "7", "8");
        }
        return List.of();
    }
}
