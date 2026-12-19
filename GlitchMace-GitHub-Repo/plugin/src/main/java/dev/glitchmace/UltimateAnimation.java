package dev.glitchmace;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/**
 * Cutscene for the Blue Screen ultimate: a copy of the caster (their own skin) floats up holding
 * the glitching Glitch Mace overhead while the surroundings, and the copy itself, glitch harder
 * and harder until everything snaps back to normal in one tick.
 */
public final class UltimateAnimation {

    private static final Random RND = new Random();
    private static final Material[] GLITCH_BLOCKS = {
            Material.BLACK_CONCRETE, Material.BLUE_CONCRETE, Material.PURPLE_STAINED_GLASS,
            Material.CYAN_CONCRETE, Material.MAGENTA_CONCRETE, Material.BLUE_STAINED_GLASS,
            Material.BLACK_CONCRETE, Material.OBSIDIAN, Material.BLUE_ICE};
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND};

    private final Plugin plugin;
    private final Player caster;
    private final double radius;
    private final int total;
    private final Location origin;
    private final Set<Player> viewers = new HashSet<>();
    private final Map<Location, BlockData> touched = new HashMap<>();
    private Mannequin body;
    private ItemDisplay mace;
    private boolean started = false;
    private boolean done = false;

    public UltimateAnimation(Plugin plugin, Player caster, double radius, int total) {
        this.plugin = plugin;
        this.caster = caster;
        this.radius = radius;
        this.total = total;
        this.origin = caster.getLocation().clone();
    }

    private void start() {
        started = true;
        World w = origin.getWorld();
        for (Player v : w.getPlayers()) {
            if (v.getLocation().distance(origin) <= radius + 28) viewers.add(v);
        }

        // the real player turns invisible and their gear is hidden
        caster.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, total + 10, 0, false, false, false));
        sendEquipment(true);

        // a copy wearing the caster's skin
        Location at = origin.clone();
        body = w.spawn(at, Mannequin.class, e -> {
            e.setProfile(ResolvableProfile.resolvableProfile().name(caster.getName()).uuid(caster.getUniqueId()).build());
            e.setDescription(null);
            e.setImmovable(true);
            e.setGravity(false);
            e.setInvulnerable(true);
            e.setSilent(true);
            e.setPersistent(false);
        });

        // the Glitch Mace held up in the air
        int mode = 0;
        ItemStack held = caster.getInventory().getItemInMainHand();
        if (Items.isGlitchMace(held)) mode = Items.mode(held);
        final int fm = mode;
        mace = w.spawn(at.clone().add(0, 2.4, 0), ItemDisplay.class, e -> {
            e.setItemStack(maceItem(fm));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            e.setBillboard(Display.Billboard.CENTER);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(2.0f);
            e.setPersistent(false);
            e.setTeleportDuration(1);
            e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(2.4f, 2.4f, 2.4f), new AxisAngle4f()));
        });
        w.playSound(at, Sound.BLOCK_BEACON_ACTIVATE, 2f, 0.5f);
    }

    private ItemStack maceItem(int mode) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.setItemModel(NamespacedKey.fromString("glitchmace:" + (mode == 0 ? "glitch_mace" : "glitch_mace_corrupted")));
        it.setItemMeta(m);
        return it;
    }

    private void sendEquipment(boolean hide) {
        EntityEquipment eq = caster.getEquipment();
        for (Player v : caster.getTrackedBy()) {
            for (EquipmentSlot s : SLOTS) {
                v.sendEquipmentChange(caster, s, hide || eq == null ? new ItemStack(Material.AIR) : eq.getItem(s));
            }
        }
    }

    /** Called every tick for t = 1 .. total-1. */
    public void tick(int t) {
        if (done) return;
        if (!started) start();
        double f = t / (double) total;           // 0..1 glitch intensity
        World w = origin.getWorld();

        // --- the copy floats up and jitters harder and harder
        double rise = Math.min(1.2, t * 0.045);
        double jit = f * f * 0.6;
        Location l = origin.clone().add((RND.nextDouble() - 0.5) * jit, rise + (RND.nextDouble() - 0.5) * jit * 0.5,
                (RND.nextDouble() - 0.5) * jit);
        l.setYaw(RND.nextDouble() < f * 0.5 ? RND.nextFloat() * 360f : origin.getYaw() + t * 6f);
        body.teleport(l);
        body.setInvisible(RND.nextDouble() < f * 0.35);

        // --- the mace hovers over the copy's raised hand, flickering between both modes
        Location ml = l.clone().add(0.35, 2.35 + Math.sin(t * 0.3) * 0.1, 0)
                .add((RND.nextDouble() - 0.5) * jit * 1.5, (RND.nextDouble() - 0.5) * jit * 1.5, (RND.nextDouble() - 0.5) * jit * 1.5);
        mace.teleport(ml);
        float sc = (float) (2.4 + (RND.nextDouble() < f ? (RND.nextDouble() - 0.5) * 2.0 * f : 0));
        float sx = RND.nextDouble() < f * 0.4 ? sc * (0.3f + RND.nextFloat() * 2f) : sc;
        mace.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                new Vector3f(sx, sc, sc), new AxisAngle4f()));
        if (RND.nextDouble() < f * 0.5) mace.setItemStack(maceItem(RND.nextInt(2)));
        mace.setVisibleByDefault(!(RND.nextDouble() < f * 0.2));

        // --- energy around the copy
        for (int i = 0; i < 4 + (int) (f * 14); i++) {
            double ang = RND.nextDouble() * Math.PI * 2;
            double rr = 0.6 + RND.nextDouble() * (1.0 + f * 2.5);
            int rgb = switch (RND.nextInt(5)) {
                case 0 -> 0x1030FF;
                case 1 -> 0x050510;
                case 2 -> 0x8A2BFF;
                case 3 -> 0x00F0FF;
                default -> 0xFF1FB4;
            };
            w.spawnParticle(Particle.DUST, l.clone().add(Math.cos(ang) * rr, RND.nextDouble() * 3, Math.sin(ang) * rr),
                    1, 0, 0, 0, 0, new Particle.DustOptions(Color.fromRGB(rgb), 1.6f + RND.nextFloat() * 1.5f));
        }
        if (t % 4 == 0) {
            w.playSound(l, Sound.BLOCK_NOTE_BLOCK_BIT, 1.2f, 0.5f + RND.nextFloat() * 1.5f);
        }
        if (t % 10 == 0) w.playSound(l, Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.5f + (float) f);

        // --- keep the real player's gear hidden for late trackers
        if (t % 10 == 0) sendEquipment(true);

        // --- the world around them glitches
        if (t % 2 == 0) glitchBlocks(f);

        // --- the sky flickers for everyone nearby
        if (t % Math.max(3, 12 - (int) (f * 9)) == 0) {
            long[] times = {18000, 13000, 0, 6000, 22000};
            long pick = times[RND.nextInt(times.length)];
            for (Player v : viewers) v.setPlayerTime(pick, false);
        }
    }

    private void glitchBlocks(double f) {
        // un-glitch some of the old ones so the field "crawls"
        if (touched.size() > 500) {
            Iterator<Map.Entry<Location, BlockData>> it = touched.entrySet().iterator();
            for (int i = 0; i < 80 && it.hasNext(); i++) {
                Map.Entry<Location, BlockData> en = it.next();
                for (Player v : viewers) v.sendBlockChange(en.getKey(), en.getValue());
                it.remove();
            }
        }
        World w = origin.getWorld();
        int count = 8 + (int) (f * 60);
        for (int i = 0; i < count; i++) {
            double ang = RND.nextDouble() * Math.PI * 2;
            double rr = Math.sqrt(RND.nextDouble()) * radius * (0.3 + f * 0.7);
            int x = (int) Math.floor(origin.getX() + Math.cos(ang) * rr);
            int z = (int) Math.floor(origin.getZ() + Math.sin(ang) * rr);
            for (int y = origin.getBlockY() + 3; y >= origin.getBlockY() - 6; y--) {
                Block b = w.getBlockAt(x, y, z);
                if (!b.isPassable() && !b.isLiquid() && b.getType() != Material.BARRIER) {
                    Location key = b.getLocation();
                    touched.putIfAbsent(key, b.getBlockData());
                    BlockData fake = GLITCH_BLOCKS[RND.nextInt(GLITCH_BLOCKS.length)].createBlockData();
                    for (Player v : viewers) v.sendBlockChange(key, fake);
                    break;
                }
            }
        }
    }

    /** Snap back: everything returns to normal at once. Safe to call more than once. */
    public void finish() {
        if (done) return;
        done = true;
        if (!started) return;
        World w = origin.getWorld();
        for (Map.Entry<Location, BlockData> en : touched.entrySet()) {
            for (Player v : viewers) v.sendBlockChange(en.getKey(), en.getValue());
        }
        touched.clear();
        for (Player v : viewers) {
            if (v.isOnline()) v.resetPlayerTime();
        }
        Location at = body != null && body.isValid() ? body.getLocation() : origin;
        if (body != null) body.remove();
        if (mace != null) mace.remove();
        if (caster.isOnline()) {
            caster.removePotionEffect(PotionEffectType.INVISIBILITY);
            sendEquipment(false);
        }
        w.spawnParticle(Particle.EXPLOSION_EMITTER, at.clone().add(0, 1.5, 0), 3, 0.3, 0.3, 0.3, 0);
        w.spawnParticle(Particle.DUST, at.clone().add(0, 1.5, 0), 250, 1.2, 1.5, 1.2, 0,
                new Particle.DustOptions(Color.fromRGB(0xFFFFFF), 2.5f));
        w.playSound(at, Sound.BLOCK_BEACON_DEACTIVATE, 2f, 1.6f);
    }
}
