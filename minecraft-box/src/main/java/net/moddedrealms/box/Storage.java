package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * Extra storage: a backpack of chest pages (45 slots each) on top of the normal inventory. Page 1 is free, more pages
 * are bought with money. Items that don't fit in the inventory (crate keys, rewards, shop buys) go here instead of
 * falling on the floor. Saved in storage/&lt;uuid&gt;.yml; kept in memory while the player is online, so the open
 * chest and the saved copy are always the same thing (no dupes from two copies).
 */
final class Storage implements Listener {

    static final int SLOTS = 45; // 5 rows of items, the 6th row is the page buttons

    /** One chest page. The Inventory object itself is the storage while the owner is online. */
    static final class Page implements InventoryHolder {
        final UUID owner;
        final int index;
        Inventory inv;

        Page(UUID owner, int index) {
            this.owner = owner;
            this.index = index;
        }

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    static final class Bag {
        final List<Page> pages = new ArrayList<>();
        int owned = 1;
    }

    private final BoxPlugin plugin;
    private final File dir;
    private final Map<UUID, Bag> bags = new HashMap<>();
    int maxPages = 6;
    double pageCost = 0.5; // page n costs (n-1) x this x the player's next rank-up

    Storage(BoxPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "storage");
        var c = plugin.getConfig();
        maxPages = Math.max(1, Math.min(20, c.getInt("storage.max-pages", maxPages)));
        pageCost = c.getDouble("storage.page-cost", pageCost);
    }

    // ---------------------------------------------------------------- load / save

    Bag bag(UUID id) {
        return bags.computeIfAbsent(id, this::load);
    }

    private Bag load(UUID id) {
        Bag b = new Bag();
        File f = new File(dir, id + ".yml");
        YamlConfiguration y = f.exists() ? YamlConfiguration.loadConfiguration(f) : new YamlConfiguration();
        b.owned = Math.max(1, y.getInt("pages", 1));
        int saved = 0;
        for (String k : y.getKeys(false)) if (k.startsWith("page-")) saved = Math.max(saved, parse(k.substring(5)) + 1);
        for (int i = 0; i < Math.max(b.owned, saved); i++) {
            Page pg = newPage(id, i);
            var sec = y.getConfigurationSection("page-" + i);
            if (sec != null) for (String s : sec.getKeys(false)) {
                int slot = parse(s);
                if (slot >= 0 && slot < SLOTS) pg.inv.setItem(slot, sec.getItemStack(s));
            }
            b.pages.add(pg);
        }
        return b;
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private Page newPage(UUID id, int i) {
        Page pg = new Page(id, i);
        pg.inv = Bukkit.createInventory(pg, 54, Component.text("Storage - page " + (i + 1)));
        return pg;
    }

    void save(UUID id) {
        Bag b = bags.get(id);
        if (b == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.set("pages", b.owned);
        for (Page pg : b.pages)
            for (int s = 0; s < SLOTS; s++) {
                ItemStack it = pg.inv.getItem(s);
                if (it != null && it.getType() != Material.AIR) y.set("page-" + pg.index + "." + s, it);
            }
        dir.mkdirs();
        File f = new File(dir, id + ".yml"), tmp = new File(dir, id + ".yml.tmp");
        try {
            y.save(tmp);
            if (!tmp.renameTo(f)) {
                y.save(f);
                tmp.delete();
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save storage for " + id + ": " + e.getMessage());
        }
    }

    void saveAll() {
        for (UUID id : bags.keySet()) save(id);
    }

    /** The owner left: save, and forget it unless someone (an admin) still has a page open. */
    void left(Player pl) {
        UUID id = pl.getUniqueId();
        Bag b = bags.get(id);
        if (b == null) return;
        save(id);
        for (Page pg : b.pages) for (HumanEntity v : pg.inv.getViewers()) if (!v.getUniqueId().equals(id)) return;
        bags.remove(id);
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Page) p.closeInventory();
        saveAll();
    }

    // ---------------------------------------------------------------- giving items

    /** Puts an item in the player's inventory, then their storage, then (only if both are full) on the floor. */
    void give(Player pl, ItemStack it) {
        if (it == null || it.getType() == Material.AIR) return;
        for (ItemStack left : pl.getInventory().addItem(it).values()) {
            ItemStack rest = stash(pl.getUniqueId(), left);
            save(pl.getUniqueId());
            if (rest == null) {
                pl.sendActionBar(Component.text("Inventory full - sent to your /storage", NamedTextColor.YELLOW));
            } else {
                pl.getWorld().dropItemNaturally(pl.getLocation(), rest);
                pl.sendActionBar(Component.text("Inventory and /storage full - dropped at your feet", NamedTextColor.RED));
            }
        }
    }

    /** Adds to the owned pages; returns what didn't fit, or null. */
    ItemStack stash(UUID id, ItemStack it) {
        Bag b = bag(id);
        int amount = it.getAmount();
        for (int pass = 0; pass < 2 && amount > 0; pass++) // first top up matching stacks, then empty slots
            for (int i = 0; i < b.owned && amount > 0; i++) {
                Inventory inv = b.pages.get(i).inv;
                for (int s = 0; s < SLOTS && amount > 0; s++) {
                    ItemStack cur = inv.getItem(s);
                    if (pass == 0 && cur != null && cur.isSimilar(it) && cur.getAmount() < cur.getMaxStackSize()) {
                        int add = Math.min(amount, cur.getMaxStackSize() - cur.getAmount());
                        cur.setAmount(cur.getAmount() + add);
                        amount -= add;
                    } else if (pass == 1 && (cur == null || cur.getType() == Material.AIR)) {
                        ItemStack put = it.clone();
                        int add = Math.min(amount, it.getMaxStackSize());
                        put.setAmount(add);
                        inv.setItem(s, put);
                        amount -= add;
                    }
                }
            }
        if (amount <= 0) return null;
        ItemStack rest = it.clone();
        rest.setAmount(amount);
        return rest;
    }

    /** Rebirth takes every gen item away, so it has to take the ones put in storage too. */
    void removeGens(UUID id) {
        Bag b = bag(id);
        for (Page pg : b.pages)
            for (int s = 0; s < SLOTS; s++) {
                ItemStack it = pg.inv.getItem(s);
                if (it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(plugin.genKey)) pg.inv.setItem(s, null);
            }
        save(id);
    }

    int used(Bag b) {
        int n = 0;
        for (int i = 0; i < b.owned; i++) for (int s = 0; s < SLOTS; s++) if (b.pages.get(i).inv.getItem(s) != null) n++;
        return n;
    }

    double nextPageCost(Profile p, Bag b) {
        return b.owned * pageCost * plugin.econ.rankCost(Math.max(2, Math.min(plugin.econ.maxRank, p.rank + 1)));
    }

    // ---------------------------------------------------------------- the chest

    void open(Player viewer, UUID owner, int index) {
        Bag b = bag(owner);
        boolean admin = !viewer.getUniqueId().equals(owner);
        int last = admin ? b.pages.size() - 1 : b.owned - 1;
        index = Math.max(0, Math.min(last, index));
        while (b.pages.size() <= index) b.pages.add(newPage(owner, b.pages.size()));
        Page pg = b.pages.get(index);
        buttons(viewer, owner, b, pg);
        viewer.openInventory(pg.inv);
        viewer.getWorld().playSound(viewer.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.6f, 1.1f);
    }

    private void buttons(Player viewer, UUID owner, Bag b, Page pg) {
        ItemStack pane = Menus.item(Material.BLACK_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int s = SLOTS; s < 54; s++) pg.inv.setItem(s, pane);
        boolean admin = !viewer.getUniqueId().equals(owner);
        int last = admin ? b.pages.size() - 1 : b.owned - 1;
        if (pg.index > 0)
            pg.inv.setItem(45, Menus.item(Material.ARROW, Menus.t("← Page " + pg.index, NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), List.of()));
        if (pg.index < last)
            pg.inv.setItem(53, Menus.item(Material.ARROW, Menus.t("Page " + (pg.index + 2) + " →", NamedTextColor.YELLOW).decorate(TextDecoration.BOLD), List.of()));
        else if (!admin && b.owned < maxPages) {
            double cost = nextPageCost(plugin.profiles.get(viewer), b);
            pg.inv.setItem(53, Menus.item(Material.LIME_DYE, Menus.t("Buy page " + (b.owned + 1), NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                    List.of(Menus.t("+" + SLOTS + " slots", NamedTextColor.GRAY), Menus.t("Cost: " + Econ.money(cost), NamedTextColor.GOLD),
                            Menus.t("Click to buy", NamedTextColor.DARK_GRAY))));
        }
        pg.inv.setItem(49, Menus.item(Material.CHEST, Menus.t("Storage", NamedTextColor.GOLD).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Page " + (pg.index + 1) + " of " + b.owned + (b.owned < maxPages ? " (up to " + maxPages + ")" : ""), NamedTextColor.GRAY),
                        Menus.t(used(b) + "/" + b.owned * SLOTS + " slots used", NamedTextColor.GRAY),
                        Menus.t("Full inventory? Rewards land here.", NamedTextColor.DARK_GRAY))));
        pg.inv.setItem(47, Menus.item(Material.HOPPER, Menus.t("Store all", NamedTextColor.AQUA).decorate(TextDecoration.BOLD),
                List.of(Menus.t("Moves everything except your hotbar", NamedTextColor.GRAY), Menus.t("and kit items into storage", NamedTextColor.GRAY))));
        pg.inv.setItem(51, Menus.item(Material.BARRIER, Menus.t("Close", NamedTextColor.RED).decorate(TextDecoration.BOLD), List.of()));
    }

    /** Kit items stay in the inventory (the pickaxe, the menu star, power items). */
    private boolean kit(ItemStack it) {
        return plugin.isTagged(it, "pickaxe") || plugin.isTagged(it, "menu") || plugin.isTagged(it, "power");
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Page pg) || !(e.getWhoClicked() instanceof Player pl)) return;
        boolean top = e.getClickedInventory() == e.getView().getTopInventory();
        int raw = e.getRawSlot();
        if (top && raw >= SLOTS && raw < 54) {
            e.setCancelled(true);
            button(pl, pg, raw);
            return;
        }
        if (e.getAction() == InventoryAction.COLLECT_TO_CURSOR) { // double-click could pick up the buttons
            e.setCancelled(true);
            return;
        }
        ItemStack moving = null;
        if (!top && e.isShiftClick()) moving = e.getCurrentItem();
        else if (top) {
            moving = e.getCursor();
            if (e.getClick() == ClickType.NUMBER_KEY) moving = pl.getInventory().getItem(e.getHotbarButton());
            else if (e.getClick() == ClickType.SWAP_OFFHAND) moving = pl.getInventory().getItemInOffHand();
        }
        if (kit(moving)) {
            e.setCancelled(true);
            plugin.deny(pl, "Your kit items stay in your inventory.");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Page)) return;
        for (int raw : e.getRawSlots())
            if (raw < 54 && (raw >= SLOTS || kit(e.getOldCursor()))) {
                e.setCancelled(true);
                return;
            }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Page pg) save(pg.owner);
    }

    private void button(Player pl, Page pg, int slot) {
        Bag b = bag(pg.owner);
        boolean admin = !pl.getUniqueId().equals(pg.owner);
        switch (slot) {
            case 45 -> {
                if (pg.index > 0) later(pl, pg.owner, pg.index - 1);
            }
            case 53 -> {
                int last = admin ? b.pages.size() - 1 : b.owned - 1;
                if (pg.index < last) later(pl, pg.owner, pg.index + 1);
                else if (!admin && b.owned < maxPages) {
                    Profile p = plugin.profiles.get(pl);
                    if (plugin.menus.buy(pl, p, nextPageCost(p, b))) {
                        b.owned++;
                        while (b.pages.size() < b.owned) b.pages.add(newPage(pg.owner, b.pages.size()));
                        save(pg.owner);
                        pl.sendMessage(Component.text("Storage page " + b.owned + " unlocked! +" + SLOTS + " slots.", NamedTextColor.GREEN));
                        later(pl, pg.owner, b.owned - 1);
                    }
                }
            }
            case 47 -> {
                if (admin) return;
                int moved = 0;
                ItemStack[] inv = pl.getInventory().getStorageContents();
                for (int i = 9; i < inv.length; i++) { // 0-8 is the hotbar
                    ItemStack it = inv[i];
                    if (it == null || it.getType() == Material.AIR || kit(it)) continue;
                    ItemStack rest = stash(pg.owner, it);
                    pl.getInventory().setItem(i, rest);
                    if (rest == null || rest.getAmount() < it.getAmount()) moved++;
                }
                pl.playSound(pl.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1f);
                pl.sendActionBar(Component.text(moved > 0 ? "Stored " + moved + " stack" + (moved == 1 ? "" : "s") : "Nothing to store",
                        moved > 0 ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                buttons(pl, pg.owner, b, pg);
            }
            case 51 -> pl.closeInventory();
            default -> {
            }
        }
    }

    /** Switching pages from inside a click handler has to wait a tick. */
    private void later(Player pl, UUID owner, int index) {
        Bukkit.getScheduler().runTask(plugin, () -> open(pl, owner, index));
    }

    // ---------------------------------------------------------------- /storage

    void command(Player pl, String[] args) {
        if (args.length >= 1 && pl.hasPermission("box.admin") && !args[0].matches("\\d+")) {
            Player t = Bukkit.getPlayerExact(args[0]);
            UUID id = t != null ? t.getUniqueId() : null;
            if (id == null) {
                Profile p = plugin.profiles.byName(args[0]);
                if (p != null) id = p.id;
            }
            if (id == null) {
                plugin.deny(pl, "No player called " + args[0] + ".");
                return;
            }
            open(pl, id, args.length >= 2 ? parse(args[1]) - 1 : 0);
            return;
        }
        open(pl, pl.getUniqueId(), args.length >= 1 ? parse(args[0]) - 1 : 0);
    }
}
