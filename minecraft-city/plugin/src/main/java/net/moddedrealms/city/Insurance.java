package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Motor insurance (1.20). Cover is bought per car in the phone (Insurance) and runs for an in-game week (7 Minecraft
 * days, insurance.week-minutes); it renews by itself from the owner's money unless they switch that off. Third party
 * is the cheap, legal minimum: it pays nothing for your own car. Fully comprehensive pays a claim: the tow and the
 * repairs (at the impound lot or a petrol station) less the excess, and a car reported stolen that isn't found within
 * theft-payout-minutes is paid out at its dealer price (less the excess) and written off. The police ticket anyone
 * they see driving an uninsured car (a fine and licence points, like speeding). Every car gets its first week of third
 * party free, so nobody is ticketed on update day. The owner keeps a certificate per car (the insurance_card item).
 */
final class Insurance {

    static final String CARD = "insurance_card";
    static final String THIRD = "third", COMP = "comp";

    private final CityPlugin plugin;
    private final NamespacedKey kCarId;
    private final Map<String, Integer> seenAt = new HashMap<>(); // car id -> when the police last noticed it uninsured

    Insurance(CityPlugin plugin) {
        this.plugin = plugin;
        kCarId = new NamespacedKey(plugin, "insured_car");
    }

    private double cfg(String k, double d) {
        return plugin.getConfig().getDouble("insurance." + k, d);
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("insurance.enabled", true);
    }

    /** Cars that take insurance: a player's own car (not a job's car, a hired scooter, or an emergency car). */
    boolean needs(Car c) {
        return enabled() && !c.npc && c.owner != null && !c.work && !c.rental && c.service == null
                && !"scooter".equals(c.lay(plugin.catalog).kind);
    }

    long weekMillis() {
        return Math.round(cfg("week-minutes", 140) * 60_000);
    }

    boolean covered(Car c) {
        return c.cover != null && c.coverUntil > System.currentTimeMillis();
    }

    boolean comprehensive(Car c) {
        return covered(c) && COMP.equals(c.cover);
    }

    static String name(String cover) {
        return COMP.equals(cover) ? "Fully comprehensive" : "Third party";
    }

    /** A week's premium: a flat part plus a share of what the car cost at the dealer. */
    long premium(Car c, String cover) {
        long value = plugin.phone.value(c);
        return COMP.equals(cover) ? Math.round(cfg("comprehensive.base", 120) + value * cfg("comprehensive.per-value", 0.04))
                : Math.round(cfg("third-party.base", 60) + value * cfg("third-party.per-value", 0.01));
    }

    long excess() {
        return Math.round(cfg("excess", 200));
    }

    String status(Car c) {
        if (!needs(c)) return "";
        if (!covered(c)) return "Not insured";
        long mins = Math.max(1, (c.coverUntil - System.currentTimeMillis()) / 60_000);
        return name(c.cover) + " (" + (c.coverRenew ? "renews" : "ends") + " in " + (mins >= 60 ? mins / 60 + " h " + mins % 60 + " min" : mins + " min") + ")";
    }

    // ---------------------------------------------------------------------------------------------- buying

    /** Buys (or changes) cover for a week from now; a change of cover keeps nothing of the old week. */
    void buy(Player p, Car c, String cover) {
        if (!needs(c) || !p.getUniqueId().toString().equals(c.owner)) {
            plugin.deny(p, "That vehicle doesn't take insurance.");
            return;
        }
        long cost = premium(c, cover);
        if (!plugin.money.take(p, cost)) {
            plugin.deny(p, name(cover) + " for this car costs " + Money.fmt(cost) + " a week and you have " + Money.fmt(plugin.money.cash(p)) + ".");
            return;
        }
        boolean same = covered(c) && cover.equals(c.cover);
        c.coverUntil = (same ? c.coverUntil : System.currentTimeMillis()) + weekMillis();
        c.cover = cover;
        c.coverRenew = true;
        plugin.cars.markDirty();
        giveCard(p, c);
        plugin.tell(p, name(cover) + " cover for your " + what(c) + ": " + Money.fmt(cost) + (same ? ", one more week." : " for a week.")
                + " It renews by itself each week; switch that off in the phone (Insurance).");
        plugin.getLogger().info("Insurance: " + p.getName() + " bought " + cover + " for car " + c.id + " (" + cost + ")");
    }

    void setRenew(Player p, Car c, boolean on) {
        c.coverRenew = on;
        plugin.cars.markDirty();
        plugin.tell(p, on ? "Your " + what(c) + "'s cover renews by itself each week." : "Your " + what(c) + "'s cover ends when this week is up.");
    }

    /** The certificate: one per car, replacing an old one for the same car in their inventory. */
    void giveCard(Player p, Car c) {
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++)
            if (inv[i] != null && inv[i].hasItemMeta() && c.id.equals(inv[i].getPersistentDataContainer().get(kCarId, PersistentDataType.STRING)))
                p.getInventory().setItem(i, null);
        p.getInventory().addItem(card(c));
    }

    ItemStack card(Car c) {
        ItemStack it = Phone.icon(Material.PAPER, "Insurance certificate", NamedTextColor.AQUA,
                Character.toUpperCase(c.colour.charAt(0)) + c.colour.substring(1) + " " + c.lay(plugin.catalog).name.toLowerCase() + " (car " + c.id + ")",
                c.cover == null ? "No cover" : name(c.cover),
                COMP.equals(c.cover) ? "Pays tow, repairs and theft, less " + Money.fmt(excess()) : "The legal minimum: no claims",
                "Realm City Motor Insurance");
        it.editMeta(m -> {
            m.setItemModel(new NamespacedKey("realmcity", CARD));
            m.setMaxStackSize(1);
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, CARD);
            m.getPersistentDataContainer().set(kCarId, PersistentDataType.STRING, c.id);
        });
        return it;
    }

    // ---------------------------------------------------------------------------------------------- claims

    /** A bill for this car (tow and repairs): what the owner pays after any claim. Comprehensive pays all but the
     *  excess, plays the chime and tells them; otherwise the whole bill. */
    long claim(Car c, long bill, String what) {
        if (bill <= 0 || !comprehensive(c)) return bill;
        long pay = Math.min(bill, excess()), paid = bill - pay;
        if (paid <= 0) return bill;
        Player o = owner(c);
        if (o != null) {
            o.playSound(o.getLocation(), "realmcity:insurance.claim", SoundCategory.PLAYERS, 1f, 1f);
            plugin.tell(o, "Insurance claim approved: your insurer paid " + Money.fmt(paid) + " of the " + Money.fmt(bill) + " " + what
                    + ". You pay the " + Money.fmt(pay) + " excess.");
        }
        plugin.getLogger().info("Insurance claim: car " + c.id + " of " + c.owner + ", " + what + " " + bill + ", insurer paid " + paid);
        return pay;
    }

    /** /car report: the clock for a theft payout starts. */
    void reported(Car c) {
        c.reportedAt = System.currentTimeMillis();
        c.theftCovered = comprehensive(c); // (1.20.1) cover bought after the theft doesn't count, cover ending later doesn't lose it
        plugin.cars.markDirty();
    }

    // ---------------------------------------------------------------------------------------------- every 20 s

    void tick() {
        if (!enabled()) return;
        long now = System.currentTimeMillis();
        long payoutAfter = Math.round(cfg("theft-payout-minutes", 30) * 60_000);
        for (Car c : new ArrayList<>(plugin.cars.cars.values())) {
            if (!needs(c)) continue;
            if (c.coverUntil == 0) { // a car from before 1.20, or just bought: the first week of third party is on the house
                c.cover = THIRD;
                c.coverUntil = now + weekMillis();
                c.coverRenew = false;
                plugin.cars.markDirty();
                Player o = owner(c);
                if (o != null) plugin.tell(o, "Your " + what(c) + " has a free week of third party insurance. After that, driving it uninsured "
                        + "gets you a ticket: buy cover in the phone (Insurance).");
                continue;
            }
            // (1.20.1) the week's premium is only taken while the owner is online: offline, it waits for them (and the car
            // is uninsured meanwhile, which only matters if someone drives it)
            if (c.cover != null && c.coverUntil <= now && (!c.coverRenew || owner(c) != null)) renew(c, now);
            if (c.reported && c.theftCovered == null) { // a report made under 1.20.0
                c.theftCovered = comprehensive(c);
                plugin.cars.markDirty();
            }
            // stolen, reported, and still not found: a comprehensive policy pays out and the car is written off.
            // A claim already paid (money.json says so) but whose car came back after a crash is just finished off.
            if (c.reported && plugin.money.claimPaid(c.owner, c.id)) {
                plugin.cars.remove(c);
                plugin.getLogger().info("Insurance: car " + c.id + " was already paid out, removed it");
                continue;
            }
            if (c.reported && c.stolenBy != null && Boolean.TRUE.equals(c.theftCovered) && c.reportedAt > 0
                    && now - c.reportedAt > payoutAfter && !c.occupied()) payout(c);
        }
    }

    private void renew(Car c, long now) {
        OfflinePlayer o = plugin.getServer().getOfflinePlayer(UUID.fromString(c.owner));
        long cost = premium(c, c.cover);
        Player on = o.getPlayer();
        if (c.coverRenew && plugin.money.take(o, cost)) {
            c.coverUntil = now + weekMillis();
            if (on != null) plugin.tell(on, "Your " + what(c) + "'s insurance renewed: " + Money.fmt(cost) + " for another week.");
        } else {
            if (on != null) plugin.deny(on, "Your " + what(c) + "'s insurance has run out" + (c.coverRenew ? " (" + Money.fmt(cost) + " a week, and you didn't have it)" : "")
                    + ". Driving it uninsured gets you a ticket: phone, Insurance.");
            plugin.getLogger().info("Insurance lapsed: car " + c.id + " of " + c.owner);
            c.cover = null;
        }
        plugin.cars.markDirty();
    }

    private void payout(Car c) {
        long value = plugin.phone.value(c), paid = Math.max(0, value - excess());
        OfflinePlayer o = plugin.getServer().getOfflinePlayer(UUID.fromString(c.owner));
        // (1.20.1) safe to replay: the money and a note of the claim go into money.json in one save, then the car goes.
        // If that save fails nothing is paid and it's tried again later; if the server stops before cars.json is saved,
        // the car comes back but tick() sees the note and only removes it.
        if (!plugin.money.payClaim(o, c.id, paid)) {
            plugin.getLogger().warning("Insurance theft payout for car " + c.id + " held: couldn't save money.json");
            return;
        }
        plugin.cars.remove(c);
        plugin.cars.save();
        Player on = o.getPlayer();
        if (on != null) {
            on.playSound(on.getLocation(), "realmcity:insurance.claim", SoundCategory.PLAYERS, 1f, 1f);
            plugin.tell(on, "Your stolen " + what(c) + " wasn't found. Insurance claim approved: " + Money.fmt(paid) + " (its price, less the "
                    + Money.fmt(excess()) + " excess) is in your account. The car is written off.");
        }
        plugin.getLogger().info("Insurance theft payout: car " + c.id + " of " + c.owner + " written off, paid " + paid);
    }

    // ---------------------------------------------------------------------------------------------- the police

    /** Police.tick: driving an uninsured car where the police can see is a ticket. */
    void check(Player p) {
        if (!enabled() || !plugin.getConfig().getBoolean("insurance.required", true)) return;
        Car c = plugin.jobs.driving(p);
        if (c == null || !needs(c) || covered(c) || c.coverUntil == 0 || c.autopilot || c.stolenBy != null) return; // (0: the free week is due)
        int now = plugin.ticks();
        if (now - seenAt.getOrDefault(c.id, -99999) < 20 * cfg("ticket-every-seconds", 300)) return;
        if (plugin.police.stopping(p) || !plugin.police.policeNear(p.getLocation(), cfg("seen-distance", 24))) return;
        seenAt.put(c.id, now);
        plugin.police.minor(p, c, "driving without insurance", Math.round(plugin.getConfig().getDouble("police.fines.no-insurance", 300)),
                plugin.getConfig().getInt("police.points.no-insurance", 6), false);
    }

    // ---------------------------------------------------------------------------------------------- the phone

    void open(Player p) {
        List<Car> mine = new ArrayList<>();
        for (Car c : plugin.cars.ownedBy(p)) if (needs(c)) mine.add(c);
        Phone.Screen s = plugin.phone.screen("Insurance", 3);
        if (mine.isEmpty())
            plugin.phone.set(s, 13, Phone.icon(Material.PAPER, "Nothing to insure", NamedTextColor.GRAY, "Buy a car at the car dealer.",
                    "E-scooters need no insurance."), null);
        int slot = 10;
        for (Car c : mine) {
            if (slot > 16) break;
            ItemStack it = card(c);
            boolean ok = covered(c);
            it.editMeta(m -> {
                m.itemName(Component.text(Character.toUpperCase(c.colour.charAt(0)) + c.colour.substring(1) + " " + c.lay(plugin.catalog).name.toLowerCase(),
                        ok ? NamedTextColor.GREEN : NamedTextColor.RED));
                m.lore(List.of(Phone.plain(ok ? status(c) : "Not insured: the police will ticket you", ok ? NamedTextColor.GRAY : NamedTextColor.RED),
                        Phone.plain("Third party " + Money.fmt(premium(c, THIRD)) + ", fully comp " + Money.fmt(premium(c, COMP)) + " a week", NamedTextColor.GRAY),
                        Phone.plain("Click to choose cover.", NamedTextColor.GRAY)));
            });
            plugin.phone.set(s, slot++, it, () -> policy(p, c));
        }
        plugin.phone.set(s, 26, Phone.icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> plugin.phone.open(p));
        p.openInventory(s.inv);
    }

    private void policy(Player p, Car c) {
        Phone.Screen s = plugin.phone.screen("Insure your " + c.lay(plugin.catalog).name.toLowerCase(), 3);
        boolean third = covered(c) && THIRD.equals(c.cover), comp = comprehensive(c);
        plugin.phone.set(s, 11, Phone.icon(Material.PAPER, "Third party   " + Money.fmt(premium(c, THIRD)) + " a week", third ? NamedTextColor.GREEN : NamedTextColor.WHITE,
                "The legal minimum: no ticket.", "Pays nothing for your own car.", third ? "You have this. Click for another week." : "Click to buy a week."), () -> {
            p.closeInventory();
            buy(p, c, THIRD);
        });
        plugin.phone.set(s, 13, Phone.icon(Material.PAPER, "Fully comprehensive   " + Money.fmt(premium(c, COMP)) + " a week", comp ? NamedTextColor.GREEN : NamedTextColor.AQUA,
                "Pays the tow and repairs after a", "crash (you pay the first " + Money.fmt(excess()) + ").",
                "Stolen and not found in " + Math.round(cfg("theft-payout-minutes", 30)) + " min:", "pays its price, less " + Money.fmt(excess()) + ".",
                comp ? "You have this. Click for another week." : "Click to buy a week."), () -> {
            p.closeInventory();
            buy(p, c, COMP);
        });
        if (covered(c)) plugin.phone.set(s, 15, Phone.icon(c.coverRenew ? Material.LIME_DYE : Material.GRAY_DYE, c.coverRenew ? "Renews each week" : "Ends this week",
                c.coverRenew ? NamedTextColor.GREEN : NamedTextColor.GRAY, status(c), "Click to " + (c.coverRenew ? "stop it renewing." : "renew it each week.")), () -> {
            setRenew(p, c, !c.coverRenew);
            policy(p, c);
        });
        if (c.cover != null) plugin.phone.set(s, 16, Phone.icon(Material.PAPER, "New certificate", NamedTextColor.WHITE, "Lost the card? Click for a new one."), () -> {
            giveCard(p, c);
            policy(p, c);
        });
        plugin.phone.set(s, 26, Phone.icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> open(p));
        p.openInventory(s.inv);
    }

    // ---------------------------------------------------------------------------------------------- helpers

    private String what(Car c) {
        return c.lay(plugin.catalog).name.toLowerCase();
    }

    private Player owner(Car c) {
        try {
            return c.owner == null ? null : plugin.getServer().getPlayer(UUID.fromString(c.owner));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
