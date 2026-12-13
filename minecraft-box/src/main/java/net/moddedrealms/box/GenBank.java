package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * The Gen Bank. Admins build it (any building they like) and mark it with /genbank: the vault, the teller, how far
 * the bank reaches, and where guards come out. Players keep money there (safe from Battle Pit knockouts), earn 1%
 * an hour, and can send gen and machine income straight in.
 *
 * Heists: a player with a Vault Drill (Rank 8+) starts drilling at the vault. For 90 seconds they must stay inside
 * the bank and stay standing while bank guards come for them; anyone can fight anyone inside the bank during a heist.
 * Success takes 5% of the vault (at most 4x the robber's next rank cost), shared out of every depositor's money;
 * failure loses the drill and a 2% fine. One heist every 30 minutes.
 */
final class GenBank {

    private final BoxPlugin plugin;
    private final File file;
    final NamespacedKey drillKey;
    Location vault, teller;
    double radius = 12;
    final List<Location> guardSpots = new ArrayList<>();
    private Mannequin tellerNpc;
    private TextDisplay sign;
    long nextHeist;

    // the heist in progress
    UUID robber;
    long heistEnd, outsideSince;
    private BossBar bar;
    private final List<Mannequin> guards = new ArrayList<>();
    private final Set<UUID> warned = new HashSet<>();

    GenBank(BoxPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "bank.yml");
        drillKey = new NamespacedKey(plugin, "vaultdrill");
    }

    boolean open() {
        return vault != null;
    }

    void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        vault = loc(y.getString("vault"));
        teller = loc(y.getString("teller"));
        radius = y.getDouble("radius", 12);
        nextHeist = y.getLong("next-heist");
        guardSpots.clear();
        for (String s : y.getStringList("guards")) {
            Location l = loc(s);
            if (l != null) guardSpots.add(l);
        }
        place();
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("vault", str(vault));
        y.set("teller", str(teller));
        y.set("radius", radius);
        y.set("next-heist", nextHeist);
        List<String> g = new ArrayList<>();
        for (Location l : guardSpots) g.add(str(l));
        y.set("guards", g);
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Couldn't save bank.yml: " + e.getMessage());
        }
    }

    private Location loc(String s) {
        if (s == null || s.isBlank()) return null;
        String[] p = s.split(",");
        return new Location(plugin.world, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]), p.length > 3 ? Float.parseFloat(p[3]) : 0, 0);
    }

    private static String str(Location l) {
        return l == null ? null : String.format(java.util.Locale.ROOT, "%.1f,%.1f,%.1f,%.0f", l.getX(), l.getY(), l.getZ(), l.getYaw());
    }

    /** The teller NPC and the vault sign (they aren't saved, so they're made again on start). */
    private void place() {
        if (tellerNpc != null) tellerNpc.remove();
        if (sign != null) sign.remove();
        tellerNpc = null;
        sign = null;
        if (teller != null) {
            teller.getChunk().addPluginChunkTicket(plugin);
            for (org.bukkit.entity.Entity e : teller.getWorld().getNearbyEntities(teller, 2, 4, 2)) // the old name tag
                if ("label".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING))) e.remove();
            tellerNpc = plugin.spawn.npc(plugin.world, teller, "bank", "Bank Teller", NamedTextColor.GOLD, "makena", Material.GOLD_INGOT);
        }
        if (vault != null) {
            vault.getChunk().addPluginChunkTicket(plugin);
            sign = plugin.spawn.label(vault.clone().add(0, 2.6, 0), Component.empty(), 1.1f);
            refreshSign();
        }
    }

    double total() {
        double t = 0;
        for (Profile p : plugin.profiles.all()) t += p.bank;
        return t;
    }

    void refreshSign() {
        if (sign == null || !sign.isValid()) return;
        long wait = Math.max(0, (nextHeist - System.currentTimeMillis()) / 1000);
        Component c = Component.text("GEN BANK VAULT", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline()
                .append(Component.text(Econ.money(total()) + " inside", NamedTextColor.GREEN)).appendNewline();
        if (robber != null) c = c.append(Component.text("BEING ROBBED!", NamedTextColor.RED, TextDecoration.BOLD));
        else if (wait > 0) c = c.append(Component.text("Safe for " + wait / 60 + ":" + String.format("%02d", wait % 60), NamedTextColor.GRAY));
        else c = c.append(Component.text("Rank 8+ with a Vault Drill can rob it", NamedTextColor.GRAY));
        sign.text(c);
    }

    /** Money from gens/machines: into the bank when the owner turned that on. */
    void income(Profile p, double v) {
        v *= plugin.events.gens(p);
        if (p.autoBank && open()) p.bank += v;
        else p.add(v);
    }

    boolean inBank(Location l) {
        return vault != null && l.getWorld() == vault.getWorld() && l.distanceSquared(vault) <= radius * radius;
    }

    /** During a heist, everyone inside the bank can fight. */
    boolean heistFight(Location a, Location b) {
        return robber != null && inBank(a) && inBank(b);
    }

    ItemStack drill() {
        ItemStack it = new ItemStack(Material.SHEARS);
        it.editMeta(m -> {
            m.displayName(Component.text("Vault Drill", NamedTextColor.RED, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text("Right-click the Gen Bank vault to start a heist", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Stay inside for 90 seconds. Guards will come.", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(drillKey, PersistentDataType.BYTE, (byte) 1);
            m.setEnchantmentGlintOverride(true);
        });
        return it;
    }

    boolean isDrill(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(drillKey);
    }

    double drillCost(Profile p) {
        return Math.max(5000, plugin.econ.rankCost(Math.min(plugin.econ.maxRank, p.rank + 1)) * 0.5);
    }

    // ---------------------------------------------------------------- the teller

    void teller(Player pl) {
        if (!open()) {
            pl.sendMessage(Component.text("The Gen Bank isn't open yet - the admins are still building it.", NamedTextColor.GRAY));
            return;
        }
        Profile p = plugin.profiles.get(pl);
        Menus.Menu m = new Menus.Menu();
        m.inv = Bukkit.createInventory(m, 27, Component.text("Gen Bank - " + Econ.money(p.bank)));
        ItemStack pane = Menus.item(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of());
        for (int i = 0; i < 27; i++) m.inv.setItem(i, pane);
        double[] parts = {0.25, 0.5, 1.0};
        for (int i = 0; i < 3; i++) {
            double f = parts[i];
            m.inv.setItem(10 + i, Menus.item(Material.LIME_DYE, Component.text("Deposit " + (int) (f * 100) + "%", NamedTextColor.GREEN),
                    List.of(Component.text(Econ.money(p.balance * f) + " into the bank", NamedTextColor.GRAY))));
            m.actions.put(10 + i, c -> {
                double v = p.balance * f;
                if (v > 0 && p.take(v)) p.bank += v;
                teller(pl);
            });
            m.inv.setItem(14 + i, Menus.item(Material.ORANGE_DYE, Component.text("Withdraw " + (int) (f * 100) + "%", NamedTextColor.GOLD),
                    List.of(Component.text(Econ.money(p.bank * f) + " to your purse", NamedTextColor.GRAY))));
            m.actions.put(14 + i, c -> {
                if (robber != null && robber.equals(pl.getUniqueId())) return;
                double v = p.bank * f;
                p.bank -= v;
                p.add(v);
                teller(pl);
            });
        }
        m.inv.setItem(4, Menus.item(Material.GOLD_BLOCK, Component.text("Your account: " + Econ.money(p.bank), NamedTextColor.GOLD, TextDecoration.BOLD),
                List.of(Component.text("Earns 1% an hour • safe from Battle Pit knockouts", NamedTextColor.GRAY),
                        Component.text("Heists can take a little of it!", NamedTextColor.RED))));
        m.inv.setItem(22, Menus.item(p.autoBank ? Material.HOPPER : Material.BARRIER, Component.text("Gen income to the bank: " + (p.autoBank ? "ON" : "OFF"),
                p.autoBank ? NamedTextColor.GREEN : NamedTextColor.GRAY), List.of(Component.text("Gens, machines and your collector pay into the bank", NamedTextColor.GRAY))));
        m.actions.put(22, c -> {
            p.autoBank = !p.autoBank;
            teller(pl);
        });
        double dc = drillCost(p);
        m.inv.setItem(26, Menus.item(Material.SHEARS, Component.text("Buy a Vault Drill", NamedTextColor.RED),
                List.of(Component.text(p.rank < 8 ? "Needs Rank 8" : "Cost: " + Econ.money(dc), p.rank < 8 ? NamedTextColor.RED : NamedTextColor.GRAY))));
        m.actions.put(26, c -> {
            if (p.rank < 8) {
                plugin.deny(pl, "Vault Drills need Rank 8");
                return;
            }
            if (!p.take(dc)) {
                plugin.deny(pl, "You need " + Econ.money(dc - p.balance) + " more");
                return;
            }
            pl.getInventory().addItem(drill());
            pl.sendMessage(Component.text("Bought a Vault Drill. Right-click the vault to rob the bank... if you dare.", NamedTextColor.RED));
        });
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- heists

    /** Right-click near the vault with a drill. */
    void tryRob(Player pl) {
        Profile p = plugin.profiles.get(pl);
        long now = System.currentTimeMillis();
        if (!open() || pl.getLocation().distanceSquared(vault) > 9) {
            plugin.deny(pl, "Use the drill right at the Gen Bank vault");
            return;
        }
        if (robber != null) {
            plugin.deny(pl, "Someone is already robbing it!");
            return;
        }
        if (p.rank < 8) {
            plugin.deny(pl, "Heists need Rank 8");
            return;
        }
        if (now < nextHeist) {
            plugin.deny(pl, "The vault was just hit - it's locked down for " + (nextHeist - now) / 60000 + " more minutes");
            return;
        }
        if (total() - p.bank < 1000) {
            plugin.deny(pl, "There's hardly anything in there worth stealing");
            return;
        }
        ItemStack hand = pl.getInventory().getItemInMainHand();
        hand.setAmount(hand.getAmount() - 1);
        start(pl);
    }

    /** The heist starts (also /genbank testheist, which skips the drill, rank and lockdown checks). */
    private void start(Player pl) {
        long now = System.currentTimeMillis();
        robber = pl.getUniqueId();
        heistEnd = now + 90_000;
        outsideSince = 0;
        bar = BossBar.bossBar(Component.text("BANK HEIST: " + pl.getName() + " is drilling the vault!", NamedTextColor.RED, TextDecoration.BOLD), 0,
                BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        for (Player o : plugin.world.getPlayers()) o.showBossBar(bar);
        Bukkit.broadcast(Component.text("⚠ " + pl.getName() + " is robbing the Gen Bank! Stop them - fighting is on inside the bank.", NamedTextColor.RED, TextDecoration.BOLD));
        plugin.world.playSound(vault, Sound.EVENT_RAID_HORN, 3, 1);
        refreshSign();
    }

    /** Every second. */
    void second(int tick) {
        long now = System.currentTimeMillis();
        if (tick % 600 == 0 && open()) // interest every 10 minutes: 1% an hour
            for (Profile p : plugin.profiles.all()) {
                if (p.bank <= 0) continue;
                double cap = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, p.rank + 1)) * 0.1;
                p.bank += Math.min(p.bank * 0.01 / 6, cap);
            }
        if (tick % 5 == 0) refreshSign();
        if (robber == null) return;
        Player pl = Bukkit.getPlayer(robber);
        if (pl == null || pl.isDead() || plugin.medical.isDowned(pl) || pl.getWorld() != plugin.world) {
            fail(pl, "was stopped");
            return;
        }
        if (!inBank(pl.getLocation())) {
            if (outsideSince == 0) {
                outsideSince = now;
                pl.sendActionBar(Component.text("Get back in the bank or the heist fails!", NamedTextColor.RED));
            } else if (now - outsideSince > 5000) {
                fail(pl, "ran off");
                return;
            }
        } else outsideSince = 0;
        double left = (heistEnd - now) / 1000.0;
        bar.progress((float) Math.max(0, Math.min(1, 1 - left / 90)));
        bar.name(Component.text("BANK HEIST: " + pl.getName() + " drilling - " + (int) Math.ceil(left) + "s", NamedTextColor.RED, TextDecoration.BOLD));
        vault.getWorld().spawnParticle(Particle.BLOCK, vault.clone().add(0, 1, 0), 15, 0.3, 0.3, 0.3, Material.IRON_BLOCK.createBlockData());
        vault.getWorld().playSound(vault, Sound.BLOCK_GRINDSTONE_USE, 1, 0.6f);
        if (tick % 15 == 0 && guards.size() < 8) for (int i = 0; i < 2; i++) guard(pl);
        guardsHit(pl);
        if (robber == null) return; // the guards took the robber down
        if (now >= heistEnd) succeed(pl);
    }

    /**
     * A new guard comes out at a guard spot (the least crowded one) or round the vault, on the floor there and never
     * on another guard. It stays out if there is no free floor (better one guard fewer than two in one spot).
     */
    private void guard(Player target) {
        List<Location> bases = new ArrayList<>();
        if (guardSpots.isEmpty()) bases.add(vault.clone());
        else for (Location l : guardSpots) if (l.getWorld() == plugin.world) bases.add(l.clone());
        if (bases.isEmpty()) bases.add(vault.clone());
        bases.sort(java.util.Comparator.comparingInt(this::guardsNear)); // least crowded spot first
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location at = null;
        for (int i = 0; i < 12 && at == null; i++) {
            Location base = bases.get(Math.min(i / 4, bases.size() - 1));
            double spread = guardSpots.isEmpty() ? 5 : 2;
            Location c = base.clone().add(i % 4 == 0 && !guardSpots.isEmpty() ? 0 : r.nextDouble(-spread, spread), 0,
                    i % 4 == 0 && !guardSpots.isEmpty() ? 0 : r.nextDouble(-spread, spread));
            double y = floorAt(c, 1, 3);
            if (Double.isNaN(y)) continue;
            c.setY(y);
            if (crowded(c, null)) continue;
            at = c;
        }
        if (at == null) return;
        at.setDirection(target.getLocation().toVector().subtract(at.toVector()));
        Location spawnAt = at;
        guards.add(plugin.world.spawn(spawnAt, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "guard");
            m.customName(Component.text("Bank Guard", NamedTextColor.BLUE, TextDecoration.BOLD));
            m.setCustomNameVisible(true);
            m.setDescription(null);
            m.setImmovable(true);
            m.setGravity(false);
            m.setProfile(Spawn.profile("BankGuard", "steve"));
            m.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(Material.IRON_SWORD));
            m.getEquipment().setItem(EquipmentSlot.HEAD, new ItemStack(Material.IRON_HELMET));
            m.getEquipment().setItem(EquipmentSlot.CHEST, new ItemStack(Material.IRON_CHESTPLATE));
        }));
    }

    private int guardsNear(Location l) {
        int n = 0;
        for (Mannequin g : guards) if (g.isValid() && g.getWorld() == l.getWorld() && g.getLocation().distanceSquared(l) < 9) n++;
        return n;
    }

    /** Another guard already stands within a block of here. */
    private boolean crowded(Location l, Mannequin self) {
        for (Mannequin g : guards)
            if (g != self && g.isValid() && g.getWorld() == l.getWorld() && g.getLocation().distanceSquared(l) < 0.9 * 0.9) return true;
        return false;
    }

    /**
     * The floor a guard can stand on at this x/z, as near the given height as possible: a solid block below, room
     * for a body above. Looks at most {@code up} blocks up and {@code down} blocks down, so a guard never ends up on
     * the bank's roof (plugin.groundAt starts 3 blocks up, which inside the bank is the ceiling). NaN = no floor.
     */
    private double floorAt(Location l, int up, int down) {
        int x = l.getBlockX(), z = l.getBlockZ(), y0 = (int) Math.floor(l.getY() + 0.01);
        for (int i = 0; i <= Math.max(up, down); i++)
            for (int dy : i == 0 ? new int[] {0} : new int[] {-i, i}) { // nearest first, lower before higher
                if (dy > up || -dy > down) continue;
                int y = y0 + dy;
                if (!plugin.world.getBlockAt(x, y - 1, z).isPassable() && plugin.world.getBlockAt(x, y, z).isPassable()
                        && plugin.world.getBlockAt(x, y + 1, z).isPassable()) return y;
            }
        return Double.NaN;
    }

    /** Every 4 ticks: guards walk at the robber, each to their own place round them, along the floor. */
    void guardStep() {
        if (robber == null || guards.isEmpty()) return;
        Player target = Bukkit.getPlayer(robber);
        if (target == null || target.getWorld() != plugin.world) return;
        Location tl = target.getLocation();
        List<Mannequin> live = new ArrayList<>();
        for (Mannequin g : guards) if (g.isValid()) live.add(g);
        for (int i = 0; i < live.size(); i++) {
            Mannequin g = live.get(i);
            Location gl = g.getLocation();
            // each guard has its own place round the robber, so they surround them instead of piling up
            double a = Math.PI * 2 * i / live.size() + (robber.getLeastSignificantBits() & 7);
            Vector goal = tl.toVector().add(new Vector(Math.cos(a), 0, Math.sin(a)).multiply(1.3));
            Vector to = goal.clone().subtract(gl.toVector()).setY(0);
            double d = to.length();
            if (d < 0.35) {
                face(g, gl, tl);
                continue;
            }
            Vector dir = to.multiply(1 / d);
            double step = Math.min(0.85, d);
            Location next = null;
            for (double turn : new double[] {0, 0.6, -0.6, 1.2, -1.2, 1.6, -1.6}) { // straight on, else round the obstacle
                Vector v = dir.clone().rotateAroundY(turn).multiply(step);
                Location c = gl.clone().add(v);
                double y = floorAt(c, 1, 2);
                if (Double.isNaN(y) || !clear(gl, y)) continue;
                c.setY(y);
                if (crowded(c, g)) continue;
                next = c;
                break;
            }
            if (next == null) {
                face(g, gl, tl);
                continue;
            }
            face(g, next, tl);
        }
    }

    /** A guard turns to look at the robber, moving to {@code at}. */
    private static void face(Mannequin g, Location at, Location look) {
        Location l = at.clone();
        l.setDirection(look.toVector().subtract(l.toVector()));
        if (l.distanceSquared(g.getLocation()) > 1e-4 || Math.abs(l.getYaw() - g.getLocation().getYaw()) > 1) g.teleport(l);
    }

    /** A step up or down needs headroom where the guard stands now, so they can't climb walls or slip through ceilings. */
    private boolean clear(Location from, double y) {
        if (y <= from.getY() + 0.01) return true;
        return plugin.world.getBlockAt(from.getBlockX(), (int) Math.floor(from.getY()) + 2, from.getBlockZ()).isPassable();
    }

    /** Once a second: guards next to the robber, on the same floor and able to see them, hit them. */
    private void guardsHit(Player target) {
        Profile rp = plugin.profiles.get(target);
        Location tl = target.getLocation();
        for (Mannequin g : new ArrayList<>(guards)) { // a killing hit ends the heist, which clears the guards
            if (robber == null) return;
            if (!g.isValid()) continue;
            Location gl = g.getLocation();
            double flat = Math.hypot(tl.getX() - gl.getX(), tl.getZ() - gl.getZ());
            if (flat > 2.2 || Math.abs(tl.getY() - gl.getY()) > 1.5 || !g.hasLineOfSight(target)) continue;
            g.swingMainHand();
            // The guard is only the direct entity, not the causing one: vanilla drops a hit caused by a mob on
            // Peaceful (and scales it on Easy/Hard), so damage(x, g) did nothing in a Peaceful Box world.
            target.damage(2 + rp.rank * 0.12, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.MOB_ATTACK).withDirectEntity(g).build());
        }
    }

    /** A bank guard was hit: they go down in a few hits. */
    void guardHit(Mannequin g, Player by, double dmg) {
        double hp = g.getPersistentDataContainer().getOrDefault(new NamespacedKey(plugin, "ghp"), PersistentDataType.DOUBLE, 30.0) - dmg;
        g.getPersistentDataContainer().set(new NamespacedKey(plugin, "ghp"), PersistentDataType.DOUBLE, hp);
        g.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, g.getLocation().add(0, 1.5, 0), 3, 0.2, 0.2, 0.2);
        if (hp <= 0) {
            g.getWorld().spawnParticle(Particle.POOF, g.getLocation().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.05);
            g.remove();
        }
    }

    /** The robber went down (to the guards or to another player): the heist fails there and then. */
    void died(Player pl) {
        if (robber != null && robber.equals(pl.getUniqueId())) fail(pl, "was taken down");
    }

    boolean isGuard(org.bukkit.entity.Entity e) {
        return "guard".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    private void succeed(Player pl) {
        double total = total() - plugin.profiles.get(pl).bank;
        Profile rp = plugin.profiles.get(pl);
        double loot = Math.min(total * 0.05, plugin.econ.rankCost(Math.min(plugin.econ.maxRank, rp.rank + 1)) * 4);
        double share = total <= 0 ? 0 : loot / total;
        for (Profile p : plugin.profiles.all()) {
            if (p == rp || p.bank <= 0) continue;
            double lost = p.bank * share;
            p.bank -= lost;
            Player o = Bukkit.getPlayer(p.id);
            if (o != null) o.sendMessage(Component.text("The Gen Bank was robbed - you lost " + Econ.money(lost) + " of your " + Econ.money(p.bank + lost) + ".", NamedTextColor.RED));
            else p.robbedLoss += lost;
        }
        rp.add(loot);
        Bukkit.broadcast(Component.text("$ " + pl.getName() + " ROBBED THE GEN BANK and got away with " + Econ.money(loot) + "!", NamedTextColor.GOLD, TextDecoration.BOLD));
        pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 1);
        end();
    }

    private void fail(Player pl, String how) {
        if (pl != null) {
            Profile p = plugin.profiles.get(pl);
            double fine = p.balance * 0.02;
            p.balance -= fine;
            pl.sendMessage(Component.text("The heist failed. The guards fined you " + Econ.money(fine) + ".", NamedTextColor.RED));
        }
        Bukkit.broadcast(Component.text("The Gen Bank heist failed - the robber " + how + "!", NamedTextColor.GREEN));
        end();
    }

    private void end() {
        robber = null;
        nextHeist = System.currentTimeMillis() + 30 * 60_000L;
        if (bar != null) for (Player o : Bukkit.getOnlinePlayers()) o.hideBossBar(bar);
        bar = null;
        for (Mannequin g : guards) g.remove();
        guards.clear();
        save();
        refreshSign();
    }

    void joined(Player pl) {
        Profile p = plugin.profiles.get(pl);
        if (p.robbedLoss > 0) {
            pl.sendMessage(Component.text("While you were away the Gen Bank was robbed: you lost " + Econ.money(p.robbedLoss) + ".", NamedTextColor.RED));
            p.robbedLoss = 0;
        }
        if (bar != null) pl.showBossBar(bar);
    }

    // ---------------------------------------------------------------- admins

    boolean command(CommandSender s, String[] a) {
        Player p = s instanceof Player pl ? pl : null;
        if (a.length == 0 || !s.hasPermission("box.admin")) {
            if (p != null) {
                if (teller != null && p.getWorld() == teller.getWorld() && p.getLocation().distanceSquared(teller) < 64) teller(p);
                else s.sendMessage(Component.text(open() ? "Visit the Bank Teller at the Gen Bank." : "The Gen Bank isn't open yet.", NamedTextColor.GOLD));
            }
            if (s.hasPermission("box.admin"))
                s.sendMessage(Component.text("/genbank setvault | setteller | setradius <blocks> | addguard | clearguards | testheist [player] | info", NamedTextColor.GRAY));
            return true;
        }
        switch (a[0].toLowerCase()) {
            case "setvault" -> {
                if (p == null) return true;
                vault = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
                done(s, "Vault set here. The bank is open; heists drill at this spot.");
            }
            case "setteller" -> {
                if (p == null) return true;
                teller = p.getLocation().clone();
                done(s, "Teller set (facing where you face).");
            }
            case "setradius" -> {
                radius = a.length > 1 ? Math.max(4, Math.min(48, Double.parseDouble(a[1]))) : 12;
                done(s, "The bank reaches " + radius + " blocks from the vault.");
            }
            case "addguard" -> {
                if (p == null) return true;
                guardSpots.add(p.getLocation().clone());
                done(s, "Guard spot added (" + guardSpots.size() + ").");
            }
            case "clearguards" -> {
                guardSpots.clear();
                done(s, "Guard spots cleared (guards will come out round the vault).");
            }
            case "testheist" -> { // staff: watch the guards come without a drill or Rank 8 (it's a real heist: fine and loot apply)
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : p;
                if (t == null || !open() || robber != null) {
                    s.sendMessage(Component.text("Needs an online player, an open bank and no heist on.", NamedTextColor.RED));
                    return true;
                }
                start(t);
            }
            case "info" -> s.sendMessage("vault " + str(vault) + ", teller " + str(teller) + ", radius " + radius + ", guards " + guardSpots.size()
                    + ", inside " + Econ.money(total()) + ", heist " + (robber != null ? "ON" : "off"));
            default -> s.sendMessage("Unknown. /genbank");
        }
        return true;
    }

    private void done(CommandSender s, String msg) {
        save();
        place();
        s.sendMessage(Component.text(msg, NamedTextColor.GREEN));
    }

    void shutdown() {
        if (robber != null) end();
        if (tellerNpc != null) tellerNpc.remove();
        if (sign != null) sign.remove();
        save();
    }
}
