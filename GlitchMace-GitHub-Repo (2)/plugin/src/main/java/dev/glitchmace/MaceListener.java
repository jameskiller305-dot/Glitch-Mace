package dev.glitchmace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;

/** All Glitch Mace behaviour: mode switching, abilities, passives and the Blue Screen ultimate. */
public final class MaceListener implements Listener {

    private static final Random RND = new Random();
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    private static final class Field {
        Location c;
        double r;
        long end;
        boolean lag;
        UUID owner;
        Map<UUID, Long> next = new HashMap<>();
    }

    private final GlitchMacePlugin plugin;
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    private final Map<UUID, Integer> charge = new HashMap<>();
    private final Set<UUID> charging = new HashSet<>();
    private final Set<UUID> erroring = new HashSet<>();
    private final List<Field> fields = new ArrayList<>();
    private long gt = 0;
    private boolean inAbility = false;

    public MaceListener(GlitchMacePlugin plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickFields, 2L, 2L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::heldBuffs, 10L, 10L);
    }

    public void shutdown() {
        fields.clear();
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private double d(String path, double def) {
        return cfg().getDouble("mace." + path, def);
    }

    // ================================================================ helpers

    private boolean ready(Player p, String key, double seconds) {
        Map<String, Long> m = cooldowns.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
        long now = System.currentTimeMillis();
        Long until = m.get(key);
        if (until != null && until > now) {
            p.sendActionBar(Items.line("Cooldown: " + String.format("%.1f", (until - now) / 1000.0) + "s", 0xFF5555));
            return false;
        }
        m.put(key, now + (long) (seconds * 1000));
        return true;
    }

    private void addCharge(Player p, int amount) {
        int need = (int) d("ultimate.charge-needed", 100);
        int c = Math.min(need, charge.getOrDefault(p.getUniqueId(), 0) + amount);
        charge.put(p.getUniqueId(), c);
        if (c >= need) {
            p.sendActionBar(Items.line("BLUE SCREEN READY  [Q]", 0x00F0FF));
        } else {
            p.sendActionBar(Items.line("Blue Screen charge: " + (c * 100 / need) + "%", 0x6FA8FF));
        }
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

    private static double horiz(Location a, Location b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Damage that does not re-trigger the mace's own passives. */
    private void hurt(LivingEntity e, double amount, Player src) {
        inAbility = true;
        try {
            e.damage(amount, src);
        } finally {
            inAbility = false;
        }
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

    /** A nearby standable spot, a few blocks from loc. */
    private Location randomNear(Location loc, double minR, double maxR) {
        World w = loc.getWorld();
        for (int tries = 0; tries < 14; tries++) {
            double ang = RND.nextDouble() * Math.PI * 2;
            double r = minR + RND.nextDouble() * (maxR - minR);
            int x = (int) Math.floor(loc.getX() + Math.cos(ang) * r);
            int z = (int) Math.floor(loc.getZ() + Math.sin(ang) * r);
            for (int y = loc.getBlockY() + 3; y >= loc.getBlockY() - 6; y--) {
                Block feet = w.getBlockAt(x, y, z);
                Block head = w.getBlockAt(x, y + 1, z);
                Block floor = w.getBlockAt(x, y - 1, z);
                if (feet.isPassable() && head.isPassable() && !floor.isPassable() && !feet.isLiquid()) {
                    return new Location(w, x + 0.5, y, z + 0.5, loc.getYaw(), loc.getPitch());
                }
            }
        }
        return loc;
    }

    private void freeze(LivingEntity e, int ticks) {
        e.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 6, false, false, false));
        e.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, ticks, 200, false, false, false));
        e.getWorld().spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 18, 0.3, 0.6, 0.3, 0, dust(0x00F0FF, 1.2f));
        e.getWorld().playSound(e.getLocation(), Sound.BLOCK_NOTE_BLOCK_BIT, 0.7f, 0.5f + RND.nextFloat());
    }

    private void heal(Player p, double amount) {
        if (p.isDead() || !p.isOnline() || amount <= 0) return;
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        p.setHealth(Math.min(cap, p.getHealth() + amount));
    }

    // ============================================================ the mace is strong just by being held

    private void buff(Player p, PotionEffectType type, int amplifier) {
        if (amplifier < 0) return;
        p.addPotionEffect(new PotionEffect(type, 60, amplifier, false, false, true));
    }

    private void heldBuffs() {
        if (!cfg().getBoolean("mace.held-buffs.enabled", true)) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (Cutscene.isActive(p) || p.isDead()) continue;
            if (!Items.isGlitchMace(p.getInventory().getItemInMainHand())) continue;
            buff(p, PotionEffectType.STRENGTH, cfg().getInt("mace.held-buffs.strength", 1));
            buff(p, PotionEffectType.SPEED, cfg().getInt("mace.held-buffs.speed", 1));
            buff(p, PotionEffectType.RESISTANCE, cfg().getInt("mace.held-buffs.resistance", 1));
            buff(p, PotionEffectType.REGENERATION, cfg().getInt("mace.held-buffs.regeneration", 0));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.FALL) return;
        if (!(e.getEntity() instanceof Player p)) return;
        if (!cfg().getBoolean("mace.fall-immunity", true)) return;
        if (Items.isGlitchMace(p.getInventory().getItemInMainHand())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHitBoost(EntityDamageByEntityEvent e) {
        if (inAbility) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        if (!Items.isGlitchMace(p.getInventory().getItemInMainHand()) || !validTarget(v, p)) return;
        e.setDamage(e.getDamage() * d("damage-multiplier", 1.75));
    }

    // ============================================================ mode switch

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        ItemStack main = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchMace(main)) return;
        e.setCancelled(true);
        int nm = 1 - Items.mode(main);
        Items.applyMace(main, nm);
        p.getInventory().setItemInMainHand(main);
        Location l = p.getLocation().add(0, 1.2, 0);
        for (int i = 0; i < 24; i++) {
            p.getWorld().spawnParticle(Particle.DUST, l, 1, 0.6, 0.6, 0.6, 0, dust(glitchColor(), 1.8f));
        }
        p.getWorld().playSound(l, Sound.BLOCK_BEACON_POWER_SELECT, 1f, nm == 0 ? 1.4f : 0.6f);
        p.sendActionBar(Items.line("Mode: " + (nm == 0 ? "Glitched" : "Corrupted"), nm == 0 ? 0x4C7DFF : 0xC46BFF));
    }

    // ================================================================ triggers

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchMace(it)) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null
                && e.getClickedBlock().getType().isInteractable() && !p.isSneaking()) return;
        e.setCancelled(true);
        int mode = Items.mode(it);
        if (p.isSneaking()) {
            if (mode == 0) corruptedImpact(p);
            else worldCorruption(p);
        } else {
            if (mode == 0) realityBreak(p);
            else lagSpike(p);
        }
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (!Items.isGlitchMace(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        ultimate(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (inAbility) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (!(e.getDamager() instanceof Player p) || !(e.getEntity() instanceof LivingEntity v)) return;
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!Items.isGlitchMace(it)) return;
        if (!validTarget(v, p)) return;
        addCharge(p, (int) d("ultimate.charge-per-hit", 15));
        heal(p, e.getFinalDamage() * d("lifesteal", 0.15));
        if (Items.mode(it) == 0) {
            if (RND.nextDouble() < d("system-error.chance", 0.35)) systemError(v, p);
        } else {
            missingTexture(v, (int) d("missing-texture.ticks", 160));
        }
    }

    @EventHandler
    public void onSprint(PlayerToggleSprintEvent e) {
        if (e.isSprinting() && inLag(e.getPlayer().getLocation())) {
            e.setCancelled(true);
            e.getPlayer().setSprinting(false);
        }
    }

    // ============================================================== passives

    private void systemError(LivingEntity v, Player attacker) {
        if (!erroring.add(v.getUniqueId())) return;
        new BukkitRunnable() {
            int n = 0;

            @Override
            public void run() {
                n++;
                if (!v.isValid() || n > 6) {
                    erroring.remove(v.getUniqueId());
                    cancel();
                    return;
                }
                Location from = v.getLocation().add(0, 1, 0);
                Location dest = randomNear(v.getLocation(), 1.5, 4.0);
                v.teleport(dest);
                hurt(v, d("system-error.damage", 3), attacker);
                v.getWorld().spawnParticle(Particle.DUST, from, 14, 0.3, 0.5, 0.3, 0, dust(glitchColor(), 1.5f));
                v.getWorld().spawnParticle(Particle.REVERSE_PORTAL, dest.clone().add(0, 1, 0), 12, 0.3, 0.5, 0.3, 0.1);
                v.getWorld().playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.5f);
            }
        }.runTaskTimer(plugin, 0L, 2L);
    }

    private void hideEquipment(LivingEntity e) {
        for (Player viewer : e.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) viewer.sendEquipmentChange(e, s, new ItemStack(Material.AIR));
        }
    }

    private void restoreEquipment(LivingEntity e) {
        EntityEquipment eq = e.getEquipment();
        if (eq == null) return;
        for (Player viewer : e.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) viewer.sendEquipmentChange(e, s, eq.getItem(s));
        }
    }

    /** "Missing Texture": invisible, and armor + held items vanish visually. */
    private void missingTexture(LivingEntity v, int ticks) {
        v.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, ticks, 0, false, false, false));
        v.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, ticks, 1, false, false, false));
        v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks / 2, 1, false, false, false));
        hideEquipment(v);
        v.getWorld().spawnParticle(Particle.DUST, v.getLocation().add(0, 1, 0), 20, 0.4, 0.8, 0.4, 0, dust(0xFF1FB4, 1.4f));
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t += 10;
                if (!v.isValid() || t >= ticks) {
                    if (v.isValid()) restoreEquipment(v);
                    cancel();
                    return;
                }
                hideEquipment(v);
            }
        }.runTaskTimer(plugin, 10L, 10L);
    }

    // ======================================================= mode 1 abilities

    private void realityBreak(Player p) {
        if (!ready(p, "reality", d("reality-break.cooldown", 12))) return;
        Location c = p.getLocation();
        World w = c.getWorld();
        double R = d("reality-break.radius", 6.5);
        w.playSound(c, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5f, 0.7f);
        w.playSound(c, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.8f, 1.6f);
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                double rad = R * t / 8.0;
                for (int k = 0; k < 48; k++) {
                    double ang = k * Math.PI * 2 / 48;
                    Location pt = c.clone().add(Math.cos(ang) * rad, 0.2, Math.sin(ang) * rad);
                    w.spawnParticle(Particle.DUST, pt, 1, 0.1, 0.1, 0.1, 0, dust(glitchColor(), 1.8f));
                }
                if (t >= 8) cancel();
            }
        }.runTaskTimer(plugin, 0L, 1L);

        List<LivingEntity> ts = targets(c, R, p);
        for (LivingEntity e : ts) {
            hurt(e, d("reality-break.damage", 8), p);
            e.setVelocity(new Vector(0, 1.0, 0));
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (LivingEntity e : ts) {
                if (!e.isValid()) continue;
                Location from = e.getLocation().add(0, 1, 0);
                e.teleport(randomNear(e.getLocation(), 3, 6));
                w.spawnParticle(Particle.REVERSE_PORTAL, from, 20, 0.3, 0.6, 0.3, 0.2);
                w.playSound(from, Sound.ENTITY_ENDERMAN_TELEPORT, 0.7f, 0.6f);
            }
        }, 10L);
        addCharge(p, 6);
    }

    private void corruptedImpact(Player p) {
        if (charging.contains(p.getUniqueId())) return;
        if (!ready(p, "impact", d("corrupted-impact.cooldown", 18))) return;
        charging.add(p.getUniqueId());
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 26, 2, false, false, false));
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead()) {
                    charging.remove(p.getUniqueId());
                    cancel();
                    return;
                }
                Location hand = p.getEyeLocation().add(p.getLocation().getDirection().multiply(1.1)).add(0, -0.5, 0);
                double rad = 1.6 * (1 - t / 25.0) + 0.2;
                for (int k = 0; k < 4; k++) {
                    double ang = t * 0.6 + k * Math.PI / 2;
                    Location pt = hand.clone().add(Math.cos(ang) * rad, Math.sin(ang * 1.3) * rad * 0.5, Math.sin(ang) * rad);
                    p.getWorld().spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, dust(glitchColor(), 1.4f));
                }
                if (t % 5 == 0) p.getWorld().playSound(hand, Sound.BLOCK_NOTE_BLOCK_BIT, 1f, 0.5f + t / 25f * 1.5f);
                if (t >= 25) {
                    cancel();
                    charging.remove(p.getUniqueId());
                    smash(p);
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }

    private void smash(Player p) {
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
        Location c = p.getLocation().add(dir.normalize().multiply(3.5));
        World w = c.getWorld();
        double R = d("corrupted-impact.radius", 5.5);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, c, 2, 0.2, 0.2, 0.2, 0);
        w.spawnParticle(Particle.DUST, c.clone().add(0, 0.5, 0), 260, R / 2, 0.8, R / 2, 0, dust(0x050510, 2.5f));
        w.spawnParticle(Particle.DUST, c.clone().add(0, 0.5, 0), 200, R / 2, 0.8, R / 2, 0, dust(0x8A2BFF, 2.0f));
        w.spawnParticle(Particle.DUST, c.clone().add(0, 0.5, 0), 120, R / 2, 0.8, R / 2, 0, dust(0x1030FF, 2.0f));
        w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.6f);
        w.playSound(c, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 2f, 0.5f);
        for (LivingEntity e : targets(c, R, p)) {
            hurt(e, d("corrupted-impact.damage", 14), p);
            Vector kb = e.getLocation().toVector().subtract(c.toVector()).setY(0);
            if (kb.lengthSquared() < 0.01) kb = new Vector(0, 0, 0);
            else kb.normalize().multiply(1.3);
            e.setVelocity(kb.setY(0.6));
        }
        addCharge(p, 8);
    }

    // ======================================================= mode 2 abilities

    private void lagSpike(Player p) {
        if (!ready(p, "lag", d("lag-spike.cooldown", 14))) return;
        Location c = p.getLocation();
        c.getWorld().playSound(c, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5f, 0.5f);
        c.getWorld().playSound(c, Sound.BLOCK_BEACON_DEACTIVATE, 1.5f, 0.5f);
        addField(p, c, d("lag-spike.radius", 7), d("lag-spike.seconds", 8), true);
        addCharge(p, 6);
    }

    private void worldCorruption(Player p) {
        if (!ready(p, "corruption", d("world-corruption.cooldown", 22))) return;
        Location c = p.getLocation();
        c.getWorld().playSound(c, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.5f, 0.4f);
        c.getWorld().playSound(c, Sound.ENTITY_WITHER_SPAWN, 0.6f, 1.8f);
        addField(p, c, d("world-corruption.radius", 10), d("world-corruption.seconds", 10), false);
        addCharge(p, 6);
    }

    private void addField(Player owner, Location c, double r, double seconds, boolean lag) {
        Field f = new Field();
        f.c = c.clone();
        f.r = r;
        f.lag = lag;
        f.owner = owner.getUniqueId();
        f.end = gt + (long) (seconds * 20);
        fields.add(f);
    }

    private boolean inLag(Location l) {
        for (Field f : fields) {
            if (f.lag && f.c.getWorld().equals(l.getWorld()) && horiz(f.c, l) <= f.r) return true;
        }
        return false;
    }

    private void tickFields() {
        gt += 2;
        Iterator<Field> it = fields.iterator();
        while (it.hasNext()) {
            Field f = it.next();
            if (gt >= f.end) {
                it.remove();
                continue;
            }
            World w = f.c.getWorld();
            Player owner = Bukkit.getPlayer(f.owner);
            // border ring
            for (int k = 0; k < 36; k++) {
                double ang = k * Math.PI * 2 / 36 + gt * 0.05;
                Location pt = f.c.clone().add(Math.cos(ang) * f.r, 0.15, Math.sin(ang) * f.r);
                w.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, dust(f.lag ? 0x00F0FF : 0xFF1FB4, 1.3f));
            }
            // glitch cover on the ground
            for (int k = 0; k < 14; k++) {
                double ang = RND.nextDouble() * Math.PI * 2;
                double rr = Math.sqrt(RND.nextDouble()) * f.r;
                Location pt = f.c.clone().add(Math.cos(ang) * rr, 0.1 + RND.nextDouble() * 0.3, Math.sin(ang) * rr);
                int rgb = RND.nextInt(3) == 0 ? 0x050510 : (RND.nextBoolean() ? 0x8A2BFF : 0x1030FF);
                w.spawnParticle(Particle.DUST, pt, 1, 0, 0, 0, 0, dust(rgb, 2.2f));
            }
            for (LivingEntity e : f.c.getNearbyLivingEntities(f.r, 4, f.r)) {
                if (!validTarget(e, owner) || horiz(e.getLocation(), f.c) > f.r) continue;
                if (f.lag) {
                    if (e instanceof Player pl) pl.setSprinting(false);
                    Long nf = f.next.get(e.getUniqueId());
                    if (nf == null || gt >= nf) {
                        freeze(e, 14);
                        f.next.put(e.getUniqueId(), gt + 44);
                    }
                } else {
                    Long nd = f.next.get(e.getUniqueId());
                    if (nd == null || gt >= nd) {
                        hurt(e, d("world-corruption.damage", 2), owner);
                        f.next.put(e.getUniqueId(), gt + 20);
                        w.spawnParticle(Particle.DUST, e.getLocation().add(0, 1, 0), 10, 0.3, 0.6, 0.3, 0, dust(0xFF1FB4, 1.5f));
                    }
                }
            }
        }
    }

    // ================================================================ ultimate

    private void ultimate(Player p) {
        int need = (int) d("ultimate.charge-needed", 100);
        if (Cutscene.isActive(p)) return;
        if (charge.getOrDefault(p.getUniqueId(), 0) < need) {
            p.sendActionBar(Items.line("Blue Screen is not charged yet (" + charge.getOrDefault(p.getUniqueId(), 0) * 100 / need + "%)", 0xFF5555));
            return;
        }
        if (!ready(p, "ultimate", d("ultimate.cooldown", 15))) return;
        charge.put(p.getUniqueId(), 0);
        final double R = d("ultimate.radius", 20);
        final int T = Math.max(60, (int) d("ultimate.animation-ticks", 150));
        final int freezeAt = (int) (T * 0.43);
        final Location center = p.getLocation().clone();
        p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, T + 100, 4, false, false, false));
        center.getWorld().playSound(center, Sound.ENTITY_WARDEN_SONIC_CHARGE, 2f, 0.6f);
        Bukkit.broadcast(Items.line(p.getName() + " raises the Glitch Mace... BLUE SCREEN.", 0x3B6BFF));

        final UltimateAnimation anim = new UltimateAnimation(plugin, p, R, T);
        new BukkitRunnable() {
            int t = 0;
            List<LivingEntity> frozen = new ArrayList<>();

            @Override
            public void run() {
                t++;
                if (!p.isOnline() || p.isDead()) {
                    anim.finish();
                    cancel();
                    return;
                }
                if (t < T) anim.tick(t);
                World w = center.getWorld();
                // phase 1: windup - the area starts glitching
                if (t <= freezeAt) {
                    double rad = R * (t / (double) freezeAt);
                    for (int k = 0; k < 30; k++) {
                        double ang = RND.nextDouble() * Math.PI * 2;
                        double rr = RND.nextDouble() * rad;
                        w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 4, Math.sin(ang) * rr),
                                1, 0, 0, 0, 0, dust(glitchColor(), 2f));
                    }
                    if (t % 5 == 0) w.playSound(center, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 0.5f + RND.nextFloat() * 1.5f);
                }
                // phase 2: enemies freeze
                if (t == freezeAt) {
                    frozen = targets(center, R, p);
                    for (LivingEntity e : frozen) {
                        freeze(e, T - freezeAt + 10);
                        if (e instanceof Player vp) {
                            vp.showTitle(Title.title(Component.text(":(", TextColor.color(0x3B6BFF)),
                                    Component.text("Your world ran into a problem.", TextColor.color(0xFFFFFF)),
                                    Title.Times.times(Duration.ZERO, Duration.ofMillis(2200), Duration.ofMillis(300))));
                        }
                    }
                    w.playSound(center, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 2f, 0.5f);
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 500, R / 2, 3, R / 2, 0, dust(0x1030FF, 3f));
                }
                if (t > freezeAt && t < T && t % 3 == 0) {
                    for (int k = 0; k < 40; k++) {
                        double ang = RND.nextDouble() * Math.PI * 2;
                        double rr = RND.nextDouble() * R;
                        w.spawnParticle(Particle.DUST, center.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 5, Math.sin(ang) * rr),
                                1, 0, 0, 0, 0, dust(RND.nextBoolean() ? 0x1030FF : 0xFFFFFF, 2.2f));
                    }
                }
                // phase 3: the explosion (the caster is back in their body first, so the hits are theirs)
                if (t >= T) {
                    cancel();
                    anim.finish();
                    w.spawnParticle(Particle.EXPLOSION_EMITTER, center.clone().add(0, 1, 0), 6, R / 3, 1.5, R / 3, 0);
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 700, R / 2, 3, R / 2, 0, dust(0x050510, 3f));
                    w.spawnParticle(Particle.DUST, center.clone().add(0, 1, 0), 500, R / 2, 3, R / 2, 0, dust(0x8A2BFF, 3f));
                    w.playSound(center, Sound.ENTITY_GENERIC_EXPLODE, 3f, 0.5f);
                    w.playSound(center, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 3f, 0.5f);
                    for (LivingEntity e : targets(center, R + 2, p)) {
                        hurt(e, d("ultimate.damage", 40), p);
                        Vector away = e.getLocation().toVector().subtract(center.toVector()).setY(0);
                        if (away.lengthSquared() < 0.01) away = new Vector(RND.nextDouble() - 0.5, 0, RND.nextDouble() - 0.5);
                        away.normalize().multiply(2.8);
                        e.setVelocity(away.setY(1.0));
                    }
                    heal(p, d("ultimate.heal", 10));
                }
            }
        }.runTaskTimer(plugin, 0L, 1L);
    }
}
