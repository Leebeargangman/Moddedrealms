package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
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
 * apps: Jobs (start or end a shift), Bank, GPS (points the bar at the top at a place), My car, Licences (the
 * driving school), the car dealer and Call a taxi. Also the commands /phone, /job, /money and /pay.
 */
final class Phone implements Listener, TabExecutor {

    private static final String TAG = "phone";

    private final CityPlugin plugin;

    Phone(CityPlugin plugin) {
        this.plugin = plugin;
    }

    /** One phone screen: what each slot does when clicked. */
    static final class Screen implements InventoryHolder {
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
            m.lore(List.of(plain("Right-click: jobs, bank, GPS, cars, taxis", NamedTextColor.GRAY)));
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
        plugin.money.of(p); // starting money only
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
        if (plugin.police.isHeld(e.getPlayer())) {
            plugin.deny(e.getPlayer(), "You can't use your phone while you're under arrest.");
            return;
        }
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

    static Component plain(String s, NamedTextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    static ItemStack icon(Material m, String name, NamedTextColor colour, String... lore) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.itemName(Component.text(name, colour));
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(plain(s, NamedTextColor.GRAY));
            meta.lore(l);
        });
        return it;
    }

    Screen screen(String title) {
        return screen(title, 3);
    }

    Screen screen(String title, int rows) {
        Screen s = new Screen();
        s.inv = plugin.getServer().createInventory(s, rows * 9, Component.text(title));
        ItemStack glass = icon(Material.BLACK_STAINED_GLASS_PANE, " ", NamedTextColor.BLACK);
        for (int i = 0; i < rows * 9; i++) s.inv.setItem(i, glass);
        return s;
    }

    void set(Screen s, int slot, ItemStack it, Runnable action) {
        s.inv.setItem(slot, it);
        if (action != null) s.actions.put(slot, action);
    }

    void open(Player p) {
        Jobs.Shift shift = plugin.jobs.of(p);
        Money.Account a = plugin.money.of(p);
        Licences lic = plugin.licences;
        Screen s = screen("Phone   " + Money.fmt(plugin.money.cash(p)), 4);
        Jobs.Kind on = shift == null ? null : shift.kind;
        boolean canDrive = lic.has(p, "B");
        if (canDrive) set(s, 10, icon(Material.CHEST_MINECART, "Delivery driver", NamedTextColor.GOLD,
                "Pick up parcels at shops and cafés", "and take them to people's doors.",
                "Pays " + range("delivery", 25, 0.12, 120, 500) + " a drop, more if you're quick.", "You get a white work van.",
                on == Jobs.Kind.DELIVERY ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.DELIVERY) plugin.jobs.start(p, Jobs.Kind.DELIVERY);
        });
        else set(s, 10, icon(Material.LEATHER_BOOTS, "Courier", NamedTextColor.GOLD,
                "Carry parcels on foot from shops", "and cafés to people's doors nearby.",
                "Pays " + range("courier", 10, 0.1, 30, 150) + " a drop, more if you're quick.",
                "With a car licence you can drive", "the delivery van for more pay.",
                on == Jobs.Kind.COURIER ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.COURIER) plugin.jobs.start(p, Jobs.Kind.COURIER);
        });
        boolean taxiOk = lic.has(p, "TAXI");
        set(s, 11, icon(Material.YELLOW_CONCRETE, "Taxi driver", taxiOk ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                "Pick up people waiting on the pavement", "and drive them where they're going.",
                "Pays " + range("taxi", 20, 0.15, 150, 600) + " a ride, plus tips", "for a quick, smooth ride. You get a yellow taxi.",
                !taxiOk ? "Needs a taxi licence (Licences)." : on == Jobs.Kind.TAXI ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.TAXI) plugin.jobs.start(p, Jobs.Kind.TAXI);
        });
        boolean hasCar = false;
        for (Car c : plugin.cars.ownedBy(p)) if (!c.work) hasCar = true;
        set(s, 12, icon(Material.MINECART, "Ride-share driver", canDrive && hasCar ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                "Like the taxi job, in your own car.", "Pays " + range("ride", 22, 0.17, 150, 600) + " a ride, less the app's "
                        + Math.round(plugin.getConfig().getDouble("jobs.ride.app-fee", 0.25) * 100) + "%,", "plus tips.",
                !canDrive ? "Needs a car licence (Licences)." : !hasCar ? "Needs a car of your own (Car dealer)."
                        : on == Jobs.Kind.RIDE ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.RIDE) plugin.jobs.start(p, Jobs.Kind.RIDE);
        });
        boolean emergencyOk = canDrive;
        set(s, 13, icon(Material.RED_BED, "Paramedic", emergencyOk ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                "Drive the ambulance, siren on, to", "people who have fallen ill and take", "them to " + plugin.services.hospitalName() + ".",
                "Pays " + range("paramedic", 40, 0.15, 150, 500) + " a call, more if quick.",
                !emergencyOk ? "Needs a car licence (Licences)." : on == Jobs.Kind.PARAMEDIC ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.PARAMEDIC) plugin.jobs.start(p, Jobs.Kind.PARAMEDIC);
        });
        set(s, 14, icon(Material.CAMPFIRE, "Firefighter", emergencyOk ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                "Drive the fire car, siren on, to", "buildings on fire and put them out", "with the fire hose.",
                "Pays " + Money.fmt(plugin.getConfig().getLong("jobs.firefighter.base", 60)) + " a fire, more if quick.",
                !emergencyOk ? "Needs a car licence (Licences)." : on == Jobs.Kind.FIREFIGHTER ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.FIREFIGHTER) plugin.jobs.start(p, Jobs.Kind.FIREFIGHTER);
        });
        boolean policeOk = canDrive && plugin.police.enabled();
        set(s, 15, icon(Material.IRON_BARS, "Police officer", policeOk ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                "Answer calls: shoplifters who run,", "stolen cars that flee, wanted players.",
                "Pistol, carbine, taser and cuffs.", "Take them to " + plugin.police.stationName() + ".",
                "Pays " + Money.fmt(plugin.getConfig().getLong("police.pay.theft", 60)) + " to " + Money.fmt(plugin.getConfig().getLong("police.pay.chase", 90))
                        + " an arrest, more for wanted players.",
                !policeOk ? "Needs a car licence (Licences)." : on == Jobs.Kind.POLICE ? "You're on this shift now." : "Click to start a shift."), () -> {
            p.closeInventory();
            if (on != Jobs.Kind.POLICE) plugin.jobs.start(p, Jobs.Kind.POLICE);
        });
        if (shift != null) set(s, 16, icon(Material.BARRIER, "End shift", NamedTextColor.RED,
                shift.kind.title + ": " + shift.done + " done, " + Money.fmt(shift.earned) + " earned",
                shift.car != null && !shift.ownCar ? "The work car goes back to the depot." : ""), () -> {
            p.closeInventory();
            Jobs.Shift now = plugin.jobs.of(p);
            if (now != null) plugin.jobs.end(p, now, false);
        });
        set(s, 19, icon(Material.GOLD_INGOT, "Bank", NamedTextColor.YELLOW,
                (a.bank ? "Balance: " : "Starting money and credits: ") + Money.fmt(a.cash), "Earned from jobs: " + Money.fmt(a.earned), "Jobs done: " + a.jobs,
                a.bank ? "Send money: /pay <player> <amount>" : "No account yet. Jobs pay in notes.", "Cash you carry: " + Money.fmt(plugin.crime.carried(p)),
                a.bank ? "Click at the bank to pay your cash in." : "Click at the bank to open a free account."), () -> {
            p.closeInventory();
            plugin.crime.bank(p);
        });
        set(s, 20, icon(Material.COMPASS, "GPS", NamedTextColor.AQUA,
                "Point the bar at the top", "at a place in the city.", shift != null ? "On a shift it follows your job." : ""), () -> gps(p));
        List<Car> mine = new ArrayList<>();
        for (Car c : plugin.cars.ownedBy(p)) if (!c.work) mine.add(c);
        if (shift != null && shift.car != null && !shift.ownCar) set(s, 21, icon(Material.MINECART, "Work car", NamedTextColor.WHITE,
                "The GPS takes you to your work car."), () -> {
            p.closeInventory();
            callCar(p, shift.car);
        });
        else if (!mine.isEmpty()) set(s, 21, icon(Material.MINECART, "My car", NamedTextColor.WHITE,
                mine.getFirst().impoundFine > 0 ? "Impounded! Click to pay the " + Money.fmt(mine.getFirst().impoundFine) + " fine."
                        : mine.size() == 1 ? "The GPS takes you to your car." : "The GPS takes you to your first car.", "/car list shows them all."), () -> {
            p.closeInventory();
            callCar(p, mine.getFirst());
        });
        else set(s, 21, icon(Material.MINECART, "My car", NamedTextColor.GRAY, "You don't have a car yet.",
                "Buy one at the car dealer."), null);
        List<String> have = new ArrayList<>();
        for (Licences.Kind k : Licences.KINDS) if (plugin.money.has(p, k.id())) have.add(k.name());
        set(s, 23, icon(Material.NAME_TAG, "Licences", NamedTextColor.AQUA, "The driving school: theory and", "driving tests for your licences.",
                have.isEmpty() ? "You have no licences yet." : "You have: " + String.join(", ", have)), () -> lic.open(p));
        set(s, 22, icon(Material.IRON_HORSE_ARMOR, "Gun dealer", NamedTextColor.GOLD, "Needs a gun licence.", "Buy in person at the gun dealer."), () -> gunDealer(p));
        set(s, 24, icon(Material.EMERALD, "Car dealer", NamedTextColor.GREEN, "Buy a car of your own.",
                "From " + Money.fmt(cheapest()) + ".", canDrive ? "" : "You'll need a car licence to drive it."), () -> dealer(p));
        set(s, 25, icon(Material.BELL, "Call a taxi", NamedTextColor.YELLOW, "A taxi comes to the kerb by you", "and takes you anywhere in the city.",
                "From " + Money.fmt(plugin.getConfig().getLong("rides.taxi.base", 8)) + " + " + Money.fmt(Math.round(plugin.getConfig().getDouble("rides.taxi.per-block", 0.08) * 100))
                        + " per 100 m.", plugin.rides.hires.containsKey(p.getUniqueId()) ? "Your taxi is on its way." : "Click to call one."), () -> plugin.rides.call(p));
        set(s, 30, icon(Material.LEATHER, "Gloves   " + Money.fmt(plugin.prints.price()), NamedTextColor.YELLOW,
                "Buy at the gun dealer. No licence needed.", "Hold in your off hand to leave no prints."), () -> {
            p.closeInventory();
            plugin.prints.buy(p);
        });
        set(s, 31, icon(Material.BOOK, "Help", NamedTextColor.WHITE,
                "/city or /where: where you are", "/city spawn: City Plaza", "/job: your job, /job quit: end a shift",
                "/money: your cash, /pay: send money", "/taxi: call a taxi, /licence: licences", "Lost your phone? /phone"), null);
        p.openInventory(s.inv);
    }

    // ---------------------------------------------------------------------------------------------- the car dealer

    private static final Map<String, Long> PRICES = Map.of("i3", 2500L, "i4", 4000L, "diesel", 5000L, "flat6", 9000L, "v8", 12000L);

    private long price(String engine) {
        return plugin.getConfig().getLong("dealer.prices." + engine, PRICES.getOrDefault(engine, 5000L));
    }

    private long cheapest() {
        long min = Long.MAX_VALUE;
        for (String e : plugin.catalog.engines.keySet()) min = Math.min(min, price(e));
        return min == Long.MAX_VALUE ? 0 : min;
    }

    private int carsOwned(Player p) {
        int n = 0;
        for (Car c : plugin.cars.ownedBy(p)) if (!c.work) n++;
        return n;
    }

    private void dealer(Player p) {
        Screen s = screen("Car dealer   " + Money.fmt(plugin.money.cash(p)));
        List<String> engines = new ArrayList<>(plugin.catalog.engines.keySet());
        engines.sort((x, y) -> Long.compare(price(x), price(y)));
        int slot = 10;
        String[] feel = {"Light and thrifty", "A good all-rounder", "Strong pull, easy to drive", "Quick and sharp", "Big power, big noise"};
        int i = 0;
        for (String e : engines) {
            Catalog.Engine en = plugin.catalog.engines.get(e);
            long cost = price(e);
            boolean afford = plugin.money.cash(p) >= cost;
            set(s, slot, icon(afford ? Material.MINECART : Material.GRAY_DYE, "Saloon, " + en.name, afford ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                    feel[Math.min(i++, feel.length - 1)], "Top speed " + Math.round(en.top * 100) + "%, pull " + Math.round(en.pull * 100) + "%",
                    "Price: " + Money.fmt(cost), afford ? "Click to pick a colour." : "You need " + Money.fmt(cost - plugin.money.cash(p)) + " more."),
                    () -> colours(p, e));
            slot += slot == 12 ? 2 : 1;
            if (slot > 16) break;
        }
        int max = plugin.getConfig().getInt("dealer.max-cars", 3);
        set(s, 22, icon(Material.OAK_SIGN, "How it works", NamedTextColor.WHITE, "Your new car is parked at the kerb", "next to you. You can own " + max + " cars.",
                "You own " + carsOwned(p) + ". Bring one to you: phone, My car.", "Driving needs a car licence (B)."), null);
        set(s, 26, icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> open(p));
        p.openInventory(s.inv);
    }

    private static final Map<String, Material> WOOL = Map.of("black", Material.BLACK_CONCRETE, "blue", Material.BLUE_CONCRETE,
            "green", Material.GREEN_CONCRETE, "red", Material.RED_CONCRETE, "silver", Material.LIGHT_GRAY_CONCRETE,
            "white", Material.WHITE_CONCRETE, "yellow", Material.YELLOW_CONCRETE);

    private void colours(Player p, String engine) {
        Screen s = screen("Pick a colour");
        int slot = 10;
        for (String c : plugin.catalog.colours) {
            if (slot > 16) break;
            String name = Character.toUpperCase(c.charAt(0)) + c.substring(1);
            set(s, slot++, icon(WOOL.getOrDefault(c, Material.WHITE_CONCRETE), name, NamedTextColor.WHITE,
                    "Buy the " + plugin.catalog.engines.get(engine).name + " in " + c, "for " + Money.fmt(price(engine)) + "."), () -> buy(p, engine, c));
        }
        set(s, 26, icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> dealer(p));
        p.openInventory(s.inv);
    }

    private void buy(Player p, String engine, String colour) {
        p.closeInventory();
        if (!inCity(p)) {
            plugin.deny(p, "The car dealer delivers in Realm City.");
            return;
        }
        int max = plugin.getConfig().getInt("dealer.max-cars", 3);
        if (carsOwned(p) >= max) {
            plugin.deny(p, "You already own " + max + " cars, the most you can have.");
            return;
        }
        long cost = price(engine);
        if (!plugin.money.take(p, cost)) {
            plugin.deny(p, "That car costs " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        var at = plugin.jobs.kerbNear(p.getLocation());
        Car c = plugin.cars.add(p.getUniqueId().toString(), colour, at, false);
        c.engine = engine;
        plugin.cars.moveTo(c, at);
        if (!c.spawned()) c.spawn(plugin);
        p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.2f);
        plugin.tell(p, "You bought a " + colour + " saloon with the " + plugin.catalog.engine(engine).name + " for " + Money.fmt(cost)
                + "! It's parked at the kerb next to you. Punch a door to lock or unlock it." + (plugin.licences.has(p, "B") ? ""
                : " You'll need a car licence (B) to drive it: phone, Licences."));
        plugin.getLogger().info(p.getName() + " bought a car (" + engine + ", " + colour + ") for " + cost);
    }

    private String range(String job, int base, double per, int lo, int hi) {
        var cfg = plugin.getConfig();
        double b = cfg.getDouble("jobs." + job + ".base", base), k = cfg.getDouble("jobs." + job + ".per-block", per);
        return Money.fmt(Math.round(b + lo * k)) + "–" + Money.fmt(Math.round(b + hi * k));
    }

    /** Cars don't come to you: you walk to them (the GPS shows the way). An impounded one: pay the fine first. */
    private void callCar(Player p, Car c) {
        if (!inCity(p) || !c.world.equals(p.getWorld().getName())) {
            plugin.deny(p, "Your car is in the city.");
            return;
        }
        if (c.impoundFine < 0) {
            plugin.deny(p, "Your car was stolen. The police are looking for it: it'll be at the impound lot soon.");
            return;
        }
        if (c.impoundFine > 0) {
            long fine = c.impoundFine;
            if (!plugin.money.take(p, fine)) {
                plugin.deny(p, "Your car is impounded. The fine is " + Money.fmt(fine) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
                return;
            }
            c.impoundFine = 0;
            plugin.cars.save();
            plugin.tell(p, "Fine paid (" + Money.fmt(fine) + "). Your car is free to go: pick it up at the impound lot.");
        }
        int dist = (int) Math.hypot(c.x - p.getX(), c.z - p.getZ());
        if (plugin.jobs.of(p) == null) {
            plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Your car", c.x, c.y, c.z));
            plugin.tell(p, "Your car is " + dist + " blocks away. Follow the GPS arrow at the top to walk to it.");
        } else plugin.tell(p, "Your car is " + dist + " blocks away, at " + (int) c.x + " " + (int) c.z + ".");
    }

    // ---------------------------------------------------------------------------------------------- gun dealer

    private long gunPrice(String id) {
        return plugin.getConfig().getLong("guns.price." + id, id.equals("carbine") ? 3000 : 800);
    }

    private void gunDealer(Player p) {
        Screen s = screen("Gun dealer");
        boolean licence = plugin.licences.has(p, "GUN");
        set(s, 4, icon(Material.OAK_SIGN, "The law", NamedTextColor.WHITE, "You need a gun licence to buy.",
                "Guns may only be carried at home,", "at a shooting range or here.", "Anywhere else: arrest, and the gun is taken."), null);
        int slot = 11;
        for (String id : List.of("pistol", "carbine")) {
            Guns.Def d = Guns.DEFS.get(id);
            set(s, slot, icon(d.material(), d.name(), licence ? NamedTextColor.GOLD : NamedTextColor.GRAY, "Price: " + Money.fmt(gunPrice(id)),
                    licence ? "Click to buy (at the gun dealer)." : "Needs a gun licence (phone, Licences)."), () -> buyGun(p, id));
            set(s, slot + 9, icon(Material.IRON_NUGGET, d.name() + " magazine", licence ? NamedTextColor.GOLD : NamedTextColor.GRAY,
                    d.capacity() + " rounds: " + Money.fmt(magPrice(id)), "Reloading uses one up."), () -> buyMag(p, id));
            slot += 4;
        }
        set(s, 26, icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> open(p));
        p.openInventory(s.inv);
    }

    private long magPrice(String id) {
        return plugin.getConfig().getLong("guns.magazine-price." + id, id.equals("carbine") ? 90 : 40);
    }

    private void buyMag(Player p, String id) {
        p.closeInventory();
        Location shop = plugin.services.get("guns");
        if (!plugin.licences.has(p, "GUN") || shop == null || shop.getWorld() != p.getWorld() || shop.distance(p.getLocation()) > 12) {
            plugin.deny(p, "Magazines are sold in person at the gun dealer, to gun licence holders.");
            return;
        }
        if (!plugin.money.take(p, magPrice(id))) {
            plugin.deny(p, "That costs " + Money.fmt(magPrice(id)) + ".");
            return;
        }
        p.getInventory().addItem(plugin.guns.magazine(id));
        plugin.tell(p, "Bought a magazine for " + Money.fmt(magPrice(id)) + ".");
    }

    private void buyGun(Player p, String id) {
        p.closeInventory();
        if (!plugin.licences.has(p, "GUN")) {
            plugin.deny(p, "You need a gun licence first: phone, Licences.");
            return;
        }
        Location shop = plugin.services.get("guns");
        if (shop == null) {
            plugin.deny(p, "There's no gun dealer in the city yet.");
            return;
        }
        if (shop.getWorld() != p.getWorld() || shop.distance(p.getLocation()) > 12) {
            if (plugin.jobs.of(p) == null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Gun dealer", shop.getX(), shop.getY(), shop.getZ()));
            plugin.deny(p, "You buy guns in person at the gun dealer. The GPS shows the way.");
            return;
        }
        long cost = gunPrice(id);
        if (!plugin.money.take(p, cost)) {
            plugin.deny(p, "That costs " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        p.getInventory().addItem(plugin.guns.item(id));
        plugin.tell(p, "Bought a " + Guns.DEFS.get(id).name() + " for " + Money.fmt(cost) + ". Keep it here, at a range or at home: police who find it anywhere else will arrest you.");
    }

    /** Places in the city by name: the plaza and the middle of each district. */
    Map<String, double[]> places(Player p) {
        Map<String, double[]> out = new LinkedHashMap<>();
        var spawn = plugin.city.spawn();
        if (spawn != null) out.put("City Plaza", new double[]{spawn.getX(), spawn.getY(), spawn.getZ()});
        CityPlan.Plan plan = plugin.city.live;
        Map<String, double[]> sums = new LinkedHashMap<>();
        if (plan != null && plan.lots != null) for (CityPlan.Lot l : plan.lots) {
            if (l.district == null) continue;
            double[] v = sums.computeIfAbsent(l.district, k -> new double[3]);
            v[0] += l.x + l.sx / 2.0;
            v[1] += l.z + l.sz / 2.0;
            v[2]++;
        }
        double y = plugin.city.built != null ? plugin.city.built.roadY + 1 : p.getY();
        for (var e : sums.entrySet()) out.put(e.getKey(), new double[]{e.getValue()[0] / e.getValue()[2], y, e.getValue()[1] / e.getValue()[2]});
        for (var e : Services.NAMES.entrySet()) {
            var l = plugin.services.get(e.getKey());
            if (l != null && l.getWorld() == p.getWorld()) out.put(e.getValue(), new double[]{l.getX(), l.getY(), l.getZ()});
        }
        return out;
    }

    private static final Material[] PLACE_ICONS = {Material.LODESTONE, Material.RED_CONCRETE, Material.BLUE_CONCRETE, Material.YELLOW_CONCRETE,
            Material.PINK_CONCRETE, Material.LIME_CONCRETE, Material.PURPLE_CONCRETE, Material.BROWN_CONCRETE, Material.WHITE_CONCRETE};

    /** A screen of places; picking one calls `chosen` with its name and spot. Also the player's GPS target and car. */
    void choosePlace(Player p, String title, java.util.function.BiConsumer<String, double[]> chosen, Runnable back) {
        var destinations = places(p);
        Screen s = screen(title, destinations.size() > 14 ? 4 : 3);
        int slot = 10, i = 0;
        for (var e : destinations.entrySet()) {
            if (slot % 9 == 8) slot += 2;
            if (slot >= s.inv.getSize()) break;
            String name = e.getKey();
            double[] at = e.getValue();
            set(s, slot++, icon(PLACE_ICONS[i++ % PLACE_ICONS.length], name, NamedTextColor.WHITE, i == 1 && name.equals("City Plaza")
                    ? "Spawn, the fountain" : "The middle of " + name), () -> chosen.accept(name, at));
        }
        CityPlan.Target t = plugin.city.gps.get(p.getUniqueId());
        if (t != null && !t.label().startsWith("Taxi") && !t.label().startsWith("Your taxi"))
            set(s, 3, icon(Material.COMPASS, "Where my GPS points", NamedTextColor.AQUA, t.label()), () -> chosen.accept(t.label(), new double[]{t.x(), t.y(), t.z()}));
        for (Car c : plugin.cars.ownedBy(p)) if (!c.work && c.world.equals(p.getWorld().getName())) {
            set(s, 5, icon(Material.MINECART, "My car", NamedTextColor.WHITE, "Where your " + c.colour + " car is parked"),
                    () -> chosen.accept("your car", new double[]{c.x, c.y, c.z}));
            break;
        }
        if (back != null) set(s, s.inv.getSize() - 1, icon(Material.ARROW, "Back", NamedTextColor.WHITE), back);
        p.openInventory(s.inv);
    }

    private void gps(Player p) {
        choosePlace(p, "GPS", (name, at) -> point(p, name, at[0], at[1], at[2]), () -> open(p));
        Screen s = p.getOpenInventory().getTopInventory().getHolder(false) instanceof Screen sc ? sc : null;
        if (s != null) set(s, 4, icon(Material.BARRIER, "Clear GPS", NamedTextColor.RED, "Point back at the plaza"), () -> {
            plugin.city.gps.remove(p.getUniqueId());
            p.closeInventory();
        });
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
                if (shift == null) plugin.tell(p, "No job right now. /job delivery, courier, taxi, ride, paramedic, firefighter or police starts a shift (or use your phone).");
                else plugin.tell(p, shift.kind.title + ": " + shift.done + " done, " + Money.fmt(shift.earned) + " earned this shift. /job quit ends it.");
            }
            default -> {
                Jobs.Kind k = Jobs.Kind.of(sub);
                if (k == null) plugin.deny(p, "Jobs: delivery, courier, taxi, ride, paramedic, firefighter, police. /job quit ends a shift.");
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
                case "take" -> plugin.money.take(t, Math.min(n, plugin.money.cash(t)));
                default -> plugin.money.set(t, n);
            }
            plugin.tell(s, t.getName() + " now has " + Money.fmt(plugin.money.cash(t)) + ".");
            return;
        }
        if (a.length >= 1 && a[0].equalsIgnoreCase("top")) {
            List<Money.Account> all = new ArrayList<>(plugin.money.accounts.values());
            all.sort((x, y) -> Long.compare(y.cash, x.cash));
            StringBuilder sb = new StringBuilder("Top balances (excluding notes): ");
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
        plugin.tell(p, "You have " + Money.fmt(plugin.money.cash(p)) + " (" + Money.fmt(acc.earned) + " earned from " + acc.jobs + " jobs). Earn more: /job");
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
        if (!plugin.money.of(p).bank || !plugin.money.of(t).bank) {
            plugin.deny(p, "Both players need a bank account for /pay. Open one at the bank with your phone.");
            return;
        }
        if (n > Long.MAX_VALUE - plugin.money.cash(t)) {
            plugin.deny(p, "That transfer is too large.");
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
            case "job" -> { if (a.length == 1) opts.addAll(List.of("delivery", "courier", "taxi", "ride", "paramedic", "firefighter", "police", "quit", "info")); }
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
