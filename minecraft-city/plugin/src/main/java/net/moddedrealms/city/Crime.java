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

    static final String SHOPKEEPER = "shopkeeper", TELLER = "teller", BODY = "body";

    private final CityPlugin plugin;
    private final Random random = new Random();
    private final Map<UUID, Double> health = new HashMap<>();          // NPCs that have been hurt
    private final Map<UUID, int[]> fightBack = new HashMap<>();        // NPC -> {until, next hit} (and who: in angry)
    private final Map<UUID, UUID> angry = new HashMap<>();
    private final Map<Lots.Lot, Mannequin> keepers = new HashMap<>();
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

    /** At the bank: every note they carry goes into their account. */
    void payIn(Player p) {
        Location bank = plugin.services.get("bank");
        if (bank == null || bank.getWorld() != p.getWorld() || bank.distance(p.getLocation()) > 15) {
            plugin.deny(p, bank == null ? "There's no bank in the city yet." : "Cash is paid in at the bank. The GPS shows the way.");
            if (bank != null && plugin.jobs.of(p) == null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Bank", bank.getX(), bank.getY(), bank.getZ()));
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
        if (!(e.getAttacked() instanceof Mannequin m)) return;
        String k = kind(m);
        if (!Pedestrians.KIND.equals(k) && !SHOPKEEPER.equals(k) && !TELLER.equals(k)) return;
        e.setCancelled(true);
        hurt(e.getPlayer(), m, 2.0, false);
    }

    /** Someone hurt a person on the street, a shopkeeper or a bank teller: by gun or by fist. True when handled. */
    boolean hurt(Player by, Mannequin m, double dmg, boolean gun) {
        String k = kind(m);
        if (!Pedestrians.KIND.equals(k) && !SHOPKEEPER.equals(k) && !TELLER.equals(k)) return false;
        if (plugin.police.onDuty(by)) return false; // the police job has its own rules (a warning)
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
        if (gun) plugin.police.offence(by, "shooting someone", 2, true);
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
    private void kill(Mannequin m) {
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
        robberies(now);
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
                        if (Police.standable(w, x, y, z) && w.getBlockAt((int) Math.floor(x), (int) Math.floor(y) - 1, (int) Math.floor(z)).isSolid()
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
        if (teller != null && teller.isValid()) out.add("Bank teller " + teller.getLocation().getBlockX() + " " + teller.getLocation().getBlockY() + " " + teller.getLocation().getBlockZ());
        return out;
    }

    void shutdown() {
        for (Mannequin m : keepers.values()) if (m.isValid()) m.remove();
        keepers.clear();
        if (teller != null && teller.isValid()) teller.remove();
    }
}
