package net.moddedrealms.city;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Street crime: hurting people (fists or guns), shopkeepers behind the counter of every shop, café, restaurant and bar
 * (with a player near), shop and bank robberies, and cash you carry as notes: it drops when you die and is paid into
 * your account at the bank.
 */
final class Crime implements Listener {

    static final String SHOPKEEPER = "shopkeeper", TELLER = "teller", BODY = "body", RESIDENT = "resident", MUGGER = "mugger", CAR_THIEF = "carthief";
    private static final java.util.Set<String> HURTABLE = java.util.Set.of(Pedestrians.KIND, SHOPKEEPER, TELLER, RESIDENT, MUGGER, CAR_THIEF);
    private static final java.util.Set<String> LIVED_IN = java.util.Set.of("home", "flats", "hotel", "office", "shop", "cafe", "restaurant", "bar");
    private static final String[] RESIDENT_LINES = {"Oh! Hello. Can I help you?", "Just relaxing at home.", "Busy day at work.",
            "Have you seen the news? Robberies everywhere.", "Lock your car, there are thieves about.", "I love this neighbourhood.",
            "Shopping again, my wallet hates me.", "The coffee here is the best in town."};

    private final CityPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Double> health = new HashMap<>();
    private final Map<UUID, Integer> gunCrimeAt = new HashMap<>();          // NPCs that have been hurt
    private final Map<UUID, int[]> fightBack = new HashMap<>();        // NPC -> {until, next hit} (and who: in angry)
    private final Map<UUID, UUID> angry = new HashMap<>();
    private final Map<Lots.Lot, Mannequin> keepers = new HashMap<>();
    private final Map<Lots.Lot, List<Mannequin>> residents = new HashMap<>();
    private final Map<UUID, Mugging> muggings = new HashMap<>(); // by mugger
    private final Map<String, Integer> stolenCars = new HashMap<>(); // car id -> when the police find it
    private int mugAt = 2400, theftAt = 3600, shootingAt = 4800;

    private static final class Mugging {
        Mannequin m;
        UUID victim;
        int start, stage; // 0 walking up, 1 demanding, 2 running off with it
        long loot;
        double hits;
    }
    private final Map<Lots.Lot, Integer> robbedAt = new HashMap<>();
    private Mannequin teller;
    private int bankRobbedAt = -999999;
    private final Map<UUID, Heist> heists = new HashMap<>();
    private final Map<UUID, Integer> aimAt = new HashMap<>();

    private static final class Heist {
        boolean bank;
        Lots.Lot lot;
        Mannequin victim;
        Location at;
        int start, length;
        BossBar bar;
    }

    Crime(CityPlugin plugin) {
        this.plugin = plugin;
    }

    private int cfg(String k, int d) {
        return plugin.getConfig().getInt("crime." + k, d);
    }

    private String kind(Entity e) {
        return e.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING);
    }

    // ---------------------------------------------------------------------------------------------- cash notes

    ItemStack cash(long amount) {
        ItemStack it = new ItemStack(Material.PAPER);
        it.editMeta(m -> {
            m.itemName(Component.text("Cash: " + Money.fmt(amount), NamedTextColor.GREEN));
            m.lore(List.of(Component.text("Notes. Pay them in at the bank (phone, Bank).", NamedTextColor.DARK_GRAY),
                    Component.text("You drop them if you die.", NamedTextColor.DARK_GRAY)));
            m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "cash");
            m.getPersistentDataContainer().set(plugin.kCar, PersistentDataType.LONG, amount);
        });
        return it;
    }

    long cashValue(ItemStack it) {
        if (it == null || !it.hasItemMeta() || !"cash".equals(it.getItemMeta().getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING))) return 0;
        Long v = it.getItemMeta().getPersistentDataContainer().get(plugin.kCar, PersistentDataType.LONG);
        return v == null ? 0 : v * it.getAmount();
    }

    long carried(Player p) {
        long n = 0;
        for (ItemStack it : p.getInventory().getContents()) n += cashValue(it);
        return n;
    }

    void giveNotes(Player p, long amount) {
        if (amount <= 0) return;
        var left = p.getInventory().addItem(cash(amount));
        for (ItemStack note : left.values())
            p.getWorld().dropItemNaturally(p.getLocation(), note).setOwner(p.getUniqueId());
        plugin.tell(p, left.isEmpty() ? "Paid in notes. Open an account at the bank for direct pay."
                : "Inventory full! Pick up your wages at your feet.");
    }

    /** Check the whole price first. Replace the last stack with exact change, even with no free slots. */
    boolean spendNotes(Player p, long amount) {
        if (carried(p) < amount) return false;
        ItemStack[] items = p.getInventory().getContents();
        for (int i = 0; i < items.length && amount > 0; i++) {
            long value = cashValue(items[i]);
            if (value <= 0) continue;
            p.getInventory().setItem(i, value > amount ? cash(value - amount) : null);
            amount -= value;
        }
        return true;
    }

    /** Recheck the marked bank at click time for both opening and deposits. */
    void bank(Player p) {
        Location bank = plugin.services.get("bank");
        if (bank == null || bank.getWorld() != p.getWorld() || bank.distance(p.getLocation()) > 15) {
            plugin.deny(p, bank == null ? "There's no bank in the city yet." : "Visit the bank to open an account or deposit cash. The GPS shows the way.");
            if (bank != null && plugin.jobs.of(p) == null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Bank", bank.getX(), bank.getY(), bank.getZ()));
            return;
        }
        if (!plugin.money.of(p).bank) {
            plugin.money.openBank(p);
            plugin.tell(p, "Account opened. Future wages go straight to your bank. Click Bank again to deposit notes.");
            return;
        }
        long total = 0;
        ItemStack[] c = p.getInventory().getContents();
        for (int i = 0; i < c.length; i++) {
            long v = cashValue(c[i]);
            if (v > 0) {
                total += v;
                p.getInventory().setItem(i, null);
            }
        }
        if (total == 0) {
            plugin.deny(p, "You're not carrying any cash.");
            return;
        }
        plugin.money.add(p, total);
        plugin.tell(p, "Paid in " + Money.fmt(total) + ". Your account: " + Money.fmt(plugin.money.cash(p)) + ".");
    }

    /** Dying drops the notes you carry, even where everything else is kept. */
    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        if (plugin.city.world() != e.getPlayer().getWorld()) return;
        for (var it = e.getItemsToKeep().iterator(); it.hasNext(); ) {
            ItemStack s = it.next();
            if (cashValue(s) > 0) {
                e.getDrops().add(s);
                it.remove();
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- hurting people

    /** Fists: a punch on a person in the street (Mannequins can't be hurt the normal way). */
    @EventHandler
    public void onPunch(PrePlayerAttackEntityEvent e) {
        if (!(e.getAttacked() instanceof Mannequin m) || !plugin.medical.canFight(e.getPlayer())) return; // (down, or both arms hit)
        String k = kind(m);
        if (Police.OFFICER.equals(k)) { // police officers can be hit too (a serious crime)
            e.setCancelled(true);
            plugin.police.officerPunched(e.getPlayer(), m);
            return;
        }
        if (k == null || !HURTABLE.contains(k)) return;
        e.setCancelled(true);
        hurt(e.getPlayer(), m, 2.0, false);
    }

    /** Someone hurt a person on the street, a shopkeeper or a bank teller: by gun or by fist. True when handled. */
    boolean hurt(Player by, Mannequin m, double dmg, boolean gun) {
        String k = kind(m);
        if (k == null || !HURTABLE.contains(k)) return false;
        if (plugin.police.onDuty(by) && !MUGGER.equals(k) && !CAR_THIEF.equals(k)) return false; // the police job has its own rules (a warning)
        if (MUGGER.equals(k) || CAR_THIEF.equals(k)) { // self-defence: no crime; they give up and run (dropping what they took)
            criminalHit(by, m, dmg);
            return true;
        }
        double hp = health.getOrDefault(m.getUniqueId(), 20.0) - dmg;
        health.put(m.getUniqueId(), hp);
        World w = m.getWorld();
        w.playSound(m.getLocation(), Sound.ENTITY_PLAYER_HURT, SoundCategory.NEUTRAL, 1f, 1f);
        w.spawnParticle(Particle.BLOCK, m.getLocation().add(0, 1.2, 0), 10, 0.2, 0.3, 0.2, Material.REDSTONE_BLOCK.createBlockData());
        if (hp <= 0) {
            kill(m);
            plugin.police.offence(by, "murder", 3, true);
            return true;
        }
        if (gun) {
            Integer last = gunCrimeAt.put(by.getUniqueId(), plugin.ticks());
            if (last == null || plugin.ticks() - last > 200) plugin.police.offence(by, "shooting someone", 2, true);
        }
        else if (!fightBack.containsKey(m.getUniqueId())) {
            // half of them hit back for a few seconds; the rest just shout
            if (random.nextBoolean()) {
                fightBack.put(m.getUniqueId(), new int[]{plugin.ticks() + 120, plugin.ticks() + 10});
                angry.put(m.getUniqueId(), by.getUniqueId());
                by.sendMessage(Component.text("Stranger: ", NamedTextColor.GRAY).append(Component.text("Hey! You want a fight?", NamedTextColor.WHITE)));
            } else {
                by.sendMessage(Component.text("Stranger: ", NamedTextColor.GRAY).append(Component.text("Ow! Somebody call the police!", NamedTextColor.WHITE)));
                plugin.police.offence(by, "assault", 1, false);
            }
        }
        return true;
    }

    /** They fall where they stood, and a few notes fall out of their pocket. */
    void kill(Mannequin m) {
        health.remove(m.getUniqueId());
        fightBack.remove(m.getUniqueId());
        plugin.pedestrians.forget(m);
        keepers.values().remove(m);
        if (m == teller) teller = null;
        m.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, BODY);
        m.setDescription(null);
        m.setPose(Pose.SLEEPING, true);
        Location l = m.getLocation();
        m.teleport(l.clone().add(0, -0.3, 0));
        if (random.nextDouble() < 0.7) m.getWorld().dropItemNaturally(l, cash(5 + random.nextInt(56)));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (m.isValid()) m.remove();
        }, 20L * cfg("body-seconds", 30));
    }

    // ---------------------------------------------------------------------------------------------- shopkeepers and the bank teller

    /** Every 10 ticks. */
    void tick(int now) {
        // NPCs who hit back
        for (var it = fightBack.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Entity en = plugin.getServer().getEntity(e.getKey());
            Player p = plugin.getServer().getPlayer(angry.getOrDefault(e.getKey(), new UUID(0, 0)));
            if (!(en instanceof Mannequin m) || p == null || now > e.getValue()[0]) {
                it.remove();
                continue;
            }
            if (now >= e.getValue()[1] && p.getWorld() == m.getWorld() && p.getLocation().distance(m.getLocation()) < 2.8 && !p.isDead()) {
                e.getValue()[1] = now + 20;
                m.swingMainHand();
                p.damage(2.0);
            }
        }
        if (now % 20 == 0) keepers(now);
        if (now % 20 == 0) residents(now);
        robberies(now);
        muggings(now);
        if (now % 20 == 0) npcCrime(now);
    }

    private void keepers(int now) {
        World w = plugin.city.world();
        if (w == null) return;
        // gone when nobody is near
        for (var it = keepers.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Mannequin m = e.getValue();
            if (!m.isValid() || plugin.cars.nearestPlayer(w, m.getX(), m.getZ()) > 64) {
                if (m.isValid() && !heistOn(m)) m.remove();
                if (!m.isValid() || !heistOn(m)) it.remove();
            }
        }
        if (w.getPlayers().isEmpty() || !plugin.getConfig().getBoolean("crime.shopkeepers", true)) return;
        for (Lots.Lot l : plugin.lots.lots) {
            if (l.type == null || !Jobs.BUSINESSES.contains(l.type) || l.building < 0 || !w.getName().equals(l.world) || keepers.containsKey(l)) continue;
            double cx = l.x + l.sx / 2.0, cz = l.z + l.sz / 2.0;
            if (!w.isChunkLoaded((int) Math.floor(cx) >> 4, (int) Math.floor(cz) >> 4) || plugin.cars.nearestPlayer(w, cx, cz) > 40) continue;
            if (keepers.size() >= cfg("max-shopkeepers", 12)) break;
            Location at = indoorSpot(w, cx, cz, l.y + 1);
            if (at == null) continue;
            Mannequin m = plugin.police.person(w, at, SHOPKEEPER);
            m.setDescription(Component.text(Jobs.typeName(l.type), NamedTextColor.GOLD));
            keepers.put(l, m);
        }
        Location bank = plugin.services.get("bank");
        if (bank != null && bank.getWorld() == w && (teller == null || !teller.isValid())
                && plugin.cars.nearestPlayer(w, bank.getX(), bank.getZ()) < 40) {
            teller = plugin.police.person(w, bank, TELLER);
            teller.setDescription(Component.text("Bank teller", NamedTextColor.GOLD));
        } else if (teller != null && teller.isValid() && bank != null && plugin.cars.nearestPlayer(w, bank.getX(), bank.getZ()) > 64 && !heistOn(teller)) {
            teller.remove();
            teller = null;
        }
    }

    /** A place to stand on the ground floor, under a roof, near the middle of a lot. */
    private Location indoorSpot(World w, double cx, double cz, double base) {
        for (int r = 0; r <= 4; r++)
            for (int dx = -r; dx <= r; dx++)
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    double x = Math.floor(cx) + dx + 0.5, z = Math.floor(cz) + dz + 0.5;
                    for (int dy = -1; dy <= 3; dy++) {
                        double y = base + dy;
                        if (roomy(w, x, y, z) && w.getBlockAt((int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z)).isSolid()
                                && w.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z)) > y + 2)
                            return new Location(w, x, y, z, random.nextFloat() * 360, 0);
                    }
                }
        return null;
    }

    private boolean heistOn(Mannequin m) {
        for (Heist h : heists.values()) if (h.victim == m) return true;
        return false;
    }

    // ---------------------------------------------------------------------------------------------- robberies

    /** Aim a gun at a shopkeeper (or the bank teller) for a moment: hands up, and the till (or the vault) opens. */
    private void robberies(int now) {
        World w = plugin.city.world();
        if (w == null) return;
        for (Player p : w.getPlayers()) {
            UUID id = p.getUniqueId();
            Heist h = heists.get(id);
            if (h != null) {
                heistTick(p, h, now);
                continue;
            }
            if (!plugin.guns.holding(p) || plugin.police.onDuty(p) || plugin.police.isHeld(p)) {
                aimAt.remove(id);
                continue;
            }
            Entity t = p.getTargetEntity(7);
            if (!(t instanceof Mannequin m) || !(SHOPKEEPER.equals(kind(m)) || TELLER.equals(kind(m)))) {
                aimAt.remove(id);
                continue;
            }
            int since = aimAt.merge(id, 0, (a, b) -> a) ;
            if (since == 0) {
                aimAt.put(id, now);
                p.sendActionBar(Component.text("Keep your gun on them...", NamedTextColor.RED));
                continue;
            }
            if (now - since < 30) continue;
            aimAt.remove(id);
            boolean bank = TELLER.equals(kind(m));
            Lots.Lot lot = null;
            for (var e : keepers.entrySet()) if (e.getValue() == m) lot = e.getKey();
            if (bank ? now - bankRobbedAt < 20 * cfg("bank-cooldown-seconds", 1800) : lot != null && now - robbedAt.getOrDefault(lot, -999999) < 20 * cfg("shop-cooldown-seconds", 600)) {
                say(p, bank ? "Teller" : "Shopkeeper", "There's nothing left! You lot already cleaned us out.");
                continue;
            }
            h = new Heist();
            h.bank = bank;
            h.lot = lot;
            h.victim = m;
            h.at = m.getLocation();
            h.start = now;
            h.length = 20 * (bank ? cfg("bank-seconds", 60) : cfg("shop-seconds", 10));
            h.bar = BossBar.bossBar(Component.text(bank ? "BANK ROBBERY: the vault is opening" : "ROBBERY: emptying the till", NamedTextColor.WHITE), 0f, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
            p.showBossBar(h.bar);
            heists.put(id, h);
            if (bank) bankRobbedAt = now;
            else if (lot != null) robbedAt.put(lot, now);
            m.setPose(Pose.SNEAKING, true);
            say(p, bank ? "Teller" : "Shopkeeper", bank ? "Please don't shoot! I'll open the vault, it takes a minute..." : "Don't shoot! Take it, take it all!");
            p.showTitle(Title.title(Component.text(bank ? "Bank robbery!" : "Robbery!", NamedTextColor.RED), Component.text("Stay close until it's done", NamedTextColor.GRAY),
                    Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1800), Duration.ofMillis(400))));
            // the alarm: a robbery is always reported, the bank's at once and loudly
            plugin.police.offence(p, bank ? "robbing the bank" : "armed robbery", bank ? 4 : 3, true);
            plugin.prints.scene(p, bank ? "robbing the bank" : "armed robbery", (bank ? "the bank" : "a shop") + " at " + h.at.getBlockX() + " " + h.at.getBlockZ());
            if (bank) w.playSound(h.at, Sound.BLOCK_BELL_USE, SoundCategory.BLOCKS, 3f, 0.8f);
            plugin.getLogger().info((bank ? "Bank robbery" : "Shop robbery") + " by " + p.getName() + " at " + h.at.getBlockX() + " " + h.at.getBlockZ());
        }
    }

    private void heistTick(Player p, Heist h, int now) {
        double done = (now - h.start) / (double) h.length;
        if (p.getWorld() != h.at.getWorld() || p.getLocation().distance(h.at) > (h.bank ? 15 : 8) || plugin.police.isHeld(p) || p.isDead()) {
            endHeist(p, h);
            plugin.deny(p, "You left before it was done: no money.");
            return;
        }
        h.bar.progress((float) Math.min(1, done));
        if (h.bank && now % 40 == 0) h.at.getWorld().playSound(h.at, Sound.BLOCK_BELL_USE, SoundCategory.BLOCKS, 2f, 0.8f);
        if (done < 1) return;
        endHeist(p, h);
        long take = h.bank ? cfg("bank-min", 3000) + random.nextInt(Math.max(1, cfg("bank-max", 8000) - cfg("bank-min", 3000)))
                : cfg("shop-min", 150) + random.nextInt(Math.max(1, cfg("shop-max", 600) - cfg("shop-min", 150)));
        var left = p.getInventory().addItem(cash(take));
        for (ItemStack it : left.values()) p.getWorld().dropItemNaturally(p.getLocation(), it);
        p.playSound(p, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.PLAYERS, 0.8f, 0.8f);
        plugin.tell(p, "You got " + Money.fmt(take) + " in cash. Now get away, and don't get caught with it: pay it in at the bank when the heat is off.");
    }

    private void endHeist(Player p, Heist h) {
        heists.remove(p.getUniqueId());
        if (h.bar != null) p.hideBossBar(h.bar);
        if (h.victim != null && h.victim.isValid()) h.victim.setPose(Pose.STANDING, false);
    }

    private void say(Player p, String who, String text) {
        p.sendMessage(Component.text(who + ": ", NamedTextColor.GRAY).append(Component.text(text, NamedTextColor.WHITE)));
    }

    /** Staff: where the shopkeepers and the teller are standing. */
    List<String> where() {
        List<String> out = new ArrayList<>();
        for (var e : keepers.entrySet()) if (e.getValue().isValid()) {
            Location l = e.getValue().getLocation();
            out.add(Jobs.typeName(e.getKey().type) + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ());
        }
        int r = 0;
        for (List<Mannequin> l : residents.values()) r += l.size();
        out.add("people indoors: " + r);
        if (teller != null && teller.isValid()) out.add("Bank teller " + teller.getLocation().getBlockX() + " " + teller.getLocation().getBlockY() + " " + teller.getLocation().getBlockZ());
        return out;
    }

    // ---------------------------------------------------------------------------------------------- people at home and at work

    private void residents(int now) {
        World w = plugin.city.world();
        if (w == null) return;
        int total = 0;
        for (var it = residents.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            e.getValue().removeIf(m -> !m.isValid() || !RESIDENT.equals(kind(m)));
            Lots.Lot l = e.getKey();
            if (e.getValue().isEmpty() || plugin.cars.nearestPlayer(w, l.x + l.sx / 2.0, l.z + l.sz / 2.0) > 64) {
                for (Mannequin m : e.getValue()) m.remove();
                it.remove();
                continue;
            }
            total += e.getValue().size();
            // a little life: turn round, take a step
            for (Mannequin m : e.getValue()) {
                if (random.nextDouble() < 0.25) {
                    Location to = m.getLocation();
                    to.setYaw(to.getYaw() + (float) (random.nextGaussian() * 60));
                    if (random.nextDouble() < 0.4) {
                        double rad = Math.toRadians(to.getYaw());
                        double nx = to.getX() - Math.sin(rad) * 0.8, nz = to.getZ() + Math.cos(rad) * 0.8;
                        double mx = (to.getX() + nx) / 2, mz = (to.getZ() + nz) / 2; // the way there too: no cutting a corner
                        if (l.contains((int) Math.floor(nx), (int) Math.floor(nz)) && roomy(w, nx, to.getY(), nz) && roomy(w, mx, to.getY(), mz)
                                && w.getBlockAt((int) Math.floor(nx), (int) Math.floor(to.getY()) - 1, (int) Math.floor(nz)).isSolid()) {
                            to.setX(nx);
                            to.setZ(nz);
                        }
                    }
                    m.teleport(to);
                    m.setBodyYaw(to.getYaw());
                }
            }
        }
        if (w.getPlayers().isEmpty() || !plugin.getConfig().getBoolean("crime.residents", true)) return;
        int max = cfg("max-residents", 24);
        for (Lots.Lot l : plugin.lots.lots) {
            if (total >= max) break;
            if (l.type == null || !LIVED_IN.contains(l.type) || l.building < 0 || !w.getName().equals(l.world) || residents.containsKey(l)) continue;
            double cx = l.x + l.sx / 2.0, cz = l.z + l.sz / 2.0;
            if (!w.isChunkLoaded((int) Math.floor(cx) >> 4, (int) Math.floor(cz) >> 4) || plugin.cars.nearestPlayer(w, cx, cz) > 48) continue;
            List<Mannequin> in = new ArrayList<>();
            int want = Jobs.BUSINESSES.contains(l.type) || l.type.equals("hotel") || l.type.equals("office") ? 2 : 1 + random.nextInt(2);
            for (int i = 0; i < want; i++) {
                Location at = randomIndoor(w, l);
                if (at == null) break;
                Mannequin m = plugin.police.person(w, at, RESIDENT);
                in.add(m);
            }
            residents.put(l, in); // even empty: tried
            total += in.size();
        }
    }

    /** Room for a whole person here (their body is about 0.6 wide): no standing half inside a wall. */
    private static boolean roomy(World w, double x, double y, double z) {
        for (double dx = -0.3; dx <= 0.3; dx += 0.6)
            for (double dz = -0.3; dz <= 0.3; dz += 0.6)
                if (!Police.standable(w, x + dx, y, z + dz)) return false;
        return true;
    }

    /** A random spot on the ground floor of a lot, under a roof. */
    private Location randomIndoor(World w, Lots.Lot l) {
        for (int t = 0; t < 30; t++) {
            double x = l.x + 2 + random.nextInt(Math.max(1, l.sx - 4)) + 0.5, z = l.z + 2 + random.nextInt(Math.max(1, l.sz - 4)) + 0.5;
            for (int dy = -1; dy <= 3; dy++) {
                double y = l.y + 1 + dy;
                if (roomy(w, x, y, z) && w.getBlockAt((int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z)).isSolid()
                        && w.getHighestBlockYAt((int) Math.floor(x), (int) Math.floor(z)) > y + 2)
                    return new Location(w, x, y, z, random.nextFloat() * 360, 0);
            }
        }
        return null;
    }

    /** Right-click someone indoors: a word or two. */
    @EventHandler
    public void onTalk(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND || !(e.getRightClicked() instanceof Mannequin m) || !RESIDENT.equals(kind(m))) return;
        if (plugin.guns.holding(e.getPlayer())) return;
        say(e.getPlayer(), "Resident", RESIDENT_LINES[random.nextInt(RESIDENT_LINES.length)]);
    }

    // ---------------------------------------------------------------------------------------------- NPC crime

    /** Every second: now and then a mugging, a car theft or a street shooting somewhere near a player. */
    private void npcCrime(int now) {
        World w = plugin.city.world();
        if (w == null || w.getPlayers().isEmpty() || !plugin.getConfig().getBoolean("crime.npc-crime", true)) return;
        List<Player> ps = new ArrayList<>();
        for (Player p : w.getPlayers())
            if (p.getGameMode() == org.bukkit.GameMode.SURVIVAL || p.getGameMode() == org.bukkit.GameMode.ADVENTURE) ps.add(p);
        if (ps.isEmpty()) return;
        if (now >= mugAt) {
            mugAt = now + 20 * (cfg("mug-every-seconds", 480) / 2 + random.nextInt(Math.max(1, cfg("mug-every-seconds", 480))));
            mug(ps.get(random.nextInt(ps.size())), now);
        }
        if (now >= theftAt) {
            theftAt = now + 20 * (cfg("car-theft-every-seconds", 600) / 2 + random.nextInt(Math.max(1, cfg("car-theft-every-seconds", 600))));
            stealCar(ps.get(random.nextInt(ps.size())));
        }
        if (now >= shootingAt) {
            shootingAt = now + 20 * (cfg("shooting-every-seconds", 900) / 2 + random.nextInt(Math.max(1, cfg("shooting-every-seconds", 900))));
            plugin.police.ambientShooting(ps.get(random.nextInt(ps.size())).getLocation());
        }
        // stolen cars turn up at the impound after a while
        for (var it = stolenCars.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            if (now < e.getValue()) continue;
            it.remove();
            Car c = plugin.cars.cars.get(e.getKey());
            if (c == null) continue;
            c.impoundFine = 0;
            plugin.cars.save();
            Player o = c.owner == null ? null : plugin.getServer().getPlayer(UUID.fromString(c.owner));
            if (o != null) plugin.tell(o, "Good news: the police found your stolen car. Pick it up at the impound lot (no fine): phone, My car shows the way.");
        }
    }

    /** A mugger walks up to someone on foot and wants their cash. Hit them to fight them off. */
    boolean mug(Player p, int now) {
        if (p.isInsideVehicle() || plugin.police.isHeld(p) || plugin.police.onDuty(p) || Police.indoors(p)) return false;
        World w = p.getWorld();
        Location from = null;
        for (int t = 0; t < 20 && from == null; t++) {
            double a = random.nextDouble() * Math.PI * 2;
            double x = p.getX() + Math.cos(a) * 9, z = p.getZ() + Math.sin(a) * 9;
            double y = Car.groundAt(w, x, z, p.getY() + 3);
            if (Math.abs(y - p.getY()) < 2 && Police.standable(w, x, y, z)) from = new Location(w, x, y, z);
        }
        if (from == null) return false;
        Mugging g = new Mugging();
        g.m = plugin.police.person(w, from, MUGGER);
        g.m.setDescription(null);
        g.victim = p.getUniqueId();
        g.start = now;
        muggings.put(g.m.getUniqueId(), g);
        plugin.getLogger().info("Mugger after " + p.getName());
        return true;
    }

    private void muggings(int now) {
        for (var it = muggings.values().iterator(); it.hasNext(); ) {
            Mugging g = it.next();
            Player p = plugin.getServer().getPlayer(g.victim);
            if (!g.m.isValid() || p == null || p.getWorld() != g.m.getWorld() || now - g.start > 20 * 90) {
                if (g.m.isValid()) g.m.remove();
                it.remove();
                continue;
            }
            Location ml = g.m.getLocation(), pl = p.getLocation();
            double d = ml.distance(pl);
            if (g.stage == 0) {
                if (d < 2.2) {
                    g.stage = 1;
                    g.start = now;
                    say(p, "Stranger", "Hand over your cash. Now!");
                    p.showTitle(Title.title(Component.text("You're being mugged!", NamedTextColor.RED), Component.text("Hit them to fight back", NamedTextColor.GRAY),
                            Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1600), Duration.ofMillis(300))));
                } else step(g.m, pl, 0.6);
            } else if (g.stage == 1) {
                face(g.m, pl);
                if (now - g.start >= 20 * cfg("mug-seconds", 4)) {
                    long took = 0;
                    ItemStack[] c = p.getInventory().getContents();
                    for (int i = 0; i < c.length; i++) {
                        long v = cashValue(c[i]);
                        if (v > 0) {
                            took += v;
                            p.getInventory().setItem(i, null);
                        }
                    }
                    g.loot = took;
                    g.stage = 2;
                    g.start = now;
                    if (took > 0) {
                        say(p, "Stranger", "Thanks for the cash, sucker!");
                        plugin.deny(p, "You were robbed of " + Money.fmt(took) + ". Catch the mugger and hit them to get it back!");
                    } else say(p, "Stranger", "No cash? Next time carry some!");
                }
            } else {
                Location away = ml.clone().add(ml.clone().subtract(pl).toVector().setY(0).normalize().multiply(2));
                step(g.m, away, 0.45);
                if (d > 40) {
                    g.m.remove();
                    it.remove();
                }
            }
        }
    }

    private void criminalHit(Player by, Mannequin m, double dmg) {
        Mugging g = muggings.get(m.getUniqueId());
        double hp = health.getOrDefault(m.getUniqueId(), 12.0) - dmg;
        health.put(m.getUniqueId(), hp);
        m.getWorld().playSound(m.getLocation(), Sound.ENTITY_PLAYER_HURT, SoundCategory.NEUTRAL, 1f, 1f);
        if (g != null) {
            g.hits += dmg;
            if (g.loot > 0) {
                m.getWorld().dropItemNaturally(m.getLocation(), cash(g.loot));
                g.loot = 0;
                say(by, "Mugger", "Ow! Fine, take it back!");
            } else if (g.stage < 2) say(by, "Mugger", "Ow! Forget it!");
            g.stage = 2;
        }
        if (CAR_THIEF.equals(kind(m))) {
            say(by, "Car thief", "Alright, alright, I'm going!");
            thieves.remove(m.getUniqueId());
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> { if (m.isValid()) m.remove(); }, 20);
        }
        if (hp <= 0) kill(m);
    }

    private void step(Mannequin m, Location to, double speed) {
        Location l = m.getLocation();
        double dx = to.getX() - l.getX(), dz = to.getZ() - l.getZ(), len = Math.hypot(dx, dz);
        if (len < 0.01) return;
        double s = Math.min(speed, len);
        double nx = l.getX() + dx / len * s, nz = l.getZ() + dz / len * s;
        double ny = Car.groundAt(m.getWorld(), nx, nz, l.getY() + 1.2);
        if (Math.abs(ny - l.getY()) > 1.2) ny = l.getY();
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        m.teleport(new Location(m.getWorld(), nx, ny, nz, yaw, 0));
        m.setBodyYaw(yaw);
    }

    private void face(Mannequin m, Location at) {
        Location l = m.getLocation();
        float yaw = (float) Math.toDegrees(Math.atan2(-(at.getX() - l.getX()), at.getZ() - l.getZ()));
        l.setYaw(yaw);
        m.teleport(l);
        m.setBodyYaw(yaw);
    }

    private final Map<UUID, Object[]> thieves = new HashMap<>(); // thief -> {car, owner, until}

    /** An unlocked car its owner has left a little way off: a thief takes it (the police find it later). */
    boolean stealCar(Player owner) {
        Car target = null;
        for (Car c : plugin.cars.ownedBy(owner)) {
            if (c.work || c.locked || c.occupied() || c.impoundFine > 0 || stolenCars.containsKey(c.id) || !c.spawned()) continue;
            double d = Math.hypot(c.x - owner.getX(), c.z - owner.getZ());
            if (d > 35 && d < 160) target = c;
        }
        if (target == null) return false;
        Car c = target;
        World w = c.bukkitWorld(plugin);
        double[] door = c.at(plugin.catalog, 8 + (c.lay(plugin.catalog).width / 2 + 8), 0, c.lay(plugin.catalog).seats.getFirst()[2]);
        Mannequin t = plugin.police.person(w, new Location(w, door[0], Car.groundAt(w, door[0], door[2], c.y + 1), door[2]), CAR_THIEF);
        plugin.tell(owner, "Your car alarm! Someone is breaking into your " + c.colour + " car (" + (int) Math.hypot(c.x - owner.getX(), c.z - owner.getZ())
                + " blocks away). Lock your car next time: punch a door.");
        owner.playSound(owner, Sound.BLOCK_NOTE_BLOCK_BIT, SoundCategory.PLAYERS, 1f, 1.6f);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (!t.isValid()) return; // fought off
            t.remove();
            if (c.occupied()) return;
            // off it goes; it ends up at the impound lot, where the police check it over before the owner may have it
            Location lot = plugin.services.get("impound");
            if (lot == null) lot = plugin.services.get("police");
            if (lot == null) lot = plugin.city.spawn();
            Location kerb = lot == null ? null : plugin.jobs.kerbNear(lot);
            if (kerb == null) return;
            c.impoundFine = -1;
            c.locked = true;
            plugin.cars.moveTo(c, kerb);
            plugin.cars.save();
            stolenCars.put(c.id, plugin.ticks() + 20 * cfg("stolen-car-found-seconds", 180));
            Player o = plugin.getServer().getPlayer(UUID.fromString(c.owner));
            if (o != null) plugin.deny(o, "Your car was stolen! The police are looking for it: it'll turn up at the impound lot.");
            plugin.getLogger().info("NPC stole car " + c.id + " of " + c.owner);
        }, 20L * cfg("car-theft-seconds", 12));
        thieves.put(t.getUniqueId(), new Object[]{c});
        return true;
    }

    void shutdown() {
        for (List<Mannequin> l : residents.values()) for (Mannequin m : l) if (m.isValid()) m.remove();
        for (Mugging g : muggings.values()) if (g.m.isValid()) g.m.remove();
        for (UUID id : thieves.keySet()) {
            Entity e = plugin.getServer().getEntity(id);
            if (e != null) e.remove();
        }
        for (Mannequin m : keepers.values()) if (m.isValid()) m.remove();
        keepers.clear();
        if (teller != null && teller.isValid()) teller.remove();
    }
}
