package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * The phone: every player in the city carries one (hotbar slot 9; /phone gives it back). Right-click it for the
 * apps: Jobs (start or end a shift), Bank, GPS (points the bar at the top at a place) and My car. Also the commands
 * /phone, /job, /money and /pay.
 */
final class Phone implements Listener, TabExecutor {

    private static final String TAG = "phone";

    private final CityPlugin plugin;

    Phone(CityPlugin plugin) {
        this.plugin = plugin;
    }

    /** One phone screen: what each slot does when clicked. */
    private static final class Screen implements InventoryHolder {
        final Map<Integer, Runnable> actions = new HashMap<>();
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    // ---------------------------------------------------------------------------------------------- the phone item

    ItemStack item() {
        ItemStack it = new ItemStack(Material.ECHO_SHARD);
        it.editMeta(m -> {
            m.itemName(Component.text("Phone", NamedTextColor.AQUA));
            m.lore(List.of(plain("Right-click: jobs, bank, GPS, your car", NamedTextColor.GRAY)));
            m.getPersistentDataContainer().set(plugin.kTool, PersistentDataType.STRING, TAG);
        });
        return it;
    }

    boolean isPhone(ItemStack it) {
        return it != null && it.hasItemMeta() && TAG.equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kTool, PersistentDataType.STRING));
    }

    /** Puts a phone in the last hotbar slot (or anywhere free) if they have none. */
    void give(Player p) {
        for (ItemStack it : p.getInventory().getContents()) if (isPhone(it)) return;
        if (p.getInventory().getItem(8) == null) p.getInventory().setItem(8, item());
        else p.getInventory().addItem(item());
    }

    private boolean inCity(Player p) {
        return plugin.city.world() != null && p.getWorld() == plugin.city.world();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        plugin.money.of(p); // opens their account (starting money)
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && inCity(p)) give(p);
        }, 30);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && inCity(p)) give(p);
        }, 5);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (!isPhone(e.getItem())) return;
        e.setCancelled(true);
        open(e.getPlayer());
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Screen s)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != e.getInventory()) return;
        Runnable r = s.actions.get(e.getRawSlot());
        if (r == null) return;
        if (e.getWhoClicked() instanceof Player p) p.playSound(p, Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 0.4f, 1.6f);
        plugin.getServer().getScheduler().runTask(plugin, r);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Screen) e.setCancelled(true);
    }

    // ---------------------------------------------------------------------------------------------- screens

    private static Component plain(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack icon(Material m, String name, NamedTextColor colour, String... lore) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.itemName(Component.text(name, colour));
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(plain(s, NamedTextColor.GRAY));
            meta.lore(l);
        });
        return it;
    }

    private Screen screen(String title) {
        Screen s = new Screen();
        s.inv = plugin.getServer().createInventory(s, 27, Component.text(title));
        ItemStack glass = icon(Material.BLACK_STAINED_GLASS_PANE, " ", NamedTextColor.BLACK);
        for (int i = 0; i < 27; i++) s.inv.setItem(i, glass);
        return s;
    }

    private void set(Screen s, int slot, ItemStack it, Runnable action) {
        s.inv.setItem(slot, it);
        if (action != null) s.actions.put(slot, action);
    }

    void open(Player p) {
        Jobs.Shift shift = plugin.jobs.of(p);
        Money.Account a = plugin.money.of(p);
        Screen s = screen("Phone   " + Money.fmt(a.cash));
        boolean delivery = shift != null && shift.kind == Jobs.Kind.DELIVERY, taxi = shift != null && shift.kind == Jobs.Kind.TAXI;
        set(s, 10, icon(Material.CHEST_MINECART, "Delivery driver", NamedTextColor.GOLD,
                "Pick up parcels at shops and cafés", "and take them to people's doors.",
                "Pays " + range("delivery", 25, 0.12, 120, 500) + " a drop, more if you're quick.", "You get a white work van.",
                delivery ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (!delivery) plugin.jobs.start(p, Jobs.Kind.DELIVERY);
        });
        set(s, 11, icon(Material.YELLOW_CONCRETE, "Taxi driver", NamedTextColor.GOLD,
                "Pick up people waiting on the pavement", "and drive them where they're going.",
                "Pays " + range("taxi", 20, 0.15, 150, 600) + " a ride, plus tips", "for a quick, smooth ride. You get a yellow taxi.",
                taxi ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (!taxi) plugin.jobs.start(p, Jobs.Kind.TAXI);
        });
        if (shift != null) set(s, 12, icon(Material.BARRIER, "End shift", NamedTextColor.RED,
                shift.kind.title + ": " + shift.done + " done, " + Money.fmt(shift.earned) + " earned", "The work car goes back to the depot."), () -> {
            p.closeInventory();
            Jobs.Shift now = plugin.jobs.of(p);
            if (now != null) plugin.jobs.end(p, now, false);
        });
        set(s, 14, icon(Material.GOLD_INGOT, "Bank", NamedTextColor.YELLOW,
                "Cash: " + Money.fmt(a.cash), "Earned from jobs: " + Money.fmt(a.earned), "Jobs done: " + a.jobs,
                "Send money: /pay <player> <amount>"), null);
        set(s, 15, icon(Material.COMPASS, "GPS", NamedTextColor.AQUA,
                "Point the bar at the top", "at a place in the city.", shift != null ? "On a shift it follows your job." : ""), () -> gps(p));
        List<Car> mine = new ArrayList<>();
        for (Car c : plugin.cars.ownedBy(p)) if (!c.work) mine.add(c);
        if (shift != null && shift.car != null) set(s, 16, icon(Material.MINECART, "Work car", NamedTextColor.WHITE,
                "Bring your work car to you."), () -> {
            p.closeInventory();
            callCar(p, shift.car);
        });
        else if (!mine.isEmpty()) set(s, 16, icon(Material.MINECART, "My car", NamedTextColor.WHITE,
                mine.size() == 1 ? "Bring your car to you." : "Bring your first car to you.", "/car list shows them all."), () -> {
            p.closeInventory();
            callCar(p, mine.getFirst());
        });
        else set(s, 16, icon(Material.MINECART, "My car", NamedTextColor.GRAY, "You don't have a car yet.",
                "Save up from jobs: the car dealer opens soon."), null);
        set(s, 22, icon(Material.BOOK, "Help", NamedTextColor.WHITE,
                "/city or /where: where you are", "/city spawn: City Plaza", "/job: your job, /job quit: end a shift",
                "/money: your cash, /pay: send money", "Lost your phone? /phone"), null);
        p.openInventory(s.inv);
    }

    private String range(String job, int base, double per, int lo, int hi) {
        var cfg = plugin.getConfig();
        double b = cfg.getDouble("jobs." + job + ".base", base), k = cfg.getDouble("jobs." + job + ".per-block", per);
        return Money.fmt(Math.round(b + lo * k)) + "–" + Money.fmt(Math.round(b + hi * k));
    }

    private void callCar(Player p, Car c) {
        if (!inCity(p) || !c.world.equals(p.getWorld().getName())) {
            plugin.deny(p, "Your car is in the city.");
            return;
        }
        if (c.occupied()) {
            plugin.deny(p, "Someone is in that car.");
            return;
        }
        plugin.cars.moveTo(c, plugin.jobs.kerbNear(p.getLocation()));
        if (!c.spawned()) c.spawn(plugin);
        plugin.tell(p, "Your car is parked at the nearest kerb.");
    }

    private void gps(Player p) {
        Screen s = screen("GPS");
        CityPlan.Plan plan = plugin.city.plan;
        var spawn = plugin.city.spawn();
        if (spawn != null) set(s, 10, icon(Material.LODESTONE, "City Plaza", NamedTextColor.WHITE, "Spawn, the fountain"), () -> point(p, "City Plaza", spawn.getX(), spawn.getY(), spawn.getZ()));
        // district centres: the middle of each district's lots
        Map<String, double[]> sums = new LinkedHashMap<>();
        if (plan != null && plan.lots != null) for (CityPlan.Lot l : plan.lots) {
            if (l.district == null) continue;
            double[] v = sums.computeIfAbsent(l.district, k -> new double[3]);
            v[0] += l.x + l.sx / 2.0;
            v[1] += l.z + l.sz / 2.0;
            v[2]++;
        }
        Material[] mats = {Material.RED_CONCRETE, Material.BLUE_CONCRETE, Material.YELLOW_CONCRETE, Material.PINK_CONCRETE,
                Material.LIME_CONCRETE, Material.PURPLE_CONCRETE, Material.BROWN_CONCRETE, Material.WHITE_CONCRETE};
        int slot = 11, i = 0;
        for (var e : sums.entrySet()) {
            if (slot > 17) break;
            String name = e.getKey();
            double x = e.getValue()[0] / e.getValue()[2], z = e.getValue()[1] / e.getValue()[2];
            double y = plugin.city.built != null ? plugin.city.built.roadY + 1 : p.getY();
            set(s, slot++, icon(mats[i++ % mats.length], name, NamedTextColor.WHITE, "The middle of " + name), () -> point(p, name, x, y, z));
        }
        set(s, 18, icon(Material.BARRIER, "Clear GPS", NamedTextColor.RED, "Point back at the plaza"), () -> {
            plugin.city.gps.remove(p.getUniqueId());
            p.closeInventory();
        });
        set(s, 26, icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> open(p));
        p.openInventory(s.inv);
    }

    private void point(Player p, String name, double x, double y, double z) {
        p.closeInventory();
        if (plugin.jobs.of(p) != null) {
            plugin.deny(p, "You're on a shift: the GPS follows your job. End the shift first.");
            return;
        }
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target(name, x, y, z));
        plugin.tell(p, "GPS set: " + name + ". Follow the arrow at the top.");
    }

    // ---------------------------------------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        switch (cmd.getName()) {
            case "phone" -> {
                if (!(s instanceof Player p)) return true;
                give(p);
                open(p);
            }
            case "job" -> job(s, a);
            case "money" -> money(s, a);
            case "pay" -> pay(s, a);
            default -> {}
        }
        return true;
    }

    private void job(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) return;
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        Jobs.Shift shift = plugin.jobs.of(p);
        switch (sub) {
            case "quit", "end", "stop" -> {
                if (shift == null) plugin.deny(p, "You're not on a shift.");
                else plugin.jobs.end(p, shift, false);
            }
            case "goto" -> {
                if (!admin(p)) plugin.deny(p, "Admins only.");
                else if (!plugin.jobs.skipTo(p)) plugin.deny(p, "No stop to go to.");
            }
            case "", "info" -> {
                if (shift == null) plugin.tell(p, "No job right now. /job delivery or /job taxi starts a shift (or use your phone).");
                else plugin.tell(p, shift.kind.title + ": " + shift.done + " done, " + Money.fmt(shift.earned) + " earned this shift. /job quit ends it.");
            }
            default -> {
                Jobs.Kind k = Jobs.Kind.of(sub);
                if (k == null) plugin.deny(p, "Jobs: delivery, taxi. /job quit ends a shift.");
                else plugin.jobs.start(p, k);
            }
        }
    }

    private boolean admin(CommandSender s) {
        return s.hasPermission("realmcity.admin");
    }

    private static long amount(String s) {
        try {
            return Long.parseLong(s.replace("$", "").replace(",", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void money(CommandSender s, String[] a) {
        if (a.length >= 3 && admin(s) && List.of("give", "take", "set").contains(a[0].toLowerCase())) {
            OfflinePlayer t = plugin.money.byName(a[1]);
            long n = amount(a[2]);
            if (t == null || n < 0) {
                plugin.deny(s, "/money give|take|set <player> <amount>");
                return;
            }
            switch (a[0].toLowerCase()) {
                case "give" -> plugin.money.add(t, n);
                case "take" -> plugin.money.add(t, -Math.min(n, plugin.money.cash(t)));
                default -> plugin.money.set(t, n);
            }
            plugin.tell(s, t.getName() + " now has " + Money.fmt(plugin.money.cash(t)) + ".");
            return;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("top")) {
            List<Money.Account> all = new ArrayList<>(plugin.money.accounts.values());
            all.sort((x, y) -> Long.compare(y.cash, x.cash));
            StringBuilder sb = new StringBuilder("Richest in the city: ");
            for (int i = 0; i < Math.min(5, all.size()); i++)
                sb.append(i + 1).append(". ").append(all.get(i).name).append(" ").append(Money.fmt(all.get(i).cash)).append(i < Math.min(5, all.size()) - 1 ? ", " : "");
            plugin.tell(s, sb.toString());
            return;
        }
        if (a.length >= 1) {
            OfflinePlayer t = plugin.money.byName(a[0]);
            if (t == null) plugin.deny(s, "Nobody called " + a[0] + " has city money.");
            else plugin.tell(s, t.getName() + " has " + Money.fmt(plugin.money.cash(t)) + ".");
            return;
        }
        if (!(s instanceof Player p)) {
            plugin.deny(s, "/money <player>");
            return;
        }
        Money.Account acc = plugin.money.of(p);
        plugin.tell(p, "You have " + Money.fmt(acc.cash) + " (" + Money.fmt(acc.earned) + " earned from " + acc.jobs + " jobs). Earn more: /job");
    }

    private void pay(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) return;
        if (a.length < 2) {
            plugin.deny(p, "/pay <player> <amount>");
            return;
        }
        Player t = plugin.getServer().getPlayerExact(a[0]);
        long n = amount(a[1]);
        if (t == null) {
            plugin.deny(p, a[0] + " isn't online.");
            return;
        }
        if (t == p) {
            plugin.deny(p, "You can't pay yourself.");
            return;
        }
        if (n <= 0) {
            plugin.deny(p, "Pay at least $1.");
            return;
        }
        if (!plugin.money.take(p, n)) {
            plugin.deny(p, "You only have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        plugin.money.add(t, n);
        plugin.tell(p, "You paid " + t.getName() + " " + Money.fmt(n) + ". You have " + Money.fmt(plugin.money.cash(p)) + ".");
        plugin.tell(t, p.getName() + " paid you " + Money.fmt(n) + ". You have " + Money.fmt(plugin.money.cash(t)) + ".");
        t.playSound(t, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.7f, 1.3f);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> opts = new ArrayList<>();
        switch (cmd.getName()) {
            case "job" -> { if (a.length == 1) opts.addAll(List.of("delivery", "taxi", "quit", "info")); }
            case "money" -> {
                if (a.length == 1) {
                    opts.add("top");
                    if (admin(s)) opts.addAll(List.of("give", "take", "set"));
                    for (Player p : plugin.getServer().getOnlinePlayers()) opts.add(p.getName());
                } else if (a.length == 2 && admin(s)) for (Player p : plugin.getServer().getOnlinePlayers()) opts.add(p.getName());
            }
            case "pay" -> { if (a.length == 1) for (Player p : plugin.getServer().getOnlinePlayers()) if (p != s) opts.add(p.getName()); }
            default -> {}
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        opts.removeIf(o -> !o.toLowerCase().startsWith(last));
        return opts;
    }
}
