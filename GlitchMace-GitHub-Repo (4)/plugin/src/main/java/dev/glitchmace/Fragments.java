package dev.glitchmace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;

/**
 * The eight Glitched Fragments. Holding one and right-clicking runs its glitched ability.
 * Each ability has its own cooldown; numbers live under "fragments:" in config.yml.
 */
public final class Fragments implements Listener {

    private static final Random RND = new Random();
    private static final double[] DEFAULT_COOLDOWN = {12, 20, 18, 25, 30, 35, 25, 60};

    private record Snapshot(Location loc, double health) {}

    private final GlitchMacePlugin plugin;
    private final Map<UUID, Map<Integer, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, ArrayDeque<Snapshot>> history = new HashMap<>();

    public Fragments(GlitchMacePlugin plugin) {
        this.plugin = plugin;
        // Stack Trace needs to know where everyone was over the last few seconds
        Bukkit.getScheduler().runTaskTimer(plugin, this::record, 20L, 20L);
    }

    // ================================================================ helpers

    private double cfg(int n, String key, double def) {
        return plugin.getConfig().getDouble("fragments." + n + "." + key, def);
    }

    private static Particle.DustOptions dust(int rgb, float size) {
        return new Particle.DustOptions(Color.fromRGB(rgb), size);
    }

    private static int glitchColor() {
        return switch (RND.nextInt(5)) {
            case 0 -> 0x1030FF;
            case 1 -> 0x050510;
            case 2 -> 0x8A2BFF;
            case 3 -> 0x00F0FF;
            default -> 0xFF1FB4;
        };
    }

    private static double horiz(Location a, Location b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private boolean validTarget(LivingEntity e, Player src) {
        if (e.isDead() || e instanceof ArmorStand) return false;
        if (src != null && e.equals(src)) return false;
        if (e instanceof Player pl && (pl.getGameMode() == GameMode.CREATIVE || pl.getGameMode() == GameMode.SPECTATOR)) return false;
        if (src != null && e instanceof Tameable t && src.getUniqueId().equals(t.getOwnerUniqueId())) return false;
        return true;
    }

    private List<LivingEntity> targets(Location c, double r, Player src) {
        List<LivingEntity> out = new ArrayList<>();
        for (LivingEntity e : c.getNearbyLivingEntities(r, Math.max(4, r / 2), r)) {
            if (validTarget(e, src) && horiz(e.getLocation(), c) <= r) out.add(e);
        }
        return out;
    }

    private void hurt(LivingEntity e, double amount, Player src) {
        if (src != null && src.isOnline()) e.damage(amount, src);
        else e.damage(amount);
    }

    private void heal(Player p, double amount) {
        if (p.isDead() || !p.isOnline()) return;
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        p.setHealth(Math.min(cap, p.getHealth() + amount));
    }

    private void freeze(LivingEntity e, int ticks) {
        e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 6, false, false, false));
        e.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 200, false, false, false));
        e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 18, 0.3, 0.6, 0.3, 0, dust(0x00F0FF, 1.2f));
        e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 0.5f + RND.nextFloat());
    }

    private void panicTitle(Player vp, String big, String small) {
        vp.showTitle(Title.title(Component.text(big, TextColor.color(0x3B6BFF)),
                Component.text(small, TextColor.color(0xFFFFFF)),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(1400), Duration.ofMillis(300))));
    }

    private Location standable(Location l) {
        Location out = l.clone();
        for (int i = 0; i < 4; i++) {
            if (out.getBlock().isPassable() && out.clone().add(0, 1, 0).getBlock().isPassable()) break;
            out.add(0, 1, 0);
        }
        return out;
    }

    private boolean onCooldown(Player p, int n) {
        Long until = cooldowns.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).get(n);
        long now = System.currentTimeMillis();
        if (until != null && until > now) {
            p.sendActionBar(Items.line(Items.FRAG_ABILITY[n - 1] + " cooldown: "
                    + String.format("%.1f", (until - now) / 1000.0) + "s", 0xFF5555));
            return true;
        }
        return false;
    }

    private void startCooldown(Player p, int n) {
        double mult = plugin.getConfig().getDouble("fragments.cooldown-multiplier", 1.0);
        double secs = cfg(n, "cooldown", DEFAULT_COOLDOWN[n - 1]) * mult;
        cooldowns.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>()).put(n, System.currentTimeMillis() + (long) (secs * 1000));
    }

    private void announce(Player p, int n) {
        p.sendActionBar(Items.line(Items.FRAG_ABILITY[n - 1], Items.FRAG_COLORS[n - 1]));
    }

    // ================================================================ trigger

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        int n = Items.fragmentOf(p.getInventory().getItemInMainHand());
        if (n < 1 || n > 8) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType().isInteractable() && !p.isSneaking()) return;
        // looking at an altar: leave the click to the altar
        Entity looked = p.getTargetEntity(6);
        if (looked != null && plugin.altars().isAltarEntity(looked)) return;
        if (e.getClickedBlock() != null && plugin.altars().isAltarBlock(e.getClickedBlock())) return;
        e.setCancelled(true);
        if (Cutscene.isActive(p) || onCooldown(p, n)) return;
        boolean used = switch (n) {
            case 1 -> nullPointer(p);
            case 2 -> bufferOverflow(p);
            case 3 -> segfault(p);
            case 4 -> stackTrace(p);
            case 5 -> memoryLeak(p);
            case 6 -> kernelPanic(p);
            case 7 -> deadlock(p);
            case 8 -> fatalError(p);
            default -> false;
        };
        if (used) {
            startCooldown(p, n);
            announce(p, n);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        history.remove(e.getPlayer().getUniqueId());
        cooldowns.remove(e.getPlayer().getUniqueId());
    }

    private void record() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || Cutscene.isActive(p)) continue;
            ArrayDeque<Snapshot> h = history.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
            h.addLast(new Snapshot(p.getLocation().clone(), p.getHealth()));
            while (h.size() > 5) h.pollFirst();
        }
    }

    // ============================================================ 1  Null Pointer

    private boolean nullPointer(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        double range = cfg(1, "range", 14);
        World w = p.getWorld();
        RayTraceResult hit = w.rayTraceBlocks(eye, dir, range, FluidCollisionMode.NEVER, true);
        double dist = hit == null ? range : Math.max(0, hit.getHitPosition().distance(eye.toVector()) - 0.8);
        if (dist < 1.5) {
            p.sendActionBar(Items.line("Null Pointer: nothing to blink to", 0xFF5555));
            return false;
        }
        Set<LivingEntity> nulled = new HashSet<>();
        for (double d = 0; d <= dist; d += 0.6) {
            Location pt = eye.clone().add(dir.clone().multiply(d));
            w.spawnParticle(Particle.DUST, pt, 3, 0.15, 0.3, 0.15, 0, dust(glitchColor(), 1.6f));
            for (LivingEntity le : pt.getNearbyLivingEntities(1.6)) {
                if (validTarget(le, p)) nulled.add(le);
            }
        }
        Location land = eye.clone().add(dir.clone().multiply(dist)).subtract(0, 1.62, 0);
        land = standable(land);
        land.setYaw(p.getLocation().getYaw());
        land.setPitch(p.getLocation().getPitch());
        w.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.2);
        p.teleport(land);
        p.setFallDistance(0f);
        w.spawnParticle(Particle.REVERSE_PORTAL, land.clone().add(0, 1, 0), 30, 0.3, 0.6, 0.3, 0.2);
        w.playSound(land, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 0.5f);
        for (LivingEntity le : nulled) {
            for (PotionEffect pe : new ArrayList<>(le.getActivePotionEffects())) le.removePotionEffect(pe.getType());
            le.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 60, 0, false, false, false));
            le.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, false, false, false));
            hurt(le, cfg(1, "damage", 6), p);
            w.spawnParticle(Particle.DUST, le.getLocation().add(0, 1, 0), 25, 0.4, 0.8, 0.4, 0, dust(0x050510, 2f));
        }
        return true;
    }

    // ========================================================== 2  Buffer Overflow

    private boolean bufferOverflow(Player p) {
        Location c = p.getLocation();
        World w = c.getWorld();
        double R = cfg(2, "radius", 9);
        w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 1.6f, 0.7f);
        w.playSound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 1f, 1.2f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                double rad = R * t / 8.0;
                for (int k = 0; k < 56; k++) {
                    double ang = k * Math.PI * 2 / 56;
                    w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * rad, 0.3, Math.sin(ang) * rad),
                            1, 0.1, 0.1, 0.1, 0, dust(0x7A3BFF, 2f));
                }
                if (t >= 8) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);
        for (LivingEntity e : targets(c, R, p)) {
            hurt(e, cfg(2, "damage", 8), p);
            Vector away = e.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (away.lengthSquared() < 0.01) away = new Vector(RND.nextDouble() - 0.5, 0, RND.nextDouble() - 0.5);
            e.setVelocity(away.normalize().multiply(2.0).setY(0.8));
        }
        p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 200, 2, false, true, true));
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 100, 1, false, false, false));
        return true;
    }

    // ========================================================== 3  Segmentation Fault

    private boolean segfault(Player p) {
        Location eye = p.getEyeLocation();
        double range = cfg(3, "range", 30);
        RayTraceResult r = p.getWorld().rayTraceEntities(eye, eye.getDirection(), range, 0.8,
                ent -> ent instanceof LivingEntity le && validTarget(le, p));
        if (r == null || !(r.getHitEntity() instanceof LivingEntity t)) {
            p.sendActionBar(Items.line("Segmentation Fault: no target in sight", 0xFF5555));
            return false;
        }
        Location a = p.getLocation();
        Location b = t.getLocation();
        World w = a.getWorld();
        Vector line = b.toVector().subtract(a.toVector());
        double len = line.length();
        if (len > 0.1) {
            line.normalize();
            for (double d = 0; d < len; d += 0.7) {
                w.spawnParticle(Particle.DUST, a.clone().add(line.clone().multiply(d)).add(0, 1, 0), 2, 0.1, 0.1, 0.1, 0,
                        dust(glitchColor(), 1.8f));
            }
        }
        Location toTarget = b.clone();
        toTarget.setYaw(a.getYaw());
        toTarget.setPitch(a.getPitch());
        Location toCaster = a.clone();
        toCaster.setYaw(b.getYaw());
        toCaster.setPitch(b.getPitch());
        p.teleport(toTarget);
        t.teleport(toCaster);
        p.setFallDistance(0f);
        t.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 120, 0, false, false, false));
        t.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false, false));
        hurt(t, cfg(3, "damage", 6), p);
        w.playSound(a, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
        w.playSound(b, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 0.6f);
        w.spawnParticle(Particle.REVERSE_PORTAL, a.clone().add(0, 1, 0), 25, 0.3, 0.6, 0.3, 0.2);
        w.spawnParticle(Particle.REVERSE_PORTAL, b.clone().add(0, 1, 0), 25, 0.3, 0.6, 0.3, 0.2);
        return true;
    }

    // ============================================================== 4  Stack Trace

    private boolean stackTrace(Player p) {
        ArrayDeque<Snapshot> h = history.get(p.getUniqueId());
        if (h == null || h.size() < 3) {
            p.sendActionBar(Items.line("Stack Trace: not enough history yet", 0xFF5555));
            return false;
        }
        Snapshot s = h.peekFirst();
        if (s == null || s.loc().getWorld() == null) return false;
        World w = p.getWorld();
        w.spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.3);
        p.teleport(s.loc());
        p.setFallDistance(0f);
        p.setFireTicks(0);
        heal(p, Math.max(0, s.health() - p.getHealth()));
        h.clear();
        Location at = p.getLocation();
        at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, at.clone().add(0, 1, 0), 40, 0.4, 0.8, 0.4, 0.3);
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1, 0), 40, 0.5, 0.9, 0.5, 0, dust(0x3BFFF0, 1.8f));
        at.getWorld().playSound(at, Sound.BLOCK_BEACON_DEACTIVATE, 1.4f, 1.8f);
        return true;
    }

    // ============================================================= 5  Memory Leak

    private boolean memoryLeak(Player p) {
        final double R = cfg(5, "radius", 8);
        final double dmg = cfg(5, "damage", 3);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.6f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead() || t > 16) {
                    cancel();
                    return;
                }
                Location c = p.getLocation();
                World w = c.getWorld();
                for (int k = 0; k < 40; k++) {
                    double ang = k * Math.PI * 2 / 40 + t * 0.2;
                    w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * R, 0.2, Math.sin(ang) * R), 1, 0, 0, 0, 0, dust(0x3BFF7A, 1.6f));
                }
                for (int k = 0; k < 14; k++) {
                    double ang = RND.nextDouble() * Math.PI * 2;
                    double rr = Math.sqrt(RND.nextDouble()) * R;
                    w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * rr, 0.1 + RND.nextDouble() * 0.4, Math.sin(ang) * rr),
                            1, 0, 0, 0, 0, dust(RND.nextBoolean() ? 0x3BFF7A : 0x050510, 2f));
                }
                double healed = 0;
                for (LivingEntity e : targets(c, R, p)) {
                    hurt(e, dmg, p);
                    e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 25, 1, false, false, false));
                    healed += 1.0;
                    Vector to = c.toVector().subtract(e.getLocation().toVector());
                    double len = to.length();
                    if (len > 0.5) {
                        to.normalize();
                        for (double d = 0; d < len; d += 1.0) {
                            w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0).add(to.clone().multiply(d)), 1, 0, 0, 0, 0, dust(0x3BFF7A, 1.2f));
                        }
                    }
                }
                heal(p, Math.min(healed, 4.0));
                if (t % 2 == 0) w.playSound(c, Sound.BLOCK_NOTE_BLOCK_BIT, 0.8f, 0.5f);
            }
        }.runTaskTimer(plugin, 0L, 10L);
        return true;
    }

    // ============================================================= 6  Kernel Panic

    private boolean kernelPanic(Player p) {
        final double R = cfg(6, "radius", 12);
        final double dmg = cfg(6, "damage", 10);
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 40, 3, false, false, false));
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead()) {
                    cancel();
                    return;
                }
                Location c = p.getLocation();
                World w = c.getWorld();
                double rad = R * (1.0 - t / 26.0) + 1;
                for (int k = 0; k < 40; k++) {
                    double ang = k * Math.PI * 2 / 40 + t * 0.4;
                    w.spawnParticle(Particle.DUST, c.clone().add(Math.cos(ang) * rad, 0.3 + (t % 4) * 0.4, Math.sin(ang) * rad),
                            1, 0, 0, 0, 0, dust(0xFFB13B, 1.8f));
                }
                if (t % 4 == 0) w.playSound(c, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 0.5f + t / 26f * 1.5f);
                if (t >= 24) {
                    cancel();
                    w.spawnParticle(Particle.EXPLOSION_EMITTER, c.clone().add(0, 1, 0), 3, R / 4, 1, R / 4, 0);
                    w.spawnParticle(Particle.DUST, c.clone().add(0, 1, 0), 300, R / 2, 2, R / 2, 0, dust(0x1030FF, 3f));
                    w.playSound(c, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 2f, 0.5f);
                    for (LivingEntity e : targets(c, R, p)) {
                        freeze(e, 60);
                        hurt(e, dmg, p);
                        if (e instanceof Player vp) panicTitle(vp, ":(", "Your system ran into a problem.");
                    }
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
        return true;
    }

    // =============================================================== 7  Deadlock

    private boolean deadlock(Player p) {
        final double R = cfg(7, "radius", 14);
        Location c = p.getLocation();
        World w = c.getWorld();
        List<LivingEntity> ts = targets(c, R, p);
        if (ts.isEmpty()) {
            p.sendActionBar(Items.line("Deadlock: nothing nearby to lock", 0xFF5555));
            return false;
        }
        w.playSound(c, Sound.BLOCK_BEACON_DEACTIVATE, 1.6f, 0.5f);
        for (LivingEntity e : ts) {
            Vector v = c.toVector().subtract(e.getLocation().toVector());
            double dist = v.length();
            if (dist > 1.5) {
                v.normalize().multiply(Math.min(2.2, 0.35 + dist * 0.18)).setY(0.4);
                e.setVelocity(v);
            }
            w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 20, 0.3, 0.7, 0.3, 0, dust(0xFF3B3B, 1.6f));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (LivingEntity e : ts) {
                if (!e.isValid()) continue;
                e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 80, 9, false, false, false));
                e.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 80, 200, false, false, false));
                e.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 80, 1, false, false, false));
                if (e instanceof Player pl) pl.setSprinting(false);
                hurt(e, cfg(7, "damage", 4), p);
                for (int k = 0; k < 24; k++) {
                    double ang = k * Math.PI * 2 / 24;
                    e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(Math.cos(ang) * 0.8, 0.1 + (k % 3) * 0.8, Math.sin(ang) * 0.8),
                            1, 0, 0, 0, 0, dust(0x00F0FF, 1.4f));
                }
                e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.5f);
            }
        }, 10L);
        return true;
    }

    // ============================================================== 8  Fatal Error

    private boolean fatalError(Player p) {
        final double R = cfg(8, "radius", 14);
        final double dmg = cfg(8, "damage", 16);
        final double execute = cfg(8, "execute-below", 0.2);
        Location c = p.getLocation();
        List<LivingEntity> marked = targets(c, R, p);
        if (marked.isEmpty()) {
            p.sendActionBar(Items.line("Fatal Error: no targets in range", 0xFF5555));
            return false;
        }
        c.getWorld().playSound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 1.5f, 0.5f);
        for (LivingEntity e : marked) {
            e.addPotionEffect(new PotionEffect(PotionEffectType.GLOWING, 70, 0, false, false, false));
            if (e instanceof Player vp) panicTitle(vp, "FATAL ERROR", "System halt in 3...");
        }
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                for (LivingEntity e : marked) {
                    if (!e.isValid()) continue;
                    e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 2.4, 0), 6, 0.2, 0.2, 0.2, 0, dust(0xFFFFFF, 2f));
                    e.getWorld().playSound(e.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, 1f, 0.6f + t * 0.1f);
                }
                if (t < 6) return;
                cancel();
                for (LivingEntity e : marked) {
                    if (!e.isValid()) continue;
                    AttributeInstance max = e.getAttribute(Attribute.MAX_HEALTH);
                    double cap = max == null ? 20 : max.getValue();
                    e.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, e.getLocation().add(0, 1, 0), 1, 0, 0, 0, 0);
                    e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 80, 0.5, 1, 0.5, 0, dust(0xFFFFFF, 2.5f));
                    e.getWorld().playSound(e.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 0.6f);
                    if (e.getHealth() <= cap * execute) {
                        hurt(e, 1000, p);
                    } else {
                        hurt(e, dmg, p);
                        e.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 80, 1, false, false, false));
                    }
                }
            }
        }.runTaskTimer(plugin, 10L, 10L);
        return true;
    }
}
