package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.WitherSkull;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The Wither Storm: a huge three-headed wither made of blocks with a command block for a heart. Every so often it
 * wakes over Box spawn and grows through three stages. Its tractor beams drag players up into it and tear blocks out
 * of the mines to heal itself (the mines refill), its heads spit wither skulls, and twice it staggers and sinks low
 * with its core exposed (double damage). If nobody brings it down it flies off. Everyone who fought it shares the
 * rewards by damage. Drawn with the Models system (pack model, block displays, or armor stands on Bedrock); the
 * thing you hit is an invisible giant mannequin (Box is on Peaceful, which would delete a real wither).
 */
final class WitherStorm {

    private final BoxPlugin plugin;
    private Models.Instance model;
    private Mannequin hitbox;
    private BossBar bar;
    private Location pos;
    private int stage;
    private long spawnedAt, coreUntil, nextAt;
    private int tick, staggers;
    private double armor = 1;
    private boolean warned;
    private final Map<UUID, Double> damage = new HashMap<>();
    private final List<UUID> beamed = new ArrayList<>();
    private long beamUntil, beamStart;
    /** No storm damage for a while after joining or respawning (until you attack it). */
    private final Map<UUID, Long> grace = new HashMap<>();
    /** Only players who joined the fight (hit it, or /storm fight) get attacked; everyone else is left alone. */
    private final java.util.Set<UUID> fighters = new java.util.HashSet<>();
    static final double SAFE = 16, KEEP_AWAY = 32; // the plaza is safe; the storm stays this far from it
    static final double HOME_X = 0.5, HOME_Z = -20.5; // it rises over the north side, by the Battle Pit

    WitherStorm(BoxPlugin plugin) {
        this.plugin = plugin;
        nextAt = System.currentTimeMillis() + minutes() * 60_000L * 5 / 8;
    }

    private int minutes() {
        return Math.max(5, plugin.getConfig().getInt("wither-storm.every-minutes", 40));
    }

    boolean alive() {
        return hitbox != null && hitbox.isValid() && !hitbox.isDead();
    }

    boolean is(Entity e) {
        return e != null && hitbox != null && e.getUniqueId().equals(hitbox.getUniqueId());
    }

    /** Its skulls and slams: they hurt anywhere. */
    boolean isStorm(Entity e) {
        if (e == null) return false;
        if (is(e)) return true;
        return e instanceof WitherSkull s && s.getShooter() instanceof Entity sh && is(sh);
    }

    long secondsLeft() {
        return alive() ? 0 : Math.max(0, (nextAt - System.currentTimeMillis()) / 1000);
    }

    double scale() {
        return switch (stage) {
            case 2 -> 4.5;
            case 3 -> 6;
            default -> 3;
        };
    }

    void spawnNow() {
        if (alive()) return;
        int players = Math.max(1, plugin.world.getPlayers().size());
        double hp = plugin.getConfig().getDouble("wither-storm.base-health", 900) + plugin.getConfig().getDouble("wither-storm.health-per-player", 350) * players;
        armor = Math.max(1, hp / 1024);
        damage.clear();
        stage = 1;
        staggers = 0;
        tick = 0;
        spawnedAt = System.currentTimeMillis();
        pos = new Location(plugin.world, HOME_X, BoxPlugin.GROUND + 22, HOME_Z);
        hitbox = plugin.world.spawn(pos, Mannequin.class, m -> {
            m.setPersistent(false);
            m.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "storm");
            m.addScoreboardTag("box_storm"); // so admins can target it: @e[tag=box_storm]
            m.customName(Component.text("the Wither Storm", NamedTextColor.DARK_PURPLE)); // for death messages
            m.setCustomNameVisible(false);
            m.setInvisible(true);
            m.setGravity(false);
            m.setImmovable(true);
            m.setSilent(true);
            m.setDescription(null);
            m.getAttribute(Attribute.MAX_HEALTH).setBaseValue(Math.min(1024, hp));
            m.setHealth(Math.min(1024, hp));
        });
        restage();
        bar = BossBar.bossBar(Component.text("THE WITHER STORM", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD), 1, BossBar.Color.PURPLE, BossBar.Overlay.NOTCHED_20);
        for (Player p : plugin.world.getPlayers()) {
            p.showBossBar(bar);
            p.showTitle(Title.title(Component.text("THE WITHER STORM", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD),
                    Component.text("Hit it to join the fight - it only attacks players who fight it", NamedTextColor.GRAY)));
        }
        Bukkit.broadcast(Component.text("☠ THE WITHER STORM has risen over Box spawn! It grows stronger the longer it lives.",
                NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        Bukkit.broadcast(Component.text("It only attacks players who fight it: hit it (or /storm fight) to join, /storm leave to step out.", NamedTextColor.LIGHT_PURPLE));
        plugin.world.playSound(pos, Sound.ENTITY_WITHER_SPAWN, 4, 0.5f);
    }

    /** Model and hitbox for the current stage. */
    private void restage() {
        if (model != null) plugin.models.remove(model);
        model = plugin.models.spawn(stage == 1 ? "wither_storm" : "wither_storm_" + stage, pos, true);
        double s = scale();
        hitbox.getAttribute(Attribute.SCALE).setBaseValue(Math.min(16, s * 1.2));
        placeHitbox();
    }

    private void placeHitbox() {
        // the body sits roughly from 0.3 to 1.8 model blocks up; the mannequin (1.8 tall times its scale) covers that
        Location l = pos.clone().add(0, -0.3 * scale(), 0);
        hitbox.teleport(l);
    }

    void join(Player p) {
        if (bar != null && alive()) p.showBossBar(bar);
    }

    double armor() {
        return armor * (System.currentTimeMillis() < coreUntil ? 0.5 : 1);
    }

    void hit(Player by, double amount) {
        if (by == null) return;
        damage.merge(by.getUniqueId(), amount, Double::sum);
        enlist(by, false);
        grace.remove(by.getUniqueId()); // fighting it ends your grace...
        if (beamed.remove(by.getUniqueId())) by.sendActionBar(Component.text("You broke free of the beam!", NamedTextColor.GREEN)); // ...and breaks a beam
    }

    /** Somewhere the storm leaves you alone: the spawn plaza. */
    static boolean safe(Location l) {
        return Math.hypot(l.getX() - 0.5, l.getZ() - Spawn.SPAWN_Z - 0.5) < SAFE;
    }

    boolean fighting(Player p) {
        return fighters.contains(p.getUniqueId());
    }

    /** Into the fight: hitting the storm does this, or /storm fight. */
    void enlist(Player p, boolean asked) {
        if (!fighters.add(p.getUniqueId())) {
            if (asked) p.sendMessage(Component.text("You're already fighting the Wither Storm. /storm leave to step out.", NamedTextColor.GRAY));
            return;
        }
        p.sendMessage(Component.text("⚔ You joined the fight against the Wither Storm: it can attack you now. /storm leave to step out.", NamedTextColor.DARK_PURPLE));
    }

    /** Out of the fight: the storm leaves you alone (hitting it again puts you back in). */
    void leave(Player p) {
        if (!fighters.remove(p.getUniqueId())) {
            p.sendMessage(Component.text("You're not fighting the Wither Storm: it leaves you alone.", NamedTextColor.GRAY));
            return;
        }
        beamed.remove(p.getUniqueId());
        p.sendMessage(Component.text("You stepped out of the Wither Storm fight: it leaves you alone now. Hit it again to rejoin.", NamedTextColor.GREEN));
    }

    /** Joined or respawned: 15 s before the storm can hurt you. */
    void protect(Player p) {
        grace.put(p.getUniqueId(), System.currentTimeMillis() + 15_000);
    }

    /** Can the storm hurt this player right now? */
    boolean canHurt(Player p) {
        if (!fighters.contains(p.getUniqueId()) || safe(p.getLocation()) || plugin.medical.isDowned(p)) return false;
        Long g = grace.get(p.getUniqueId());
        return g == null || g < System.currentTimeMillis();
    }

    private List<Player> targets(double r) {
        List<Player> out = new ArrayList<>();
        for (Player p : plugin.world.getPlayers())
            if (p.getGameMode() == GameMode.SURVIVAL && canHurt(p) && p.getLocation().distanceSquared(pos) < r * r
                    && Math.abs(p.getLocation().getX()) < 110 && Math.abs(p.getLocation().getZ()) < 110) out.add(p);
        return out;
    }

    /** Every tick while it's up: movement, beams. Every second: the rest. */
    void tick() {
        if (!alive()) return;
        tick++;
        List<Player> near = targets(70);
        // drift towards the nearest fighter, staying high (low while staggered), never far from spawn
        Player t = null;
        double bd = Double.MAX_VALUE;
        for (Player p : near) {
            double d = p.getLocation().distanceSquared(pos);
            if (d < bd) {
                bd = d;
                t = p;
            }
        }
        boolean staggered = System.currentTimeMillis() < coreUntil;
        Location goal = t == null ? new Location(plugin.world, HOME_X, 0, HOME_Z) : t.getLocation().clone();
        // never over the spawn plaza
        Vector fromSpawn = new Vector(goal.getX() - 0.5, 0, goal.getZ() - Spawn.SPAWN_Z - 0.5);
        if (fromSpawn.length() < KEEP_AWAY) {
            if (fromSpawn.lengthSquared() < 0.01) fromSpawn = new Vector(0, 0, -1);
            Vector out = fromSpawn.normalize().multiply(KEEP_AWAY);
            goal.setX(0.5 + out.getX());
            goal.setZ(Spawn.SPAWN_Z + 0.5 + out.getZ());
        }
        goal.setY(BoxPlugin.GROUND + (staggered ? 4 : 16 + stage * 3));
        Vector step = goal.toVector().subtract(pos.toVector());
        double len = step.length();
        if (len > 0.1) step.multiply(Math.min(staggered ? 0.06 : 0.12 + stage * 0.02, len) / len);
        pos.add(step);
        pos.setX(Math.max(-80, Math.min(80, pos.getX())));
        pos.setZ(Math.max(-80, Math.min(80, pos.getZ())));
        if (t != null) pos.setDirection(t.getLocation().toVector().subtract(pos.toVector()).setY(0));
        pos.setPitch(0);
        plugin.models.move(model, pos);
        plugin.models.animate(model, 1);
        placeHitbox();
        // tractor beams: 1.5 s of warning (a thin line), then the pull
        long nowMs = System.currentTimeMillis();
        boolean warning = nowMs < beamStart;
        if (nowMs < beamUntil) for (UUID id : new ArrayList<>(beamed)) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || p.getWorld() != plugin.world || !canHurt(p)) continue;
            if (warning) {
                Location head = pos.clone().add(0, scale() * 1.3, 0);
                Vector line = head.toVector().subtract(p.getLocation().toVector());
                double d = line.length();
                if (tick % 3 == 0) for (double s = 0; s < d; s += 2.5)
                    plugin.world.spawnParticle(Particle.WITCH, p.getLocation().add(0, 1, 0).add(line.clone().multiply(s / d)), 1, 0, 0, 0, 0);
                continue;
            }
            Location head = pos.clone().add(0, scale() * 1.3, 0);
            Vector pull = head.toVector().subtract(p.getLocation().toVector());
            double d = pull.length();
            if (d > 45) continue;
            if (tick % 2 == 0) for (double s = 0; s < d; s += 1.2)
                plugin.world.spawnParticle(Particle.DUST, p.getLocation().add(0, 1, 0).add(pull.clone().multiply(s / d)), 1, 0.1, 0.1, 0.1,
                        new Particle.DustOptions(Color.fromRGB(150, 40, 220), 1.6f));
            if (d > 6) { // pulled in, but not all the way up: there's time to hit back
                plugin.antiCheat.exempt(p, 1500);
                p.setVelocity(pull.normalize().multiply(0.25 + stage * 0.05));
            }
            if (tick % 20 == 0) p.damage(0.5 * stage, hitbox);
        }
    }

    void second() {
        long now = System.currentTimeMillis();
        if (!alive()) {
            if (hitbox != null) finish(hitbox.isDead());
            if (plugin.world.getPlayers().isEmpty()) {
                nextAt = Math.max(nextAt, now + 60_000);
                return;
            }
            if (plugin.golem.alive()) nextAt = Math.max(nextAt, now + 60_000); // one boss at a time
            if (!warned && nextAt - now <= 60_000) {
                warned = true;
                Bukkit.broadcast(Component.text("The sky is darkening... the Wither Storm rises over Box spawn in 1 minute!", NamedTextColor.DARK_PURPLE));
            }
            if (now >= nextAt) spawnNow();
            return;
        }
        double max = hitbox.getAttribute(Attribute.MAX_HEALTH).getValue();
        double frac = hitbox.getHealth() / max;
        bar.progress((float) Math.max(0, Math.min(1, frac)));
        bar.name(Component.text("THE WITHER STORM  ", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD).append(Component.text("Stage " + stage + "  ", NamedTextColor.LIGHT_PURPLE))
                .append(Component.text((int) Math.ceil(hitbox.getHealth() * armor) + " ❤", NamedTextColor.RED))
                .append(now < coreUntil ? Component.text("  CORE EXPOSED!", NamedTextColor.GOLD, TextDecoration.BOLD) : Component.empty()));
        // it grows
        long age = now - spawnedAt;
        if (stage < 3 && age > stage * 100_000L) {
            stage++;
            hitbox.setHealth(Math.min(max, hitbox.getHealth() + max * 0.2));
            restage();
            Bukkit.broadcast(Component.text("The Wither Storm GREW to stage " + stage + "!", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
            plugin.world.playSound(pos, Sound.ENTITY_WITHER_AMBIENT, 4, 0.4f);
        }
        // the core: at 2/3 and 1/3 health it staggers
        if ((staggers == 0 && frac < 0.66) || (staggers == 1 && frac < 0.33)) {
            staggers++;
            coreUntil = now + 12_000;
            Bukkit.broadcast(Component.text("The Wither Storm staggers - its command block core is exposed! Double damage!", NamedTextColor.GOLD, TextDecoration.BOLD));
            plugin.world.playSound(pos, Sound.ENTITY_WITHER_HURT, 4, 0.5f);
        }
        if (now < coreUntil) plugin.world.spawnParticle(Particle.END_ROD, pos.clone().add(0, scale() * 0.9, scale() * 0.5), 20, 0.4, 0.4, 0.4, 0.05);
        List<Player> near = targets(55);
        int sec = (int) (age / 1000);
        if (now >= coreUntil) {
            if (sec % (5 - stage) == 0) skulls(near); // every 4 / 3 / 2 s by stage
            if (sec % 7 == 0) beams(near);
            if (sec % 9 == 4) devourMine();
        }
        if (age > 8 * 60_000L) {
            grace.clear();
            Bukkit.broadcast(Component.text("The Wither Storm tore off into the void. It'll be back...", NamedTextColor.GRAY));
            hitbox.remove();
            finish(false);
        }
    }

    private void skulls(List<Player> near) {
        if (near.isEmpty()) return;
        for (int i = 0; i < stage; i++) {
            Player p = near.get(ThreadLocalRandom.current().nextInt(near.size()));
            Location head = pos.clone().add((i - 1) * scale() * 0.8, scale() * 1.4, 0);
            Vector dir = p.getEyeLocation().toVector().subtract(head.toVector()).normalize();
            plugin.world.spawn(head.add(dir.clone().multiply(2)), WitherSkull.class, s -> {
                s.setShooter(hitbox);
                s.setDirection(dir);
                s.setVelocity(dir.multiply(0.6)); // slow enough to dodge
                s.setYield(0);
                s.setIsIncendiary(false);
                s.setCharged(stage == 3);
            });
        }
        plugin.world.playSound(pos, Sound.ENTITY_WITHER_SHOOT, 3, 0.7f);
    }

    private void beams(List<Player> near) {
        beamed.clear();
        List<Player> pool = new ArrayList<>(near);
        java.util.Collections.shuffle(pool);
        for (int i = 0; i < Math.min(pool.size(), stage); i++) {
            Player p = pool.get(i);
            if (plugin.medical.isDowned(p)) continue;
            beamed.add(p.getUniqueId());
            p.showTitle(Title.title(Component.empty(), Component.text("⚠ The Wither Storm is locking on - run or hit it!", NamedTextColor.DARK_PURPLE),
                    Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1500), java.time.Duration.ofMillis(300))));
        }
        beamStart = System.currentTimeMillis() + 1500;
        beamUntil = beamStart + 2500;
        plugin.world.playSound(pos, Sound.BLOCK_BEACON_POWER_SELECT, 3, 0.5f);
    }

    /** A beam tears blocks off the nearest mine and pulls them in; the storm heals a little (the mine refills anyway). */
    private void devourMine() {
        Mines.Mine best = null;
        double bd = Double.MAX_VALUE;
        for (Mines.Mine m : plugin.mines.list) {
            if (m.n > 10) continue; // not Frostpeak's
            double d = Math.pow(m.cx - pos.getX(), 2) + Math.pow(m.cz - pos.getZ(), 2);
            if (d < bd) {
                bd = d;
                best = m;
            }
        }
        if (best == null || bd > 60 * 60) return;
        int eaten = 0;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 6 + stage * 3; i++) {
            int x = best.cx + r.nextInt(-5, 6), z = best.cz + r.nextInt(-5, 6);
            for (int y = best.y + Mines.HEIGHT - 1; y >= best.y; y--) {
                Block b = plugin.world.getBlockAt(x, y, z);
                if (b.getType().isAir()) continue;
                if (!best.isMineBlock(b.getType())) break;
                Material type = b.getType();
                b.setType(Material.AIR, false);
                best.left--;
                eaten++;
                debris(b.getLocation().add(0.5, 0.5, 0.5), type);
                break;
            }
        }
        if (eaten > 0) {
            double max = hitbox.getAttribute(Attribute.MAX_HEALTH).getValue();
            hitbox.setHealth(Math.min(max, hitbox.getHealth() + max * 0.004 * eaten));
            plugin.world.playSound(pos, Sound.BLOCK_PORTAL_TRIGGER, 1.5f, 1.6f);
        }
    }

    private void debris(Location from, Material type) {
        BlockDisplay d = plugin.world.spawn(from, BlockDisplay.class, b -> {
            b.setPersistent(false);
            b.setBlock(type.createBlockData());
            b.setTeleportDuration(3);
            b.setTransformation(new Transformation(new Vector3f(-0.3f, -0.3f, -0.3f), new AxisAngle4f(), new Vector3f(0.6f, 0.6f, 0.6f), new AxisAngle4f()));
        });
        new org.bukkit.scheduler.BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!d.isValid() || ++t > 30 || !alive()) {
                    cancel();
                    d.remove();
                    return;
                }
                Vector to = pos.toVector().add(new Vector(0, scale() * 0.8, 0)).subtract(d.getLocation().toVector());
                if (to.length() < 1.5) {
                    cancel();
                    d.remove();
                    return;
                }
                d.teleport(d.getLocation().add(to.multiply(Math.min(1, 2.0 / to.length()))));
                plugin.world.spawnParticle(Particle.REVERSE_PORTAL, d.getLocation(), 3, 0.1, 0.1, 0.1, 0.02);
            }
        }.runTaskTimer(plugin, 2, 2);
    }

    /** A storm skull hit something: our own damage (vanilla wither skulls are tuned for a much harder fight). */
    boolean skullHit(Entity skull, Entity hit) {
        if (!(skull instanceof WitherSkull ws) || !(ws.getShooter() instanceof Entity sh) || !is(sh)) return false;
        Location at = skull.getLocation();
        skull.remove();
        plugin.world.spawnParticle(Particle.EXPLOSION, at, 1);
        plugin.world.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 1.3f);
        for (Player p : plugin.world.getPlayers()) {
            if (p.getLocation().distanceSquared(at) > 2.5 * 2.5 || p.getGameMode() != GameMode.SURVIVAL || !canHurt(p)) continue;
            p.damage(2 + stage, hitbox);
            p.addPotionEffect(new PotionEffect(PotionEffectType.WITHER, 40, 0));
        }
        plugin.clones.splash(at, 2.5, 2 + stage, hitbox, this::canHurt); // clones of players in the fight
        return true;
    }

    private void finish(boolean killed) {
        if (bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
        if (model != null) plugin.models.remove(model);
        model = null;
        Location at = pos == null ? plugin.spawn.spawn(plugin.world) : pos.clone();
        hitbox = null;
        warned = false;
        beamed.clear();
        fighters.clear();
        nextAt = System.currentTimeMillis() + minutes() * 60_000L;
        if (!killed || damage.isEmpty()) {
            damage.clear();
            return;
        }
        plugin.world.spawnParticle(Particle.EXPLOSION_EMITTER, at, 8, 3, 3, 3);
        plugin.world.playSound(at, Sound.ENTITY_WITHER_DEATH, 5, 0.6f);
        double total = 0;
        for (double d : damage.values()) total += d;
        List<Map.Entry<UUID, Double>> order = new ArrayList<>(damage.entrySet());
        order.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        Bukkit.broadcast(Component.text("☠ THE WITHER STORM HAS FALLEN (stage " + stage + ")! Top fighters:", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD));
        int i = 0;
        for (Map.Entry<UUID, Double> e : order) {
            Player p = Bukkit.getPlayer(e.getKey());
            double share = e.getValue() / total;
            if (i < 3) Bukkit.broadcast(Component.text(" #" + (i + 1) + " " + (p == null ? "?" : p.getName()) + " - " + Math.round(share * 100) + "%", NamedTextColor.LIGHT_PURPLE));
            Profile sp = null;
            for (Profile x : plugin.profiles.all()) if (x.id.equals(e.getKey())) sp = x;
            if (sp != null) { // the Storm Slayers board
                sp.stormDamage += e.getValue() * armor;
                if (share >= 0.05 || i == 0) sp.stormKills++;
            }
            if (p != null) {
                Profile pr = plugin.profiles.get(p);
                double pay = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, pr.rank + 1)) * (0.5 + 1.5 * share) * (1 + 0.25 * (stage - 1));
                pr.add(pay);
                List<String> got = new ArrayList<>();
                got.add(Econ.money(pay));
                pr.orbs += i == 0 ? 2 : 1;
                got.add((i == 0 ? 2 : 1) + " Power Orb" + (i == 0 ? "s" : ""));
                double tok = Math.round((100 + 400 * share) * stage * plugin.events.tokens(pr));
                plugin.events.addTokens(pr, tok);
                got.add((long) tok + " tokens");
                if (i == 0) {
                    pr.petEggs++;
                    got.add("a Pet Egg");
                }
                if (share >= 0.05 || i == 0) {
                    plugin.dungeon.drop(p, p.getLocation(), plugin.crates.key(Power.Rarity.EPIC, 1), null);
                    got.add("an Epic Key");
                }
                if (i == 0) {
                    plugin.dungeon.drop(p, p.getLocation(), plugin.crates.key(Power.Rarity.LEGENDARY, 1), null);
                    got.add("a Legendary Key");
                    if (pr.cosmetics.add("title_storm")) got.add("the Mythical title [Storm Slayer] (/cosmetics)");
                    plugin.cosmetics.killEffect(p, at);
                }
                p.sendMessage(Component.text("You did " + Math.round(share * 100) + "% of the damage: " + String.join(", ", got), NamedTextColor.GREEN));
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 0.8f);
            }
            i++;
        }
        damage.clear();
        plugin.spawn.updateStormBoard(plugin.profiles.stormTop(10));
    }

    void shutdown() {
        if (hitbox != null) hitbox.remove();
        if (model != null) plugin.models.remove(model);
        if (bar != null) for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
    }

    String sidebar() {
        if (alive()) return "STAGE " + stage + "!";
        long s = secondsLeft();
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    LivingEntity entity() {
        return alive() ? hitbox : null;
    }
}
