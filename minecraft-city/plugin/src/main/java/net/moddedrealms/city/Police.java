package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.util.Vector;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerInteractEvent;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.profile.PlayerTextures;

/**
 * The police, and the law.
 *
 * Crime: players who speed past the police, fight, knock people down with a car, ram a police car or run from the
 * police become wanted (level 1 to 5, a red bar at the top). Some offences are serious. The police lose interest if
 * they don't see you for a while.
 *
 * NPC police: for each wanted player, police vehicles (one per level, five at most; sent ahead of someone driving
 * away) come with the siren on: patrol cars, from level 3 fast interceptors, from level 4 the armed response van. A
 * car being chased gets a PIT (a police car lines up beside its back wheel and turns in; Car.impact does the rest:
 * the tail swings out and it spins), and from level 3 its tyres are shot at from the police cars and roadblocks go up
 * ahead (with a spike strip from level 4). When the player stops or is on foot, an officer gets out (in a rush: the
 * door stays open), runs over, tases them if they're close and moving, and cuffs them; the armed team covers them
 * with carbines (tyres if in a car; on foot, until they're down to a few hearts). Cuffed, they sit in the back of the
 * police car (the doors are locked) and are taken in.
 *
 * Player police (the police job, car licence): a police car, a pistol, a carbine, a taser and handcuffs. Calls:
 * shoplifters who run, stolen cars that flee (shoot the tyres, PIT them, NPC backup sets a roadblock ahead), and
 * wanted players. Cuff a suspect (right-click with the cuffs), walk them to the car (they follow), right-click a door
 * or just get in, and drive them to the police station.
 *
 * Justice: a minor offence means a fine and a short spell in the cells. A serious one: the cells, then court (plead
 * guilty for a shorter sentence, or not guilty and hope), then prison. Time only counts while you are online.
 * Staff mark where the jail, court and prison are (/city service); without them it's a fine.
 */
final class Police implements Listener, CommandExecutor, TabCompleter {

    static final String OFFICER = "officer", SUSPECT = "suspect";

    // ---------------------------------------------------------------------------------------------- state

    static final class Wanted {
        int level;
        boolean serious;
        final LinkedHashSet<String> crimes = new LinkedHashSet<>();
        transient int seenAt, evadeTicks, speedingAt, fightAt, responseAt, roadblockAt, knockAt;
        transient BossBar bar;
    }

    static final class Held {
        String stage; // cuffed, car (on the way in), book (to be booked when back online), jail, court, prison
        int level;
        boolean serious;
        List<String> crimes = new ArrayList<>();
        int left;      // ticks left in jail or prison
        String plea;
        String cell;   // the cell they're in ("world,x,y,z,yaw" from police.cells.<stage>)
        int full, cut; // the sentence when it began, and how much work has taken off it (ticks)
        transient Car bus;          // the prison bus taking them from court to prison
        transient int escapeUntil, dig, guardAt; // a tunnel dug out: until when they can get away; spoon progress
        transient String task;      // jail work: clean, gym, read
        transient List<double[]> mess;
        transient int jumps, answer;
        transient int stageAt;
        transient int step;      // how far the court hearing has got
        transient UUID officer;  // the player officer taking them in
        transient Unit unit;     // or the NPC unit
        transient BossBar bar;
    }

    static final class Suspect {
        Mannequin m;
        String name, crime;
        boolean serious;
        UUID officer;   // the player officer whose call it is (null: NPC police business)
        int state;      // WAIT, RUN, SURRENDER, CUFFED, IN_CAR, DRIVING
        double x, y, z;
        int runTicks, stunUntil, tiredAt;
        boolean shot;
        Car car;        // the car they are fleeing in, or sit in cuffed
        Car stolen;     // the stolen car they left in the road (towed away once nobody is by it)
        int stolenAt;
        double ax, az;  // where their car last got 3 blocks further on, and when (hemmed in: they bail out)
        int anchorAt;
        Unit takenBy;   // an NPC unit taking them in
        World world;    // where a suspect on foot is (their body is only there while that part of the city is loaded)
        float facing;
    }

    static final int WAIT = 0, RUN = 1, SURRENDER = 2, CUFFED = 3, IN_CAR = 4, DRIVING = 5;

    static final class Unit {
        Car car;
        Mannequin officer;
        UUID targetPlayer;
        Suspect targetSuspect;
        int state;      // CHASE, OUT, BACK, TAKE, LEAVE
        double ox, oy, oz;
        int stateAt, taseAt;
        UUID prisoner;
        Suspect prisonerSuspect;
        String kind;    // null (a patrol car), "interceptor" or "swat" (the armed response van)
        final List<Mannequin> squad = new ArrayList<>(); // the armed response team, out of the back of the van
        final List<double[]> squadAt = new ArrayList<>(); // where each of them stands (x, y, z, next shot)
        int tyreAt;     // when the officer may next shoot at the car they chase
        boolean warned; // gun out, "hands up!" said
        int warnAt, breakAt, callOutAt; // when they said it; when the car window gives; when they next call them out of a building
        // a traffic stop (1.19): the minor offence, its fine and licence points, whether they have no licence (the car
        // goes to the impound), and when the police car got close (they have pull-over-seconds to stop)
        String ticket;
        long fine;
        int points;
        boolean noLicence;
        int closeAt, toldAt;
    }

    static final int CHASE = 0, OUT = 1, BACK = 2, TAKE = 3, LEAVE = 4;

    static final class Call {
        String type;    // theft, chase, wanted
        Suspect suspect;
        UUID wanted;
        int start, fleeAt, lostTicks;
        boolean roadblock, clean = true, arrested;
        String place;
    }

    static final class Roadblock {
        final List<Car> cars = new ArrayList<>();
        final List<Mannequin> men = new ArrayList<>();
        int until;
        // a spike strip across the road before it (from wanted level 4): where, which way the road runs, and how far
        // along it each car near it was last tick (a car that crosses it loses its tyres)
        double sx, sz, sdx, sdz;
        org.bukkit.entity.BlockDisplay strip;
        final Map<String, Double> crossing = new HashMap<>();
    }

    private final CityPlugin plugin;
    private final Random random = new Random();
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    final Map<UUID, Wanted> wanted = new HashMap<>();
    final Map<UUID, Held> held = new HashMap<>();
    final List<Suspect> suspects = new ArrayList<>();
    final List<Unit> units = new ArrayList<>();
    final Map<UUID, Call> calls = new HashMap<>();
    final List<Roadblock> roadblocks = new ArrayList<>();
    private final Map<UUID, Integer> stunned = new HashMap<>(), strikes = new HashMap<>();
    private final Map<UUID, Location> lastPos = new HashMap<>();
    private final Map<UUID, Double> moved = new HashMap<>();
    private final Map<UUID, Integer> searchAt = new HashMap<>(), searchDue = new HashMap<>(); // gun searches: next chance, result due
    private final Map<UUID, Car> unlicensed = new HashMap<>();
    private final Map<UUID, Integer> ticketAt = new HashMap<>(); // the last traffic stop (none again for a while)
    private final Map<UUID, Double> officerHp = new HashMap<>();   // officers who have been shot
    private final Map<UUID, Integer> officerHitAt = new HashMap<>(); // when an officer was last hit: they stagger, no cuffs for a moment
    private final Map<UUID, Integer> shotPolice = new HashMap<>(); // players who shot at the police, and when // seen driving without a licence: this car goes to the impound
    private final Map<UUID, UUID> escorting = new HashMap<>(); // officer -> cuffed player walking behind
    private final Map<UUID, Integer> knocked = new HashMap<>();
    private final Set<UUID> arrestOnRespawn = new java.util.HashSet<>();
    private final Map<UUID, Integer> shotByPolice = new HashMap<>(); // when the armed police last hit someone
    private int ambientAt;
    private boolean dirty;
    final NamespacedKey kCuffs;

    Police(CityPlugin plugin) {
        this.plugin = plugin;
        kCuffs = new NamespacedKey(plugin, "cuffs");
        file = new File(plugin.getDataFolder(), "police.json");
        load();
    }

    static boolean onFoot(CityPlugin plugin, Entity e) {
        String k = e.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING);
        return Pedestrians.KIND.equals(k) || OFFICER.equals(k) || SUSPECT.equals(k);
    }

    private int cfg(String k, int d) {
        return plugin.getConfig().getInt("police." + k, d);
    }

    private double cfgD(String k, double d) {
        return plugin.getConfig().getDouble("police." + k, d);
    }

    boolean enabled() {
        return plugin.getConfig().getBoolean("police.enabled", true);
    }

    // ---------------------------------------------------------------------------------------------- saving

    private record Saved(Map<String, Wanted> wanted, Map<String, Held> held) {}

    private void load() {
        if (!file.exists()) return;
        try {
            Saved s = gson.fromJson(Files.readString(file.toPath()), new TypeToken<Saved>() {}.getType());
            if (s == null) return;
            if (s.wanted() != null) s.wanted().forEach((k, v) -> wanted.put(UUID.fromString(k), v));
            if (s.held() != null) s.held().forEach((k, v) -> {
                if (v.stage.equals("cuffed") || v.stage.equals("car")) v.stage = "book";
                held.put(UUID.fromString(k), v);
            });
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read police.json: " + e.getMessage());
        }
    }

    void save() {
        if (!dirty) return;
        try {
            Map<String, Wanted> w = new HashMap<>();
            wanted.forEach((k, v) -> w.put(k.toString(), v));
            Map<String, Held> h = new HashMap<>();
            held.forEach((k, v) -> {
                if (v.stage.equals("cuffed") || v.stage.equals("car")) return; // not yet booked: let go on a restart
                h.put(k.toString(), v);
            });
            plugin.getDataFolder().mkdirs();
            Files.writeString(file.toPath(), gson.toJson(new Saved(w, h)), StandardCharsets.UTF_8);
            dirty = false;
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save police.json: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------------------------------------- crime

    boolean onDuty(Player p) {
        Jobs.Shift s = plugin.jobs.of(p);
        return s != null && s.kind == Jobs.Kind.POLICE;
    }

    int level(Player p) {
        Wanted w = wanted.get(p.getUniqueId());
        return w == null ? 0 : w.level;
    }

    boolean isHeld(Player p) {
        return held.containsKey(p.getUniqueId());
    }

    private boolean inCity(Player p) {
        World w = plugin.city.world();
        return w != null && p.getWorld() == w;
    }

    private boolean exempt(Player p) {
        return p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || !inCity(p) || isHeld(p) || !enabled();
    }

    /** An offence: the wanted level goes up by `points` (at most 5). */
    void offence(Player p, String crime, int points, boolean serious) {
        if (exempt(p)) return;
        Wanted w = wanted.computeIfAbsent(p.getUniqueId(), k -> new Wanted());
        int before = w.level;
        w.level = Math.min(5, w.level + points);
        w.serious |= serious;
        w.crimes.add(crime);
        w.seenAt = plugin.ticks();
        dirty = true;
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.7f, 0.6f);
        p.showTitle(Title.title(Component.empty(), Component.text("Wanted: " + crime, NamedTextColor.RED),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1800), Duration.ofMillis(400))));
        plugin.deny(p, "The police want you for " + crime + "." + (before == 0 ? " Wanted level " + w.level + " of 5. Lose them, or give yourself up "
                + "(stand still when an officer reaches you). " + (serious ? "This one is serious: it goes to court." : "") : " Wanted level now " + w.level + "."));
        plugin.getLogger().info("Wanted: " + p.getName() + " for " + crime + " (level " + w.level + (w.serious ? ", serious" : "") + ")");
        for (Call c : calls.values()) if ("wanted".equals(c.type) && p.getUniqueId().equals(c.wanted)) return;
        // police on duty hear about it
        for (Jobs.Shift s : plugin.jobs.shifts.values()) if (s.kind == Jobs.Kind.POLICE && !calls.containsKey(s.player)) {
            Player o = plugin.getServer().getPlayer(s.player);
            if (o != null && o != p) plugin.tell(o, "Radio: " + p.getName() + " is wanted for " + crime + " (level " + w.level + ").");
        }
    }

    void clearWanted(UUID id) {
        Wanted w = wanted.remove(id);
        unlicensed.remove(id);
        Player p = plugin.getServer().getPlayer(id);
        if (w != null && w.bar != null && p != null) p.hideBossBar(w.bar);
        for (Unit u : units) if (id.equals(u.targetPlayer) && u.state == CHASE) leave(u);
        dirty = true;
    }

    /** A player's car hit someone on foot. */
    void knocked(Player driver, Car car, Mannequin m) {
        int now = plugin.ticks();
        Integer at = knocked.get(m.getUniqueId());
        if (at != null && now - at < 40) return;
        knocked.put(m.getUniqueId(), now);
        String kind = m.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING);
        Location l = m.getLocation();
        m.getWorld().playSound(l, Sound.ENTITY_PLAYER_HURT, SoundCategory.NEUTRAL, 1f, 1f);
        m.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 0.8, 0), 6, 0.3, 0.3, 0.3, 0.02);
        double[] f = car.forward();
        Location to = l.clone().add(f[0] * 1.6, 0, f[1] * 1.6);
        to.setY(Car.groundAt(m.getWorld(), to.getX(), to.getZ(), l.getY() + 1.5));
        if (Math.abs(to.getY() - l.getY()) < 1.2) m.teleport(to);
        Suspect s = suspectOf(m);
        if (s != null) {
            s.stunUntil = now + 60;
            s.x = m.getX();
            s.z = m.getZ();
            if (onDuty(driver)) return;
        }
        if (OFFICER.equals(kind)) offence(driver, "hitting a police officer with a car", 2, true);
        else if (s == null && !onDuty(driver)) {
            Wanted w = wanted.get(driver.getUniqueId());
            boolean again = w != null && w.crimes.contains("knocking someone down with a car");
            offence(driver, "knocking someone down with a car", 1, again);
            driver.sendMessage(Component.text("Passer-by: ", NamedTextColor.YELLOW).append(Component.text("Ow! Watch where you're going!", NamedTextColor.WHITE)));
        }
    }

    void ranOver(Player driver, Player victim) {
        if (onDuty(driver) && level(victim) > 0) {
            stun(victim, 50);
            return;
        }
        offence(driver, "running someone over", 2, true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFight(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof Player victim)) return;
        Player attacker = e.getDamager() instanceof Player p ? p
                : e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player p2 ? p2 : null;
        if (attacker == null || attacker == victim || !inCity(attacker)) return;
        if (onDuty(attacker) && level(victim) > 0) return; // police use force on the wanted
        Wanted w = wanted.get(attacker.getUniqueId());
        int now = plugin.ticks();
        if (w != null && now - w.fightAt < 200) return;
        offence(attacker, "fighting", 1, w != null && w.crimes.contains("fighting"));
        wanted.get(attacker.getUniqueId()).fightAt = now;
    }

    /** Pause the existing ten-second police credit window only for time actually spent down. */
    void bleedOut(Player p, int downedAt) {
        shotByPolice.computeIfPresent(p.getUniqueId(), (id, shot) -> shot + (plugin.ticks() - downedAt));
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getPlayer(), killer = victim.getKiller();
        if (killer != null && killer != victim && inCity(killer)) {
            if (onDuty(killer) && level(victim) > 0) {
                arrestOnRespawn.add(victim.getUniqueId());
                Call c = calls.get(killer.getUniqueId());
                if (c != null && "wanted".equals(c.type) && victim.getUniqueId().equals(c.wanted)) {
                    long pay = cfg("pay.wanted", 50) / 2 + 15L * level(victim);
                    endCall(killer, c);
                    plugin.jobs.paid(killer, plugin.jobs.of(killer), pay, victim.getName() + " was taken down and will be booked.", "no arrest bonus");
                }
            } else offence(killer, "knocking someone out", 2, true);
        }
        Integer shot = shotByPolice.remove(victim.getUniqueId());
        if (killer == null && shot != null && plugin.ticks() - shot < 200 && level(victim) > 0) {
            arrestOnRespawn.add(victim.getUniqueId()); // brought down by armed police: booked when they come round
            plugin.getLogger().info("Brought down by armed police: " + victim.getName());
        }
        Held h = held.get(victim.getUniqueId());
        if (h != null && (h.stage.equals("cuffed") || h.stage.equals("car"))) h.stage = "book";
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        boolean take = arrestOnRespawn.remove(p.getUniqueId());
        Held h = held.get(p.getUniqueId());
        if (take && h == null) {
            Wanted w = wanted.get(p.getUniqueId());
            if (w == null) return;
            h = hold(p, w);
            h.stage = "book";
        }
        if (h != null) {
            Held hh = h;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline() && held.get(p.getUniqueId()) == hh) resume(p, hh);
            }, 10);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Held h = held.get(p.getUniqueId());
        if (h != null) plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && held.get(p.getUniqueId()) == h) resume(p, h);
        }, 40);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        Held h = held.get(id);
        if (h != null) {
            if (h.stage.equals("cuffed") || h.stage.equals("car")) {
                h.stage = "book"; // taken in while away
                dirty = true;
            }
            if (h.bar != null) p.hideBossBar(h.bar);
            h.bar = null;
        }
        Wanted w = wanted.get(id);
        if (w != null) w.bar = null;
        UUID esc = escorting.remove(id);
        if (esc != null) release(esc, "The officer had to go: you're free (for now).");
        lastPos.remove(id);
        moved.remove(id);
        stunned.remove(id);
    }

    /** Players under arrest can only talk and check their time. */
    @EventHandler(ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (!isHeld(e.getPlayer()) || e.getPlayer().hasPermission("realmcity.admin")) return;
        String c = e.getMessage().substring(1).split(" ")[0].toLowerCase();
        if (Set.of("police", "plead", "msg", "tell", "w", "r", "me", "help", "rules", "money", "bal", "balance").contains(c)) return;
        e.setCancelled(true);
        plugin.deny(e.getPlayer(), "You're under arrest. /police shows how long is left.");
    }

    // ---------------------------------------------------------------------------------------------- guns

    String cantFire(Player p) {
        if (isHeld(p)) return "You're under arrest";
        if (onDuty(p) || p.hasPermission("realmcity.admin")) return null;
        Guns.Def d = plugin.guns.def(p.getInventory().getItemInMainHand());
        if (d != null && d.taser()) return "Only the police carry tasers";
        return null;
    }

    /** Gunshots are heard: firing outside a range (gun zone) is reported. */
    void shotsFired(Player p) {
        if (onDuty(p) || exempt(p) || gunZone(p.getLocation())) return;
        Wanted w = wanted.get(p.getUniqueId());
        if (w != null && plugin.ticks() - w.seenAt < 200 && w.crimes.contains("firing a gun")) return;
        offence(p, "firing a gun", 2, false);
    }

    /** A round or a taser dart hit someone. Police may only hurt the wanted; a bystander hit is a warning. */
    void hit(Player shooter, LivingEntity le, Guns.Def d, double dmg, Location at) {
        if (d.taser()) {
            tase(shooter, le);
            return;
        }
        if (le instanceof Player v && !onDuty(shooter)) { // a civilian shooting someone
            shoot(shooter, v, dmg * cfgD("gun-damage-scale", 0.5), at);
            v.getWorld().spawnParticle(Particle.BLOCK, at, 8, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
            Wanted ww = wanted.get(shooter.getUniqueId());
            if (ww == null || plugin.ticks() - ww.seenAt > 200 || !ww.crimes.contains("shooting someone")) offence(shooter, "shooting someone", 2, true);
            return;
        }
        if (le instanceof Player v) {
            if (level(v) > 0 && !isHeld(v)) {
                shoot(shooter, v, dmg * cfgD("gun-damage-scale", 0.5), at);
                v.getWorld().spawnParticle(Particle.BLOCK, at, 8, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
                Call c = calls.get(shooter.getUniqueId());
                if (c != null) c.clean = false;
            } else strike(shooter, "Hold your fire! " + v.getName() + " isn't wanted.");
            return;
        }
        if (le instanceof Mannequin m && plugin.crime.hurt(shooter, m, dmg, true)) return;
        if (le instanceof Mannequin m && !onDuty(shooter) && OFFICER.equals(m.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) {
            officerHurt(shooter, m, dmg, at, true);
            return;
        }
        if (le instanceof Mannequin m) {
            Suspect s = suspectOf(m);
            if (s != null) {
                s.shot = true;
                s.stunUntil = plugin.ticks() + 100;
                if (s.state == RUN || s.state == WAIT) s.state = SURRENDER;
                m.setDescription(Component.text("Hit, gives up", NamedTextColor.RED));
                m.getWorld().spawnParticle(Particle.BLOCK, at, 8, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
                Call c = calls.get(shooter.getUniqueId());
                if (c != null) c.clean = false;
                shooter.sendActionBar(Component.text("The suspect is hit and gives up", NamedTextColor.GOLD));
            } else strike(shooter, "Hold your fire! That's " + (OFFICER.equals(m.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING)) ? "a police officer." : "a bystander."));
            return;
        }
        le.damage(dmg, shooter);
    }

    /** A round hits a player: the damage, then (1.21 medical) a wound where it landed, if it got through. */
    private void shoot(Player shooter, Player v, double dmg, Location at) {
        injure(v, dmg, shooter, bodyPart(v, at), "gunshot");
    }

    /** Damage (from `by`, or none) and then a wound on `part` (null: any), only if the hit got through. Someone
     *  already down takes neither. */
    void injure(Player v, double dmg, Entity by, String part, String cause) {
        if (plugin.medical.isDowned(v)) return;
        double before = v.getHealth();
        if (by != null) v.damage(dmg, by);
        else v.damage(dmg);
        if (v.isDead() || !plugin.medical.isDowned(v) && v.getHealth() >= before) return; // blocked or cancelled
        plugin.medical.wound(v, part, dmg, cause);
    }

    /** Which part of a standing player a point is on: head, torso, an arm (off to the side of the chest) or a leg. */
    static String bodyPart(Player v, Location at) {
        double h = Math.max(0.6, v.getHeight());
        double up = (at.getY() - v.getY()) / h;
        double yaw = Math.toRadians(v.getLocation().getYaw());
        // the player's right is (-cos, -sin) in Minecraft's yaw (0 = south, +z)
        double side = (at.getX() - v.getX()) * -Math.cos(yaw) + (at.getZ() - v.getZ()) * -Math.sin(yaw);
        if (v.getPose() == Pose.SWIMMING || h < 1) return null; // lying down or crawling: any part (Medical rolls one)
        if (up >= 0.78) return "head";
        if (up >= 0.42) return Math.abs(side) > 0.2 ? (side > 0 ? "right_arm" : "left_arm") : "torso";
        return side >= 0 ? "right_leg" : "left_leg";
    }

    /** Someone punched a police officer (Crime sends punches here). Police on duty don't hit their colleagues. */
    void officerPunched(Player by, Mannequin m) {
        if (onDuty(by)) {
            plugin.deny(by, "That's a colleague.");
            return;
        }
        double dmg = cfgD("officer-punch-damage", 2.0) * Math.max(0.2, by.getAttackCooldown()); // a wind-up punch hurts more than a flurry
        officerHurt(by, m, dmg, m.getLocation().add(0, 1.3, 0), false);
    }

    /** Armed police wear body armour and a helmet: they take less from every hit. */
    private boolean armed(Mannequin m) {
        return m.getEquipment() != null && m.getEquipment().getHelmet() != null && m.getEquipment().getHelmet().getType() == Material.NETHERITE_HELMET;
    }

    /** "Police" or "Armed police" over their head, with five hearts that empty as they're hurt. */
    private void healthBar(Mannequin m, double hp, double max) {
        int full = (int) Math.ceil(Math.max(0, hp) / max * 5);
        m.setDescription(Component.text(armed(m) ? "Armed police " : "Police ", armed(m) ? NamedTextColor.DARK_RED : NamedTextColor.BLUE)
                .append(Component.text("\u2764".repeat(full), NamedTextColor.RED))
                .append(Component.text("\u2764".repeat(5 - full), NamedTextColor.DARK_GRAY)));
    }

    /** Someone shot or punched a police officer: a very serious crime; enough hits and the officer goes down. */
    private void officerHurt(Player by, Mannequin m, double dmg, Location at, boolean gun) {
        int now = plugin.ticks();
        m.getWorld().spawnParticle(Particle.BLOCK, at, gun ? 10 : 4, 0.1, 0.1, 0.1, Material.REDSTONE_BLOCK.createBlockData());
        m.getWorld().playSound(m.getLocation(), Sound.ENTITY_PLAYER_HURT, SoundCategory.NEUTRAL, 1f, 0.9f);
        Integer before = shotPolice.put(by.getUniqueId(), now);
        if (before == null || now - before > 200)
            offence(by, gun ? "shooting at the police" : "assaulting a police officer", gun ? Math.max(1, 4 - level(by)) : 2, true);
        if (armed(m)) dmg *= cfgD("armed-police-armour", 0.6);
        double max = cfgD("officer-health", 15);
        double hp = officerHp.getOrDefault(m.getUniqueId(), max) - dmg;
        officerHp.put(m.getUniqueId(), hp);
        // they flinch: the red flash, and a short stagger back from the hit
        Vector away = m.getLocation().toVector().subtract(by.getLocation().toVector()).setY(0);
        m.playHurtAnimation(0);
        if (hp > 0 && m.getVehicle() == null && away.lengthSquared() > 1e-4) {
            Location to = m.getLocation().add(away.normalize().multiply(gun ? 0.3 : 0.4));
            if (to.getBlock().isPassable() && to.clone().add(0, 1, 0).getBlock().isPassable()) {
                m.teleport(to);
                for (Unit u : units) if (u.officer == m) { // the unit walks them from where they stagger to
                    u.ox = to.getX();
                    u.oz = to.getZ();
                }
            }
        }
        officerHitAt.put(m.getUniqueId(), now);
        if (hp > 0) {
            healthBar(m, hp, max);
            if (gun) by.sendActionBar(Component.text("Hit! The officer is hurt", NamedTextColor.GOLD));
            return;
        }
        if (gun) by.sendActionBar(Component.text("Officer down", NamedTextColor.RED));
        officerHp.remove(m.getUniqueId());
        officerHitAt.remove(m.getUniqueId());
        for (Unit u : new ArrayList<>(units)) {
            if (u.officer == m) {
                u.officer = null;
                dropUnit(u);
            }
            int i = u.squad.indexOf(m);
            if (i >= 0) {
                u.squad.remove(i);
                if (i < u.squadAt.size()) u.squadAt.remove(i);
            }
        }
        m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, Crime.BODY);
        m.setDescription(null);
        m.setPose(org.bukkit.entity.Pose.SLEEPING, true);
        plugin.getLogger().info("Officer down, " + (gun ? "shot" : "beaten") + " by " + by.getName());
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (m.isValid()) m.remove();
        }, 20L * 30);
    }

    /** A round hit a tyre: true if it may burst (the car is fair game), else a warning. */
    boolean tyreShot(Player shooter, Car c) {
        if (fairGame(c)) return true;
        strike(shooter, "Hold your fire! That's someone's car.");
        return false;
    }

    void carShot(Player shooter, Car c) {
        if (!fairGame(c)) strike(shooter, "Hold your fire! That's someone's car.");
    }

    /** A car the police may shoot at: one fleeing, or a wanted player's. */
    private boolean fairGame(Car c) {
        if (c.fleeing) return true;
        for (int i = 0; c.seats != null && i < c.seats.length; i++) if (c.rider(i) instanceof Player p && level(p) > 0) return true;
        for (Suspect s : suspects) if (s.car == c && s.state == DRIVING) return true;
        return false;
    }

    private void strike(Player p, String why) {
        int n = strikes.merge(p.getUniqueId(), 1, Integer::sum);
        plugin.deny(p, why + (n < 3 ? " (warning " + n + " of 2)" : ""));
        if (n >= 3 && onDuty(p)) {
            strikes.remove(p.getUniqueId());
            Jobs.Shift s = plugin.jobs.of(p);
            plugin.deny(p, "You're suspended from the police for misusing your weapon.");
            plugin.jobs.end(p, s, false);
            offence(p, "misusing a police weapon", 2, true);
        }
    }

    // ---------------------------------------------------------------------------------------------- stun, cuffs

    void tase(Player shooter, LivingEntity le) {
        int now = plugin.ticks();
        le.getWorld().playSound(le.getLocation(), "realmcity:gun.taser", SoundCategory.PLAYERS, 1f, 1.1f);
        le.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, le.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.1);
        if (le instanceof Player v) {
            if (level(v) <= 0 && !isHeld(v)) {
                strike(shooter, "Hold your fire! " + v.getName() + " isn't wanted.");
                return;
            }
            stun(v, 80);
            return;
        }
        if (le instanceof Mannequin m) {
            Suspect s = suspectOf(m);
            if (s == null) {
                strike(shooter, "Hold your fire! That's " + (OFFICER.equals(m.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING)) ? "a police officer." : "a bystander."));
                return;
            }
            s.stunUntil = now + 100;
            if (s.state == RUN || s.state == WAIT) s.state = SURRENDER;
            m.setDescription(Component.text("Tased", NamedTextColor.YELLOW));
        }
    }

    void stun(Player v, int ticks) {
        stunned.put(v.getUniqueId(), plugin.ticks() + ticks);
        v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks, 6, false, false, true));
        v.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, ticks, 0, false, false, false));
        v.showTitle(Title.title(Component.text("Tased!", NamedTextColor.YELLOW), Component.text("You can't move for a moment", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(50), Duration.ofMillis(1500), Duration.ofMillis(300))));
    }

    private boolean isStunned(Player p) {
        Integer until = stunned.get(p.getUniqueId());
        return until != null && until > plugin.ticks();
    }

    /** Handcuffs are a chain underneath: they must never be placed as a block. */
    @EventHandler(ignoreCancelled = true)
    public void onPlaceCuffs(org.bukkit.event.block.BlockPlaceEvent e) {
        if (isCuffs(e.getItemInHand())) e.setCancelled(true);
    }

    private ItemStack cuffs() {
        ItemStack it = new ItemStack(Material.IRON_CHAIN);
        it.editMeta(m -> {
            m.itemName(Component.text("Handcuffs", NamedTextColor.WHITE));
            m.setItemModel(new NamespacedKey("realmcity", "police_cuffs"));
            m.lore(List.of(Component.text("Right-click a suspect up close to cuff them", NamedTextColor.GRAY),
                    Component.text("They follow you; get in your car and they sit in the back", NamedTextColor.DARK_GRAY)));
            m.getPersistentDataContainer().set(kCuffs, PersistentDataType.BYTE, (byte) 1);
        });
        return it;
    }

    private boolean isCuffs(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(kCuffs);
    }

    void giveGear(Player p) {
        for (String g : List.of("pistol", "carbine", "taser")) p.getInventory().addItem(plugin.guns.item(g));
        for (String g : List.of("pistol", "carbine")) for (int i = 0; i < cfg("police-magazines", 4); i++) p.getInventory().addItem(plugin.guns.magazine(g));
        p.getInventory().addItem(cuffs());
    }

    void takeGear(Player p) {
        plugin.guns.takeAll(p);
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) if (isCuffs(c[i])) p.getInventory().setItem(i, null);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onCuff(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        if (plugin.medical.isDowned(p)) return;
        if (!isCuffs(p.getInventory().getItemInMainHand())) {
            if (e.getRightClicked() instanceof Mannequin m && suspectOf(m) != null) {
                e.setCancelled(true);
                Suspect s = suspectOf(m);
                p.sendMessage(Component.text(s.name + ": ", NamedTextColor.YELLOW).append(Component.text(
                        s.state == SURRENDER ? "Alright, alright, I give up!" : "I didn't do anything!", NamedTextColor.WHITE)));
            }
            return;
        }
        e.setCancelled(true);
        if (!onDuty(p) && !p.hasPermission("realmcity.admin")) {
            plugin.deny(p, "Only police on duty can make arrests.");
            return;
        }
        Entity t = e.getRightClicked();
        if (t.getLocation().distance(p.getLocation()) > 3.2) {
            plugin.deny(p, "Get closer.");
            return;
        }
        if (t instanceof Mannequin m) {
            Suspect s = suspectOf(m);
            if (s == null || s.state == CUFFED || s.state == IN_CAR || s.state == DRIVING) return;
            cuffSuspect(s, p.getUniqueId());
            p.getWorld().playSound(m.getLocation(), "realmcity:police.cuffs", SoundCategory.PLAYERS, 1f, 1f);
            plugin.tell(p, s.name + " is cuffed and follows you. Get in your police car (they sit in the back), or right-click one of its doors.");
            Call c = calls.get(p.getUniqueId());
            if (c != null && c.suspect == s) c.arrested = true;
            return;
        }
        if (t instanceof Player v) {
            if (level(v) <= 0) {
                plugin.deny(p, v.getName() + " isn't wanted.");
                return;
            }
            if (isHeld(v)) return;
            if (!isStunned(v) && moved.getOrDefault(v.getUniqueId(), 0.0) > 0.08 && !v.isSneaking()) {
                plugin.deny(p, v.getName() + " won't hold still: tase them first.");
                return;
            }
            Held h = hold(v, wanted.get(v.getUniqueId()));
            h.stage = "cuffed";
            h.officer = p.getUniqueId();
            escorting.put(p.getUniqueId(), v.getUniqueId());
            if (v.isInsideVehicle()) v.leaveVehicle();
            p.getWorld().playSound(v.getLocation(), "realmcity:police.cuffs", SoundCategory.PLAYERS, 1f, 1f);
            plugin.tell(p, v.getName() + " is cuffed and follows you. Get in your police car (they sit in the back) and drive to the police station.");
            plugin.deny(v, "You're under arrest, cuffed by " + p.getName() + ".");
            Call c = calls.get(p.getUniqueId());
            if (c != null && v.getUniqueId().equals(c.wanted)) c.arrested = true;
        }
    }

    private void cuffSuspect(Suspect s, UUID officer) {
        s.state = CUFFED;
        s.officer = officer;
        s.m.setDescription(Component.text("Cuffed", NamedTextColor.GRAY));
    }

    /** A player officer leading someone cuffed gets into (or clicks a door of) a police car: the prisoner goes in the
     *  back. True if that happened (and the officer doesn't get in this time). */
    boolean load(Player officer, Car c, boolean clickedDoor) {
        if (!"police".equals(c.service)) return false;
        Suspect s = null;
        for (Suspect x : suspects) if (x.state == CUFFED && officer.getUniqueId().equals(x.officer) && x.takenBy == null) s = x;
        UUID pid = escorting.get(officer.getUniqueId());
        Player prisoner = pid == null ? null : plugin.getServer().getPlayer(pid);
        if (s == null && prisoner == null) return false;
        int seat = backSeat(c);
        if (seat < 0) {
            plugin.deny(officer, "The back seats are full.");
            return clickedDoor;
        }
        int door = plugin.cars.doorOf(c, seat);
        c.swing(plugin, door, true);
        c.doorCloseAt[door] = plugin.ticks() + 16;
        if (prisoner != null) {
            Held h = held.get(pid);
            Location at = c.seat(plugin, seat).getLocation();
            prisoner.teleport(at);
            c.seat(plugin, seat).addPassenger(prisoner);
            if (h != null) h.stage = "car";
            escorting.remove(officer.getUniqueId());
            plugin.tell(officer, prisoner.getName() + " is in the back. Drive to " + stationName() + ".");
            plugin.deny(prisoner, "You're in the back of a police car. The doors are locked.");
        } else {
            s.m.teleport(c.seat(plugin, seat).getLocation());
            c.seat(plugin, seat).addPassenger(s.m);
            s.state = IN_CAR;
            s.car = c;
            plugin.tell(officer, s.name + " is in the back. Drive to " + stationName() + ".");
        }
        guideToStation(officer);
        return clickedDoor;
    }

    private int backSeat(Car c) {
        for (int i : new int[]{2, 3, 1}) if (i < c.seats.length && c.rider(i) == null) return i;
        return -1;
    }

    /** Prisoners can't open the doors. */
    boolean lockedIn(Entity e) {
        if (e instanceof Player p) {
            Held h = held.get(p.getUniqueId());
            return h != null && (h.stage.equals("car") || h.stage.equals("bus"));
        }
        if (e instanceof Mannequin m) {
            Suspect s = suspectOf(m);
            return s != null && s.state == IN_CAR;
        }
        return false;
    }

    /** Police in a rush leave the door open behind them. */
    boolean leaveDoorOpen(Car c, int seat) {
        return seat == 0 && "police".equals(c.service) && c.siren && random.nextDouble() < cfgD("door-open-chance", 0.75);
    }

    // ---------------------------------------------------------------------------------------------- PIT and ramming

    /** Car `a` drove into car `b` at speed `v`. */
    void collision(Car a, Car b, double v) {
        if (!enabled()) return;
        // a PIT, whichever of the two the bump was found on (the police car turning in, or the car it is after
        // running into its push bar): not ramming the police
        if (pit(a, b, v) || pit(b, a, v)) return;
        if ("police".equals(b.service) && v > 0.25 && a.rider(0) instanceof Player p && !onDuty(p)) {
            Wanted w = wanted.get(p.getUniqueId());
            if (w == null || plugin.ticks() - w.knockAt > 100) {
                offence(p, "ramming a police car", 1, true);
                wanted.get(p.getUniqueId()).knockAt = plugin.ticks();
            }
        }
    }

    /** A police car's nose on the back corner of the car it is after, going the same way: that car spins out. */
    private boolean pit(Car cop, Car b, double v) {
        if (!"police".equals(cop.service) || v <= cfgD("pit.min-speed", 0.25) || !quarry(b) || b.spinTicks != 0) return false;
        Catalog cat = plugin.catalog;
        double[] af = cop.forward(), bf = b.forward(), bl = b.left();
        double fx = cop.x + af[0] * cop.halfLength(cat), fz = cop.z + af[1] * cop.halfLength(cat);
        double along = (fx - b.x) * bf[0] + (fz - b.z) * bf[1], side = (fx - b.x) * bl[0] + (fz - b.z) * bl[1];
        boolean sameWay = af[0] * bf[0] + af[1] * bf[1] > 0.45;
        if (!sameWay || along >= b.halfLength(cat) * 0.15 || along <= -b.halfLength(cat) * 1.4 || Math.abs(side) <= b.halfWidth(cat) * 0.35)
            return false;
        b.spinOut(side > 0 ? -1 : 1);
        b.sound(plugin, "car.skid", 1f, 0.9f);
        plugin.getLogger().info("PIT: police car " + cop.id + " spun car " + b.id);
        if (cop.rider(0) instanceof Player officer) officer.sendActionBar(Component.text("PIT! The car spins out", NamedTextColor.GOLD));
        if (b.rider(0) instanceof Player robber) robber.sendActionBar(Component.text("The police spun you out!", NamedTextColor.RED));
        return true;
    }

    private boolean quarry(Car c) {
        if (c.fleeing) return true;
        return c.rider(0) instanceof Player p && level(p) > 0;
    }

    // ---------------------------------------------------------------------------------------------- every tick

    void tick(int now) {
        if (!enabled()) return;
        // walking: suspects, officers, prisoners behind their officer
        for (Suspect s : new ArrayList<>(suspects)) moveSuspect(s, now);
        for (Unit u : new ArrayList<>(units)) {
            moveOfficer(u, now);
            if (!u.squad.isEmpty()) moveSquad(u, now);
        }
        for (Roadblock r : roadblocks) if (r.strip != null) spikes(r);
        for (var e : new ArrayList<>(escorting.entrySet())) {
            Player o = plugin.getServer().getPlayer(e.getKey()), v = plugin.getServer().getPlayer(e.getValue());
            if (o == null || v == null) continue;
            follow(o, v);
        }
        if (now % 10 != 0) return;
        World city = plugin.city.world();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Location l = p.getLocation(), last = lastPos.put(p.getUniqueId(), l);
            moved.put(p.getUniqueId(), last != null && last.getWorld() == l.getWorld() ? Math.hypot(l.getX() - last.getX(), l.getZ() - last.getZ()) / 10 : 0);
        }
        for (UUID id : new ArrayList<>(wanted.keySet())) {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) continue;
            if (p.getWorld() != city) continue;
            wantedTick(p, wanted.get(id), now);
        }
        speeding(now);
        if (city != null) for (Player p : city.getPlayers()) {
            gunLaw(p, now);
            licenceCheck(p);
            plugin.insurance.check(p);
        }
        for (UUID id : new ArrayList<>(held.keySet())) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null) heldTick(p, held.get(id), now);
        }
        for (Unit u : new ArrayList<>(units)) unitTick(u, now);
        for (Suspect s : new ArrayList<>(suspects)) suspectTick(s, now);
        for (Roadblock r : new ArrayList<>(roadblocks)) if (now > r.until || (r.cars.isEmpty() ? true
                : plugin.cars.nearestPlayer(r.cars.getFirst().bukkitWorld(plugin), r.cars.getFirst().x, r.cars.getFirst().z) > 140)) removeRoadblock(r);
        // now and then a car chase across town, NPC police after an NPC car thief
        int every = cfg("ambient-chase-every", 300);
        if (every > 0 && city != null && !city.getPlayers().isEmpty() && now >= ambientAt) {
            ambientAt = now + every * 20 / 2 + random.nextInt(every * 20);
            boolean busy = false;
            for (Unit u : units) if (u.targetSuspect != null && u.targetSuspect.officer == null) busy = true;
            if (!busy && now > 600) ambientChase(city.getPlayers().get(random.nextInt(city.getPlayers().size())).getLocation());
        }
        if (now % 600 == 0) save();
    }

    private void speeding(int now) {
        World city = plugin.city.world();
        Roads.Graph g = city == null ? null : plugin.roads.graphIfAny(city);
        if (g == null) return;
        for (Player p : city.getPlayers()) {
            Car c = plugin.jobs.driving(p);
            if (c == null || exempt(p) || onDuty(p) || c.service != null) continue;
            Wanted w = wanted.get(p.getUniqueId());
            if (w != null && now - w.speedingAt < 1200 || c.autopilot || stopping(p) || now < ticketAt.getOrDefault(p.getUniqueId(), -99999) + 1200) continue;
            Roads.Lane lane = plugin.traffic.laneNear(g, c.x, c.z, c.yaw, 8);
            if (lane == null) continue;
            double limit = lane.edge.speed > 0 ? lane.edge.speed : plugin.getConfig().getDouble("traffic.speed", 0.5);
            if (Math.abs(c.speed) < limit * cfgD("speeding-over", 1.3) + 0.04) continue;
            if (!policeNear(p.getLocation(), 32)) continue;
            minor(p, c, "speeding (" + Math.round(Math.abs(c.speed) * 72) + " km/h where the limit is " + Math.round(limit * 72) + ")",
                    cfg("fines.speeding", 150), cfg("points.speeding", 3), false);
            if (wanted.get(p.getUniqueId()) != null) wanted.get(p.getUniqueId()).speedingAt = now;
        }
    }

    /** A police car (NPC or a player's on duty) or officer within `r` of a spot. */
    boolean policeNear(Location l, double r) {
        for (Car c : plugin.cars.cars.values())
            if ("police".equals(c.service) && c.spawned() && c.world.equals(l.getWorld().getName()) && Math.hypot(c.x - l.getX(), c.z - l.getZ()) < r) return true;
        for (Unit u : units) {
            if (u.officer != null && u.state == OUT && Math.hypot(u.ox - l.getX(), u.oz - l.getZ()) < r) return true;
            for (double[] a : u.squadAt) if (Math.hypot(a[0] - l.getX(), a[2] - l.getZ()) < r) return true;
        }
        for (Jobs.Shift s : plugin.jobs.shifts.values()) if (s.kind == Jobs.Kind.POLICE) {
            Player o = plugin.getServer().getPlayer(s.player);
            if (o != null && o.getWorld() == l.getWorld() && o.getLocation().distance(l) < r) return true;
        }
        return false;
    }

    private void wantedTick(Player p, Wanted w, int now) {
        if (exempt(p) && !isHeld(p)) {
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        }
        if (isHeld(p)) {
            if (w.bar != null) p.hideBossBar(w.bar);
            w.bar = null;
            return;
        }
        boolean seen = policeNear(p.getLocation(), 70);
        if (seen) w.seenAt = now;
        // lost them: the level drops a step at a time (the police look harder for someone wanted more)
        if (now - w.seenAt > (40 + 15 * w.level) * 20) {
            w.level--;
            w.seenAt = now;
            dirty = true;
            if (w.level <= 0) {
                plugin.tell(p, "The police have lost track of you. You're not wanted any more.");
                clearWanted(p.getUniqueId());
                return;
            }
            plugin.tell(p, "The police are losing track of you: wanted level " + w.level + ".");
        }
        // running from the police
        Car car = plugin.jobs.driving(p);
        boolean chased = false;
        for (Unit u : units) if (p.getUniqueId().equals(u.targetPlayer) && u.car != null && Math.hypot(u.car.x - p.getX(), u.car.z - p.getZ()) < 45) chased = true;
        if (chased && car != null && Math.abs(car.speed) > 0.55) {
            w.evadeTicks += 10;
            if (w.evadeTicks > 400 && w.level < 5) {
                w.evadeTicks = 0;
                offence(p, "evading the police", 1, w.level >= 2);
            }
        } else w.evadeTicks = Math.max(0, w.evadeTicks - 5);
        // NPC police respond: a car per level (five at most), interceptors from level 3, the armed response van
        // from level 4. Someone driving away gets cars sent to the roads ahead of them, not only behind.
        int want = Math.min(w.level, cfg("max-units-per-player", 5));
        int have = 0;
        boolean swat = false;
        for (Unit u : units) if (p.getUniqueId().equals(u.targetPlayer) && u.state != LEAVE) {
            have++;
            swat |= "swat".equals(u.kind);
        }
        if (have < want && now >= w.responseAt && units.size() < cfg("max-units", 10) && !calledByPlayerPolice(p)) {
            w.responseAt = now + (w.level >= 3 ? 100 : 200);
            String kind = null;
            if (w.level >= cfg("swat-from-level", 4) && !swat) kind = "swat";
            else if (w.level >= cfg("interceptor-from-level", 3) && (w.level >= 5 || random.nextBoolean())) kind = "interceptor";
            Location near = p.getLocation();
            if (car != null && Math.abs(car.speed) > 0.3) {
                double[] f = car.forward();
                near = near.clone().add(f[0] * 45, 0, f[1] * 45);
            }
            Unit u = dispatch(near, 20, 80, kind, p.getLocation(), 32);
            if (u == null && near != p.getLocation()) u = dispatch(p.getLocation(), 40, 95, kind, p.getLocation(), 32);
            if (u != null) {
                u.targetPlayer = p.getUniqueId();
                plugin.traffic.driver(u.car).chasePlayer = p.getUniqueId();
                if (have == 0) p.sendActionBar(Component.text("Sirens: the police are coming for you", NamedTextColor.RED));
                else if ("swat".equals(kind)) p.sendActionBar(Component.text("Armed police are on their way", NamedTextColor.DARK_RED));
            }
        }
        // roadblocks ahead from level 3, when they're driving (with a spike strip from level 4)
        if (w.level >= 3 && car != null && Math.abs(car.speed) > 0.3 && now >= w.roadblockAt && have > 0) {
            w.roadblockAt = now + cfg("roadblock-every", 35) * 20;
            roadblockAhead(car, null, w.level >= cfg("spikes-from-level", 4));
        }
        // the bar
        StringBuilder stars = new StringBuilder();
        for (int i = 0; i < 5; i++) stars.append(i < w.level ? '★' : '☆');
        String text = "WANTED " + stars + "  " + String.join(", ", w.crimes);
        if (text.length() > 90) text = text.substring(0, 88) + "…";
        if (w.bar == null) {
            w.bar = BossBar.bossBar(Component.text(text, NamedTextColor.RED), w.level / 5f, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
            p.showBossBar(w.bar);
        } else {
            w.bar.name(Component.text(text, NamedTextColor.RED));
            w.bar.progress(Math.max(0, Math.min(1, w.level / 5f)));
        }
    }

    private boolean calledByPlayerPolice(Player p) {
        for (Call c : calls.values()) if ("wanted".equals(c.type) && p.getUniqueId().equals(c.wanted)) {
            // player police on it: NPC help only once the chase has gone on a while
            return plugin.ticks() - c.start < 20 * 60;
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------- NPC units

    /** A police car (and its officer) on a road `min` to `max` blocks from a spot, siren on. */
    private Unit dispatch(Location near, double min, double max) {
        return dispatch(near, min, max, null, null, 0);
    }

    /** A police vehicle of a kind (null: a patrol car, "interceptor", "swat": the armed response van), not within
     *  `avoidR` of `avoid` (where the player is: it shouldn't appear in front of them). */
    private Unit dispatch(Location near, double min, double max, String kind, Location avoid, double avoidR) {
        World w = near.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (g == null) return null;
        Car c = plugin.traffic.spawnPolice(w, g, near, min, max, kind, avoid, avoidR);
        if (c == null) return null;
        Unit u = new Unit();
        u.car = c;
        u.officer = (Mannequin) c.npcDriver;
        uniform(u.officer);
        u.kind = kind;
        if ("swat".equals(kind)) armour(u.officer);
        u.state = CHASE;
        u.stateAt = plugin.ticks();
        c.siren = true;
        units.add(u);
        if (kind != null) plugin.getLogger().info("Police " + kind + " " + c.id + " sent near " + (int) near.getX() + " " + (int) near.getZ());
        return u;
    }

    /** The armed response team's kit: black body armour and helmet, a carbine. */
    void armour(LivingEntity m) {
        if (m == null || m.getEquipment() == null) return;
        m.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));
        m.getEquipment().setChestplate(leather(Material.LEATHER_CHESTPLATE, Color.fromRGB(18, 18, 22)));
        m.getEquipment().setLeggings(leather(Material.LEATHER_LEGGINGS, Color.fromRGB(18, 18, 22)));
        m.getEquipment().setBoots(leather(Material.LEATHER_BOOTS, Color.fromRGB(10, 10, 10)));
        m.getEquipment().setItemInMainHand(plugin.guns.item("carbine"));
        if (m instanceof Mannequin mm) mm.setDescription(Component.text("Armed police", NamedTextColor.DARK_RED));
    }

    void uniform(LivingEntity m) {
        if (m == null || m.getEquipment() == null) return;
        m.getEquipment().setHelmet(leather(Material.LEATHER_HELMET, Color.fromRGB(22, 32, 72)));
        m.getEquipment().setChestplate(leather(Material.LEATHER_CHESTPLATE, Color.fromRGB(28, 40, 88)));
        m.getEquipment().setLeggings(leather(Material.LEATHER_LEGGINGS, Color.fromRGB(20, 20, 26)));
        m.getEquipment().setBoots(leather(Material.LEATHER_BOOTS, Color.fromRGB(15, 15, 15)));
        if (m instanceof Mannequin mm) mm.setDescription(Component.text("Police", NamedTextColor.BLUE));
    }

    private static ItemStack leather(Material m, Color c) {
        ItemStack it = new ItemStack(m);
        it.editMeta(LeatherArmorMeta.class, meta -> meta.setColor(c));
        return it;
    }

    private Player targetPlayer(Unit u) {
        return u.targetPlayer == null ? null : plugin.getServer().getPlayer(u.targetPlayer);
    }

    private void unitTick(Unit u, int now) {
        if (u.car == null || !plugin.cars.cars.containsKey(u.car.id)) {
            dropUnit(u);
            return;
        }
        Car c = u.car;
        Traffic.Driver d = plugin.traffic.driver(c);
        if (d == null || !c.spawned()) {
            if (u.officer != null && u.officer.isValid() && u.officer.getVehicle() == null) u.officer.remove();
            clearSquad(u);
            if (u.prisoner != null) {
                Player p = plugin.getServer().getPlayer(u.prisoner);
                Held h = held.get(u.prisoner);
                if (p != null && h != null) book(p, h);
            }
            if (plugin.cars.cars.containsKey(c.id)) plugin.traffic.remove(c);
            dropUnit(u);
            return;
        }
        switch (u.state) {
            case CHASE -> {
                Player p = targetPlayer(u);
                Suspect s = u.targetSuspect;
                if (u.targetPlayer != null && (p == null || p.getWorld() != c.bukkitWorld(plugin) || level(p) <= 0 && u.ticket == null || isHeld(p))) {
                    leave(u);
                    return;
                }
                if (s != null && (!suspects.contains(s) || s.state == IN_CAR || (s.state == CUFFED && s.takenBy != u))) {
                    leave(u);
                    return;
                }
                if (now - u.stateAt > 20 * 240) { // four minutes without catching them: back to patrol
                    leave(u);
                    return;
                }
                if (u.ticket != null && p != null && pullingOver(u, p, now)) return;
                double tx, tz;
                boolean stopped;
                if (p != null) {
                    Car in = plugin.jobs.riding(p);
                    tx = p.getX();
                    tz = p.getZ();
                    stopped = in == null || Math.abs(in.speed) < 0.05;
                } else if (s != null) {
                    if (s.state == DRIVING && s.car != null) {
                        tx = s.car.x;
                        tz = s.car.z;
                        d.chaseCar = s.car;
                        stopped = false;
                    } else {
                        tx = s.x;
                        tz = s.z;
                        d.chaseCar = null;
                        stopped = true;
                    }
                } else {
                    leave(u);
                    return;
                }
                if (s != null && s.state != DRIVING && d.chaseCar == null && d.chasePlayer == null) {
                    // after someone on foot: drive to where they are
                    plugin.traffic.chaseSpot(c, tx, tz);
                }
                double dist = Math.hypot(tx - c.x, tz - c.z);
                // shots at the tyres of the car they chase, out of the window: from wanted level 3, an NPC car thief
                // too, the armed response team always
                Car quarryCar = p != null ? plugin.jobs.riding(p) : s != null && s.state == DRIVING ? s.car : null;
                if (quarryCar != null && now >= u.tyreAt && dist < 30 && Math.abs(quarryCar.speed) > 0.1
                        && (p == null || level(p) >= cfg("tyre-shots-from-level", 3) || "swat".equals(u.kind))) {
                    u.tyreAt = now + 30 + random.nextInt(30);
                    shootTyres(u, quarryCar, p, dist);
                }
                // as close as the roads go (someone in a plaza or a park): pull up and go on foot
                Roads.Graph rg = stopped || "swat".equals(u.kind) ? plugin.roads.graphIfAny(c.bukkitWorld(plugin)) : null;
                double gap = rg == null ? 0 : roadGap(rg, tx, tz);
                // the armed response van stops short of them and the team piles out of the back
                if ("swat".equals(u.kind) && p != null && c.spawned() && (dist < 30 || stopped && dist < gap + 8 && dist < 44)
                        && (stopped || quarryCar != null && Math.abs(quarryCar.speed) < 0.3)) {
                    d.parked = true;
                    if (Math.abs(c.speed) < 0.2) deploy(u, now);
                    break;
                }
                if (stopped && c.spawned()) {
                    if (dist < 14 || dist < gap + 8 && dist < 44) {
                        d.parked = true;
                        if (Math.abs(c.speed) < 0.2) getOut(u, now);
                    }
                }
            }
            case TAKE -> {
                if (now - u.stateAt > 20 * cfg("take-in-seconds", 12)) {
                    if (u.prisoner != null) {
                        Player p = plugin.getServer().getPlayer(u.prisoner);
                        Held h = held.get(u.prisoner);
                        if (p != null && h != null) {
                            p.showTitle(Title.title(Component.text("Taken in", NamedTextColor.WHITE), Component.text("to " + stationName(), NamedTextColor.GRAY),
                                    Title.Times.times(Duration.ofMillis(600), Duration.ofMillis(1200), Duration.ofMillis(600))));
                            if (p.isInsideVehicle()) {
                                h.stage = "book";
                                p.leaveVehicle();
                            }
                            book(p, h);
                        }
                        u.prisoner = null;
                    }
                    if (u.prisonerSuspect != null) {
                        removeSuspect(u.prisonerSuspect);
                        u.prisonerSuspect = null;
                    }
                    leave(u);
                }
            }
            case LEAVE -> {
                dropUnit(u);
            }
            default -> {
            }
        }
    }

    /** The officer jumps out (leaving the door open) to go after someone on foot. */
    private void getOut(Unit u, int now) {
        Car c = u.car;
        Traffic.Driver d = plugin.traffic.driver(c);
        Mannequin m = u.officer;
        if (m == null || !m.isValid() || d == null) return;
        d.parked = true;
        c.pursuit = false;
        c.controls.clear();
        if (m.getVehicle() != null) m.leaveVehicle();
        double[] p = c.at(plugin.catalog, 8 + (c.lay(plugin.catalog).width / 2 + 8), 0, c.lay(plugin.catalog).seats.getFirst()[2]);
        double gy = Car.groundAt(c.bukkitWorld(plugin), p[0], p[2], c.y + 1);
        u.ox = p[0];
        u.oy = gy;
        u.oz = p[2];
        m.teleport(new Location(c.bukkitWorld(plugin), p[0], gy, p[2], c.yaw - 90, 0));
        m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, OFFICER);
        int door = plugin.cars.doorOf(c, 0);
        c.swing(plugin, door, true);
        c.doorCloseAt[door] = 0; // in a rush: the door stays open
        u.state = OUT;
        u.stateAt = now;
        u.warned = false;
        u.breakAt = 0;
        Player t = targetPlayer(u);
        if (t != null) t.sendMessage(Component.text("Police: ", NamedTextColor.BLUE).append(Component.text("Police! Stay where you are!", NamedTextColor.WHITE)));
    }

    /** Every tick: an officer on foot runs to whoever they're after, tases, cuffs; or walks back to the car. */
    private void moveOfficer(Unit u, int now) {
        if (u.state != OUT && u.state != BACK) return;
        Mannequin m = u.officer;
        if (m == null || !m.isValid() || u.car == null || !u.car.spawned()) {
            dropUnit(u);
            return;
        }
        World w = m.getWorld();
        if (u.state == BACK) {
            double[] p = u.car.at(plugin.catalog, 8 + (u.car.lay(plugin.catalog).width / 2 + 8), 0, u.car.lay(plugin.catalog).seats.getFirst()[2]);
            double dist = Math.hypot(p[0] - u.ox, p[2] - u.oz);
            if (dist < 1.2 || now - u.stateAt > 20 * 20) {
                getIn(u, now);
                return;
            }
            walk(m, u, p[0], p[2], 0.22);
            return;
        }
        Player t = targetPlayer(u);
        Suspect s = u.targetSuspect;
        double tx, tz;
        if (t != null && u.ticket != null) { // a traffic stop: to the driver's window with the ticket book
            Car in = plugin.jobs.riding(t);
            double dist = Math.hypot(t.getX() - u.ox, t.getZ() - u.oz);
            if (t.getWorld() != w || in != null && Math.abs(in.speed) > 0.25 || dist > 30 || in == null && dist > 8 && moved.getOrDefault(t.getUniqueId(), 0.0) > 0.12) {
                failedToStop(u, t);
                return;
            }
            if (dist < 2.6) {
                face(m, new double[]{u.ox, u.oy, u.oz}, t);
                writeTicket(u, t);
                back(u, now);
                return;
            }
            walk(m, u, t.getX(), t.getZ(), 0.16);
            return;
        }
        if (t != null) {
            if (t.getWorld() != w || isHeld(t) && held.get(t.getUniqueId()).unit != u || level(t) <= 0 && !isHeld(t)) {
                back(u, now);
                return;
            }
            tx = t.getX();
            tz = t.getZ();
        } else if (s != null && suspects.contains(s) && s.m != null && s.m.isValid()) {
            if (s.state == CUFFED && s.takenBy == u) { // walking them to the car
                double[] p = u.car.at(plugin.catalog, 8 - (u.car.lay(plugin.catalog).width / 2 + 8), 0, u.car.lay(plugin.catalog).seats.get(Math.min(3, u.car.lay(plugin.catalog).seats.size() - 1))[2]);
                if (Math.hypot(p[0] - u.ox, p[2] - u.oz) < 1.5) {
                    int seat = backSeat(u.car);
                    if (seat >= 0) {
                        int door = plugin.cars.doorOf(u.car, seat);
                        u.car.swing(plugin, door, true);
                        u.car.doorCloseAt[door] = now + 16;
                        s.m.teleport(u.car.seat(plugin, seat).getLocation());
                        u.car.seat(plugin, seat).addPassenger(s.m);
                    }
                    s.state = IN_CAR;
                    s.car = u.car;
                    u.prisonerSuspect = s;
                    back(u, now);
                    return;
                }
                walk(m, u, p[0], p[2], 0.14);
                return;
            }
            if (s.state == CUFFED || s.state == IN_CAR) {
                back(u, now);
                return;
            }
            tx = s.x;
            tz = s.z;
        } else {
            back(u, now);
            return;
        }
        double dist = Math.hypot(tx - u.ox, tz - u.oz);
        if (dist > 48 || now - u.stateAt > 20 * 45) { // got away on foot: back to the car and after them again
            back(u, now);
            return;
        }
        boolean running = t != null && moved.getOrDefault(t.getUniqueId(), 0.0) > 0.05;
        // they shot at the police: officers draw their pistols and shoot back until the suspect is down
        if (t != null && now - shotPolice.getOrDefault(t.getUniqueId(), -999999) < 20 * cfg("return-fire-seconds", 60)
                && dist > 1.8 && dist < 30 && t.getHealth() > cfgD("swat-stop-health", 6)) {
            m.getEquipment().setItemInMainHand(plugin.guns.item("pistol"));
            double[] at = {u.ox, u.oy, u.oz};
            face(m, at, t);
            if (now >= u.taseAt) {
                u.taseAt = now + 16 + random.nextInt(10);
                squadFire(m, at, t, dist, now);
            }
            if (dist > 10) walk(m, u, tx, tz, 0.14);
            return;
        }
        if (t != null) {
            // first the gun (or taser) comes out: "hands up!", and a moment to give up
            if (!u.warned && dist < cfgD("surrender-distance", 12)) {
                u.warned = true;
                u.warnAt = now;
                m.getEquipment().setItemInMainHand(plugin.guns.item(level(t) >= 3 ? "pistol" : "taser"));
                if (!plugin.medical.isDowned(t)) // (holding sneak while down means giving up: no crouch title then)
                    t.showTitle(Title.title(Component.text("POLICE! HANDS UP!", NamedTextColor.RED), Component.text("Crouch (sneak) to give yourself up", NamedTextColor.GRAY),
                            Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2000), Duration.ofMillis(400))));
                say(t, "Police", "Police! Hands up! Get down on the ground!");
            }
            // they don't storm buildings: they wait outside and call them out
            boolean inside = indoors(t);
            if (inside && now >= u.callOutAt) {
                u.callOutAt = now + 100;
                say(t, "Police", "We know you're in there. Come out with your hands up!");
            }
            boolean aiming = u.warned && now - u.warnAt < 20 * cfg("surrender-seconds", 3);
            if (inside && dist > 1.8 || aiming) {
                face(m, new double[]{u.ox, u.oy, u.oz}, t);
                if (running && !inside && dist < 7 && now >= u.taseAt && !isStunned(t)) {
                    u.taseAt = now + 120;
                    dart(w, u.ox, u.oy + 1.4, u.oz, t.getX(), t.getY() + 1, t.getZ());
                    t.getWorld().playSound(t.getLocation(), "realmcity:gun.taser", SoundCategory.PLAYERS, 1f, 1f);
                    stun(t, 70);
                }
                return;
            }
            if (dist > 2.5) u.breakAt = 0;
        }
        if (t != null && dist < 7 && dist > 1.6 && now >= u.taseAt && !isStunned(t) && running) {
            u.taseAt = now + 120;
            dart(w, u.ox, u.oy + 1.4, u.oz, t.getX(), t.getY() + 1, t.getZ());
            t.getWorld().playSound(t.getLocation(), "realmcity:gun.taser", SoundCategory.PLAYERS, 1f, 1f);
            stun(t, 70);
        }
        if (dist < 1.8) {
            if (plugin.ticks() - officerHitAt.getOrDefault(m.getUniqueId(), -9999) < cfg("officer-stagger-ticks", 30)) return; // just hit: staggering
            if (t != null && (isStunned(t) || moved.getOrDefault(t.getUniqueId(), 0.0) < 0.06 || t.isSneaking()
                    || !u.squad.isEmpty() && t.getHealth() <= cfgD("swat-stop-health", 6))) {
                Car in = plugin.jobs.riding(t);
                if (in != null && in.locked && !in.windowSmashed) { // locked in: smash the window first
                    if (u.breakAt == 0) {
                        u.breakAt = now + 20 * cfg("window-seconds", 3);
                        t.sendActionBar(Component.text("The officer is smashing your window!", NamedTextColor.RED));
                    }
                    if (now % 10 == 0) w.playSound(t.getLocation(), Sound.BLOCK_GLASS_HIT, SoundCategory.PLAYERS, 1.2f, 0.8f);
                    face(m, new double[]{u.ox, u.oy, u.oz}, t);
                    if (now < u.breakAt) return;
                    in.windowSmashed = true;
                    in.locked = false;
                    w.playSound(t.getLocation(), Sound.BLOCK_GLASS_BREAK, SoundCategory.PLAYERS, 1.5f, 1f);
                    w.spawnParticle(Particle.BLOCK, t.getLocation().add(0, 1, 0), 30, 0.4, 0.3, 0.4, Material.GLASS.createBlockData());
                }
                arrestByUnit(u, t, now);
                return;
            }
            if (s != null && (s.state == SURRENDER || s.stunUntil > now || s.state == WAIT || now >= s.tiredAt)) {
                cuffSuspect(s, null);
                s.takenBy = u;
                w.playSound(s.m.getLocation(), "realmcity:police.cuffs", SoundCategory.PLAYERS, 1f, 1f);
                return;
            }
        }
        walk(m, u, tx, tz, dist > 3 && (running || t == null) ? 0.24 : 0.12);
    }

    /** A roof over their head: inside a building (or under a bridge). */
    static boolean indoors(Player t) {
        if (t.isInsideVehicle()) return false;
        Location l = t.getLocation();
        return l.getWorld().getHighestBlockYAt(l) > l.getY() + 1.5;
    }

    // ---------------------------------------------------------------------------------------------- guns are illegal

    /** Gun zones: at the gun dealer, and the spots staff mark (ranges). Homes come with houses. */
    boolean gunZone(Location l) {
        Location dealer = plugin.services.get("guns");
        if (dealer != null && dealer.getWorld() == l.getWorld() && dealer.distance(l) < cfgD("gun-dealer-radius", 16)) return true;
        for (String z : plugin.getConfig().getStringList("police.gun-zones")) {
            String[] v = z.split(",");
            if (v.length >= 4 && v[0].equals(l.getWorld().getName())
                    && Math.hypot(Double.parseDouble(v[1]) - l.getX(), Double.parseDouble(v[2]) - l.getZ()) < Double.parseDouble(v[3])) return true;
        }
        return false;
    }

    private boolean carriesGun(Player p) {
        for (ItemStack it : p.getInventory().getContents()) if (plugin.guns.def(it) != null) return true;
        return false;
    }

    /** Every half second: a gun out near the police is an arrest; a hidden one may be found in a search. */
    private void gunLaw(Player p, int now) {
        UUID id = p.getUniqueId();
        if (onDuty(p) || exempt(p) || isHeld(p) || !inCity(p)) return;
        Integer due = searchDue.get(id);
        if (due != null) {
            if (now < due) return;
            searchDue.remove(id);
            if (carriesGun(p)) {
                say(p, "Police", "A gun! You're under arrest.");
                offence(p, "carrying a gun", 2, false);
            } else say(p, "Police", "You're clear. Move along.");
            return;
        }
        if (!carriesGun(p) || gunZone(p.getLocation())) return;
        Wanted w = wanted.get(id);
        if (w != null && w.crimes.contains("carrying a gun")) return;
        if (plugin.guns.holding(p) && policeNear(p.getLocation(), cfgD("gun-seen-distance", 20))) {
            offence(p, "carrying a gun", 2, false);
            return;
        }
        // hidden: an officer close by may stop and search them now and then
        if (w == null && now >= searchAt.getOrDefault(id, 0) && policeNear(p.getLocation(), cfgD("search-distance", 8))) {
            searchAt.put(id, now + 20 * cfg("search-every-seconds", 60));
            if (random.nextDouble() < cfgD("search-chance", 0.35)) {
                searchDue.put(id, now + 60);
                stun(p, 60);
                say(p, "Police", "Stop right there. We're going to search you.");
            }
        }
    }

    /** Behind the wheel with no car licence: if the police see it, that car goes to the impound when they're caught. */
    private void licenceCheck(Player p) {
        Car c = plugin.jobs.riding(p);
        if (c == null || c.npc || plugin.licences.has(p, "B") || "scooter".equals(c.lay(plugin.catalog).kind) || !c.seat(plugin, 0).getPassengers().contains(p) || exempt(p)) return;
        if (!policeNear(p.getLocation(), cfgD("licence-seen-distance", 24))) return;
        if (unlicensed.containsKey(p.getUniqueId()) || stopping(p)) return;
        unlicensed.put(p.getUniqueId(), c);
        minor(p, c, "driving without a licence", cfg("fines.no-licence", 500), 0, true);
    }

    // ---------------------------------------------------------------------------------------------- traffic stops

    /** Being pulled over for a ticket now. */
    boolean stopping(Player p) {
        for (Unit u : units) if (u.ticket != null && p.getUniqueId().equals(u.targetPlayer)) return true;
        return false;
    }

    /**
     * A minor traffic offence the police saw (speeding, a red light, no licence): a police car pulls in behind with its
     * lights on and the driver has pull-over-seconds to stop. The officer walks to the window and writes a ticket: a
     * fine and licence points, or with no licence a fine and the car goes to the impound. No taser, no arrest. Driving
     * off makes it "failing to stop": wanted, a chase as before. Someone already wanted just gets it added.
     */
    void minor(Player p, Car car, String crime, long fine, int points, boolean noLicence) {
        if (exempt(p) || onDuty(p)) return;
        if (level(p) > 0 || !plugin.getConfig().getBoolean("police.traffic-stops", true)) {
            offence(p, crime, 1, false);
            return;
        }
        if (stopping(p)) return;
        int now = plugin.ticks();
        ticketAt.put(p.getUniqueId(), now);
        Location near = p.getLocation();
        Unit u = dispatch(near, 25, 70, null, near, 22);
        if (u == null) u = dispatch(near, 15, 110, null, null, 0);
        if (u == null) { // no road to send a car along: the old way
            offence(p, crime, 1, false);
            return;
        }
        u.targetPlayer = p.getUniqueId();
        u.ticket = crime;
        u.fine = fine;
        u.points = points;
        u.noLicence = noLicence;
        Traffic.Driver d = plugin.traffic.driver(u.car);
        d.chasePlayer = p.getUniqueId();
        d.pullOver = true;
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.7f, 0.9f);
        p.showTitle(Title.title(Component.empty(), Component.text("Police: " + crime + ". Pull over.", NamedTextColor.GOLD),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2200), Duration.ofMillis(400))));
        plugin.tell(p, "The police saw that: " + crime + ". A police car is coming to pull you over. Stop at the kerb and wait in the car: "
                + "it's a ticket (" + Money.fmt(fine) + (points > 0 ? ", " + points + " licence points" : "") + (noLicence ? ", and the car goes to the impound" : "")
                + "), not an arrest. Drive off and you're wanted for failing to stop.");
        plugin.getLogger().info("Traffic stop: " + p.getName() + " for " + crime + " (police car " + u.car.id + ")");
    }

    /** Every tick of a traffic stop's police car while it drives up: the countdown, and failing to stop. True to stop
     *  the usual chase code for this tick. */
    private boolean pullingOver(Unit u, Player p, int now) {
        Car in = plugin.jobs.riding(p);
        double dist = Math.hypot(p.getX() - u.car.x, p.getZ() - u.car.z);
        if (u.closeAt == 0 && dist < 35) u.closeAt = now;
        boolean stopped = in == null || Math.abs(in.speed) < 0.05;
        int limit = 20 * cfg("pull-over-seconds", 15);
        if (u.closeAt > 0 && !stopped && (now - u.closeAt > limit || dist > 120)) {
            failedToStop(u, p);
            return true;
        }
        if (u.closeAt > 0 && !stopped && now - u.toldAt >= 20) {
            u.toldAt = now;
            p.sendActionBar(Component.text("Police: pull over and stop (" + Math.max(0, (limit - (now - u.closeAt)) / 20) + " s)", NamedTextColor.GOLD));
        }
        return false;
    }

    /** They drove (or ran) off from a traffic stop: wanted, and the chase is on. */
    private void failedToStop(Unit u, Player p) {
        String crime = u.ticket;
        u.ticket = null;
        Traffic.Driver d = plugin.traffic.driver(u.car);
        if (d != null) d.pullOver = false;
        offence(p, "failing to stop", cfg("fail-to-stop-wanted", 2), false);
        Wanted w = wanted.get(p.getUniqueId());
        if (w != null && crime != null) w.crimes.add(crime);
        plugin.getLogger().info("Failed to stop: " + p.getName() + " (" + crime + ")");
    }

    /** The officer at the window: the fine, the points (too many and the licence is suspended), the receipt. */
    private void writeTicket(Unit u, Player p) {
        String crime = u.ticket;
        u.ticket = null;
        Traffic.Driver d = plugin.traffic.driver(u.car);
        if (d != null) d.pullOver = false;
        ticketAt.put(p.getUniqueId(), plugin.ticks());
        long fine = u.fine, paid = Math.min(fine, Math.max(0, plugin.money.cash(p)));
        if (paid > 0) plugin.money.take(p, paid);
        String extra = "";
        if (u.points > 0 && plugin.money.has(p, "B")) {
            int total = plugin.money.addPoints(p, u.points);
            int ban = cfg("licence-points-ban", 12);
            if (total >= ban) {
                plugin.money.revoke(p, "B");
                plugin.money.revoke(p, "theory:B");
                plugin.money.addPoints(p, -total);
                extra = " That's " + total + " points: your car licence is suspended. Take the tests again at the driving school (phone, Licences).";
                plugin.getLogger().info("Licence suspended: " + p.getName() + " (" + total + " points)");
            } else extra = " You have " + total + " of " + ban + " points: at " + ban + " your licence is suspended.";
        }
        Car car = plugin.jobs.riding(p);
        if (u.noLicence) {
            Car bad = unlicensed.remove(p.getUniqueId());
            if (bad == null) bad = car;
            if (bad != null && p.getUniqueId().toString().equals(bad.owner) && !bad.work) {
                Car imp = bad;
                if (car == imp) p.leaveVehicle();
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> impound(imp), 40);
                extra += " Your car is going to the impound lot.";
            }
        }
        ItemStack it = new ItemStack(Material.PAPER);
        String when = new java.text.SimpleDateFormat("d MMM HH:mm").format(new java.util.Date());
        it.editMeta(m -> {
            m.setItemModel(new org.bukkit.NamespacedKey("realmcity", "ticket"));
            m.itemName(Component.text("Traffic ticket", NamedTextColor.GOLD));
            m.setMaxStackSize(1);
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(crime, NamedTextColor.WHITE));
            lore.add(Component.text("Fine " + Money.fmt(fine) + (paid < fine ? " (paid " + Money.fmt(paid) + ")" : " (paid)"), NamedTextColor.GRAY));
            if (u.points > 0) lore.add(Component.text(u.points + " licence points", NamedTextColor.GRAY));
            if (u.noLicence) lore.add(Component.text("No licence: vehicle impounded", NamedTextColor.GRAY));
            lore.add(Component.text(when + ", Realm City Police", NamedTextColor.DARK_GRAY));
            m.lore(lore);
        });
        p.getInventory().addItem(it);
        p.getWorld().playSound(p.getLocation(), "realmcity:police.ticket", SoundCategory.PLAYERS, 1f, 1f);
        say(p, "Police", "That was " + crime + ". Here's your ticket. Drive safely.");
        plugin.tell(p, "Ticket: " + crime + ". Fine " + Money.fmt(fine) + (paid < fine ? " (you only had " + Money.fmt(paid) + ")" : "") + "."
                + (u.points > 0 && plugin.money.has(p, "B") ? " " + u.points + " licence points." : "") + extra);
        plugin.getLogger().info("Ticket: " + p.getName() + " for " + crime + ", fine " + paid + "/" + fine + (u.points > 0 ? ", " + u.points + " points" : "") + (u.noLicence ? ", no licence" : ""));
    }

    /** Takes a car to the impound lot: the owner pays the fine (phone, My car) to drive it away. */
    void impound(Car c) {
        Location lot = first("impound", "police");
        if (lot == null) lot = plugin.city.spawn();
        Location kerb = lot == null ? null : plugin.jobs.kerbNear(lot);
        if (kerb == null) return;
        c.impoundFine = cfg("impound-fine", 2000);
        c.locked = true;
        plugin.cars.moveTo(c, kerb);
        plugin.cars.save();
        Player o = c.owner == null ? null : plugin.getServer().getPlayer(UUID.fromString(c.owner));
        if (o != null) plugin.deny(o, "Your car was impounded for driving without a licence. Pay " + Money.fmt(c.impoundFine)
                + " in your phone (My car) and pick it up at the " + (Services.NAMES.get(plugin.services.get("impound") != null ? "impound" : "police")) + ".");
        plugin.getLogger().info("Impounded car " + c.id + " of " + c.owner);
    }

    private void dart(World w, double x0, double y0, double z0, double x1, double y1, double z1) {
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(250, 220, 40), 0.6f);
        double len = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        for (double t = 0; t < len; t += 0.4) {
            double k = t / len;
            w.spawnParticle(Particle.DUST, x0 + (x1 - x0) * k, y0 + (y1 - y0) * k, z0 + (z1 - z0) * k, 1, 0, 0, 0, 0, dust);
        }
    }

    private void arrestByUnit(Unit u, Player t, int now) {
        Held h = hold(t, wanted.get(t.getUniqueId()));
        h.unit = u;
        if (t.isInsideVehicle()) t.leaveVehicle();
        t.getWorld().playSound(t.getLocation(), "realmcity:police.cuffs", SoundCategory.PLAYERS, 1f, 1f);
        int seat = backSeat(u.car);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!t.isOnline() || held.get(t.getUniqueId()) != h || !u.car.spawned()) return;
            int door = plugin.cars.doorOf(u.car, Math.max(seat, 2));
            u.car.swing(plugin, door, true);
            u.car.doorCloseAt[door] = plugin.ticks() + 16;
            if (seat >= 0) {
                t.teleport(u.car.seat(plugin, seat).getLocation());
                u.car.seat(plugin, seat).addPassenger(t);
                h.stage = "car";
            } else h.stage = "book";
        }, 2);
        plugin.deny(t, "You're under arrest. The police are taking you in.");
        plugin.getLogger().info("Arrested by NPC police: " + t.getName() + " (level " + h.level + ")");
        u.prisoner = t.getUniqueId();
        back(u, now);
    }

    private void back(Unit u, int now) {
        u.state = BACK;
        u.stateAt = now;
    }

    /** The officer is back behind the wheel: the door shuts, and on with the chase or off to the station. */
    private void getIn(Unit u, int now) {
        Car c = u.car;
        Mannequin m = u.officer;
        Traffic.Driver d = plugin.traffic.driver(c);
        if (d == null || m == null || !m.isValid()) {
            dropUnit(u);
            return;
        }
        m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "driver");
        clearSquad(u); // the team climbs in the back
        if (c.rider(0) == null) c.seat(plugin, 0).addPassenger(m);
        c.npcDriver = m;
        int door = plugin.cars.doorOf(c, 0);
        c.doorCloseAt[door] = now + 4;
        d.parked = false;
        if (u.prisoner != null || u.prisonerSuspect != null) {
            u.state = TAKE;
            c.siren = false;
            c.pursuit = false;
            d.chaseCar = null;
            d.chasePlayer = null;
            d.route = null;
        } else u.state = CHASE;
        u.stateAt = now;
    }

    /** Back to patrol: the unit drives off and goes the way of all NPC traffic. */
    private void leave(Unit u) {
        Traffic.Driver d = u.car == null ? null : plugin.traffic.driver(u.car);
        if (u.state == OUT || u.state == BACK) {
            u.prisoner = null;
            getIn(u, plugin.ticks());
        }
        if (d != null) {
            d.chaseCar = null;
            d.chasePlayer = null;
            d.parked = false;
            d.keep = false;
            d.route = null;
            d.anchorTick = 0; // the time it stood parked doesn't count as stuck: it drives off from here
        }
        if (u.car != null) {
            u.car.siren = false;
            u.car.pursuit = false;
        }
        u.state = LEAVE;
    }

    private void dropUnit(Unit u) {
        units.remove(u);
        clearSquad(u);
        if (u.car != null) {
            Traffic.Driver d = plugin.traffic.driver(u.car);
            if (d != null) d.keep = false;
        }
    }

    // ---------------------------------------------------------------------------------------------- armed police

    /** A shot out of a police car's window at the tyres of the car it chases (if it can see them). */
    private void shootTyres(Unit u, Car target, Player p, double dist) {
        Car c = u.car;
        World w = c.bukkitWorld(plugin);
        if (w == null || !target.spawned()) return;
        Catalog cat = plugin.catalog;
        java.util.List<Integer> whole = new ArrayList<>();
        for (int i = 0; i < target.lay(cat).wheels.size(); i++) if (target.flat == null || !target.flat[i]) whole.add(i);
        if (whole.isEmpty()) return;
        int wheel = whole.get(random.nextInt(whole.size()));
        double[] from = c.at(cat, 12, 13, 12), wc = target.lay(cat).wheels.get(wheel), to = target.at(cat, wc[0], wc[1], wc[2]);
        if (!clearShot(w, from, to)) return;
        boolean swat = "swat".equals(u.kind);
        w.playSound(new Location(w, from[0], from[1], from[2]), swat ? "realmcity:gun.carbine" : "realmcity:gun.pistol", SoundCategory.PLAYERS, 1.8f, 1f);
        tracer(w, from, to);
        if (random.nextDouble() < (swat ? 0.45 : 0.32) - dist * 0.005) {
            target.burst(plugin, wheel);
            if (p != null && target.flats() == 1) p.sendActionBar(Component.text("The police shot out a tyre!", NamedTextColor.RED));
        }
    }

    private boolean clearShot(World w, double[] from, double[] to) {
        org.bukkit.util.Vector dir = new org.bukkit.util.Vector(to[0] - from[0], to[1] - from[1], to[2] - from[2]);
        double len = dir.length();
        if (len < 0.5) return true;
        return w.rayTraceBlocks(new Location(w, from[0], from[1], from[2]), dir.normalize(), len - 0.3, org.bukkit.FluidCollisionMode.NEVER, true) == null;
    }

    private void tracer(World w, double[] from, double[] to) {
        double len = Math.sqrt(Math.pow(to[0] - from[0], 2) + Math.pow(to[1] - from[1], 2) + Math.pow(to[2] - from[2], 2));
        for (double t = 0.8; t < len; t += 0.7) {
            double k = t / len;
            w.spawnParticle(Particle.CRIT, from[0] + (to[0] - from[0]) * k, from[1] + (to[1] - from[1]) * k, from[2] + (to[2] - from[2]) * k, 1, 0, 0, 0, 0);
        }
    }

    /** The armed response team gets out: the driver goes for the arrest, three more come out of the back with
     *  carbines and cover them. */
    private void deploy(Unit u, int now) {
        Car c = u.car;
        getOut(u, now);
        if (u.state != OUT) return;
        World w = c.bukkitWorld(plugin);
        if (u.squad.isEmpty()) for (int i = 0; i < 3; i++) {
            double[] at = c.at(plugin.catalog, 8 + (i - 1) * 8, 0, -22);
            double gy = Car.groundAt(w, at[0], at[2], c.y + 1);
            Mannequin m = person(w, new Location(w, at[0], gy, at[2], c.yaw + 180, 0), OFFICER);
            armour(m);
            u.squad.add(m);
            u.squadAt.add(new double[]{at[0], gy, at[2], now + 10 + random.nextInt(20)});
        }
        int door = plugin.cars.doorOf(c, 1);
        c.swing(plugin, door, true);
        c.doorCloseAt[door] = 0;
        Player t = targetPlayer(u);
        if (t != null) t.sendMessage(Component.text("Armed police: ", NamedTextColor.DARK_RED).append(Component.text("Armed police! Get on the ground!", NamedTextColor.WHITE)));
        plugin.getLogger().info("Armed police out of van " + c.id);
    }

    /** Every tick: the armed team spreads out round the person they're after, keeps about 7 blocks off and fires
     *  (at the tyres if they're in a car; at them, until they're down to swat-stop-health, if they're on foot); once
     *  the arrest is made or the chase moves on they climb back into the van. */
    private void moveSquad(Unit u, int now) {
        Player t = targetPlayer(u);
        World w = u.car.bukkitWorld(plugin);
        boolean done = u.state != OUT || t == null || t.getWorld() != w || isHeld(t) || level(t) <= 0;
        for (int i = u.squad.size() - 1; i >= 0; i--) {
            Mannequin m = u.squad.get(i);
            double[] at = u.squadAt.get(i);
            if (!m.isValid()) {
                u.squad.remove(i);
                u.squadAt.remove(i);
                continue;
            }
            if (done) {
                double[] door = u.car.at(plugin.catalog, 8, 0, -22);
                if (Math.hypot(door[0] - at[0], door[2] - at[2]) < 1.5) {
                    m.remove();
                    u.squad.remove(i);
                    u.squadAt.remove(i);
                } else step(m, at, door[0] - at[0], door[2] - at[2], 0.24, true);
                continue;
            }
            // each takes their own angle round them, so they come from different sides
            double ang = Math.toRadians(t.getYaw() + 90 + i * 120);
            double gx = t.getX() + Math.cos(ang) * 7, gz = t.getZ() + Math.sin(ang) * 7;
            double dist = Math.hypot(t.getX() - at[0], t.getZ() - at[2]);
            if (Math.hypot(gx - at[0], gz - at[2]) > 1.5) step(m, at, gx - at[0], gz - at[2], dist > 14 ? 0.27 : 0.17, true);
            else face(m, at, t);
            if (now >= at[3] && dist < 26) {
                at[3] = now + 12 + random.nextInt(14);
                squadFire(m, at, t, dist, now);
            }
        }
    }

    private void face(Mannequin m, double[] at, Player t) {
        float yaw = (float) Math.toDegrees(Math.atan2(-(t.getX() - at[0]), t.getZ() - at[2]));
        m.teleport(new Location(m.getWorld(), at[0], at[1], at[2], yaw, 0));
        m.setBodyYaw(yaw);
    }

    private void squadFire(Mannequin m, double[] at, Player t, double dist, int now) {
        World w = m.getWorld();
        Car in = plugin.jobs.riding(t);
        double[] from = {at[0], at[1] + 1.45, at[2]};
        double[] to = in != null ? in.at(plugin.catalog, 8, 6, 8) : new double[]{t.getX(), t.getY() + 1.1, t.getZ()};
        if (!clearShot(w, from, to)) return;
        face(m, at, t);
        w.playSound(new Location(w, from[0], from[1], from[2]), "realmcity:gun.carbine", SoundCategory.PLAYERS, 1.8f, 0.95f + random.nextFloat() * 0.1f);
        tracer(w, from, to);
        if (in != null) { // at the car: the tyres, now and then the driver
            if (random.nextDouble() < 0.35) {
                int wheel = random.nextInt(in.lay(plugin.catalog).wheels.size());
                in.burst(plugin, wheel);
            }
            if (random.nextDouble() < 0.1) hurt(t, m, now);
            return;
        }
        if (t.getHealth() <= cfgD("swat-stop-health", 6)) return; // down: hold fire, the cuffs are coming
        double chance = 0.5 - dist * 0.018 - (moved.getOrDefault(t.getUniqueId(), 0.0) > 0.15 ? 0.15 : 0);
        if (random.nextDouble() < chance) hurt(t, m, now);
    }

    private void hurt(Player t, Mannequin by, int now) {
        if (plugin.medical.isDowned(t)) return;
        shotByPolice.put(t.getUniqueId(), now);
        double dmg = cfgD("swat-damage", 3.0);
        if (plugin.jobs.riding(t) == null && t.getHealth() - dmg < cfgD("swat-stop-health", 6) && t.getHealth() > cfgD("swat-stop-health", 6))
            dmg = Math.max(0.5, t.getHealth() - cfgD("swat-stop-health", 6) + 0.5); // they aim to stop, not to kill
        t.damage(dmg, by);
    }

    private void clearSquad(Unit u) {
        for (Mannequin m : u.squad) if (m.isValid()) m.remove();
        u.squad.clear();
        u.squadAt.clear();
    }

    // ---------------------------------------------------------------------------------------------- walking

    private void walk(Mannequin m, Unit u, double tx, double tz, double speed) {
        double[] pos = {u.ox, u.oy, u.oz};
        step(m, pos, tx - u.ox, tz - u.oz, speed, false);
        u.ox = pos[0];
        u.oy = pos[1];
        u.oz = pos[2];
    }

    /** Moves someone on foot along (dx, dz) (or round whatever is in the way), on the ground. */
    private boolean step(Mannequin m, double[] pos, double dx, double dz, double speed, boolean flexible) {
        double len = Math.hypot(dx, dz);
        if (len < 0.05) return true;
        World w = m.getWorld();
        double base = Math.atan2(dz, dx);
        double[] tries = flexible ? new double[]{0, 0.6, -0.6, 1.2, -1.2, 1.8, -1.8} : new double[]{0, 0.5, -0.5, 1.0, -1.0};
        for (double off : tries) {
            double a = base + off, s = Math.min(speed, len);
            double nx = pos[0] + Math.cos(a) * s, nz = pos[2] + Math.sin(a) * s;
            double ny = Car.groundAt(w, nx, nz, pos[1] + 1.2);
            if (Math.abs(ny - pos[1]) > 1.1 || !standable(w, nx, ny, nz)) continue;
            pos[0] = nx;
            pos[1] = ny;
            pos[2] = nz;
            float yaw = (float) Math.toDegrees(Math.atan2(-Math.cos(a), Math.sin(a)));
            m.teleport(new Location(w, nx, ny, nz, yaw, 0));
            m.setBodyYaw(yaw);
            return true;
        }
        return false;
    }

    static boolean standable(World w, double x, double y, double z) {
        Block feet = w.getBlockAt((int) Math.floor(x), (int) Math.floor(y + 0.05), (int) Math.floor(z));
        return feet.isPassable() && !feet.isLiquid() && feet.getRelative(0, 1, 0).isPassable();
    }

    /** A cuffed player walks a step behind their officer. */
    private void follow(Player officer, Player v) {
        if (officer.getWorld() != v.getWorld()) return;
        if (officer.isInsideVehicle()) {
            Car c = plugin.jobs.riding(officer);
            if (c != null) load(officer, c, false);
            return;
        }
        Location o = officer.getLocation();
        double yaw = Math.toRadians(o.getYaw());
        double bx = o.getX() + Math.sin(yaw) * 1.4, bz = o.getZ() - Math.cos(yaw) * 1.4;
        if (Math.hypot(bx - v.getX(), bz - v.getZ()) < 0.6) return;
        double by = Car.groundAt(o.getWorld(), bx, bz, o.getY() + 1.2);
        if (Math.abs(by - o.getY()) > 1.5 || !standable(o.getWorld(), bx, by, bz)) {
            bx = o.getX();
            bz = o.getZ();
            by = o.getY();
        }
        v.teleport(new Location(o.getWorld(), bx, by, bz, o.getYaw(), v.getLocation().getPitch()));
    }

    // ---------------------------------------------------------------------------------------------- suspects

    Suspect suspectOf(Entity e) {
        for (Suspect s : suspects) if (s.m == e) return s;
        return null;
    }

    Mannequin person(World w, Location at, String kind) {
        String skin = Traffic.SKINS[random.nextInt(Traffic.SKINS.length)];
        boolean slim = random.nextBoolean();
        return w.spawn(at, Mannequin.class, mm -> {
            mm.setProfile(ResolvableProfile.resolvableProfile().skinPatch(sp -> sp
                    .body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                    .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
            mm.setImmovable(true);
            mm.setInvulnerable(true);
            mm.setSilent(true);
            mm.setPersistent(false);
            mm.setGravity(false);
            mm.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, kind);
        });
    }

    /** A suspect on foot gets a body where they are, if that part of the city is loaded. */
    private boolean body(Suspect s) {
        if (s.world == null || !s.world.isChunkLoaded((int) Math.floor(s.x) >> 4, (int) Math.floor(s.z) >> 4)) return false;
        s.m = person(s.world, new Location(s.world, s.x, s.y, s.z, s.facing, 0), SUSPECT);
        s.m.setDescription(Component.text(s.state == WAIT ? "Suspect" : s.state == RUN ? "Running" : "Hands up!", NamedTextColor.GOLD));
        return true;
    }

    private static final String[] THIEVES = {"a shoplifter", "a bag snatcher", "a pickpocket", "someone who smashed a shop window"};

    /** Every tick: a suspect on the run moves away from whoever is after them. */
    private void moveSuspect(Suspect s, int now) {
        if (s.m == null || !s.m.isValid()) return;
        if (s.state == CUFFED) {
            Player o = s.officer == null ? null : plugin.getServer().getPlayer(s.officer);
            double ox, oz, oy;
            float oyaw;
            if (o != null) {
                if (o.isInsideVehicle()) {
                    Car c = plugin.jobs.riding(o);
                    if (c != null) load(o, c, false);
                    return;
                }
                ox = o.getX();
                oy = o.getY();
                oz = o.getZ();
                oyaw = o.getYaw();
            } else if (s.takenBy != null && s.takenBy.officer != null) {
                ox = s.takenBy.ox;
                oy = s.takenBy.oy;
                oz = s.takenBy.oz;
                oyaw = s.takenBy.officer.getYaw();
            } else return;
            double yaw = Math.toRadians(oyaw);
            double bx = ox + Math.sin(yaw) * 1.3, bz = oz - Math.cos(yaw) * 1.3;
            if (Math.hypot(bx - s.x, bz - s.z) > 0.4) {
                double by = Car.groundAt(s.m.getWorld(), bx, bz, oy + 1.2);
                if (Math.abs(by - oy) > 1.5) {
                    bx = ox;
                    bz = oz;
                    by = oy;
                }
                s.x = bx;
                s.y = by;
                s.z = bz;
                s.m.teleport(new Location(s.m.getWorld(), bx, by, bz, oyaw, 0));
            }
            return;
        }
        if (s.state != RUN || s.stunUntil > now) return;
        // away from the nearest police
        double px = Double.NaN, pz = 0, best = 1e9;
        Player o = s.officer == null ? null : plugin.getServer().getPlayer(s.officer);
        if (o != null) {
            px = o.getX();
            pz = o.getZ();
            best = Math.hypot(px - s.x, pz - s.z);
        }
        for (Unit u : units) if (u.targetSuspect == s && u.state == OUT) {
            double d = Math.hypot(u.ox - s.x, u.oz - s.z);
            if (d < best) {
                best = d;
                px = u.ox;
                pz = u.oz;
            }
        }
        if (Double.isNaN(px)) return;
        if (best > 45) return; // far enough: catches their breath
        double speed = now >= s.tiredAt ? 0.11 : 0.21;
        double[] pos = {s.x, s.y, s.z};
        step(s.m, pos, s.x - px, s.z - pz, speed, true);
        s.x = pos[0];
        s.y = pos[1];
        s.z = pos[2];
        s.runTicks++;
    }

    /** Every 10 ticks: suspects in a stolen car decide when to bail out; ones nobody is after go. */
    private void suspectTick(Suspect s, int now) {
        if (s.stolen != null && now - s.stolenAt > 400 && plugin.cars.nearestPlayer(s.stolen.bukkitWorld(plugin), s.stolen.x, s.stolen.z) > 12) tow(s);
        if (s.state == DRIVING) {
            Car c = s.car;
            boolean someone = s.officer != null && plugin.getServer().getPlayer(s.officer) != null;
            for (Unit u : units) if (u.targetSuspect == s) someone = true;
            if (c == null || !plugin.cars.cars.containsKey(c.id) || !someone) {
                removeSuspect(s);
                return;
            }
            if (!c.spawned()) return; // out of sight: back when a player comes near
            if (c.fleeing) {
                if (s.anchorAt == 0 || Math.hypot(c.x - s.ax, c.z - s.az) > 3) {
                    s.ax = c.x;
                    s.az = c.z;
                    s.anchorAt = now;
                }
                boolean hemmed = now - s.anchorAt > 120; // not 3 blocks further on in 6 s (boxed in, or rocking to and fro)
                boolean stopped = c.spinTicks > 0 || c.stallTicks > 0 || c.flats() >= 2 && Math.abs(c.speed) < 0.15 || c.stillTicks > 80 || hemmed;
                if (stopped) bailOut(s, now);
            }
            return;
        }
        if (s.m == null || !s.m.isValid()) {
            // someone waiting or on the run far from any player: their body comes (back) when that part is loaded
            if ((s.state == WAIT || s.state == RUN || s.state == SURRENDER) && s.world != null) {
                s.m = null;
                if (!body(s)) {
                    boolean anyone = s.officer != null && plugin.getServer().getPlayer(s.officer) != null;
                    if (!anyone) removeSuspect(s);
                    return;
                }
            } else {
                removeSuspect(s);
                return;
            }
        }
        if (s.state == IN_CAR && s.m.getVehicle() == null && s.car != null && s.car.spawned()) {
            int seat = backSeat(s.car);
            if (seat >= 0) s.car.seat(plugin, seat).addPassenger(s.m);
        }
        if (s.state == SURRENDER) s.m.setDescription(Component.text(s.stunUntil > now ? "Down" : "Hands up!", NamedTextColor.GOLD));
        if (s.state == RUN && now >= s.tiredAt) s.m.setDescription(Component.text("Out of breath", NamedTextColor.GRAY));
        // nobody's business any more
        boolean someone = s.officer != null && plugin.getServer().getPlayer(s.officer) != null;
        for (Unit u : units) if (u.targetSuspect == s || u.prisonerSuspect == s) someone = true;
        if (!someone) removeSuspect(s);
    }

    /** The thief jumps out of the car: hands up, or legs it. */
    private void bailOut(Suspect s, int now) {
        Car c = s.car;
        Traffic.Driver d = plugin.traffic.driver(c);
        if (d != null) {
            d.flee = false;
            d.parked = true;
            d.keep = false;
        }
        c.fleeing = false;
        s.stolen = c;
        s.stolenAt = now;
        Mannequin m = (Mannequin) c.npcDriver;
        double[] p = c.at(plugin.catalog, 8 + (c.lay(plugin.catalog).width / 2 + 8), 0, c.lay(plugin.catalog).seats.getFirst()[2]);
        World w = c.bukkitWorld(plugin);
        double gy = Car.groundAt(w, p[0], p[2], c.y + 1);
        if (m != null && m.isValid()) {
            m.leaveVehicle();
            m.teleport(new Location(w, p[0], gy, p[2], c.yaw + 90, 0));
        } else m = person(w, new Location(w, p[0], gy, p[2]), SUSPECT);
        m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, SUSPECT);
        c.npcDriver = null;
        int door = plugin.cars.doorOf(c, 0);
        c.swing(plugin, door, true);
        c.doorCloseAt[door] = 0;
        s.m = m;
        s.world = w;
        s.facing = c.yaw + 90;
        s.x = p[0];
        s.y = gy;
        s.z = p[2];
        s.tiredAt = now + 20 * (10 + random.nextInt(10));
        boolean give = random.nextDouble() < cfgD("surrender-chance", 0.5) || c.flats() >= 3;
        s.state = give ? SURRENDER : RUN;
        m.setDescription(Component.text(give ? "Hands up!" : "Running", NamedTextColor.GOLD));
        Player o = s.officer == null ? null : plugin.getServer().getPlayer(s.officer);
        if (o != null) plugin.tell(o, give ? "The car has stopped and " + s.name + " gets out with their hands up. Cuff them."
                : "The car has stopped and " + s.name + " jumps out and runs! Catch them (the taser helps).");
        for (Unit u : units) if (u.targetSuspect == s) {
            Traffic.Driver ud = plugin.traffic.driver(u.car);
            if (ud != null) ud.chaseCar = null;
        }
        plugin.getLogger().info("Suspect " + s.name + " bailed out at " + (int) s.x + " " + (int) s.z + (give ? " (surrendered)" : " (running)"));
    }

    /** The stolen car a suspect left in the road goes (towed away). */
    private void tow(Suspect s) {
        Car c = s.stolen;
        s.stolen = null;
        if (c != null && c.npc && plugin.cars.cars.containsKey(c.id) && c != s.car) {
            plugin.traffic.remove(c);
            plugin.getLogger().info("Towed away stolen car " + c.id);
        }
    }

    private void removeSuspect(Suspect s) {
        suspects.remove(s);
        tow(s);
        if (s.m != null && s.m.isValid()) {
            if (s.m.getVehicle() != null) s.m.leaveVehicle();
            s.m.getWorld().spawnParticle(Particle.POOF, s.m.getLocation().add(0, 1, 0), 6, 0.2, 0.4, 0.2, 0.01);
            if (s.state != DRIVING) s.m.remove();
        }
        if (s.car != null && s.state != IN_CAR && plugin.cars.cars.containsKey(s.car.id) && s.car.npc) {
            s.car.fleeing = false;
            Traffic.Driver d = plugin.traffic.driver(s.car);
            if (d != null) {
                d.keep = false;
                d.flee = false;
            }
            if (s.state != DRIVING) plugin.traffic.remove(s.car);
        }
    }

    /** NPC police chasing an NPC car thief through town (no player needed, though players see it). */
    void ambientChase(Location near) {
        World w = near.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (g == null) return;
        Car car = plugin.traffic.spawnAt(w, g, near, 50, 85, null, "flat6", null);
        if (car == null) return;
        Suspect s = stolenCar(car, null);
        Unit u = dispatch(new Location(w, car.x, car.y, car.z), 18, 40, random.nextDouble() < 0.4 ? "interceptor" : null, null, 0);
        if (u == null) {
            removeSuspect(s);
            plugin.traffic.remove(car);
            return;
        }
        u.targetSuspect = s;
        plugin.traffic.driver(u.car).chaseCar = car;
        flee(s);
        plugin.getLogger().info("Car chase: police car " + u.car.id + " after stolen car " + car.id + " near " + (int) car.x + " " + (int) car.z);
    }

    /** Now and then a shooting in the street: an NPC kills a passer-by and runs; NPC police go after them on foot. */
    boolean ambientShooting(Location near) {
        Mannequin victim = plugin.pedestrians.near(near, 70);
        if (victim == null || victim.getLocation().distance(near) < 16) return false;
        World w = victim.getWorld();
        Location vl = victim.getLocation();
        Suspect s = new Suspect();
        s.name = Jobs.NAMES[random.nextInt(Jobs.NAMES.length)];
        s.crime = "murder";
        s.serious = true;
        s.state = RUN;
        double a = random.nextDouble() * Math.PI * 2;
        s.x = vl.getX() + Math.cos(a) * 3;
        s.y = vl.getY();
        s.z = vl.getZ() + Math.sin(a) * 3;
        if (!standable(w, s.x, s.y, s.z)) {
            s.x = vl.getX();
            s.z = vl.getZ();
        }
        s.world = w;
        s.tiredAt = plugin.ticks() + 20 * 25;
        if (!body(s)) return false;
        s.m.getEquipment().setItemInMainHand(plugin.guns.item("pistol"));
        w.playSound(vl, "realmcity:gun.pistol", SoundCategory.PLAYERS, 4f, 1f);
        plugin.crime.kill(victim);
        suspects.add(s);
        Unit u = dispatch(vl, 25, 60, null, null, 0);
        if (u != null) u.targetSuspect = s;
        plugin.getLogger().info("Street shooting near " + vl.getBlockX() + " " + vl.getBlockZ() + (u == null ? " (no police car free)" : ", police car " + u.car.id + " responding"));
        return true;
    }

    private Suspect stolenCar(Car car, UUID officer) {
        Suspect s = new Suspect();
        s.name = Jobs.NAMES[random.nextInt(Jobs.NAMES.length)];
        s.crime = "stealing a car";
        s.serious = true;
        s.officer = officer;
        s.state = DRIVING;
        s.car = car;
        s.x = car.x;
        s.z = car.z;
        s.y = car.y;
        Traffic.Driver d = plugin.traffic.driver(car);
        if (d != null) d.keep = true;
        suspects.add(s);
        return s;
    }

    private void flee(Suspect s) {
        Traffic.Driver d = plugin.traffic.driver(s.car);
        if (d != null) d.flee = true;
        s.car.fleeing = true;
    }

    // ---------------------------------------------------------------------------------------------- roadblocks

    /** Two police cars across the road 45 to 130 blocks ahead of a car, lights on, officers beside them. An NPC
     *  driver's planned lanes come first, then straight on at each junction (and the NPC is sent that way too). */
    boolean roadblockAhead(Car target, Player tell) {
        return roadblockAhead(target, tell, false);
    }

    boolean roadblockAhead(Car target, Player tell, boolean spikes) {
        World w = target.bukkitWorld(plugin);
        Roads.Graph g = w == null ? null : plugin.roads.graphIfAny(w);
        if (g == null) return false;
        List<Roads.Lane> ahead = plugin.traffic.plannedLanes(target);
        int planned = ahead.size();
        if (ahead.isEmpty()) { // a player's car: the road it is on
            Roads.Lane l = plugin.traffic.laneNear(g, target.x, target.z, target.yaw, 10);
            if (l != null) ahead.add(l);
        }
        double total = 0;
        for (Roads.Lane l : ahead) total += l.length;
        while (!ahead.isEmpty() && total < 150 && ahead.size() < 30) {
            Roads.Lane l = ahead.getLast(), best = null;
            double bd = -2;
            for (Roads.Lane n : g.from(l.to.id)) {
                if (n.to.id == l.from.id) continue;
                double dot = n.dx * l.dx + n.dz * l.dz;
                if (dot > bd) {
                    bd = dot;
                    best = n;
                }
            }
            if (best == null) break;
            ahead.add(best);
            total += best.length;
        }
        double run = 0;
        for (int i = 0; i < ahead.size(); i++) {
            Roads.Lane l = ahead.get(i);
            double part = i == 0 ? (1 - Math.max(0, Math.min(1, l.progress(target.x, target.z)))) * l.length : l.length;
            if (i > 0 && run + part / 2 >= 45 && l.length >= 6 && l.edge.ring == 0 && !nearJunction(g, l) && block(w, l, 0.5, spikes)) {
                if (planned > 0 && i >= planned) plugin.traffic.extendRoute(target, ahead.subList(planned, Math.min(ahead.size(), i + 3)));
                if (tell != null) plugin.tell(tell, "Backup: a roadblock is going up ahead of them.");
                return true;
            }
            run += part;
            if (run > 130) break;
        }
        return false;
    }

    /** How far a spot is from the nearest road (a lane's line). */
    private double roadGap(Roads.Graph g, double x, double z) {
        double best = 1e9;
        for (Roads.Lane l : g.lanes()) {
            double t = Math.max(0, Math.min(1, l.progress(x, z)));
            best = Math.min(best, Math.hypot(x - (l.ax + l.dx * l.length * t), z - (l.az + l.dz * l.length * t)));
        }
        return best;
    }

    /** The middle of a lane is in (or right by) a junction or roundabout: no place for a roadblock. */
    private boolean nearJunction(Roads.Graph g, Roads.Lane l) {
        double mx = l.ax + l.dx * l.length / 2, mz = l.az + l.dz * l.length / 2;
        for (Roads.Node n : new Roads.Node[]{l.from, l.to})
            if (g.degree(n.id) >= 3 && Math.hypot(mx - n.x, mz - n.z) < (n.box > 0 ? n.box : plugin.getConfig().getDouble("traffic.junction-half", 7.5)) + 2)
                return true;
        return false;
    }

    private boolean block(World w, Roads.Lane l, double t, boolean spikes) {
        double off = l.edge.lane > 0 ? l.edge.lane : Roads.LANE_OFFSET;
        double rx = -l.dz, rz = l.dx;
        double cx = l.ax + l.dx * l.length * t - rx * off, cz = l.az + l.dz * l.length * t - rz * off; // the middle of the road
        if (!w.isChunkLoaded((int) Math.floor(cx) >> 4, (int) Math.floor(cz) >> 4)) return false;
        Roadblock r = new Roadblock();
        r.until = plugin.ticks() + 20 * cfg("roadblock-seconds", 75);
        for (int side : new int[]{1, -1}) {
            double x = cx + rx * side * 2.3, z = cz + rz * side * 2.3;
            double y = Car.groundAt(w, x, z, l.y(t) + 1.5);
            Car c = plugin.cars.add(null, "black", new Location(w, x, y, z, (float) (l.yaw() + 90 * side), 0), true);
            c.service = "police";
            c.engine = "v8";
            c.spawn(plugin);
            plugin.traffic.park(c);
            int door = plugin.cars.doorOf(c, 0);
            c.swing(plugin, door, true);
            c.doorCloseAt[door] = 0;
            r.cars.add(c);
            double[] p = c.at(plugin.catalog, 8 + (c.lay(plugin.catalog).width / 2 + 10), 0, 4);
            double gy = Car.groundAt(w, p[0], p[2], y + 1);
            Mannequin m = person(w, new Location(w, p[0], gy, p[2], (float) l.yaw() + 180, 0), OFFICER);
            uniform(m);
            r.men.add(m);
        }
        if (spikes) { // a spike strip across the road 14 blocks before it
            double sx = cx - l.dx * 14, sz = cz - l.dz * 14;
            if (w.isChunkLoaded((int) Math.floor(sx) >> 4, (int) Math.floor(sz) >> 4)) {
                double sy = Car.groundAt(w, sx, sz, l.y(t) + 1.5);
                r.sx = sx;
                r.sz = sz;
                r.sdx = l.dx;
                r.sdz = l.dz;
                r.strip = w.spawn(new Location(w, sx, sy + 0.01, sz, (float) l.yaw(), 0), org.bukkit.entity.BlockDisplay.class, b -> {
                    b.setBlock(Material.IRON_BARS.createBlockData());
                    b.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(-3.8f, 0, -0.35f), new org.joml.Quaternionf(), new org.joml.Vector3f(7.6f, 0.16f, 0.7f), new org.joml.Quaternionf()));
                    b.setPersistent(false);
                    b.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "spikes");
                });
            }
        }
        roadblocks.add(r);
        plugin.getLogger().info("Roadblock at " + (int) cx + " " + (int) cz + (r.strip != null ? " with a spike strip" : ""));
        return true;
    }

    /** A car that drives over a spike strip loses its tyres (police cars know where it is and go round). */
    private void spikes(Roadblock r) {
        World w = r.strip.getWorld();
        for (Car c : plugin.cars.cars.values()) {
            if (!c.spawned() || !c.world.equals(w.getName()) || "police".equals(c.service) || c.npc && !c.fleeing) continue;
            double rx = c.x - r.sx, rz = c.z - r.sz;
            if (Math.abs(rx) > 10 || Math.abs(rz) > 10) {
                r.crossing.remove(c.id);
                continue;
            }
            double along = rx * r.sdx + rz * r.sdz, across = Math.abs(rx * -r.sdz + rz * r.sdx);
            Double was = r.crossing.put(c.id, along);
            if (was != null && Math.signum(was) != Math.signum(along) && across < 4.0) {
                for (int i = 0; i < c.lay(plugin.catalog).wheels.size(); i++) c.burst(plugin, i);
                plugin.getLogger().info("Spike strip: car " + c.id + " lost its tyres");
                if (c.rider(0) instanceof Player pl) pl.sendActionBar(Component.text("Spike strip! Your tyres are shredded", NamedTextColor.RED));
            }
        }
    }

    private void removeRoadblock(Roadblock r) {
        roadblocks.remove(r);
        if (r.strip != null) r.strip.remove();
        for (Car c : r.cars) if (plugin.cars.cars.containsKey(c.id)) plugin.traffic.remove(c);
        for (Mannequin m : r.men) if (m.isValid()) m.remove();
    }

    // ---------------------------------------------------------------------------------------------- player police

    String stationName() {
        return plugin.services.get("police") != null ? Services.NAMES.get("police") : "the police post at the plaza";
    }

    private Location station() {
        Location l = plugin.services.get("police");
        return l != null ? l : plugin.city.spawn();
    }

    private void guideToStation(Player p) {
        Location s = plugin.jobs.kerbNear(station());
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Take them to " + stationName(), s.getX(), s.getY(), s.getZ()));
    }

    /** Jobs: a police officer's next call. */
    void newCall(Player p, Jobs.Shift s) {
        World w = p.getWorld();
        Call c = new Call();
        c.start = plugin.ticks();
        // a wanted player near enough comes first
        Player wantedP = null;
        double bd = 600;
        for (UUID id : wanted.keySet()) {
            Player o = plugin.getServer().getPlayer(id);
            if (o == null || o == p || o.getWorld() != w || isHeld(o) || exempt(o)) continue;
            boolean taken = false;
            for (Call x : calls.values()) if (id.equals(x.wanted)) taken = true;
            double d = o.getLocation().distance(p.getLocation());
            if (!taken && d < bd) {
                bd = d;
                wantedP = o;
            }
        }
        String force = forced.remove(p.getUniqueId());
        if (wantedP != null && force == null) {
            c.type = "wanted";
            c.wanted = wantedP.getUniqueId();
            Wanted ww = wanted.get(c.wanted);
            plugin.tell(p, "Call: " + wantedP.getName() + " is wanted for " + String.join(", ", ww.crimes) + " (level " + ww.level
                    + "). The bar leads you to them. Tase them, then cuff them (right-click with the cuffs), and bring them in.");
        } else if ("chase".equals(force) || force == null && random.nextDouble() < cfgD("chase-chance", 0.45)) {
            Roads.Graph g = plugin.roads.graphIfAny(w);
            Car car = g == null ? null : plugin.traffic.spawnAt(w, g, p.getLocation(), 60, 110, null, null, null);
            if (car == null) car = g == null ? null : plugin.traffic.spawnAt(w, g, p.getLocation(), 30, 140, null, null, null);
            if (car != null) {
                c.type = "chase";
                c.suspect = stolenCar(car, p.getUniqueId());
                plugin.tell(p, "Call: a " + car.colour + " car was reported stolen and has been seen nearby. The bar leads you to it. "
                        + "When it runs: stay on its tail (siren on), hit its back corner to spin it (a PIT), or shoot its tyres out. "
                        + "/police backup sets up a roadblock ahead of it.");
            }
        }
        if (c.type == null) { // a thief on foot
            Jobs.Stop at = plugin.jobs.pick(w, p.getX(), p.getZ(), 60, 260, Jobs.BUSINESSES);
            if (at == null) at = plugin.jobs.pick(w, p.getX(), p.getZ(), 40, 400, null);
            if (at == null) {
                plugin.deny(p, "There's nowhere for anything to happen yet.");
                plugin.jobs.end(p, s, true);
                return;
            }
            Suspect sp = new Suspect();
            sp.name = Jobs.NAMES[random.nextInt(Jobs.NAMES.length)];
            sp.crime = THIEVES[random.nextInt(THIEVES.length)];
            sp.officer = p.getUniqueId();
            sp.state = WAIT;
            sp.x = at.x();
            sp.y = at.y();
            sp.z = at.z();
            sp.world = w;
            sp.facing = at.facing() + 180;
            body(sp); // or later, when that part of the city is loaded
            suspects.add(sp);
            c.type = "theft";
            c.suspect = sp;
            c.place = at.place();
            plugin.tell(p, "Call: " + sp.crime + " at " + at.place() + ", " + at.address() + " (" + Math.round(p.getLocation().distance(
                    new Location(w, at.x(), at.y(), at.z()))) + " m). Siren on. They'll run when they see you: catch them (the taser helps) and cuff them.");
        }
        calls.put(p.getUniqueId(), c);
        if (s.car != null) s.car.siren = true;
        p.playSound(p, Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.8f, 1.2f);
    }

    private final Map<UUID, String> forced = new HashMap<>();

    /** Jobs, every 10 ticks while on a police shift. */
    void duty(Player p, Jobs.Shift s, int now) {
        Call c = calls.get(p.getUniqueId());
        if (c == null) return;
        Car car = plugin.jobs.riding(p);
        if (s.car != null) s.car.pursuit = false;
        // delivered at the station?
        Location st = station();
        boolean hasPrisoner = c.suspect != null && c.suspect.state == IN_CAR
                || c.wanted != null && held.containsKey(c.wanted) && "car".equals(held.get(c.wanted).stage);
        if (hasPrisoner) {
            guideToStation(p);
            if (s.car != null) s.car.siren = false;
            Location kerb = plugin.jobs.kerbNear(st);
            if (car != null && Math.hypot(car.x - kerb.getX(), car.z - kerb.getZ()) < 14 && Math.abs(car.speed) < 0.12) deliver(p, s, c);
            return;
        }
        if (c.arrested) { // walking them to the car
            plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Get them in your car", s.car != null ? s.car.x : p.getX(),
                    s.car != null ? s.car.y : p.getY(), s.car != null ? s.car.z : p.getZ()));
            return;
        }
        double tx, ty, tz;
        String label;
        switch (c.type) {
            case "wanted" -> {
                Player v = plugin.getServer().getPlayer(c.wanted);
                if (v == null || level(v) <= 0 && !isHeld(v) || v.getWorld() != p.getWorld() || isHeld(v) && !p.getUniqueId().equals(held.get(c.wanted).officer)) {
                    plugin.tell(p, "Radio: " + (v == null ? "they've vanished" : v.getName() + (isHeld(v) ? " has been caught by someone else" : " isn't wanted any more")) + ". Stand by.");
                    endCall(p, c);
                    s.nextAt = now + 60;
                    return;
                }
                tx = v.getX();
                ty = v.getY();
                tz = v.getZ();
                label = "Wanted: " + v.getName() + " " + "★".repeat(level(v));
                if (s.car != null && car == s.car && Math.hypot(tx - car.x, tz - car.z) < 60) s.car.pursuit = true;
            }
            case "chase", "theft" -> {
                Suspect sp = c.suspect;
                if (sp == null || !suspects.contains(sp)) {
                    plugin.tell(p, "Radio: the suspect got away. Stand by for the next call.");
                    endCall(p, c);
                    s.nextAt = now + 60;
                    return;
                }
                if (sp.state == DRIVING && sp.car != null) {
                    tx = sp.car.x;
                    ty = sp.car.y;
                    tz = sp.car.z;
                    double d = Math.hypot(tx - p.getX(), tz - p.getZ());
                    if (!sp.car.fleeing && d < cfgD("flee-distance", 38)) {
                        flee(sp);
                        c.fleeAt = now;
                        plugin.tell(p, "The driver has seen you and floors it! Chase them.");
                        plugin.getLogger().info("Chase: " + p.getName() + " after stolen car " + sp.car.id);
                    }
                    if (sp.car.fleeing && !c.roadblock && now - c.fleeAt > 20 * cfg("backup-after", 25)) {
                        c.roadblock = roadblockAhead(sp.car, p);
                        if (!c.roadblock) c.fleeAt = now - 20 * (cfg("backup-after", 25) - 5); // try again in 5 s
                    }
                    if (s.car != null && car == s.car && sp.car.fleeing) s.car.pursuit = true;
                    label = (sp.car.fleeing ? "Chase: " : "Stolen car: ") + sp.car.colour + " car";
                } else {
                    tx = sp.x;
                    ty = sp.y;
                    tz = sp.z;
                    double d = Math.hypot(tx - p.getX(), tz - p.getZ());
                    if (sp.state == WAIT && d < cfgD("run-distance", 20) && sp.m != null && sp.m.isValid()) {
                        sp.state = RUN;
                        sp.tiredAt = now + 20 * (12 + random.nextInt(10));
                        sp.m.setDescription(Component.text("Running", NamedTextColor.GOLD));
                        plugin.tell(p, sp.name + " has seen you and runs for it!");
                    }
                    label = (sp.state == WAIT ? "Suspect: " : "Catch ") + sp.name + (c.place != null && sp.state == WAIT ? " at " + c.place : "");
                }
                double d = Math.hypot(tx - p.getX(), tz - p.getZ());
                if (d > 220) {
                    if ((c.lostTicks += 10) > 20 * 40) {
                        plugin.tell(p, "Radio: you've lost them. Stand by for the next call.");
                        removeSuspect(sp);
                        endCall(p, c);
                        s.nextAt = now + 60;
                        return;
                    }
                } else c.lostTicks = 0;
            }
            default -> {
                return;
            }
        }
        plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target(label, tx, ty, tz));
        if (now - c.start > 20 * 60 * cfg("call-minutes", 8)) {
            plugin.tell(p, "Radio: that call's gone cold. Stand by.");
            if (c.suspect != null) removeSuspect(c.suspect);
            endCall(p, c);
            s.nextAt = now + 60;
        }
    }

    private void deliver(Player p, Jobs.Shift s, Call c) {
        long pay;
        String what;
        if (c.suspect != null) {
            Suspect sp = c.suspect;
            pay = cfg("pay." + c.type, c.type.equals("chase") ? 90 : 60);
            what = (c.type.equals("theft") ? sp.name + ", " + sp.crime + ", is in custody." : sp.name + " is in custody for " + sp.crime + ".")
                    + (sp.serious ? " They'll go before the court." : "");
            removeSuspect(sp);
        } else {
            Player v = plugin.getServer().getPlayer(c.wanted);
            Held h = held.get(c.wanted);
            int lvl = h == null ? 1 : h.level;
            pay = cfg("pay.wanted", 50) + 30L * lvl;
            what = (v != null ? v.getName() : "The suspect") + " is booked in.";
            if (v != null && h != null) {
                if (v.isInsideVehicle()) {
                    h.stage = "book";
                    v.leaveVehicle();
                }
                book(v, h);
            }
        }
        long bonus = c.clean ? cfg("pay.clean-bonus", 20) : 0;
        endCall(p, c);
        plugin.jobs.paid(p, s, pay + bonus, what, bonus > 0 ? "no shots at people +" + Money.fmt(bonus) : null);
    }

    private void endCall(Player p, Call c) {
        calls.remove(p.getUniqueId());
        plugin.city.gps.remove(p.getUniqueId());
        Jobs.Shift s = plugin.jobs.of(p);
        if (s != null && s.car != null) {
            s.car.siren = false;
            s.car.pursuit = false;
        }
    }

    /** Jobs: the shift ended. */
    void offDuty(Player p, Jobs.Shift s) {
        UUID id = s.player;
        Call c = calls.remove(id);
        if (c != null && c.suspect != null) removeSuspect(c.suspect);
        for (Suspect x : new ArrayList<>(suspects)) if (id.equals(x.officer)) removeSuspect(x);
        UUID esc = escorting.remove(id);
        if (esc != null) release(esc, "The officer went off duty: you're free (for now).");
        for (var e : held.entrySet()) if (id.equals(e.getValue().officer) && e.getValue().stage.equals("car")) {
            UUID who = e.getKey();
            plugin.getServer().getScheduler().runTask(plugin, () -> release(who, "The officer went off duty: you're free (for now)."));
        }
        if (p != null) takeGear(p);
        strikes.remove(id);
    }

    /** /job goto (admins, for testing): the police car to the road by the call, or by the station with a prisoner. */
    boolean skipTo(Player p) {
        CityPlan.Target t = plugin.city.gps.get(p.getUniqueId());
        if (t == null) return false;
        World w = p.getWorld();
        Car c = plugin.jobs.riding(p);
        Roads.Graph g = plugin.roads.graphIfAny(w);
        if (c == null || g == null) {
            p.teleport(new Location(w, t.x(), t.y(), t.z()));
            return true;
        }
        Roads.Lane l = plugin.traffic.laneNear(g, t.x(), t.z(), c.yaw, 60);
        if (l == null) return false;
        double back = t.label().startsWith("Take them") ? 2 : 14; // to the kerb with a prisoner; short of a suspect
        double at = Math.max(0, Math.min(1, l.progress(t.x(), t.z()) - back / l.length));
        c.x = l.ax + l.dx * l.length * at;
        c.z = l.az + l.dz * l.length * at;
        w.getChunkAt((int) Math.floor(c.x) >> 4, (int) Math.floor(c.z) >> 4);
        c.y = Car.groundAt(w, c.x, c.z, l.y(at) + 1);
        c.yaw = (float) l.yaw();
        c.speed = 0;
        c.place(plugin);
        return true;
    }

    void forceCall(Player p, String type) {
        forced.put(p.getUniqueId(), type);
    }

    // ---------------------------------------------------------------------------------------------- justice

    private Held hold(Player p, Wanted w) {
        if (plugin.medical.isDowned(p)) { // (1.21) cuffed while down: the police patch them up so they don't bleed out on the way
            plugin.medical.stabilise(p);
            plugin.tell(p, "The police stopped your bleeding before taking you in.");
        }
        List<String> evidence = plugin.prints.arrest(p);
        Held h = new Held();
        h.level = w == null ? 1 : Math.max(1, w.level);
        h.serious = w != null && w.serious;
        if (w != null) h.crimes.addAll(w.crimes);
        // their prints at a crime scene: that crime is charged too
        List<String> more = new ArrayList<>();
        for (String crime : evidence) if (h.crimes.stream().noneMatch(c -> c.startsWith(crime))) more.add(crime);
        if (!more.isEmpty()) {
            for (String crime : more) h.crimes.add(crime + " (fingerprints)");
            h.level = Math.min(5, h.level + more.size());
            h.serious = true;
            plugin.deny(p, "Your fingerprints were found at a crime scene. Also charged with: " + String.join(", ", more) + ".");
        }
        plugin.theft.arrested(p);
        h.stage = "cuffed";
        h.stageAt = plugin.ticks();
        held.put(p.getUniqueId(), h);
        if (w != null && w.bar != null) p.hideBossBar(w.bar);
        wanted.remove(p.getUniqueId());
        if (!onDuty(p) && carriesGun(p)) {
            plugin.guns.takeAll(p);
            plugin.tell(p, "The police took your guns.");
        }
        Car bad = unlicensed.remove(p.getUniqueId());
        if (bad != null && p.getUniqueId().toString().equals(bad.owner)) plugin.getServer().getScheduler().runTaskLater(plugin, () -> impound(bad), 40);
        for (Unit u : units) if (p.getUniqueId().equals(u.targetPlayer) && u.state == CHASE) leave(u);
        dirty = true;
        return h;
    }

    private void release(UUID id, String msg) {
        release(id, msg, true);
    }

    /** Lets them go; from the cells, court or prison they walk out onto the street (not when they escaped). */
    private void release(UUID id, String msg, boolean walkOut) {
        Held h = held.remove(id);
        dirty = true;
        Player p = plugin.getServer().getPlayer(id);
        if (p == null) return;
        if (h != null && h.bar != null) p.hideBossBar(h.bar);
        if (p.isInsideVehicle()) p.leaveVehicle();
        if (walkOut && h != null && List.of("jail", "prison", "court", "bus").contains(h.stage)) {
            Location out = outside(h.stage.equals("bus") ? "court" : h.stage);
            if (out != null) p.teleport(out);
        }
        plugin.tell(p, msg);
    }

    /** Where each stage is held, with fallbacks: the jail is the cells at the police station. */
    private Location place(String stage) {
        return switch (stage) {
            case "jail" -> first("jail", "police");
            case "court" -> first("court", "jail", "police");
            case "prison" -> first("prison", "jail", "police");
            default -> null;
        };
    }

    private Location first(String... names) {
        for (String n : names) {
            Location l = plugin.services.get(n);
            if (l != null) return l;
        }
        return null;
    }

    /** Booked in at the station: a fine, then the cells; serious ones then go to court. */
    void book(Player p, Held h) {
        long fine = Math.min(plugin.money.cash(p), (long) cfg("fine-per-level", 40) * h.level);
        if (fine > 0) plugin.money.take(p, fine);
        Location jail = place("jail");
        if (jail == null) {
            long more = Math.min(plugin.money.cash(p), fine);
            if (more > 0) plugin.money.take(p, more);
            held.remove(p.getUniqueId());
            dirty = true;
            if (h.bar != null) p.hideBossBar(h.bar);
            plugin.tell(p, "You were booked for " + String.join(", ", h.crimes) + ". There's no jail in the city yet, so you were let off with a fine of "
                    + Money.fmt(fine + more) + ". You have " + Money.fmt(plugin.money.cash(p)) + ".");
            p.teleport(plugin.city.spawn());
            return;
        }
        h.stage = "jail";
        h.stageAt = plugin.ticks();
        h.left = 20 * (h.serious ? cfg("jail-before-court", 20) : cfg("jail-per-level", 20) * h.level);
        h.full = h.left;
        h.cut = 0;
        dirty = true;
        p.teleport(cell(p, "jail"));
        inside(p, h);
        plugin.tell(p, "Booked for " + String.join(", ", h.crimes) + (fine > 0 ? ". Fine: " + Money.fmt(fine) : "") + ". "
                + (h.serious ? "You wait in the cells for your court hearing." : "You're in the cells for " + (h.left / 20) + " seconds."));
        plugin.getLogger().info("Booked: " + p.getName() + " level " + h.level + (h.serious ? " (court)" : "") + " fine " + fine);
    }

    /** Back online (or respawned): on with whatever stage they were at. */
    private void resume(Player p, Held h) {
        switch (h.stage) {
            case "book" -> book(p, h);
            case "court" -> {
                h.stageAt = plugin.ticks();
                h.step = 0;
                h.plea = null;
                Location l = place("court");
                if (l != null) p.teleport(l);
            }
            case "bus" -> {
                h.stage = "prison";
                p.teleport(cell(p, "prison"));
            }
            default -> {
                Location l = h.stage.equals("jail") || h.stage.equals("prison") ? cell(p, h.stage) : place(h.stage);
                if (l != null) p.teleport(l);
                else if (h.stage.equals("jail") || h.stage.equals("prison")) release(p.getUniqueId(), "The " + h.stage + " has gone: you're free.");
            }
        }
    }

    private void heldTick(Player p, Held h, int now) {
        String text;
        BossBar.Color col = BossBar.Color.YELLOW;
        switch (h.stage) {
            case "cuffed", "car" -> {
                text = "UNDER ARREST: " + String.join(", ", h.crimes);
                col = BossBar.Color.RED;
                if (h.officer != null && plugin.getServer().getPlayer(h.officer) == null) {
                    release(p.getUniqueId(), "The officer is gone: you're free (for now).");
                    return;
                }
                if (h.unit != null && !units.contains(h.unit) && h.stage.equals("car")) { // the unit vanished with them
                    h.stage = "book";
                    if (p.isInsideVehicle()) p.leaveVehicle();
                    book(p, h);
                    return;
                }
                if (h.stage.equals("cuffed") && h.officer == null && h.unit != null && now - h.stageAt > 200) { // never got in
                    h.stage = "book";
                    book(p, h);
                    return;
                }
            }
            case "book" -> {
                book(p, h);
                return;
            }
            case "bus" -> {
                text = "ON THE PRISON BUS";
                col = BossBar.Color.RED;
                busTick(p, h, now);
            }
            case "jail", "prison" -> {
                h.left -= 10;
                double radius = h.stage.equals("jail") ? cfgD(cellsOf("jail").isEmpty() ? "jail-radius" : "cell-radius", cellsOf("jail").isEmpty() ? 8 : 4) : cfgD("prison-radius", 30);
                Location centre = h.stage.equals("jail") && !cellsOf("jail").isEmpty() ? cell(p, "jail") : place(h.stage);
                if (h.escapeUntil > now) { // through the tunnel: far enough away and they're out
                    if (centre != null && p.getWorld() == centre.getWorld() && p.getLocation().distance(centre) > radius + cfgD("escape-distance", 25)) {
                        escaped(p, h);
                        return;
                    }
                } else if (h.escapeUntil != 0) {
                    h.escapeUntil = 0;
                    if (centre != null && p.getLocation().distance(centre) > radius) {
                        h.left += 20 * cfg("caught-escaping-seconds", 60);
                        say(p, "Guard", "Nice try. Back in your cell, and that's another minute on your time.");
                        p.teleport(cell(p, h.stage));
                    }
                } else if (centre != null && p.getWorld() == centre.getWorld() && p.getLocation().distance(centre) > radius) {
                    p.teleport(cell(p, h.stage));
                    plugin.deny(p, "You can't leave yet.");
                }
                workTick(p, h, now);
                text = (h.stage.equals("jail") ? "IN THE CELLS" : "IN PRISON") + ": " + clock(h.left) + " left";
                if (h.left <= 0) {
                    if (h.stage.equals("jail") && h.serious) {
                        h.stage = "court";
                        h.stageAt = now;
                        h.step = 0;
                        h.plea = null;
                        Location l = place("court");
                        if (l != null) p.teleport(l);
                        dirty = true;
                        return;
                    }
                    Location out = outside(h.stage);
                    release(p.getUniqueId(), h.stage.equals("jail") ? "You've done your time in the cells. You're free to go: drive safely!"
                            : "You've served your sentence. You're free: welcome back to Realm City!");
                    if (out != null) p.teleport(out);
                    return;
                }
                if (now % 200 == 0) dirty = true;
            }
            case "court" -> {
                confine(p, "court", cfgD("court-radius", 12));
                text = "IN COURT: " + (h.plea == null ? "/plead guilty or /plead not-guilty" : "pleaded " + h.plea);
                court(p, h, now);
            }
            default -> text = h.stage;
        }
        if (h.bar == null) {
            h.bar = BossBar.bossBar(Component.text(text, NamedTextColor.WHITE), 1f, col, BossBar.Overlay.PROGRESS);
            p.showBossBar(h.bar);
        } else {
            h.bar.name(Component.text(text, NamedTextColor.WHITE));
            h.bar.color(col);
        }
    }

    private static String clock(int ticks) {
        int s = Math.max(0, ticks / 20);
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    private void confine(Player p, String stage, double radius) {
        Location l = place(stage);
        if (l == null || p.getWorld() != l.getWorld()) return;
        if (p.getLocation().distance(l) > radius) {
            p.teleport(l);
            plugin.deny(p, "You can't leave yet.");
        }
    }

    /** A short hearing: the charges, a plea, the verdict. */
    private void court(Player p, Held h, int now) {
        int t = now - h.stageAt;
        String judge = "Judge";
        if (h.step == 0) {
            h.step = 1;
            say(p, judge, "All rise. The court is in session.");
        }
        if (h.step == 1 && t >= 60) {
            h.step = 2;
            say(p, judge, p.getName() + ", you are charged with " + String.join(", ", h.crimes) + ".");
        }
        if (h.step == 2 && t >= 120) {
            h.step = 3;
            say(p, judge, "How do you plead? (/plead guilty, or /plead not-guilty)");
            p.showTitle(Title.title(Component.text("How do you plead?", NamedTextColor.GOLD), Component.text("/plead guilty  or  /plead not-guilty", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(4000), Duration.ofMillis(500))));
        }
        boolean decide = h.step == 3 && (h.plea != null && t >= 140 || t >= 120 + 20 * 20);
        if (!decide) return;
        if (h.plea == null) h.plea = "not guilty";
        boolean guiltyPlea = h.plea.equals("guilty");
        double acquit = guiltyPlea ? 0 : h.level <= 2 ? cfgD("acquit-chance-low", 0.35) : cfgD("acquit-chance", 0.15);
        if (random.nextDouble() < acquit) {
            say(p, judge, "The court finds you not guilty. You are free to go.");
            Location out = outside("court");
            release(p.getUniqueId(), "Not guilty! You walk out of court a free person.");
            if (out != null) p.teleport(out);
            return;
        }
        int secs = cfg("prison-base", 90) + cfg("prison-per-level", 45) * h.level;
        if (guiltyPlea) secs = (int) Math.round(secs * 0.75);
        say(p, judge, (guiltyPlea ? "You pleaded guilty, and the court takes that into account. " : "The court finds you guilty. ")
                + "You are sentenced to " + (secs >= 60 ? secs / 60 + " minute" + (secs >= 120 ? "s" : "") + (secs % 60 > 0 ? " " + secs % 60 + " seconds" : "") : secs + " seconds") + " in prison.");
        h.stage = "prison";
        h.left = secs * 20;
        h.full = h.left;
        h.cut = 0;
        h.stageAt = now;
        dirty = true;
        plugin.getLogger().info("Court: " + p.getName() + " sentenced to " + secs + " s");
        if (!prisonBus(p, h)) {
            p.teleport(cell(p, "prison"));
            inside(p, h);
        }
    }

    // ---------------------------------------------------------------------------------------------- cells, bus, bail, escapes, work

    private List<String> cellsOf(String stage) {
        return plugin.getConfig().getStringList("police.cells." + stage);
    }

    /** Their own cell: one nobody else held there has (offline ones keep theirs). No cells marked: the jail or prison spot. */
    private Location cell(Player p, String stage) {
        List<String> cells = cellsOf(stage);
        Location base = place(stage);
        if (cells.isEmpty()) return base;
        Held h = held.get(p.getUniqueId());
        Set<String> taken = new java.util.HashSet<>();
        for (var e : held.entrySet()) if (!e.getKey().equals(p.getUniqueId()) && e.getValue().cell != null) taken.add(e.getValue().cell);
        String pick = h != null && h.cell != null && cells.contains(h.cell) && !taken.contains(h.cell) ? h.cell : null;
        if (pick == null) for (String c : cells) if (!taken.contains(c)) { pick = c; break; }
        if (pick == null) pick = cells.get(random.nextInt(cells.size())); // every cell full: they share
        if (h != null && !pick.equals(h.cell)) { h.cell = pick; dirty = true; }
        String[] v = pick.split(",");
        World w = plugin.getServer().getWorld(v[0]);
        if (w == null) return base;
        return new Location(w, Double.parseDouble(v[1]), Double.parseDouble(v[2]), Double.parseDouble(v[3]), v.length > 4 ? Float.parseFloat(v[4]) : 0, 0);
    }

    /** Out on the street: the kerb nearest the building, so nobody is let out inside a cell. */
    private Location outside(String stage) {
        Location in = place(stage);
        if (in == null) return plugin.city.spawn();
        // the pavement by the nearest road, whatever floor (or basement) the cells are on
        Roads.Graph g = plugin.roads.graphIfAny(in.getWorld());
        Roads.Lane l = g == null ? null : g.kerbLane(in.getX(), in.getZ(), 120);
        if (l == null) return plugin.city.spawn();
        double t = Math.max(0.25, Math.min(0.75, l.progress(in.getX(), in.getZ())));
        double x = l.ax + l.dx * l.length * t - l.dz * 3.0, z = l.az + l.dz * l.length * t + l.dx * 3.0;
        double y = Car.groundAt(in.getWorld(), x, z, l.y(t) + 3);
        return new Location(in.getWorld(), x, y, z, (float) Math.toDegrees(Math.atan2(-l.dx, l.dz)), 0);
    }

    private void inside(Player p, Held h) {
        p.sendMessage(Component.text("While you wait: ", NamedTextColor.GOLD)
                .append(Component.text("[Work]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/police work")))
                .append(Component.text(" cleaning, the gym or the library takes time off your sentence. ", NamedTextColor.GRAY))
                .append(h.stage.equals("jail") ? Component.text("[Bail]", NamedTextColor.YELLOW).clickEvent(ClickEvent.runCommand("/police bail"))
                        .append(Component.text(" pays your way out of the cells.", NamedTextColor.GRAY)) : Component.empty()));
    }

    /** From court to prison in the back of the white prison van, driven through the city. */
    private boolean prisonBus(Player p, Held h) {
        Location from = place("court"), to = place("prison");
        if (from == null || to == null || from.getWorld() != to.getWorld() || from.distance(to) < 40) return false;
        World w = from.getWorld();
        Roads.Graph g = plugin.roads.graphIfAny(w);
        Roads.Lane pick = g == null ? null : g.kerbLane(from.getX(), from.getZ(), 60), drop = g == null ? null : g.kerbLane(to.getX(), to.getZ(), 60);
        if (pick == null || drop == null || pick == drop) return false;
        Car c = plugin.traffic.spawnOn(w, g, pick, 0.5, "white", null, "police", "van");
        if (c == null) return false;
        c.siren = false;
        double ts = Math.max(0.3, Math.min(0.7, drop.progress(to.getX(), to.getZ())));
        if (!plugin.traffic.sendTo(c, drop, drop.ax + drop.dx * drop.length * ts, drop.az + drop.dz * drop.length * ts)) {
            plugin.traffic.remove(c);
            return false;
        }
        Traffic.Driver d = plugin.traffic.driver(c);
        if (d != null) d.hiredBy = p.getUniqueId();
        int seat = backSeat(c);
        if (seat < 0) {
            plugin.traffic.remove(c);
            return false;
        }
        h.stage = "bus";
        h.bus = c;
        h.stageAt = plugin.ticks();
        p.teleport(c.seat(plugin, seat).getLocation());
        c.seat(plugin, seat).addPassenger(p);
        say(p, "Guard", "Into the van. Next stop: prison.");
        plugin.getLogger().info("Prison bus " + c.id + " taking " + p.getName() + " to prison");
        return true;
    }

    private void busTick(Player p, Held h, int now) {
        Car c = h.bus;
        Traffic.Driver d = c == null ? null : plugin.traffic.driver(c);
        boolean there = d != null && d.atStop;
        if (!there && d != null && plugin.cars.cars.containsKey(c.id) && now - h.stageAt < 20 * cfg("bus-max-seconds", 180)) return;
        if (p.isInsideVehicle()) p.leaveVehicle();
        h.stage = "prison";
        h.stageAt = now;
        h.bus = null;
        dirty = true;
        if (c != null && plugin.cars.cars.containsKey(c.id)) plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (plugin.cars.cars.containsKey(c.id)) plugin.traffic.remove(c);
        }, 40);
        p.teleport(cell(p, "prison"));
        say(p, "Guard", "Welcome to prison. This is your cell.");
        inside(p, h);
    }

    private long bail(Held h) {
        return (long) cfg("bail-per-level", 150) * h.level * (h.serious ? 3 : 1);
    }

    private void escaped(Player p, Held h) {
        String from = h.stage;
        release(p.getUniqueId(), "You got out! Every officer in the city is looking for you.", false);
        offence(p, "escaping from " + from, cfg("escape-wanted", 4), true);
        plugin.getLogger().info("Escaped from " + from + ": " + p.getName());
    }

    private ItemStack spoon() {
        ItemStack it = new ItemStack(Material.WOODEN_SHOVEL);
        it.editMeta(m -> {
            m.itemName(Component.text("Bent spoon", NamedTextColor.GRAY));
            m.lore(List.of(Component.text("Right-click a wall again and again to dig.", NamedTextColor.DARK_GRAY)));
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "spoon");
        });
        return it;
    }

    private boolean isSpoon(ItemStack it) {
        return it != null && it.hasItemMeta() && "spoon".equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING));
    }

    /** Digging out with the spoon from kitchen duty: right-click the wall over and over; a guard may catch you. */
    @EventHandler
    public void onDig(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (e.getClickedBlock() == null || e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || !isSpoon(e.getItem())) return;
        e.setCancelled(true);
        if (plugin.medical.isDowned(p)) return;
        Held h = held.get(p.getUniqueId());
        if (h == null || !(h.stage.equals("jail") || h.stage.equals("prison"))) return;
        int now = plugin.ticks();
        if (now < h.guardAt) return;
        h.guardAt = now + 6;
        p.getWorld().playSound(e.getClickedBlock().getLocation(), Sound.BLOCK_GRAVEL_HIT, SoundCategory.PLAYERS, 1f, 0.8f);
        p.getWorld().spawnParticle(Particle.BLOCK, e.getClickedBlock().getLocation().add(0.5, 0.5, 0.5), 6, 0.3, 0.3, 0.3, e.getClickedBlock().getBlockData());
        if (random.nextDouble() < cfgD("dig-caught-chance", 0.03)) {
            p.getInventory().remove(e.getItem());
            h.dig = 0;
            h.left += 20 * cfg("caught-escaping-seconds", 60);
            say(p, "Guard", "What's that? A spoon? Hand it over. Another minute for you.");
            return;
        }
        int need = cfg("dig-clicks", 30);
        if (++h.dig < need) {
            p.sendActionBar(Component.text("Digging... " + h.dig + "/" + need, NamedTextColor.GOLD));
            return;
        }
        h.dig = 0;
        p.getInventory().remove(e.getItem());
        h.escapeUntil = now + 20 * cfg("escape-seconds", 40);
        p.showTitle(Title.title(Component.text("You're through!", NamedTextColor.GREEN), Component.text("Get far away before the guards notice", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2000), Duration.ofMillis(400))));
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_GRAVEL_BREAK, SoundCategory.PLAYERS, 1.2f, 0.8f);
    }

    @EventHandler
    public void onJump(PlayerJumpEvent e) {
        Held h = held.get(e.getPlayer().getUniqueId());
        if (h == null || !"gym".equals(h.task)) return;
        h.jumps++;
        int need = cfg("gym-jumps", 20);
        if (h.jumps >= need) {
            h.task = null;
            cutTime(e.getPlayer(), h, cfg("gym-seconds", 20), "A good workout.");
        } else e.getPlayer().sendActionBar(Component.text("Workout: " + h.jumps + "/" + need + " jumps", NamedTextColor.GOLD));
    }

    /** Work takes time off, up to half of the sentence. */
    private void cutTime(Player p, Held h, int secs, String why) {
        int room = Math.max(0, (int) (h.full * cfgD("work-max-cut", 0.5)) - h.cut);
        int cut = Math.min(room, secs * 20);
        h.left -= cut;
        h.cut += cut;
        dirty = true;
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.6f, 1.2f);
        plugin.tell(p, why + (cut > 0 ? " " + cut / 20 + " seconds off your time (" + clock(h.left) + " left)." : " You can't take any more time off this sentence."));
    }

    private void startWork(Player p, Held h, String task) {
        h.task = task;
        switch (task) {
            case "clean" -> {
                h.mess = new ArrayList<>();
                Location c = p.getLocation();
                double r = h.stage.equals("prison") ? 10 : 3;
                for (int i = 0; i < 60 && h.mess.size() < 4; i++) {
                    double x = c.getX() + (random.nextDouble() * 2 - 1) * r, z = c.getZ() + (random.nextDouble() * 2 - 1) * r;
                    if (standable(p.getWorld(), x, c.getY(), z)) h.mess.add(new double[]{x, c.getY(), z});
                }
                if (h.mess.isEmpty()) h.mess.add(new double[]{c.getX(), c.getY(), c.getZ()});
                plugin.tell(p, "Cleaning: walk to each mess (the brown dust) and crouch on it.");
            }
            case "gym" -> {
                h.jumps = 0;
                plugin.tell(p, "Workout: jump " + cfg("gym-jumps", 20) + " times.");
            }
            case "read" -> {
                String[][] q = {
                        {"In Realm City you drive on the...", "right", "left"},
                        {"Who goes first at a roundabout?", "cars already on it", "whoever is fastest"},
                        {"Where may you carry a gun?", "at home or a range", "anywhere"},
                        {"What do you do when the police say hands up?", "crouch and wait", "run"},
                        {"Someone waits at a zebra crossing. You...", "stop", "honk"}};
                String[] pick = q[random.nextInt(q.length)];
                boolean flip = random.nextBoolean();
                h.answer = flip ? 2 : 1;
                p.sendMessage(Component.text("Library quiz: " + pick[0] + " ", NamedTextColor.GOLD)
                        .append(Component.text("[" + pick[flip ? 2 : 1] + "]", NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/police answer 1")))
                        .append(Component.text("  "))
                        .append(Component.text("[" + pick[flip ? 1 : 2] + "]", NamedTextColor.AQUA).clickEvent(ClickEvent.runCommand("/police answer 2"))));
            }
            default -> h.task = null;
        }
    }

    private void workTick(Player p, Held h, int now) {
        if (!"clean".equals(h.task) || h.mess == null) return;
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(110, 80, 40), 1.4f);
        for (var it = h.mess.iterator(); it.hasNext(); ) {
            double[] m = it.next();
            p.spawnParticle(Particle.DUST, m[0], m[1] + 0.1, m[2], 6, 0.3, 0.02, 0.3, 0, dust);
            if (p.isSneaking() && Math.hypot(p.getX() - m[0], p.getZ() - m[2]) < 1.6) {
                it.remove();
                p.playSound(p, Sound.ITEM_BRUSH_BRUSHING_GENERIC, SoundCategory.PLAYERS, 0.8f, 1f);
                cutTime(p, h, cfg("clean-seconds", 8), "Cleaned up.");
                if (random.nextDouble() < cfgD("spoon-chance", 0.12) && !p.getInventory().containsAtLeast(spoon(), 1)) {
                    p.getInventory().addItem(spoon());
                    plugin.tell(p, "You found a bent spoon under the mess... and kept it. Right-click a wall with it to dig.");
                }
            }
        }
        if (h.mess.isEmpty()) {
            h.task = null;
            h.mess = null;
        }
    }

    private void say(Player p, String who, String text) {
        p.sendMessage(Component.text(who + ": ", NamedTextColor.GOLD).append(Component.text(text, NamedTextColor.WHITE)));
    }

    // ---------------------------------------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("plead")) {
            if (!(s instanceof Player p)) return true;
            Held h = held.get(p.getUniqueId());
            if (h == null || !h.stage.equals("court")) {
                plugin.deny(p, "You plead in court, when the judge asks.");
                return true;
            }
            String plea = a.length > 0 ? a[0].toLowerCase().replace("_", "-") : "";
            if (!plea.equals("guilty") && !plea.equals("not-guilty")) {
                plugin.deny(p, "/plead guilty (a shorter sentence) or /plead not-guilty (you might walk free, or get the full sentence)");
                return true;
            }
            h.plea = plea.equals("guilty") ? "guilty" : "not guilty";
            say(p, "Judge", "The court notes your plea: " + h.plea + ".");
            return true;
        }
        boolean admin = s.hasPermission("realmcity.admin");
        String sub = a.length > 0 ? a[0].toLowerCase() : "";
        switch (sub) {
            case "" -> {
                if (!(s instanceof Player p)) return true;
                Held h = held.get(p.getUniqueId());
                Wanted w = wanted.get(p.getUniqueId());
                if (h != null) plugin.tell(p, "Under arrest (" + h.stage + ") for " + String.join(", ", h.crimes)
                        + (h.stage.equals("jail") || h.stage.equals("prison") ? ": " + clock(h.left) + " left." : "."));
                else if (w != null) plugin.tell(p, "Wanted level " + w.level + " of 5 for " + String.join(", ", w.crimes)
                        + (w.serious ? " (serious: it goes to court)" : "") + ". Lose the police, or stand still and give yourself up.");
                else plugin.tell(p, "You're not wanted. Keep it that way: no speeding near the police, no fights, mind the people on the pavements."
                            + " Want to be the police? Phone, Police officer (needs a car licence).");
            }
            case "prints" -> {
                if (s instanceof Player p) plugin.prints.demand(p, a.length == 2 ? plugin.getServer().getPlayerExact(a[1]) : null);
            }
            case "backup" -> {
                if (!(s instanceof Player p)) return true;
                Call c = calls.get(p.getUniqueId());
                if (c == null || c.suspect == null || c.suspect.state != DRIVING || !c.suspect.car.fleeing) {
                    plugin.deny(p, c == null || c.suspect == null ? "Backup sets a roadblock ahead of a car you're chasing."
                            : c.suspect.state != DRIVING ? "They're out of the car: catch them on foot."
                            : "It isn't running from you yet. Backup is for a car that's getting away.");
                    return true;
                }
                if (c.roadblock) {
                    plugin.deny(p, "There's already a roadblock up.");
                    return true;
                }
                c.roadblock = roadblockAhead(c.suspect.car, p);
                if (!c.roadblock) plugin.deny(p, "No good spot for a roadblock ahead of them right now. Try again in a moment.");
            }
            case "wanted" -> {
                if (!admin || a.length < 3) {
                    plugin.deny(s, "/police wanted <player> <0-5> [crime] (admins; 0 clears it)");
                    return true;
                }
                Player t = plugin.getServer().getPlayer(a[1]);
                if (t == null) {
                    plugin.deny(s, "Not online: " + a[1]);
                    return true;
                }
                int lvl;
                try {
                    lvl = Math.max(0, Math.min(5, Integer.parseInt(a[2])));
                } catch (NumberFormatException e) {
                    plugin.deny(s, "Level 0 to 5");
                    return true;
                }
                if (lvl == 0) {
                    clearWanted(t.getUniqueId());
                    plugin.tell(s, t.getName() + " is no longer wanted.");
                    return true;
                }
                String crime = a.length > 3 ? String.join(" ", java.util.Arrays.copyOfRange(a, 3, a.length)) : "a test";
                Wanted w = wanted.computeIfAbsent(t.getUniqueId(), k -> new Wanted());
                w.level = lvl;
                w.serious = lvl >= 3;
                w.crimes.add(crime);
                w.seenAt = plugin.ticks();
                dirty = true;
                plugin.tell(s, t.getName() + " is wanted at level " + lvl + ".");
            }
            case "send" -> { // staff: one police vehicle of a kind after a wanted player (tests, demos)
                if (!admin || a.length < 3) {
                    plugin.deny(s, "/police send <player> patrol|interceptor|swat (admins)");
                    return true;
                }
                Player t = plugin.getServer().getPlayer(a[1]);
                if (t == null || level(t) <= 0) {
                    plugin.deny(s, "Not online or not wanted: " + a[1]);
                    return true;
                }
                String kind = switch (a[2].toLowerCase()) {
                    case "interceptor" -> "interceptor";
                    case "swat", "armed" -> "swat";
                    default -> null;
                };
                Unit u = dispatch(t.getLocation(), 35, 90, kind, t.getLocation(), 30);
                if (u == null) {
                    plugin.deny(s, "No road for it near " + t.getName() + ".");
                    return true;
                }
                u.targetPlayer = t.getUniqueId();
                plugin.traffic.driver(u.car).chasePlayer = t.getUniqueId();
                plugin.tell(s, "Sent " + (kind == null ? "a patrol car" : kind.equals("swat") ? "the armed response van" : "an interceptor") + " (" + u.car.id + ") after " + t.getName() + ".");
            }
            case "work" -> {
                if (!(s instanceof Player p)) return true;
                Held h = held.get(p.getUniqueId());
                if (h == null || !(h.stage.equals("jail") || h.stage.equals("prison"))) {
                    plugin.deny(p, "Work is for people doing time in the cells or prison.");
                    return true;
                }
                String t = a.length > 1 ? a[1].toLowerCase() : "";
                if (List.of("clean", "gym", "read").contains(t)) {
                    startWork(p, h, t);
                    return true;
                }
                p.sendMessage(Component.text("Work: ", NamedTextColor.GOLD)
                        .append(Component.text("[Clean]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/police work clean")))
                        .append(Component.text(" "))
                        .append(Component.text("[Gym]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/police work gym")))
                        .append(Component.text(" "))
                        .append(Component.text("[Library]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/police work read")))
                        .append(Component.text("  Each takes time off, up to half your sentence (" + h.cut / 20 + " s off so far).", NamedTextColor.GRAY)));
            }
            case "answer" -> {
                if (!(s instanceof Player p)) return true;
                Held h = held.get(p.getUniqueId());
                if (h == null || !"read".equals(h.task) || a.length < 2) return true;
                h.task = null;
                if (a[1].equals(String.valueOf(h.answer))) cutTime(p, h, cfg("read-seconds", 12), "Right!");
                else plugin.tell(p, "Wrong answer. Try another book: /police work read");
            }
            case "bail" -> {
                if (!(s instanceof Player p)) return true;
                Held h = held.get(p.getUniqueId());
                if (h == null || !h.stage.equals("jail")) {
                    plugin.deny(p, h != null && h.stage.equals("prison") ? "There's no bail once you're sentenced. Work, or wait it out." : "Bail is for people in the cells.");
                    return true;
                }
                long cost = bail(h);
                if (a.length < 2 || !a[1].equalsIgnoreCase("pay")) {
                    p.sendMessage(Component.text("Bail is " + Money.fmt(cost) + (h.serious ? " (serious: your court case is dropped too)" : "") + ". You have " + Money.fmt(plugin.money.cash(p)) + ". ", NamedTextColor.GOLD)
                            .append(Component.text("[Pay bail]", NamedTextColor.GREEN).clickEvent(ClickEvent.runCommand("/police bail pay"))));
                    return true;
                }
                if (!plugin.money.take(p, cost)) {
                    plugin.deny(p, "Bail is " + Money.fmt(cost) + " and you have " + Money.fmt(plugin.money.cash(p)) + ".");
                    return true;
                }
                Location out = outside("jail");
                release(p.getUniqueId(), "Bail paid (" + Money.fmt(cost) + "). You're free to go.");
                if (out != null) p.teleport(out);
                plugin.getLogger().info("Bail: " + p.getName() + " paid " + cost);
            }
            case "npc" -> { // staff: set off NPC crime near a player (tests, demos)
                if (!admin || a.length < 3) {
                    plugin.deny(s, "/police npc mug|steal|shoot <player> (admins)");
                    return true;
                }
                Player t = plugin.getServer().getPlayer(a[2]);
                if (t == null) {
                    plugin.deny(s, "Not online: " + a[2]);
                    return true;
                }
                boolean ok = switch (a[1].toLowerCase()) {
                    case "mug" -> plugin.crime.mug(t, plugin.ticks());
                    case "steal" -> plugin.crime.stealCar(t);
                    case "shoot" -> ambientShooting(t.getLocation());
                    default -> false;
                };
                plugin.tell(s, ok ? "Done." : "Couldn't (mug: on foot outdoors; steal: an unlocked car of theirs 35-160 blocks away; shoot: a passer-by 16-70 blocks away).");
            }
            case "shops" -> { // staff: the shopkeepers and the bank teller standing now
                if (!admin) return true;
                List<String> w = plugin.crime.where();
                plugin.tell(s, w.isEmpty() ? "No shopkeepers out (they appear near players)." : "Shopkeepers: " + String.join(" | ", w));
            }
            case "jail" -> { // staff: straight to the cells, court or prison (tests, admins)
                if (!admin || a.length < 2) {
                    plugin.deny(s, "/police jail <player> [jail|court|prison] [seconds] (admins)");
                    return true;
                }
                Player t = plugin.getServer().getPlayer(a[1]);
                if (t == null) {
                    plugin.deny(s, "Not online: " + a[1]);
                    return true;
                }
                String where = a.length > 2 ? a[2].toLowerCase() : "jail";
                if (place(where.equals("court") ? "jail" : where) == null) {
                    plugin.deny(s, "Mark it first: /city service " + where + " here");
                    return true;
                }
                if (t.isInsideVehicle()) t.leaveVehicle();
                Wanted w = wanted.get(t.getUniqueId());
                Held h = hold(t, w);
                if (h.crimes.isEmpty()) h.crimes.add("a staff test");
                if (where.equals("prison")) {
                    h.stage = "prison";
                    h.left = h.full = 20 * cfg("prison-base", 90);
                    h.stageAt = plugin.ticks();
                    t.teleport(cell(t, "prison"));
                    inside(t, h);
                } else {
                    h.serious = where.equals("court");
                    book(t, h);
                    if (h.serious) h.left = 20 * 3;
                }
                if (a.length > 3 && !h.serious) try {
                    h.left = h.full = 20 * Integer.parseInt(a[3]);
                } catch (NumberFormatException ignored) {
                }
                plugin.tell(s, t.getName() + " is in the " + where + ".");
            }
            case "cell" -> { // staff: mark cells so prisoners get one each
                if (!admin || !(s instanceof Player p) || a.length < 2) {
                    plugin.deny(s, "/police cell add jail|prison, /police cell list, /police cell clear jail|prison (admins, in game: stand in the cell)");
                    return true;
                }
                String op = a[1].toLowerCase(), stage = a.length > 2 ? a[2].toLowerCase() : "jail";
                if (!stage.equals("jail") && !stage.equals("prison")) stage = "jail";
                List<String> cells = new ArrayList<>(cellsOf(stage));
                Location l = p.getLocation();
                switch (op) {
                    case "add" -> {
                        cells.add(l.getWorld().getName() + "," + (l.getBlockX() + 0.5) + "," + l.getBlockY() + "," + (l.getBlockZ() + 0.5) + "," + Math.round(l.getYaw()));
                        plugin.tell(p, "Cell " + cells.size() + " added to the " + stage + ".");
                    }
                    case "clear" -> {
                        cells.clear();
                        plugin.tell(p, "All " + stage + " cells removed.");
                    }
                    default -> {
                        plugin.tell(p, "Jail cells: " + cellsOf("jail").size() + ", prison cells: " + cellsOf("prison").size() + ".");
                        return true;
                    }
                }
                plugin.getConfig().set("police.cells." + stage, cells);
                plugin.saveConfig();
            }
            case "gunzone" -> { // staff: places where guns may be carried (ranges)
                if (!admin || !(s instanceof Player p)) {
                    plugin.deny(s, "/police gunzone add <radius> | remove | list (admins, in game)");
                    return true;
                }
                List<String> zones = new ArrayList<>(plugin.getConfig().getStringList("police.gun-zones"));
                String op = a.length > 1 ? a[1].toLowerCase() : "list";
                Location l = p.getLocation();
                if (op.equals("add")) {
                    int r = a.length > 2 ? Integer.parseInt(a[2]) : 16;
                    zones.add(l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockZ() + "," + r);
                    plugin.tell(p, "Guns may now be carried within " + r + " blocks of here.");
                } else if (op.equals("remove")) {
                    boolean gone = zones.removeIf(z -> {
                        String[] v = z.split(",");
                        return v[0].equals(l.getWorld().getName()) && Math.hypot(Double.parseDouble(v[1]) - l.getX(), Double.parseDouble(v[2]) - l.getZ()) < Double.parseDouble(v[3]);
                    });
                    plugin.tell(p, gone ? "Removed the gun zone you're standing in." : "You're not in a gun zone.");
                } else {
                    plugin.tell(p, zones.isEmpty() ? "No gun zones yet (the gun dealer always counts). /police gunzone add <radius>" : "Gun zones: " + String.join("  ", zones));
                    return true;
                }
                plugin.getConfig().set("police.gun-zones", zones);
                plugin.saveConfig();
            }
            case "impound" -> { // staff: impound the car someone is in or looking at
                if (!admin || !(s instanceof Player p)) return true;
                Car c = plugin.jobs.riding(p);
                if (c == null) for (Car o : plugin.cars.cars.values()) if (!o.npc && o.owner != null && o.spawned() && o.world.equals(p.getWorld().getName())
                        && Math.hypot(o.x - p.getX(), o.z - p.getZ()) < 6) c = o;
                if (c == null || c.owner == null) {
                    plugin.deny(p, "Stand by (or sit in) a player's car.");
                    return true;
                }
                if (c.occupied()) for (int i = 0; i < 4; i++) if (c.rider(i) != null) c.rider(i).leaveVehicle();
                impound(c);
                plugin.tell(p, "Impounded.");
            }
            case "ticket" -> { // staff, for testing: /police ticket <player> [speeding|red|licence] pulls them over
                Player t = a.length > 1 ? plugin.getServer().getPlayer(a[1]) : null;
                if (!admin || t == null) {
                    plugin.deny(s, "/police ticket <player> [speeding|red|licence|insurance]");
                    return true;
                }
                String kind = a.length > 2 ? a[2].toLowerCase() : "speeding";
                Car c = plugin.jobs.riding(t);
                if (kind.startsWith("red")) minor(t, c, "running a red light", cfg("fines.red-light", 200), cfg("points.red-light", 3), false);
                else if (kind.startsWith("lic")) minor(t, c, "driving without a licence", cfg("fines.no-licence", 500), 0, true);
                else if (kind.startsWith("ins")) minor(t, c, "driving without insurance", cfg("fines.no-insurance", 300), cfg("points.no-insurance", 6), false);
                else minor(t, c, "speeding", cfg("fines.speeding", 150), cfg("points.speeding", 3), false);
                plugin.tell(s, stopping(t) ? "A police car is on its way to pull " + t.getName() + " over." : "No traffic stop (wanted already, or exempt).");
            }
            case "clear", "free", "release" -> {
                if (!admin || a.length < 2) {
                    plugin.deny(s, "/police release <player> (admins: out of jail or prison, not wanted)");
                    return true;
                }
                Player t = plugin.getServer().getPlayer(a[1]);
                if (t == null) {
                    plugin.deny(s, "Not online: " + a[1]);
                    return true;
                }
                clearWanted(t.getUniqueId());
                escorting.values().remove(t.getUniqueId());
                release(t.getUniqueId(), "An admin let you go.");
                plugin.tell(s, t.getName() + " is free and not wanted.");
            }
            case "gear" -> {
                if (!admin || !(s instanceof Player p)) return true;
                giveGear(p);
                plugin.tell(p, "Police gear: pistol, carbine, taser, handcuffs.");
            }
            case "chase" -> {
                if (!admin || !(s instanceof Player p)) return true;
                ambientChase(p.getLocation());
                plugin.tell(p, "A car chase starts nearby (if there's a road for it).");
            }
            case "call" -> {
                if (!admin || !(s instanceof Player p) || a.length < 2) {
                    plugin.deny(s, "/police call <theft|chase> (admins, on a police shift)");
                    return true;
                }
                Jobs.Shift sh = plugin.jobs.of(p);
                if (sh == null || sh.kind != Jobs.Kind.POLICE) {
                    plugin.deny(p, "Start a police shift first: /job police");
                    return true;
                }
                Call old = calls.get(p.getUniqueId());
                if (old != null) {
                    if (old.suspect != null) removeSuspect(old.suspect);
                    endCall(p, old);
                }
                forceCall(p, a[1].toLowerCase());
                newCall(p, sh);
            }
            case "units" -> {
                if (!admin) return true;
                plugin.tell(s, units.size() + " police units, " + suspects.size() + " suspects, " + roadblocks.size() + " roadblocks, "
                        + wanted.size() + " wanted, " + held.size() + " held.");
                for (Unit u : units) plugin.tell(s, " unit " + (u.car == null ? "-" : u.car.id + " at " + where(u.car) + " (" + plugin.traffic.why(u.car) + ")") + " state " + u.state + " after "
                        + (u.targetPlayer != null ? plugin.getServer().getOfflinePlayer(u.targetPlayer).getName() : u.targetSuspect != null ? u.targetSuspect.name : "-"));
                for (Suspect x : suspects) plugin.tell(s, " suspect " + x.name + " state " + x.state + (x.car != null && (x.state == DRIVING || x.state == IN_CAR) ? " car " + x.car.id + " at " + where(x.car)
                        + " fleeing " + x.car.fleeing + " flats " + x.car.flats() : " at " + Math.round(x.x) + " " + Math.round(x.y) + " " + Math.round(x.z)));
            }
            default -> plugin.deny(s, "/police" + (admin ? " [prints|backup|work|bail|wanted|release|jail|cell|gunzone|impound|gear|chase|call|units|send]" : " [prints|backup|work|bail]"));
        }
        return true;
    }

    private static String where(Car c) {
        return String.format(java.util.Locale.ROOT, "%.2f %.2f %.2f yaw %.1f speed %.2f", c.x, c.y, c.z, c.yaw, c.speed);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("plead")) {
            if (a.length == 1) out.addAll(List.of("guilty", "not-guilty"));
        } else if (a.length == 1) {
            out.addAll(List.of("backup", "work", "bail", "prints"));
            if (s.hasPermission("realmcity.admin")) out.addAll(List.of("wanted", "clear", "release", "gear", "chase", "call", "units", "send", "gunzone", "impound", "cell", "jail", "shops", "npc"));
        } else if (a.length == 2 && List.of("wanted", "clear", "free", "release", "send", "jail", "prints").contains(a[0].toLowerCase())) {
            for (Player p : plugin.getServer().getOnlinePlayers()) out.add(p.getName());
        } else if (a.length == 2 && a[0].equalsIgnoreCase("call")) out.addAll(List.of("theft", "chase"));
        else if (a.length == 3 && a[0].equalsIgnoreCase("send")) out.addAll(List.of("patrol", "interceptor", "swat"));
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(o -> !o.toLowerCase().startsWith(last));
        return out;
    }

    void shutdown() {
        for (Unit u : new ArrayList<>(units)) dropUnit(u);
        for (Suspect s : new ArrayList<>(suspects)) {
            if (s.m != null && s.m.isValid() && s.state != DRIVING) s.m.remove();
        }
        suspects.clear();
        for (Roadblock r : new ArrayList<>(roadblocks)) removeRoadblock(r);
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Wanted w = wanted.get(p.getUniqueId());
            if (w != null && w.bar != null) p.hideBossBar(w.bar);
            Held h = held.get(p.getUniqueId());
            if (h != null && h.bar != null) p.hideBossBar(h.bar);
        }
        dirty = true;
        save();
    }
}
