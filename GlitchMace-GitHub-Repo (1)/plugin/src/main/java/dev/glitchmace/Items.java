package dev.glitchmace;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemRarity;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.EquippableComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;

/** Builds and identifies every custom item (Glitch Mace + 8 Glitched Fragments). */
public final class Items {
    private Items() {}

    public static NamespacedKey KEY_ID;
    public static NamespacedKey KEY_MODE;

    public static final int[] FRAG_COLORS = {
            0x3B6BFF, 0x7A3BFF, 0xFF3BD4, 0x3BFFF0, 0x3BFF7A, 0xFFB13B, 0xFF3B3B, 0xFFFFFF};
    public static final String[] FRAG_NAMES = {
            "Null", "Overflow", "Segfault", "Stack", "Leak", "Kernel", "Deadlock", "Fatal"};
    public static final String[] FRAG_ABILITY = {
            "Null Pointer", "Buffer Overflow", "Segmentation Fault", "Stack Trace",
            "Memory Leak", "Kernel Panic", "Deadlock", "Fatal Error"};
    public static final String[] FRAG_ABILITY_DESC = {
            "Blink forward. Anything you pass through is nulled: effects wiped, blinded and weakened.",
            "Blast everything away and overflow your health with extra hearts.",
            "Swap places with the target you look at. It is left dizzy and blind.",
            "Rewind to where you were 5 seconds ago, with the health you had then.",
            "Open a draining field. It eats enemies and feeds you.",
            "Everything nearby freezes and takes damage as the system panics.",
            "Pull every enemy in, then lock them in place.",
            "Mark everything nearby. When the countdown ends it is deleted."};

    /** The "part of the error that no one knew about" - one line per fragment. */
    public static final String[] FRAG_LORE = {
            "It was never assigned a value, so it was never missed.",
            "Too much of everything. The error kept going until nothing could hold it.",
            "It reached for a place that was never there, and reality refused.",
            "Every call that led here was erased. Only this remembers them.",
            "It was given room once and never gave it back. The world is smaller for it.",
            "The center of the system. No one was ever meant to look at it.",
            "Two truths waited on each other forever. This is what remained.",
            "The last line before the screen went blue. No one ever read it."};

    public static void init(Plugin plugin) {
        KEY_ID = new NamespacedKey(plugin, "item_id");
        KEY_MODE = new NamespacedKey(plugin, "mace_mode");
    }

    private static NamespacedKey model(String path) {
        return NamespacedKey.fromString("glitchmace:" + path);
    }

    public static Component line(String text, int rgb) {
        return Component.text(text, TextColor.color(rgb)).decoration(TextDecoration.ITALIC, false);
    }

    public static Component line(String text, int rgb, TextDecoration deco) {
        return line(text, rgb).decoration(deco, true);
    }

    // ------------------------------------------------------------------ mace

    public static ItemStack mace(int mode) {
        ItemStack it = new ItemStack(Material.MACE);
        applyMace(it, mode);
        return it;
    }

    /** (Re)applies name, lore and model for the given mode while keeping damage/enchants. */
    public static void applyMace(ItemStack it, int mode) {
        ItemMeta m = it.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        pdc.set(KEY_ID, PersistentDataType.STRING, "glitch_mace");
        pdc.set(KEY_MODE, PersistentDataType.INTEGER, mode);
        m.setItemModel(model(mode == 0 ? "glitch_mace" : "glitch_mace_corrupted"));
        m.setRarity(ItemRarity.EPIC);
        m.setEnchantmentGlintOverride(false);
        int color = mode == 0 ? 0x4C7DFF : 0xC46BFF;
        m.displayName(line("Glitch Mace", color));
        List<Component> lore = new ArrayList<>();
        lore.add(line("The Last of the Final Glitch", 0x8A8AA8, TextDecoration.ITALIC));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Mode: " + (mode == 0 ? "Glitched" : "Corrupted"), color));
        lore.add(line("[F] Switch mode", 0x777799));
        lore.add(line("[Right-click] Ability 1  [Shift+Right-click] Ability 2", 0x777799));
        lore.add(line("[Q] Ultimate: Blue Screen (needs full charge)", 0x777799));
        lore.add(line(" ", 0xFFFFFF));
        if (mode == 0) {
            lore.add(line("Reality Break", 0x6FA8FF));
            lore.add(line("Corrupted Impact", 0x6FA8FF));
            lore.add(line("Passive: System Error", 0x00F0FF));
        } else {
            lore.add(line("Lag Spike", 0xC46BFF));
            lore.add(line("World Corruption", 0xC46BFF));
            lore.add(line("Passive: Missing Texture", 0xFF1FB4));
        }
        m.lore(lore);
        it.setItemMeta(m);
    }

    public static boolean isGlitchMace(ItemStack it) {
        if (it == null || it.getType() != Material.MACE || !it.hasItemMeta()) return false;
        return "glitch_mace".equals(it.getItemMeta().getPersistentDataContainer().get(KEY_ID, PersistentDataType.STRING));
    }

    public static int mode(ItemStack it) {
        Integer v = it.getItemMeta().getPersistentDataContainer().get(KEY_MODE, PersistentDataType.INTEGER);
        return v == null ? 0 : v;
    }

    // -------------------------------------------------------------- fragments

    /** n = 1..8 */
    public static ItemStack fragment(int n) {
        ItemStack it = new ItemStack(Material.ECHO_SHARD);
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(KEY_ID, PersistentDataType.STRING, "fragment_" + n);
        m.setItemModel(model("fragment_" + n));
        m.setRarity(ItemRarity.EPIC);
        m.setEnchantmentGlintOverride(false);
        int c = FRAG_COLORS[n - 1];
        m.displayName(line("Glitched Fragment", c));
        List<Component> lore = new ArrayList<>();
        lore.add(line("Fragment " + n + " of 8  -  " + FRAG_NAMES[n - 1], 0x8A8AA8));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("The part of the error that no one knew about.", 0xD8D8FF, TextDecoration.ITALIC));
        lore.add(line(FRAG_LORE[n - 1], 0x8A8AA8, TextDecoration.ITALIC));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Ability: " + FRAG_ABILITY[n - 1] + "  [Right-click]", c));
        lore.add(line(FRAG_ABILITY_DESC[n - 1], 0xA8B8E8));
        lore.add(line(" ", 0xFFFFFF));
        lore.add(line("Carries the power of the original glitch.", 0x6FA8FF));
        lore.add(line("Four are needed at the Glitch Altar.", 0x777799));
        m.lore(lore);
        it.setItemMeta(m);
        return it;
    }

    /** @return 1..8 if the stack is a Glitched Fragment, otherwise 0 */
    public static int fragmentOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return 0;
        String id = it.getItemMeta().getPersistentDataContainer().get(KEY_ID, PersistentDataType.STRING);
        if (id == null || !id.startsWith("fragment_")) return 0;
        try {
            return Integer.parseInt(id.substring(9));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** True for any item created by this plugin. */
    public static boolean isCustom(ItemStack it) {
        return it != null && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(KEY_ID, PersistentDataType.STRING);
    }

    // ---------------------------------------------------------------- overlays

    /**
     * A helmet-slot item that makes the client draw glitchmace:misc/NAME across the whole screen.
     * It is only ever sent to one player as a fake equipment packet; it never enters an inventory.
     */
    public static ItemStack overlay(String name) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        EquippableComponent eq = m.getEquippable();
        eq.setSlot(EquipmentSlot.HEAD);
        eq.setCameraOverlay(NamespacedKey.fromString("glitchmace:misc/" + name));
        m.setEquippable(eq);
        it.setItemMeta(m);
        return it;
    }
}
