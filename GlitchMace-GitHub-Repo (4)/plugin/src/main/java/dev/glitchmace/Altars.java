package dev.glitchmace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

import java.time.Duration;
import java.util.*;
import java.util.function.Predicate;

/**
 * Altars: the 8 Glitched Fragment altars (id 1..8, only inside the Blue Screen dimension)
 * and the Glitch Altar (id 0) that replaces the Rift Forge once the event is over.
 */
public final class Altars implements Listener {

    /** One crafting requirement shown in an altar menu. */
    public record Req(String label, Material icon, ItemStack iconStack, int amount, Predicate<ItemStack> test) {}

    public static final class Altar {
        public final int id;
        public final Location block;
        public ItemDisplay display;
        public Interaction hit;

        Altar(int id, Location block) {
            this.id = id;
            this.block = block;
        }
    }

    public static final class Menu implements InventoryHolder {
        final int id;
        final Location altar;
        Inventory inv;

        Menu(int id, Location altar) {
            this.id = id;
            this.altar = altar;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private static final int CRAFT_SLOT = 22;

    private final GlitchMacePlugin plugin;
    private final NamespacedKey keyAltar;
    private final List<Altar> active = new ArrayList<>();
    private final Map<Integer, Integer> uses = new HashMap<>();
    private boolean forgeBusy = false;

    public Altars(GlitchMacePlugin plugin) {
        this.plugin = plugin;
        this.keyAltar = new NamespacedKey(plugin, "altar_id");
        // ambient altar particles
        Bukkit.getScheduler().runTaskTimer(plugin, this::ambient, 20L, 6L);
    }

    // ----------------------------------------------------------- requirements

    private static String fragLabel(int n) {
        return n == 0 ? "Glitched Fragment" : Items.FRAG_NAMES[n - 1] + " Fragment";
    }

    /** Requirement list for altar id (0 = Glitch Altar). */
    public List<Req> requirements(int id) {
        List<Req> out = new ArrayList<>();
        if (id == 0) {
            out.add(new Req("Glitched Fragment", Material.ECHO_SHARD, Items.fragment(1), 4,
                    it -> Items.fragmentOf(it) > 0));
            out.add(new Req("Mace", Material.MACE, null, 2,
                    it -> it.getType() == Material.MACE && !Items.isGlitchMace(it)));
            out.add(new Req("Dragon Egg", Material.DRAGON_EGG, null, 1, it -> it.getType() == Material.DRAGON_EGG));
            out.add(new Req("Spire Armor Trim", Material.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE, null, 1,
                    it -> it.getType() == Material.SPIRE_ARMOR_TRIM_SMITHING_TEMPLATE));
            out.add(new Req("Silence Armor Trim", Material.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE, null, 1,
                    it -> it.getType() == Material.SILENCE_ARMOR_TRIM_SMITHING_TEMPLATE));
            return out;
        }
        List<String> raw = plugin.getConfig().getStringList("altars.fragment." + id + ".requirements");
        for (String s : raw) {
            String[] p = s.split(":");
            Material m = Material.matchMaterial(p[0].trim());
            if (m == null) {
                plugin.getLogger().warning("Unknown material in altar " + id + ": " + s);
                continue;
            }
            int amt = 1;
            if (p.length > 1) {
                try {
                    amt = Math.max(1, Integer.parseInt(p[1].trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            final Material mm = m;
            out.add(new Req(pretty(m), m, null, amt, it -> it.getType() == mm && !Items.isCustom(it)));
        }
        return out;
    }

    private static String pretty(Material m) {
        StringBuilder sb = new StringBuilder();
        for (String w : m.name().split("_")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    public String altarName(int id) {
        if (id == 0) return "Glitch Altar";
        return plugin.getConfig().getString("altars.fragment." + id + ".name", "Altar " + id);
    }

    private static int count(Player p, Req r) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it != null && !it.getType().isAir() && r.test().test(it)) n += it.getAmount();
        }
        return n;
    }

    private static void take(Player p, Req r) {
        int left = r.amount();
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length && left > 0; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType().isAir() || !r.test().test(it)) continue;
            int t = Math.min(left, it.getAmount());
            left -= t;
            if (t >= it.getAmount()) c[i] = null;
            else it.setAmount(it.getAmount() - t);
        }
        p.getInventory().setStorageContents(c);
    }

    // ------------------------------------------------------------------ spawn

    public Altar spawn(Location blockLoc, int id) {
        World w = blockLoc.getWorld();
        Block b = blockLoc.getBlock();
        b.setType(Material.BARRIER, false);

        Altar a = new Altar(id, b.getLocation());
        ItemStack model = new ItemStack(Material.PAPER);
        ItemMeta m = model.getItemMeta();
        m.setItemModel(NamespacedKey.fromString("glitchmace:" + (id == 0 ? "altar_forge" : "altar_" + id)));
        model.setItemMeta(m);

        Location center = b.getLocation().add(0.5, 0.5, 0.5);
        a.display = w.spawn(center, ItemDisplay.class, e -> {
            e.setItemStack(model);
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setBrightness(new Display.Brightness(15, 15));
            e.setViewRange(2.0f);
            e.setPersistent(true);
            e.getPersistentDataContainer().set(keyAltar, PersistentDataType.INTEGER, id);
        });
        a.hit = w.spawn(b.getLocation().add(0.5, 0.0, 0.5), Interaction.class, e -> {
            e.setInteractionWidth(1.1f);
            e.setInteractionHeight(1.7f);
            e.setResponsive(true);
            e.setPersistent(true);
            e.getPersistentDataContainer().set(keyAltar, PersistentDataType.INTEGER, id);
        });
        active.add(a);
        w.spawnParticle(Particle.PORTAL, center, 80, 0.5, 0.8, 0.5, 0.6);
        w.playSound(center, Sound.BLOCK_BEACON_ACTIVATE, 1.0f, 0.5f);
        return a;
    }

    public void remove(Altar a, Material restore) {
        if (a.display != null) a.display.remove();
        if (a.hit != null) a.hit.remove();
        a.block.getBlock().setType(restore, false);
        active.remove(a);
    }

    /** Dimension altars are destroyed together with the world; only forget them. */
    public void forgetWorld(World w) {
        active.removeIf(a -> a.block.getWorld().equals(w));
    }

    public void resetUses() {
        uses.clear();
    }

    public boolean isAltarEntity(Entity e) {
        return e.getPersistentDataContainer().has(keyAltar, PersistentDataType.INTEGER);
    }

    public boolean isAltarBlock(Block b) {
        for (Altar a : active) {
            if (a.block.getBlock().equals(b)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ forge

    public Location forgeLocation() {
        String w = plugin.data().getString("forge.world");
        if (w == null || Bukkit.getWorld(w) == null) return null;
        return new Location(Bukkit.getWorld(w), plugin.data().getInt("forge.x"),
                plugin.data().getInt("forge.y"), plugin.data().getInt("forge.z"));
    }

    private void clearForgeEntities(Location l) {
        l.getChunk().load();
        for (Entity e : l.getWorld().getNearbyEntities(l.clone().add(0.5, 0.5, 0.5), 3, 3, 3)) {
            Integer id = e.getPersistentDataContainer().get(keyAltar, PersistentDataType.INTEGER);
            if (id != null && id == 0) e.remove();
        }
        active.removeIf(a -> a.id == 0);
    }

    /** Replaces whatever is at the saved forge location (the Rift Forge) with the Glitch Altar. */
    public boolean placeForge() {
        Location l = forgeLocation();
        if (l == null) return false;
        clearForgeEntities(l);
        Altar a = spawn(l, 0);
        l.getWorld().spawnParticle(Particle.REVERSE_PORTAL, a.block.clone().add(0.5, 1, 0.5), 150, 0.6, 1.0, 0.6, 0.3);
        return true;
    }

    public void removeForge() {
        Location l = forgeLocation();
        if (l == null) return;
        clearForgeEntities(l);
        Material restore = Material.matchMaterial(plugin.getConfig().getString("forge.restore-block", "CRAFTING_TABLE"));
        l.getBlock().setType(restore == null ? Material.CRAFTING_TABLE : restore, false);
    }

    /** On server start: re-attach to the persisted forge entities or re-create them. */
    public void restoreForge() {
        if (!plugin.data().getBoolean("forge.unlocked")) return;
        Location l = forgeLocation();
        if (l == null) return;
        l.getChunk().load();
        Altar a = new Altar(0, l.getBlock().getLocation());
        for (Entity e : l.getWorld().getNearbyEntities(l.clone().add(0.5, 0.5, 0.5), 3, 3, 3)) {
            Integer id = e.getPersistentDataContainer().get(keyAltar, PersistentDataType.INTEGER);
            if (id == null || id != 0) continue;
            if (e instanceof ItemDisplay d) a.display = d;
            if (e instanceof Interaction i) a.hit = i;
        }
        if (a.display == null || a.hit == null || l.getBlock().getType() != Material.BARRIER) {
            placeForge();
        } else {
            active.add(a);
        }
    }

    // ---------------------------------------------------------------- ambient

    private void ambient() {
        for (Altar a : active) {
            World w = a.block.getWorld();
            Location c = a.block.clone().add(0.5, 1.4, 0.5);
            if (!w.isChunkLoaded(c.getBlockX() >> 4, c.getBlockZ() >> 4)) continue;
            int rgb = a.id == 0 ? 0xB06BFF : Items.FRAG_COLORS[a.id - 1];
            Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(rgb), 1.2f);
            w.spawnParticle(Particle.DUST, c, 6, 0.45, 0.6, 0.45, 0, dust);
            if (Math.random() < 0.25) {
                w.spawnParticle(Particle.DUST, c.clone().add(0, 0.4, 0), 12, 0.9, 0.3, 0.9, 0,
                        new Particle.DustOptions(Color.fromRGB(0x0A0A30), 1.6f));
                w.spawnParticle(Particle.END_ROD, c, 1, 0.3, 0.5, 0.3, 0.02);
            }
        }
    }

    // ------------------------------------------------------------------- menu

    public void openMenu(Player p, Altar a) {
        Menu m = new Menu(a.id, a.block);
        m.inv = Bukkit.createInventory(m, 27, Component.text(altarName(a.id)));
        render(p, m);
        p.openInventory(m.inv);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 0.6f);
    }

    private ItemStack pane() {
        ItemStack it = new ItemStack(Material.BLACK_STAINED_GLASS_PANE);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text(" "));
        it.setItemMeta(m);
        return it;
    }

    private void render(Player p, Menu menu) {
        Inventory inv = menu.inv;
        ItemStack pane = pane();
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, pane);

        List<Req> reqs = requirements(menu.id);
        boolean all = true;
        int slot = reqs.size() <= 5 ? 11 : 10;
        for (Req r : reqs) {
            int have = count(p, r);
            boolean ok = have >= r.amount();
            if (!ok) all = false;
            ItemStack icon = r.iconStack() != null ? r.iconStack().clone() : new ItemStack(r.icon());
            icon.setAmount(Math.min(64, r.amount()));
            ItemMeta m = icon.getItemMeta();
            m.displayName(Items.line(r.label() + " x" + r.amount(), ok ? 0x55FF55 : 0xFF5555));
            m.lore(List.of(Items.line("You have: " + have + " / " + r.amount(), ok ? 0x55FF55 : 0xFF5555),
                    Items.line(ok ? "Ready" : "Missing", ok ? 0x55FF55 : 0xFF5555)));
            icon.setItemMeta(m);
            inv.setItem(slot++, icon);
        }

        ItemStack info = new ItemStack(Material.ECHO_SHARD);
        ItemMeta im = info.getItemMeta();
        im.setItemModel(NamespacedKey.fromString(menu.id == 0 ? "glitchmace:altar_forge" : "glitchmace:altar_" + menu.id));
        im.displayName(Items.line(altarName(menu.id), 0x6FA8FF));
        List<Component> lore = new ArrayList<>();
        if (menu.id == 0) {
            lore.add(Items.line("Bring everything below to forge the", 0x8A8AA8));
            lore.add(Items.line("Glitch Mace - The Last of the Final Glitch.", 0x8A8AA8));
        } else {
            lore.add(Items.line("Offer the items below to receive", 0x8A8AA8));
            lore.add(Items.line("a Glitched Fragment.", 0x8A8AA8));
            int limit = plugin.getConfig().getInt("altars.uses-per-event", 1);
            if (limit > 0) {
                lore.add(Items.line("Uses this event: " + uses.getOrDefault(menu.id, 0) + " / " + limit, 0x777799));
            }
        }
        im.lore(lore);
        info.setItemMeta(im);
        inv.setItem(4, info);

        ItemStack btn = new ItemStack(all ? Material.NETHER_STAR : Material.BARRIER);
        ItemMeta bm = btn.getItemMeta();
        if (all) bm.setItemModel(NamespacedKey.fromString(menu.id == 0 ? "glitchmace:glitch_mace" : "glitchmace:fragment_" + menu.id));
        bm.displayName(Items.line(all ? (menu.id == 0 ? "Forge the Glitch Mace" : "Craft Glitched Fragment") : "Missing materials",
                all ? 0x55FF55 : 0xFF5555));
        btn.setItemMeta(bm);
        inv.setItem(CRAFT_SLOT, btn);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu menu) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p)) return;
            if (e.getClickedInventory() != e.getView().getTopInventory()) return;
            if (e.getRawSlot() == CRAFT_SLOT) craft(p, menu);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Integer id = e.getRightClicked().getPersistentDataContainer().get(keyAltar, PersistentDataType.INTEGER);
        if (id == null) return;
        e.setCancelled(true);
        for (Altar a : active) {
            if (a.id == id && a.block.getWorld().equals(e.getRightClicked().getWorld())
                    && a.block.distanceSquared(e.getRightClicked().getLocation()) < 4) {
                openMenu(e.getPlayer(), a);
                return;
            }
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (isAltarBlock(e.getBlock())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ craft

    private void craft(Player p, Menu menu) {
        List<Req> reqs = requirements(menu.id);
        for (Req r : reqs) {
            if (count(p, r) < r.amount()) {
                p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.7f);
                p.sendMessage(Items.line("The altar rejects you. Something is still missing.", 0xFF5555));
                render(p, menu);
                return;
            }
        }
        if (menu.id != 0) {
            int limit = plugin.getConfig().getInt("altars.uses-per-event", 1);
            if (limit > 0 && uses.getOrDefault(menu.id, 0) >= limit) {
                p.sendMessage(Items.line("This altar has already given up its fragment.", 0xFF5555));
                return;
            }
        } else {
            if (forgeBusy) {
                p.sendMessage(Items.line("The Glitch Altar is already working.", 0xFF5555));
                return;
            }
            int max = plugin.getConfig().getInt("forge.max-crafts", 0);
            if (max > 0 && plugin.data().getInt("forge.crafted") >= max) {
                p.sendMessage(Items.line("The Glitch Mace has already been forged.", 0xFF5555));
                return;
            }
        }

        for (Req r : reqs) take(p, r);
        p.closeInventory();
        Location top = menu.altar.clone().add(0.5, 1.0, 0.5);

        if (menu.id != 0) {
            uses.merge(menu.id, 1, Integer::sum);
            ItemStack frag = Items.fragment(menu.id);
            Map<Integer, ItemStack> left = p.getInventory().addItem(frag);
            for (ItemStack rest : left.values()) top.getWorld().dropItem(top.clone().add(0, 0.8, 0), rest);
            top.getWorld().spawnParticle(Particle.PORTAL, top, 120, 0.4, 0.9, 0.4, 0.8);
            top.getWorld().playSound(top, Sound.BLOCK_END_PORTAL_FRAME_FILL, 1f, 0.5f);
            p.showTitle(Title.title(Items.line("Glitched Fragment", Items.FRAG_COLORS[menu.id - 1]),
                    Items.line("Fragment " + menu.id + " of 8 - " + Items.FRAG_NAMES[menu.id - 1], 0x8A8AA8)));
            return;
        }
        forgeCutscene(p, top);
    }

    private void forgeCutscene(Player p, Location top) {
        forgeBusy = true;
        World w = top.getWorld();
        plugin.data().set("forge.crafted", plugin.data().getInt("forge.crafted") + 1);
        plugin.saveData();
        Bukkit.broadcast(Items.line(p.getName() + " has begun forging the Glitch Mace...", 0x6FA8FF));
        final int total = 100;
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                t++;
                double f = t / (double) total;
                Location c = top.clone().add(0, 0.8 + f * 1.2, 0);
                for (int i = 0; i < 6; i++) {
                    double ang = t * 0.5 + i * Math.PI / 3;
                    double rad = 2.4 * (1 - f) + 0.2;
                    Location pt = c.clone().add(Math.cos(ang) * rad, Math.sin(t * 0.3 + i) * 0.4, Math.sin(ang) * rad);
                    int rgb = switch ((t + i) % 3) {
                        case 0 -> 0x2342FF;
                        case 1 -> 0x7A2CFF;
                        default -> 0x00F0FF;
                    };
                    w.spawnParticle(Particle.DUST, pt, 2, 0.05, 0.05, 0.05, 0,
                            new Particle.DustOptions(Color.fromRGB(rgb), 1.4f));
                }
                if (t % 6 == 0) {
                    w.playSound(c, Sound.BLOCK_NOTE_BLOCK_BIT, 1f, (float) (0.5 + Math.random() * 1.5));
                }
                if (t % 20 == 0) {
                    w.playSound(c, Sound.ENTITY_WARDEN_HEARTBEAT, 2f, 0.6f);
                    for (Player near : w.getNearbyPlayers(top, 40)) {
                        near.showTitle(Title.title(Items.line(":(", 0x3B6BFF),
                                Items.line("Your world is being rewritten...", 0x8A8AA8),
                                Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(200))));
                    }
                }
                if (t >= total) {
                    cancel();
                    forgeBusy = false;
                    w.spawnParticle(Particle.EXPLOSION_EMITTER, c, 3, 0.3, 0.3, 0.3, 0);
                    w.spawnParticle(Particle.PORTAL, c, 300, 1.0, 1.0, 1.0, 1.2);
                    w.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 2f, 0.6f);
                    w.playSound(c, Sound.BLOCK_END_PORTAL_SPAWN, 1f, 1.4f);
                    Item drop = w.dropItem(top.clone().add(0, 0.9, 0), Items.mace(0));
                    drop.setVelocity(new org.bukkit.util.Vector(0, 0.25, 0));
                    drop.setGlowing(true);
                    drop.setInvulnerable(true);
                    Bukkit.broadcast(Items.line("The Glitch Mace - The Last of the Final Glitch - has been forged.", 0x6FA8FF,
                            TextDecoration.BOLD));
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }
}
