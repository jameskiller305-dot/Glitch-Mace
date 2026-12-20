package dev.glitchmace;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

/**
 * The Blue Screen server event and its temporary dimension.
 * The dimension only exists while the event is open; it is generated fresh every time
 * and deleted when the event closes.
 */
public final class BlueScreen implements Listener {

    public enum State {IDLE, WARNING, OPEN, CLOSING}

    private static final String WORLD_NAME = "glitchmace_blue_screen";
    private static final Random RND = new Random();

    private final GlitchMacePlugin plugin;
    private State state = State.IDLE;
    private World world;
    private Layout layout;
    private BukkitTask task;
    private int tick;
    private int warningTicks;
    private int openSecondsLeft;
    private BossBar bar;
    private final Map<UUID, ItemDisplay> screens = new HashMap<>();
    private final Map<UUID, Location> origins = new HashMap<>();
    private final Map<UUID, Integer> screenStage = new HashMap<>();
    private final Map<UUID, Cutscene> takeovers = new HashMap<>();
    private final Map<UUID, Integer> bsodStage = new HashMap<>();

    public BlueScreen(GlitchMacePlugin plugin) {
        this.plugin = plugin;
        cleanupLeftovers();
    }

    public State state() {
        return state;
    }

    public World world() {
        return world;
    }

    public int secondsLeft() {
        return openSecondsLeft;
    }

    // ================================================================ lifecycle

    public boolean start() {
        if (state != State.IDLE) return false;
        state = State.WARNING;
        tick = 0;
        warningTicks = Math.max(200, plugin.getConfig().getInt("event.warning-seconds", 45) * 20);
        plugin.altars().resetUses();

        // build the dimension up-front so opening it later causes no lag spike
        layout = new Layout(RND.nextLong());
        deleteFolder(new File(Bukkit.getWorldContainer(), WORLD_NAME));
        WorldCreator wc = new WorldCreator(WORLD_NAME);
        wc.environment(World.Environment.NORMAL);
        wc.generator(new Gen(layout));
        wc.biomeProvider(new Bp());
        wc.generateStructures(false);
        wc.seed(layout.seed);
        world = wc.createWorld();
        if (world == null) {
            state = State.IDLE;
            plugin.getLogger().severe("Could not create the Blue Screen world.");
            return false;
        }
        world.setSpawnLocation(0, 101, 0);
        world.setTime(18000);
        WorldBorder wb = world.getWorldBorder();
        wb.setCenter(0, 0);
        wb.setSize(420);
        world.setAutoSave(false);
        Bukkit.getScheduler().runTaskLater(plugin, this::spawnAltars, 20L);
        for (Layout.Island i : layout.islands) {
            if (Math.abs(i.cx) < 30 && Math.abs(i.cz) < 30) world.getChunkAtAsync(i.cx >> 4, i.cz >> 4);
        }

        Component title = Component.text("SYSTEM WARNING", net.kyori.adventure.text.format.TextColor.color(0x3B6BFF));
        Component sub = Component.text("Reality is becoming unstable...", net.kyori.adventure.text.format.TextColor.color(0x8A8AA8));
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(title, sub));
            p.playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 1.5f, 0.5f);
        }
        Bukkit.broadcast(Items.line("[!] A critical error has been detected. The sky is breaking.", 0x3B6BFF, TextDecoration.BOLD));
        bar = BossBar.bossBar(Component.text("The Blue Screen is coming..."), 0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);

        task = Bukkit.getScheduler().runTaskTimer(plugin, this::warningTick, 1L, 1L);
        return true;
    }

    private void spawnAltars() {
        if (world == null) return;
        for (Layout.Island i : layout.islands) {
            if (i.altar > 0) {
                plugin.altars().spawn(new Location(world, i.cx, i.cy + 1, i.cz), i.altar);
            }
        }
    }

    // ------------------------------------------------------------ warning phase

    private void warningTick() {
        tick++;
        double f = tick / (double) warningTicks;
        bar.progress((float) Math.min(1.0, f));

        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().equals(world)) continue;
            if (p.getWorld().getEnvironment() != World.Environment.NORMAL) continue;
            skyGlitch(p, f);
            if (f >= 0.30) updateScreen(p, f);
        }

        // the last seconds: every screen turns into a real blue screen and the HUD disappears
        int bsodTicks = Math.max(60, plugin.getConfig().getInt("event.bsod-seconds", 10) * 20);
        int bsodStart = Math.max(0, warningTicks - bsodTicks);
        if (tick >= bsodStart) bsodTick(tick - bsodStart, bsodTicks);

        if (tick >= warningTicks) {
            breakScreens();
        }
    }

    private boolean eligible(Player p) {
        return !p.isDead() && !p.isInsideVehicle() && !p.isGliding() && p.getGameMode() != GameMode.SPECTATOR;
    }

    private void bsodTick(int n, int len) {
        double g = n / (double) len;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getWorld().equals(world) || p.getWorld().getEnvironment() != World.Environment.NORMAL) continue;
            UUID id = p.getUniqueId();
            Cutscene c = takeovers.get(id);
            if (c == null && eligible(p)) {
                c = Cutscene.begin(p, p.getEyeLocation());
                if (c != null) takeovers.put(id, c);
            }
            boolean pack = plugin.hasPack(p);
            int pct = Math.min(100, (int) (g * 100));
            if (c != null) {
                c.keepAlive();
                if (pack) {
                    int stage = Math.min(4, (int) (g * 5));
                    int key = RND.nextDouble() < g * 0.35 ? 5 + RND.nextInt(2) : stage;   // 5 and 6 = glitched frames
                    Integer prev = bsodStage.get(id);
                    if (prev == null || prev != key || n % 20 == 0) {
                        c.overlay(Items.overlay(key >= 5 ? "bsod_g" + (key - 4) : "bsod_" + key));
                        bsodStage.put(id, key);
                    }
                } else {
                    c.blueRoom();      // no pack: the camera sits inside a solid blue room
                    if (n % 10 == 0) c.blueScreenText(pct);   // with the error text in front of it
                }
            }
            // text on top of the blue (this is the whole blue screen text when the pack is missing)
            if (c == null && n % 10 == 0) {
                p.showTitle(Title.title(Component.text(":(", net.kyori.adventure.text.format.TextColor.color(0xFFFFFF)),
                        Component.text("Your world ran into a problem and needs to restart.  " + pct + "% complete",
                                net.kyori.adventure.text.format.TextColor.color(0xFFFFFF)),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ZERO)));
            }
            if (n % 8 == 0) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.8f, 0.5f + RND.nextFloat());
        }
    }

    private void releaseTakeovers() {
        for (Map.Entry<UUID, Cutscene> en : takeovers.entrySet()) {
            en.getValue().release();
            Player p = Bukkit.getPlayer(en.getKey());
            if (p != null) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 100, 4, false, false, false));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 100, 0, false, false, false));
            }
        }
        takeovers.clear();
        bsodStage.clear();
    }

    private void skyGlitch(Player p, double f) {
        Location base = p.getLocation();
        int density = 2 + (int) (f * 14);
        if (tick % 2 == 0) {
            for (int i = 0; i < density; i++) {
                Location l = base.clone().add((RND.nextDouble() - 0.5) * 50, 14 + RND.nextDouble() * 18, (RND.nextDouble() - 0.5) * 50);
                int rgb = switch (RND.nextInt(4)) {
                    case 0 -> 0x1030FF;
                    case 1 -> 0x050510;
                    case 2 -> 0x8A2BFF;
                    default -> 0x00F0FF;
                };
                p.spawnParticle(Particle.DUST, l, 1, 0.3, 0.3, 0.3, 0,
                        new Particle.DustOptions(Color.fromRGB(rgb), 2.5f + RND.nextFloat() * 1.4f));
            }
        }
        // flickering sky
        if (tick % Math.max(3, 14 - (int) (f * 12)) == 0) {
            long[] times = {18000, 13000, 0, 6000, 22000};
            p.setPlayerTime(times[RND.nextInt(times.length)], false);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (state == State.WARNING) p.setPlayerTime(18000, false);
            }, 2L);
        }
        if (tick == 1) p.setPlayerWeather(WeatherType.DOWNFALL);
        if (tick % 30 == 0) {
            p.playSound(p.getLocation(), Sound.BLOCK_BEACON_AMBIENT, 1.2f, 0.5f + RND.nextFloat() * 1.2f);
        }
        if (f > 0.5 && tick % 20 == 0) {
            p.sendActionBar(Component.text(corruptedText(), net.kyori.adventure.text.format.TextColor.color(0x3B6BFF)));
        }
    }

    private static String corruptedText() {
        String[] msgs = {"ERR_REALITY_NOT_FOUND", "0xDEADGLITCH", "STACK_OVERFLOW_IN_SKY", "KERNEL_PANIC", "NULL_WORLD_REFERENCE"};
        String s = msgs[RND.nextInt(msgs.length)];
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) sb.append(RND.nextInt(5) == 0 ? "#%&@?/".charAt(RND.nextInt(6)) : c);
        return sb.toString();
    }

    // ----------------------------------------------------------------- screens

    private ItemStack screenItem(int stage) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.setItemModel(NamespacedKey.fromString("glitchmace:blue_screen_" + stage));
        it.setItemMeta(m);
        return it;
    }

    private void updateScreen(Player p, double f) {
        ItemDisplay d = screens.get(p.getUniqueId());
        if (d == null || !d.isValid()) {
            Vector dir = p.getLocation().getDirection().setY(0);
            if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
            dir.normalize();
            Location at = p.getLocation().add(dir.clone().multiply(52)).add(0, 28, 0);
            at.setDirection(dir.clone().multiply(-1));
            d = p.getWorld().spawn(at, ItemDisplay.class, e -> {
                e.setVisibleByDefault(false);
                e.setItemStack(screenItem(1));
                e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setViewRange(4.0f);
                e.setPersistent(false);
                e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                        new Vector3f(5.5f, 5.5f, 1f), new AxisAngle4f()));
            });
            p.showEntity(plugin, d);
            screens.put(p.getUniqueId(), d);
            screenStage.put(p.getUniqueId(), 1);
            p.playSound(p.getLocation(), Sound.BLOCK_END_PORTAL_SPAWN, 0.8f, 0.5f);
        }
        int stage;
        if (f < 0.55) {
            stage = RND.nextInt(6) == 0 ? 2 : 1;
        } else if (f < 0.88) {
            double glitchChance = (f - 0.55) / 0.33;
            stage = RND.nextDouble() < glitchChance ? 3 : 2;
        } else {
            stage = 3;
            // shake
            d.teleport(d.getLocation().add((RND.nextDouble() - 0.5) * 1.5, (RND.nextDouble() - 0.5) * 1.0, 0));
        }
        Integer prev = screenStage.get(p.getUniqueId());
        if (prev == null || prev != stage) {
            d.setItemStack(screenItem(stage));
            screenStage.put(p.getUniqueId(), stage);
            if (stage == 3) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.5f + RND.nextFloat());
        }
    }

    private void breakScreens() {
        if (task != null) task.cancel();
        for (Map.Entry<UUID, Cutscene> en : takeovers.entrySet()) {
            Player tp = Bukkit.getPlayer(en.getKey());
            if (tp != null && plugin.hasPack(tp)) en.getValue().overlay(Items.overlay("bsod_4"));
        }
        for (Map.Entry<UUID, ItemDisplay> en : screens.entrySet()) {
            ItemDisplay d = en.getValue();
            if (d.isValid()) d.setItemStack(screenItem(4));
            Player p = Bukkit.getPlayer(en.getKey());
            if (p != null) {
                p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.5f);
                p.playSound(p.getLocation(), Sound.BLOCK_GLASS_BREAK, 2f, 0.5f);
            }
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            releaseTakeovers();
            for (ItemDisplay d : screens.values()) {
                if (!d.isValid()) continue;
                d.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, d.getLocation(), 8, 12, 8, 1, 0);
                d.getWorld().spawnParticle(Particle.DUST, d.getLocation(), 400, 20, 12, 1, 0,
                        new Particle.DustOptions(Color.fromRGB(0x0030FF), 3.9f));
                d.remove();
            }
            screens.clear();
            screenStage.clear();
            for (Player p : Bukkit.getOnlinePlayers()) {
                p.resetPlayerTime();
                p.resetPlayerWeather();
            }
            openDimension();
        }, 30L);
    }

    // ------------------------------------------------------------ open phase

    private void openDimension() {
        state = State.OPEN;
        openSecondsLeft = Math.max(60, plugin.getConfig().getInt("event.open-minutes", 30) * 60);
        final int total = openSecondsLeft;
        Component msg = Component.text("[!] The screen has broken. The Blue Screen dimension is OPEN. ", net.kyori.adventure.text.format.TextColor.color(0x3B6BFF))
                .append(Component.text("[ENTER]", net.kyori.adventure.text.format.TextColor.color(0x55FFFF), TextDecoration.BOLD)
                        .clickEvent(ClickEvent.runCommand("/bluescreen enter")));
        Bukkit.broadcast(msg);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Component.text("BLUE SCREEN", net.kyori.adventure.text.format.TextColor.color(0x3B6BFF)),
                    Component.text("The dimension is open. /bluescreen enter", net.kyori.adventure.text.format.TextColor.color(0x8A8AA8))));
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 1f, 0.6f);
            p.showBossBar(bar);
            if (plugin.getConfig().getBoolean("event.auto-pull", false)) enter(p);
        }
        bar.color(BossBar.Color.PURPLE);
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            openSecondsLeft--;
            bar.progress(Math.max(0f, Math.min(1f, openSecondsLeft / (float) total)));
            bar.name(Component.text("Blue Screen closes in " + openSecondsLeft / 60 + "m " + openSecondsLeft % 60 + "s"));
            if (openSecondsLeft == 60 || openSecondsLeft == 10) {
                Bukkit.broadcast(Items.line("[!] The Blue Screen closes in " + openSecondsLeft + " seconds. Leave now!", 0xFF5555));
            }
            if (openSecondsLeft <= 0) close(true);
            ambience();
        }, 20L, 20L);
        ambientTask = Bukkit.getScheduler().runTaskTimer(plugin, this::ambientFast, 5L, 5L);
    }

    private BukkitTask ambientTask;

    private void ambience() {
        if (world == null) return;
        world.setTime(18000);
        world.setStorm(false);
        for (Player p : world.getPlayers()) {
            if (p.getLocation().getY() < 20) {
                p.teleport(spawnLoc());
                p.damage(2);
            }
            if (RND.nextInt(12) == 0) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 50, 0, false, false, false));
                p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.6f, 1.6f);
            }
        }
    }

    private void ambientFast() {
        if (world == null) return;
        for (Player p : world.getPlayers()) {
            Location b = p.getLocation();
            for (int i = 0; i < 6; i++) {
                Location l = b.clone().add((RND.nextDouble() - 0.5) * 24, (RND.nextDouble() - 0.3) * 12, (RND.nextDouble() - 0.5) * 24);
                int rgb = RND.nextBoolean() ? 0x1830FF : 0x8A2BFF;
                p.spawnParticle(Particle.DUST, l, 1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(rgb), 1.8f));
            }
            if (RND.nextInt(40) == 0) {
                p.setPlayerTime(6000, false);
                Bukkit.getScheduler().runTaskLater(plugin, () -> p.setPlayerTime(18000, false), 2L);
            }
        }
    }

    public Location spawnLoc() {
        return new Location(world, 0.5, 101, 0.5);
    }

    public boolean enter(Player p) {
        if (state != State.OPEN || world == null) {
            p.sendMessage(Items.line("The Blue Screen is closed. It only opens during the event.", 0xFF5555));
            return false;
        }
        if (p.getWorld().equals(world)) return false;
        origins.put(p.getUniqueId(), p.getLocation());
        p.teleport(spawnLoc());
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
        p.showTitle(Title.title(Component.text(":(", net.kyori.adventure.text.format.TextColor.color(0x3B6BFF)),
                Component.text("Find the eight altars.", net.kyori.adventure.text.format.TextColor.color(0x8A8AA8))));
        return true;
    }

    // ------------------------------------------------------------------ close

    public void close(boolean natural) {
        if (state == State.IDLE || state == State.CLOSING) return;
        State was = state;
        state = State.CLOSING;
        if (task != null) task.cancel();
        if (ambientTask != null) ambientTask.cancel();
        releaseTakeovers();
        for (ItemDisplay d : screens.values()) if (d.isValid()) d.remove();
        screens.clear();
        screenStage.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.resetPlayerTime();
            p.resetPlayerWeather();
            if (bar != null) p.hideBossBar(bar);
        }
        if (world != null) {
            Location fallback = Bukkit.getWorlds().get(0).getSpawnLocation();
            for (Player p : new ArrayList<>(world.getPlayers())) {
                Location back = origins.get(p.getUniqueId());
                if (back == null || back.getWorld() == null) back = fallback;
                p.teleport(back);
                p.sendMessage(Items.line("The Blue Screen collapses. You are returned to the Overworld.", 0x3B6BFF));
                p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.5f);
            }
            origins.clear();
            plugin.altars().forgetWorld(world);
            final World w = world;
            final File folder = w.getWorldFolder();
            world = null;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                Bukkit.unloadWorld(w, false);
                Bukkit.getScheduler().runTaskLaterAsynchronously(plugin, () -> deleteFolder(folder), 40L);
            }, 10L);
        }
        state = State.IDLE;

        if (was == State.OPEN || natural) {
            Bukkit.broadcast(Items.line("[!] The Blue Screen has closed.", 0x3B6BFF, TextDecoration.BOLD));
            plugin.data().set("forge.unlocked", true);
            plugin.saveData();
            if (plugin.altars().placeForge()) {
                Bukkit.broadcast(Items.line("The Rift Forge has been replaced by the Glitch Altar.", 0xB06BFF, TextDecoration.BOLD));
            } else {
                plugin.getLogger().warning("Blue Screen ended but no forge location is set. Use /glitchmace forge set");
                for (Player p : Bukkit.getOnlinePlayers()) {
                    if (p.hasPermission("glitchmace.admin")) {
                        p.sendMessage(Items.line("No Rift Forge location is saved. Stand on it and run /glitchmace forge set, then /glitchmace forge place.", 0xFFAA00));
                    }
                }
            }
        }
    }

    public void shutdown() {
        if (state != State.IDLE) close(false);
    }

    // ------------------------------------------------------------ world rules

    @EventHandler
    public void onSpawn(CreatureSpawnEvent e) {
        if (world != null && e.getLocation().getWorld().equals(world)) e.setCancelled(true);
    }

    private void cleanupLeftovers() {
        File f = new File(Bukkit.getWorldContainer(), WORLD_NAME);
        if (f.exists() && Bukkit.getWorld(WORLD_NAME) == null) deleteFolder(f);
    }

    private static void deleteFolder(File dir) {
        if (!dir.exists()) return;
        try (var s = Files.walk(dir.toPath())) {
            s.sorted(Comparator.reverseOrder()).map(Path::toFile).forEach(File::delete);
        } catch (IOException ignored) {
        }
    }

    // ======================================================== dimension layout

    public static final class Layout {
        public static final class Island {
            int cx, cz, cy, r, altar;
            boolean flat;

            Island(int cx, int cz, int cy, int r, boolean flat, int altar) {
                this.cx = cx;
                this.cz = cz;
                this.cy = cy;
                this.r = r;
                this.flat = flat;
                this.altar = altar;
            }
        }

        final long seed;
        final List<Island> islands = new ArrayList<>();

        Layout(long seed) {
            this.seed = seed;
            Random r = new Random(seed);
            islands.add(new Island(0, 0, 100, 14, true, 0));
            double base = r.nextDouble() * Math.PI * 2;
            for (int i = 0; i < 8; i++) {
                double ang = base + i * Math.PI / 4 + (r.nextDouble() - 0.5) * 0.4;
                double dist = 85 + r.nextDouble() * 50;
                int cx = (int) Math.round(Math.cos(ang) * dist);
                int cz = (int) Math.round(Math.sin(ang) * dist);
                int cy = 92 + r.nextInt(20);
                islands.add(new Island(cx, cz, cy, 9, true, i + 1));
                // stepping stones from the spawn island to the altar island
                int steps = (int) (dist / 8.0);
                for (int s = 1; s < steps; s++) {
                    double t = s / (double) steps;
                    int bx = (int) Math.round(cx * t) + r.nextInt(3) - 1;
                    int bz = (int) Math.round(cz * t) + r.nextInt(3) - 1;
                    if (Math.hypot(bx, bz) < 17 || Math.hypot(bx - cx, bz - cz) < 12) continue;
                    int by = (int) Math.round(100 + (cy - 100) * t) + r.nextInt(3) - 1;
                    islands.add(new Island(bx, bz, by, 3, true, 0));
                }
            }
            int tries = 0;
            int fillers = 0;
            while (fillers < 70 && tries++ < 1000) {
                double ang = r.nextDouble() * Math.PI * 2;
                double dist = Math.sqrt(r.nextDouble()) * 175;
                int cx = (int) Math.round(Math.cos(ang) * dist);
                int cz = (int) Math.round(Math.sin(ang) * dist);
                int rad = 4 + r.nextInt(7);
                int cy = 60 + r.nextInt(76);
                boolean ok = true;
                for (Island o : islands) {
                    if (Math.hypot(cx - o.cx, cz - o.cz) < rad + o.r + 3 && Math.abs(cy - o.cy) < 14) {
                        ok = false;
                        break;
                    }
                }
                if (ok) {
                    islands.add(new Island(cx, cz, cy, rad, false, 0));
                    fillers++;
                }
            }
        }
    }

    private static long hash(long a, long b, long c, long seed) {
        long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL) ^ (c * 0x165667B19E3779F9L);
        h ^= h >>> 33;
        h *= 0xFF51AFD7ED558CCDL;
        h ^= h >>> 33;
        h *= 0xC4CEB9FE1A85EC53L;
        h ^= h >>> 33;
        return h;
    }

    private static int hmod(long h, int n) {
        return (int) Math.floorMod(h, (long) n);
    }

    public static final class Bp extends BiomeProvider {
        @Override
        public Biome getBiome(WorldInfo info, int x, int y, int z) {
            return Biome.THE_VOID;
        }

        @Override
        public List<Biome> getBiomes(WorldInfo info) {
            return List.of(Biome.THE_VOID);
        }
    }

    public static final class Gen extends ChunkGenerator {
        private final Layout L;

        Gen(Layout l) {
            this.L = l;
        }

        private static final Material[] BODY = {
                Material.DEEPSLATE, Material.BLACKSTONE, Material.OBSIDIAN, Material.BLUE_TERRACOTTA,
                Material.DEEPSLATE, Material.BLACKSTONE, Material.BLACK_CONCRETE, Material.CRYING_OBSIDIAN,
                Material.SCULK, Material.PURPLE_TERRACOTTA};
        private static final Material[] TOP = {
                Material.BLACK_CONCRETE, Material.BLUE_CONCRETE, Material.PURPLE_CONCRETE, Material.BLACK_CONCRETE,
                Material.BLUE_CONCRETE_POWDER, Material.BLACK_CONCRETE, Material.CYAN_CONCRETE};

        @Override
        public void generateNoise(WorldInfo info, Random random, int chunkX, int chunkZ, ChunkData data) {
            int minX = chunkX << 4, minZ = chunkZ << 4;
            for (Layout.Island isl : L.islands) {
                if (isl.cx + isl.r < minX || isl.cx - isl.r > minX + 15) continue;
                if (isl.cz + isl.r < minZ || isl.cz - isl.r > minZ + 15) continue;
                for (int lx = 0; lx < 16; lx++) {
                    for (int lz = 0; lz < 16; lz++) {
                        int x = minX + lx, z = minZ + lz;
                        double dx = x - isl.cx, dz = z - isl.cz;
                        double d = Math.sqrt(dx * dx + dz * dz);
                        if (d > isl.r + 0.5) continue;
                        double t = d / (isl.r + 0.5);
                        int top = isl.cy;
                        if (!isl.flat) {
                            double n = (Math.sin(x * 0.35) + Math.cos(z * 0.31) + Math.sin((x + z) * 0.17)) / 6.0 + 0.5;
                            top += (int) Math.round((n - 0.5) * 4);
                        }
                        int depth = (int) Math.round((1.0 - t * t) * (isl.r * 1.1)) + 1;
                        for (int y = top; y > top - depth; y--) {
                            Material m = pick(x, y, z, top, isl);
                            if (m != null) data.setBlock(lx, y, lz, m);
                        }
                        // glitch pillars
                        if (lx >= 1 && lx <= 14 && lz >= 1 && lz <= 14 && d > 3.5 && d < isl.r - 1.5
                                && hmod(hash(x, z, 7, L.seed), isl.flat ? 160 : 90) == 0) {
                            int h = 3 + hmod(hash(x, z, 9, L.seed), 6);
                            for (int k = 1; k <= h; k++) {
                                int shift = hmod(hash(k, x, z, L.seed), 3) - 1;
                                int px = Math.max(0, Math.min(15, lx + shift));
                                Material pm = switch (k % 3) {
                                    case 0 -> Material.BLUE_STAINED_GLASS;
                                    case 1 -> Material.BLACK_CONCRETE;
                                    default -> Material.PURPLE_STAINED_GLASS;
                                };
                                data.setBlock(px, top + k, lz, pm);
                            }
                        }
                    }
                }
            }
        }

        private Material pick(int x, int y, int z, int top, Layout.Island isl) {
            if (y == top) {
                if (isl.flat) {
                    return (((x >> 1) + (z >> 1)) & 1) == 0 ? Material.BLACK_CONCRETE : Material.BLUE_CONCRETE;
                }
                return TOP[hmod(hash(x, y, z, L.seed), TOP.length)];
            }
            // missing chunks of reality
            if (y < top - 1 && hmod(hash(x >> 2, y >> 2, z >> 2, L.seed), 13) == 0) return null;
            return BODY[hmod(hash(x, y, z, L.seed), BODY.length)];
        }
    }
}
