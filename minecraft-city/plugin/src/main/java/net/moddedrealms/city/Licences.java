package net.moddedrealms.city;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Driving licences and the driving school. You need a car licence (B) to sit in a driver's seat (passenger seats
 * are free), and a taxi licence on top of it for the taxi job. A licence costs a lot and takes a test:
 *
 * - Theory: three questions about the rules of the road (two right to pass), in the phone.
 * - Practical (car licence): a school car at the kerb and a route of checkpoints on the bar at the top. You start
 *   with 10 points: a crash costs 2, speeding (10 km/h over the limit for 2 s) costs 1, driving on the wrong side of
 *   the road for 3 s costs 1. Below 5 points, or too long to the next checkpoint, and the test is over. Stop after
 *   the last checkpoint to pass.
 *
 * The price pays for one go at both tests; a retest costs less. Motorbike (A) and bus and truck (C) licences open
 * with those vehicles. Admins are exempt (licences.admins-exempt) and can hand licences out: /licence give.
 */
final class Licences implements Listener, TabExecutor {

    record Kind(String id, String name, String what, boolean open) {}

    static final List<Kind> KINDS = List.of(
            new Kind("B", "Car licence (B)", "Drive cars, vans and taxis", true),
            new Kind("TAXI", "Taxi licence", "Work as a taxi driver (needs B)", true),
            new Kind("GUN", "Gun licence", "Buy a gun at the gun dealer. Carry it only at home or a range", true),
            new Kind("A", "Motorbike licence (A)", "Ride motorbikes: coming with the motorbikes", false),
            new Kind("C", "Bus and truck licence (C)", "Drive buses and trucks: coming with the buses", false));

    /** A question, its right answer first (shown shuffled). */
    record Question(String text, String... answers) {}

    private static final List<Question> ROAD = List.of(
            new Question("Which side of the road do you drive on in Realm City?", "The right-hand side", "The left-hand side", "Down the middle"),
            new Question("You come to a roundabout. Who goes first?", "Cars already going round it", "You: you got there first", "Whoever honks the loudest"),
            new Question("Someone is waiting at a zebra crossing. What do you do?", "Stop and let them cross", "Honk so they wait", "Drive round them"),
            new Question("The junction ahead is full of cars. What do you do?", "Wait before it until there is room", "Drive in and wait in the middle", "Go round on the pavement"),
            new Question("When can you drive round a parked car?", "When nothing is coming the other way", "Any time, just go fast", "Right in a junction"),
            new Question("What is the speed limit on an ordinary city street?", "%SPEED% km/h", "100 km/h", "There isn't one"),
            new Question("What should you do before pulling away from the kerb?", "Check nothing is coming", "Rev the engine loudly", "Close your eyes"),
            new Question("There's an animal standing in the road. You...", "Slow down and wait for it to move", "Speed up", "Drive over it"));
    private static final List<Question> TAXI = List.of(
            new Question("Where do you pick a passenger up?", "At the kerb right next to them", "In the middle of a junction", "Up on the pavement"),
            new Question("How do you earn a good tip?", "A quick ride with no crashes", "Drive as fast as you can", "Honk the whole way"),
            new Question("Your passenger wants to get out. What first?", "Stop safely at the kerb", "Slow down a bit", "Open the door while moving"),
            new Question("Which licence do you need before a taxi licence?", "The car licence (B)", "None at all", "The motorbike licence (A)"),
            new Question("A passenger waits too long for you. What happens?", "They give up and walk off", "They wait forever", "They drive themselves"));

    private static final List<Question> GUN = List.of(
            new Question("Where may you carry your gun?", "Only at home or at a shooting range", "Anywhere in the city", "Anywhere, if it's in your pocket"),
            new Question("The police see your gun out in the street. What happens?", "You're arrested and the gun is taken", "Nothing: you have a licence", "They give you a medal"),
            new Question("How do you carry a gun to the range?", "You don't: you buy and leave it there or at home", "In your hand, ready", "Pointed at people"),
            new Question("An officer stops you and asks to search you. You...", "Stand still and let them", "Run away", "Pull out your gun"),
            new Question("What does a gun licence let you do?", "Buy a gun at the gun dealer", "Shoot anyone you like", "Skip the police"));

    private static final class Theory {
        final String kind;
        final List<Question> questions;
        int index, right;

        Theory(String kind, List<Question> q) {
            this.kind = kind;
            this.questions = q;
        }
    }

    static final class Test {
        final UUID player;
        Car car;
        final List<double[]> checkpoints = new ArrayList<>();
        int index, points = 10;
        int started, checkpointAt, lastCrash = -999, speeding, wrongSide, away;
        boolean entered, finishing;
        int finishAt;

        Test(UUID player) {
            this.player = player;
        }
    }

    private final CityPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Theory> theory = new HashMap<>();
    final Map<UUID, Test> tests = new HashMap<>();

    Licences(CityPlugin plugin) {
        this.plugin = plugin;
    }

    private long price(String kind) {
        return plugin.getConfig().getLong("licences." + kind.toLowerCase() + ".price", switch (kind) {
            case "B" -> 1000;
            case "TAXI" -> 1500;
            case "GUN" -> 2500;
            case "A" -> 800;
            default -> 3000;
        });
    }

    private long retest() {
        return plugin.getConfig().getLong("licences.retest", 150);
    }

    static Kind kind(String id) {
        for (Kind k : KINDS) if (k.id.equalsIgnoreCase(id)) return k;
        return null;
    }

    boolean exempt(Player p) {
        return !plugin.getConfig().getBoolean("licences.required", true)
                || (p.hasPermission("realmcity.admin") && plugin.getConfig().getBoolean("licences.admins-exempt", true));
    }

    boolean has(Player p, String kind) {
        return exempt(p) || plugin.money.has(p, kind);
    }

    /** Why this player can't take the driver's seat of this car, or null if they can. */
    String cantDrive(Player p, Car c) {
        if (has(p, "B") || "scooter".equals(c.lay(plugin.catalog).kind)) return null; // e-scooters need no licence
        Test t = tests.get(p.getUniqueId());
        if (t != null && t.car == c) return null;
        if (!c.work && plugin.getConfig().getBoolean("licences.unlicensed-driving", true)) {
            p.sendActionBar(net.kyori.adventure.text.Component.text("No licence: if the police see you, your car goes to the impound", net.kyori.adventure.text.format.NamedTextColor.RED));
            return null;
        }
        return "You need a car licence (B) to drive. Get one at the driving school: phone, Licences. You can still ride as a passenger.";
    }

    // ---------------------------------------------------------------------------------------------- the phone screen

    void open(Player p) {
        Phone.Screen s = plugin.phone.screen("Licences");
        int slot = 10;
        for (Kind k : KINDS) {
            boolean have = plugin.money.has(p, k.id);
            boolean tried = plugin.money.has(p, "tried:" + k.id), paid = plugin.money.has(p, "paid:" + k.id);
            boolean theoryDone = plugin.money.has(p, "theory:" + k.id);
            List<String> lore = new ArrayList<>(List.of(k.what));
            Runnable act = null;
            Material m;
            NamedTextColor col;
            if (have) {
                m = Material.LIME_DYE;
                col = NamedTextColor.GREEN;
                lore.add("You have this licence.");
            } else if (!k.open) {
                m = Material.GRAY_DYE;
                col = NamedTextColor.GRAY;
                lore.add("Price when it opens: " + Money.fmt(price(k.id)));
            } else {
                m = Material.PAPER;
                col = NamedTextColor.GOLD;
                lore.add(paid ? "Paid: click to " + (theoryDone && k.id.equals("B") ? "take the driving test" : "take the theory test")
                        : "Price: " + Money.fmt(tried ? retest() : price(k.id)) + (tried ? " (retest)" : ", both tests included"));
                if (k.id.equals("B")) lore.add("Theory test, then a driving test round the city.");
                else lore.add("Theory test about passengers and fares.");
                if (theoryDone && !paid) lore.add("You passed the theory: just the driving test left.");
                act = () -> begin(p, k.id);
            }
            plugin.phone.set(s, slot++, Phone.icon(m, k.name, col, lore.toArray(new String[0])), act);
            slot++;
        }
        plugin.phone.set(s, 26, Phone.icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> plugin.phone.open(p));
        p.openInventory(s.inv);
    }

    /** Pays (if not yet paid) and starts the next test for a licence. */
    void begin(Player p, String kind) {
        p.closeInventory();
        if (plugin.money.has(p, kind)) {
            plugin.tell(p, "You already have that licence.");
            return;
        }
        if (kind.equals("TAXI") && !plugin.money.has(p, "B")) {
            plugin.deny(p, "Get your car licence (B) first: you can't drive a taxi without it.");
            return;
        }
        if (tests.containsKey(p.getUniqueId())) {
            plugin.deny(p, "You're in the middle of a driving test.");
            return;
        }
        if (!plugin.money.has(p, "paid:" + kind)) {
            long cost = plugin.money.has(p, "tried:" + kind) ? retest() : price(kind);
            if (!plugin.money.take(p, cost)) {
                plugin.deny(p, "That costs " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ". Jobs pay: phone, or /job.");
                return;
            }
            plugin.money.grant(p, "paid:" + kind);
            plugin.money.grant(p, "tried:" + kind);
            plugin.tell(p, "Paid " + Money.fmt(cost) + (kind.equals("GUN") ? " for the gun licence" : " to the driving school") + ". You have " + Money.fmt(plugin.money.cash(p)) + ".");
        }
        if (kind.equals("B") && plugin.money.has(p, "theory:B")) startDriving(p);
        else startTheory(p, kind);
    }

    // ---------------------------------------------------------------------------------------------- theory

    private void startTheory(Player p, String kind) {
        List<Question> pool = new ArrayList<>(kind.equals("TAXI") ? TAXI : kind.equals("GUN") ? GUN : ROAD);
        Collections.shuffle(pool, random);
        Theory t = new Theory(kind, pool.subList(0, 3));
        theory.put(p.getUniqueId(), t);
        plugin.tell(p, "Theory test: three questions. Get two right to pass.");
        ask(p, t);
    }

    private void ask(Player p, Theory t) {
        Question q = t.questions.get(t.index);
        Phone.Screen s = plugin.phone.screen("Theory test " + (t.index + 1) + " of " + t.questions.size());
        String speed = String.valueOf(Math.round(plugin.getConfig().getDouble("traffic.speed", 0.5) * 72));
        List<String> lines = wrap(q.text().replace("%SPEED%", speed), 32);
        plugin.phone.set(s, 4, Phone.icon(Material.BOOK, lines.getFirst(), NamedTextColor.WHITE, lines.subList(1, lines.size()).toArray(new String[0])), null);
        List<Integer> order = new ArrayList<>(List.of(0, 1, 2));
        Collections.shuffle(order, random);
        int[] slots = {11, 13, 15};
        Material[] mats = {Material.LIGHT_BLUE_CONCRETE, Material.ORANGE_CONCRETE, Material.MAGENTA_CONCRETE};
        for (int i = 0; i < 3; i++) {
            int a = order.get(i);
            String text = q.answers()[a].replace("%SPEED%", speed);
            plugin.phone.set(s, slots[i], Phone.icon(mats[i], text, NamedTextColor.YELLOW, "Click to answer"), () -> answer(p, t, a == 0));
        }
        p.openInventory(s.inv);
    }

    private void answer(Player p, Theory t, boolean right) {
        if (theory.get(p.getUniqueId()) != t) return;
        Question q = t.questions.get(t.index);
        String speed = String.valueOf(Math.round(plugin.getConfig().getDouble("traffic.speed", 0.5) * 72));
        if (right) {
            t.right++;
            p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.6f, 1.6f);
        } else {
            p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.6f, 0.8f);
            plugin.tell(p, "Not quite: the answer is \"" + q.answers()[0].replace("%SPEED%", speed) + "\".");
        }
        t.index++;
        if (t.index < t.questions.size()) {
            ask(p, t);
            return;
        }
        theory.remove(p.getUniqueId());
        p.closeInventory();
        if (t.right >= 2) {
            p.playSound(p, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.6f, 1.2f);
            if (t.kind.equals("B")) {
                plugin.money.grant(p, "theory:B");
                plugin.tell(p, "Theory passed (" + t.right + " of 3)! Now the driving test.");
                startDriving(p);
            } else pass(p, t.kind);
        } else {
            plugin.money.revoke(p, "paid:" + t.kind);
            plugin.tell(p, "Theory failed (" + t.right + " of 3 right). Try again from the phone: a retest is " + Money.fmt(retest()) + ".");
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        Theory t = theory.get(e.getPlayer().getUniqueId());
        if (t == null) return;
        // closing the screen leaves the test; it is still paid for, so they can start again
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!(e.getPlayer() instanceof Player p) || theory.get(p.getUniqueId()) != t) return;
            if (p.getOpenInventory().getTopInventory().getHolder(false) instanceof Phone.Screen) return; // the next question
            theory.remove(p.getUniqueId());
            plugin.tell(p, "You left the theory test. It's still paid for: start it again from the phone (Licences).");
        }, 2);
    }

    private static List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + w.length() > width) {
                out.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(w);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    // ---------------------------------------------------------------------------------------------- the driving test

    private void startDriving(Player p) {
        World w = plugin.city.world();
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (w == null || p.getWorld() != w || g == null) {
            plugin.deny(p, "The driving test is in Realm City: /city spawn, then try again from the phone.");
            return;
        }
        if (plugin.jobs.of(p) != null) plugin.jobs.end(p, plugin.jobs.of(p), false);
        Location at = plugin.jobs.kerbNear(p.getLocation());
        Roads.Lane start = g.kerbLane(at.getX(), at.getZ(), 30);
        if (start == null) {
            plugin.deny(p, "Stand near a road for the driving test, then try again from the phone.");
            return;
        }
        Test t = new Test(p.getUniqueId());
        // a route about 500 blocks long from the school car, a checkpoint every 60 or so
        Roads.Lane l = start;
        double sinceCp = 0, total = 0;
        for (int i = 0; i < 200 && total < plugin.getConfig().getDouble("licences.test-length", 500); i++) {
            List<Roads.Lane> options = new ArrayList<>(), any = new ArrayList<>();
            for (Roads.Lane n : g.from(l.to.id)) {
                if (n.to.id == l.from.id) continue;
                any.add(n);
                if (l.dx * n.dx + l.dz * n.dz >= -0.34) options.add(n);
            }
            if (options.isEmpty()) options = any;
            if (options.isEmpty()) break;
            l = options.get(random.nextInt(options.size()));
            total += l.length;
            sinceCp += l.length;
            if (sinceCp >= 60 && l.edge.ring == 0) {
                t.checkpoints.add(new double[]{l.bx, l.to.y, l.bz});
                sinceCp = 0;
            }
        }
        if (t.checkpoints.isEmpty() || sinceCp > 20) t.checkpoints.add(new double[]{l.bx, l.to.y, l.bz});
        Car c = plugin.cars.add(p.getUniqueId().toString(), "red", at, false);
        c.engine = plugin.catalog.engines.containsKey("i3") ? "i3" : null;
        c.work = true;
        plugin.cars.moveTo(c, at);
        if (!c.spawned()) c.spawn(plugin);
        t.car = c;
        t.started = t.checkpointAt = plugin.ticks();
        tests.put(p.getUniqueId(), t);
        guide(p, t);
        plugin.getLogger().info("Driving test for " + p.getName() + ": school car " + c.id + " at " + (int) c.x + " " + (int) c.z + ", "
                + t.checkpoints.size() + " checkpoints, " + Math.round(total) + " m");
        plugin.tell(p, "Driving test: the red school car is at the kerb nearby. Get in the driver's seat and follow the bar at the top through "
                + t.checkpoints.size() + " checkpoints, then stop. You have 10 points: crashes, speeding and driving on the wrong side cost points. Keep 5 to pass.");
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.PLAYERS, 0.7f, 1.4f);
    }

    private void guide(Player p, Test t) {
        double[] cp = t.checkpoints.get(Math.min(t.index, t.checkpoints.size() - 1));
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Driving test " + (t.index + 1) + "/" + t.checkpoints.size()
                + " · " + t.points + " points", cp[0], cp[1], cp[2]));
    }

    /** Every 10 ticks. */
    void tick() {
        int now = plugin.ticks();
        for (Test t : new ArrayList<>(tests.values())) {
            Player p = plugin.getServer().getPlayer(t.player);
            if (p == null || p.getWorld() != plugin.city.world()) {
                end(p, t, false, "you left the city");
                continue;
            }
            Car c = t.car;
            if (c == null || !plugin.cars.cars.containsKey(c.id)) {
                end(p, t, false, "the school car is gone");
                continue;
            }
            if (!c.spawned() && Math.hypot(c.x - p.getX(), c.z - p.getZ()) < 48) c.spawn(plugin);
            if (t.finishing) {
                if (now >= t.finishAt) end(p, t, true, null);
                continue;
            }
            boolean driving = plugin.jobs.driving(p) == c;
            if (!driving) {
                t.away += 10;
                if (!t.entered && t.away > 20 * 120) end(p, t, false, "you didn't get in the school car");
                else if (t.entered && t.away > 20 * 30) end(p, t, false, "you left the school car");
                continue;
            }
            if (!t.entered) {
                t.entered = true;
                t.checkpointAt = now;
            }
            t.away = 0;
            double v = Math.abs(c.speed);
            // a crash
            if (c.crashCooldown > 0 && now - t.lastCrash > 30) {
                t.lastCrash = now;
                fault(p, t, 2, "You hit something! (-2)");
            }
            Roads.Graph g = plugin.roads.graphIfAny(p.getWorld());
            Roads.Lane near = g == null ? null : nearestLane(g, c);
            if (near != null) {
                // speeding: 10 km/h over the limit for 2 s
                double limit = near.edge.speed > 0 ? near.edge.speed : plugin.getConfig().getDouble("traffic.speed", 0.5);
                if (t.speeding >= 0) {
                    if (v > limit + 0.14) t.speeding += 10;
                    else t.speeding = Math.max(0, t.speeding - 10);
                    if (t.speeding >= 40) {
                        t.speeding = -100;
                        fault(p, t, 1, "Too fast! The limit here is " + Math.round(limit * 72) + " km/h. (-1)");
                    }
                } else t.speeding += 10;
                // the wrong side of a two-way road (not in junctions, where the lines cross)
                if (t.wrongSide >= 0) {
                    if (v > 0.05 && wrongSide(g, near, c)) t.wrongSide += 10;
                    else t.wrongSide = Math.max(0, t.wrongSide - 10);
                    if (t.wrongSide >= 60) {
                        t.wrongSide = -100;
                        fault(p, t, 1, "Keep to the right-hand side of the road! (-1)");
                    }
                } else t.wrongSide += 10;
            }
            if (t.points < 5) {
                end(p, t, false, "too many mistakes");
                continue;
            }
            double[] cp = t.checkpoints.get(t.index);
            double seg = t.index == 0 ? 80 : Math.hypot(cp[0] - t.checkpoints.get(t.index - 1)[0], cp[2] - t.checkpoints.get(t.index - 1)[2]);
            if (now - t.checkpointAt > 20 * (30 + seg / 3)) {
                end(p, t, false, "you took too long to reach checkpoint " + (t.index + 1));
                continue;
            }
            if (Math.hypot(cp[0] - c.x, cp[2] - c.z) < 7) {
                if (t.index < t.checkpoints.size() - 1) {
                    t.index++;
                    t.checkpointAt = now;
                    p.playSound(p, Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.PLAYERS, 0.6f, 1.5f);
                    guide(p, t);
                } else if (v < 0.05) {
                    t.finishing = true;
                    t.finishAt = now + 30;
                    plugin.tell(p, "And stop. Well done: you finished the route with " + t.points + " points.");
                }
            }
        }
    }

    private void fault(Player p, Test t, int cost, String msg) {
        t.points -= cost;
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.8f, 0.7f);
        p.showTitle(Title.title(Component.empty(), Component.text(msg, NamedTextColor.RED),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1800), Duration.ofMillis(300))));
        guide(p, t);
    }

    private static Roads.Lane nearestLane(Roads.Graph g, Car c) {
        Roads.Lane best = null;
        double bd = 6;
        for (Roads.Lane l : g.lanes()) {
            double ex = l.to.x - l.from.x, ez = l.to.z - l.from.z, len2 = ex * ex + ez * ez;
            if (len2 < 0.01) continue;
            double tt = Math.max(0, Math.min(1, ((c.x - l.from.x) * ex + (c.z - l.from.z) * ez) / len2));
            double d = Math.hypot(c.x - l.from.x - ex * tt, c.z - l.from.z - ez * tt);
            if (d < bd) {
                bd = d;
                best = l;
            }
        }
        return best;
    }

    /** Left of the middle of a two-way road, going its way. */
    private static boolean wrongSide(Roads.Graph g, Roads.Lane l, Car c) {
        if (l.edge.oneway || l.edge.ring > 0) return false;
        for (Roads.Node n : new Roads.Node[]{l.from, l.to}) {
            if (g.degree(n.id) >= 3 && Math.hypot(c.x - n.x, c.z - n.z) < (n.box > 0 ? n.box : 7.5) + 3) return false;
        }
        double[] f = c.forward();
        double dx = l.dx, dz = l.dz;
        if (f[0] * dx + f[1] * dz < 0) {
            dx = -dx;
            dz = -dz;
        }
        double ox = c.x - l.from.x, oz = c.z - l.from.z;
        double right = ox * -dz + oz * dx; // + = right of the middle line
        return right < -0.4;
    }

    private void end(Player p, Test t, boolean passed, String why) {
        tests.remove(t.player);
        if (p != null) plugin.city.gps.remove(p.getUniqueId());
        Car c = t.car;
        if (c != null && plugin.cars.cars.containsKey(c.id)) {
            if (p != null && plugin.jobs.riding(p) == c) p.leaveVehicle();
            plugin.cars.remove(c);
        }
        if (p == null) {
            if (!passed) failQuietly(t.player);
            return;
        }
        if (passed) pass(p, "B");
        else {
            plugin.money.revoke(p, "paid:B");
            p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.PLAYERS, 0.8f, 0.6f);
            plugin.tell(p, "Driving test over: " + why + ". Your theory pass still counts: try the driving test again from the phone (retest "
                    + Money.fmt(retest()) + ").");
        }
    }

    private void failQuietly(UUID id) {
        var op = plugin.getServer().getOfflinePlayer(id);
        plugin.money.revoke(op, "paid:B");
    }

    private void pass(Player p, String kind) {
        plugin.money.grant(p, kind);
        plugin.money.revoke(p, "paid:" + kind);
        plugin.money.revoke(p, "theory:" + kind);
        Kind k = kind(kind);
        p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.1f);
        p.showTitle(Title.title(Component.text("Passed!", NamedTextColor.GREEN), Component.text(k == null ? kind : k.name, NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2500), Duration.ofMillis(500))));
        plugin.tell(p, "You've got your " + (k == null ? kind : k.name) + "!" + (kind.equals("B")
                ? " You can drive now: buy a car at the car dealer (phone) or take the delivery job in a van."
                : kind.equals("GUN") ? " Buy a gun at the gun dealer (phone, Gun dealer). Keep it at home or a range: carrying it anywhere else gets you arrested."
                : " Start a taxi shift from the phone."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        theory.remove(e.getPlayer().getUniqueId());
        Test t = tests.get(e.getPlayer().getUniqueId());
        if (t != null) end(e.getPlayer(), t, false, "you left");
    }

    void shutdown() {
        for (Test t : new ArrayList<>(tests.values())) end(plugin.getServer().getPlayer(t.player), t, false, "the server restarted");
    }

    /** Admins, for testing: the school car jumps to the next checkpoint. */
    private boolean skip(Player p) {
        Test t = tests.get(p.getUniqueId());
        if (t == null || t.car == null) return false;
        double[] cp = t.checkpoints.get(t.index);
        Car c = t.car;
        World w = p.getWorld();
        c.x = cp[0];
        c.z = cp[2];
        w.getChunkAt((int) Math.floor(c.x) >> 4, (int) Math.floor(c.z) >> 4);
        c.y = Car.groundAt(w, c.x, c.z, cp[1] + 1);
        c.speed = 0;
        c.place(plugin);
        t.checkpointAt = plugin.ticks();
        return true;
    }

    // ---------------------------------------------------------------------------------------------- /licence

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase();
        boolean admin = s.hasPermission("realmcity.admin");
        if (admin && (sub.equals("give") || sub.equals("take")) && a.length >= 3) {
            var t = plugin.money.byName(a[1]);
            Kind k = kind(a[2]);
            if (t == null || k == null) {
                plugin.deny(s, "/licence give|take <player> <B|TAXI|A|C>");
                return true;
            }
            if (sub.equals("give")) plugin.money.grant(t, k.id);
            else plugin.money.revoke(t, k.id);
            plugin.tell(s, t.getName() + (sub.equals("give") ? " now has the " : " no longer has the ") + k.name + ".");
            return true;
        }
        if (admin && sub.equals("skip") && s instanceof Player p) {
            if (!skip(p)) plugin.deny(p, "You're not on a driving test.");
            return true;
        }
        if (!(s instanceof Player p)) {
            plugin.deny(s, "/licence give|take <player> <type>");
            return true;
        }
        List<String> have = new ArrayList<>();
        for (Kind k : KINDS) if (plugin.money.has(p, k.id)) have.add(k.name);
        plugin.tell(p, (have.isEmpty() ? "You have no licences yet." : "Your licences: " + String.join(", ", have) + ".")
                + (exempt(p) ? " (As an admin you may drive without one.)" : "") + " The driving school is in your phone: Licences.");
        if (sub.isEmpty()) open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> opts = new ArrayList<>();
        if (s.hasPermission("realmcity.admin")) {
            if (a.length == 1) opts.addAll(List.of("give", "take", "skip"));
            else if (a.length == 2) for (Player p : plugin.getServer().getOnlinePlayers()) opts.add(p.getName());
            else if (a.length == 3) for (Kind k : KINDS) opts.add(k.id);
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        opts.removeIf(o -> !o.toLowerCase().startsWith(last));
        return opts;
    }
}
