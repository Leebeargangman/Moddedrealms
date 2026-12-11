package net.moddedrealms.minigames;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Sky Islands: everyone starts on their own little island with a chest, the middle island has better chests.
 * Bridge across with blocks, fight, knock people into the void. Last one standing wins. After a few minutes
 * everyone glows (sudden death), and at the end of the time whoever is still up shares the win.
 */
final class SkyIslands extends Match {

    static final int ISLANDS = 8, RING = 24, ISLAND_R = 4, CENTER_R = 7, DEATH = -14, LOBBY = 16, BOUND = 34;
    static final Material[] WOOL = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL, Material.ORANGE_WOOL,
            Material.LIGHT_BLUE_WOOL, Material.MAGENTA_WOOL, Material.WHITE_WOOL};

    private final Map<Participant, Integer> island = new HashMap<>();
    private final Map<Participant, SkyBrain> brains = new HashMap<>();
    private final Map<Participant, Object[]> lastHit = new HashMap<>(); // {attacker, tick}
    private final List<Participant> outOrder = new ArrayList<>();
    final List<Block> chests = new ArrayList<>();
    private long graceUntil, suddenAt, endTick;
    private boolean sudden;
    private final Map<java.util.UUID, Long> leaveConfirm = new HashMap<>();

    SkyIslands(MinigamesPlugin plugin, int slot) {
        super(plugin, GameType.SKY, slot);
    }

    // ------------------------------------------------------------ the map

    static int[] islandAt(int i) {
        double a = Math.toRadians(i * 360.0 / ISLANDS);
        return new int[] {(int) Math.round(-Math.sin(a) * RING), (int) Math.round(Math.cos(a) * RING)};
    }

    static void buildArena(Location o) {
        World w = o.getWorld();
        int ox = o.getBlockX(), oy = o.getBlockY(), oz = o.getBlockZ();
        for (int x = -BOUND; x <= BOUND; x++)
            for (int z = -BOUND; z <= BOUND; z++)
                for (int y = DEATH - 2; y <= LOBBY + 3; y++) {
                    Block b = w.getBlockAt(ox + x, oy + y, oz + z);
                    if (!b.getType().isAir()) b.setType(Material.AIR, false);
                }
        island(w, ox, oy, oz, 0, 0, CENTER_R, true);
        for (int i = 0; i < ISLANDS; i++) {
            int[] c = islandAt(i);
            island(w, ox, oy, oz, c[0], c[1], ISLAND_R, false);
        }
        // the waiting platform high above the middle
        for (int x = -4; x <= 4; x++)
            for (int z = -4; z <= 4; z++) {
                w.getBlockAt(ox + x, oy + LOBBY, oz + z).setType(((x + z) & 1) == 0 ? Material.WHITE_STAINED_GLASS : Material.LIGHT_BLUE_STAINED_GLASS, false);
                if (Math.abs(x) == 4 || Math.abs(z) == 4)
                    for (int y = 1; y <= 2; y++) w.getBlockAt(ox + x, oy + LOBBY + y, oz + z).setType(Material.GLASS, false);
            }
    }

    private static void island(World w, int ox, int oy, int oz, int cx, int cz, int rad, boolean center) {
        Random r = new Random(cx * 7919L + cz * 31L + rad);
        int top0 = 0;
        for (int dx = -rad - 1; dx <= rad + 1; dx++) {
            for (int dz = -rad - 1; dz <= rad + 1; dz++) {
                double d = Math.hypot(dx, dz);
                double rr = rad + ((((dx * 73856093) ^ (dz * 19349663) ^ (cx * 83492791)) & 7) - 3.5) * 0.12;
                if (d > rr) continue;
                int top = center ? top0 + Math.max(0, 2 - (int) (d / 2.2)) : top0;
                int depth = (int) Math.round((rr - d) * 1.3) + 2;
                for (int y = top - depth; y <= top; y++) {
                    Material m;
                    if (y == top) m = Material.GRASS_BLOCK;
                    else if (y >= top - 2) m = Material.DIRT;
                    else {
                        int k = r.nextInt(100);
                        m = k < 4 ? Material.COAL_ORE : k < 7 ? Material.IRON_ORE : k < 20 ? Material.ANDESITE : Material.STONE;
                    }
                    w.getBlockAt(ox + cx + dx, oy + y, oz + cz + dz).setType(m, false);
                }
            }
        }
        if (center) {
            for (int[] c : new int[][] {{3, 0}, {-3, 0}, {0, 3}, {0, -3}}) chest(w, ox + c[0], oy + surface(c[0], c[1]) + 1, oz + c[1]);
            w.getBlockAt(ox, oy + 3, oz).setType(Material.BEACON, false);
            return;
        }
        // the chest on the outer side, a little tree on one side
        double len = Math.hypot(cx, cz);
        int ax = (int) Math.round(cx / len * 2), az = (int) Math.round(cz / len * 2);
        chest(w, ox + cx + ax, oy + 1, oz + cz + az);
        int tx = cx - az, tz = cz + ax;
        if (Math.abs(tx - cx) + Math.abs(tz - cz) > 0) {
            for (int y = 1; y <= 3; y++) w.getBlockAt(ox + tx, oy + y, oz + tz).setType(Material.OAK_LOG, false);
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    for (int y = 3; y <= 4; y++) {
                        Block b = w.getBlockAt(ox + tx + dx, oy + y, oz + tz + dz);
                        if (b.getType().isAir()) b.setBlockData(HideSeek.data(Material.OAK_LEAVES), false);
                    }
        }
    }

    private static int surface(int dx, int dz) {
        return Math.max(0, 2 - (int) (Math.hypot(dx, dz) / 2.2));
    }

    private static void chest(World w, int x, int y, int z) {
        w.getBlockAt(x, y, z).setType(Material.CHEST, false);
    }

    // ------------------------------------------------------------ loot

    private void fillChests() {
        chests.clear();
        World w = origin.getWorld();
        int ox = origin.getBlockX(), oy = origin.getBlockY(), oz = origin.getBlockZ();
        for (int x = -BOUND; x <= BOUND; x++)
            for (int z = -BOUND; z <= BOUND; z++)
                for (int y = -3; y <= 8; y++) {
                    Block b = w.getBlockAt(ox + x, oy + y, oz + z);
                    if (b.getType() != Material.CHEST) continue;
                    chests.add(b);
                    if (b.getState() instanceof Chest c) {
                        Inventory inv = c.getBlockInventory();
                        inv.clear();
                        boolean middle = Math.hypot(x, z) < CENTER_R + 3;
                        List<ItemStack> loot = middle ? centerLoot() : islandLoot();
                        List<Integer> slots = new ArrayList<>();
                        for (int i = 0; i < inv.getSize(); i++) slots.add(i);
                        Collections.shuffle(slots);
                        for (int i = 0; i < loot.size() && i < slots.size(); i++) inv.setItem(slots.get(i), loot.get(i));
                    }
                }
    }

    private static List<ItemStack> islandLoot() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<ItemStack> l = new ArrayList<>();
        l.add(new ItemStack(r.nextInt(100) < 15 ? Material.IRON_SWORD : r.nextInt(100) < 60 ? Material.STONE_SWORD : Material.WOODEN_SWORD));
        Material[] armor = {Material.LEATHER_HELMET, Material.CHAINMAIL_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.CHAINMAIL_BOOTS,
                Material.IRON_HELMET, Material.LEATHER_CHESTPLATE};
        l.add(new ItemStack(armor[r.nextInt(armor.length)]));
        l.add(new ItemStack(armor[r.nextInt(armor.length)]));
        l.add(new ItemStack(r.nextBoolean() ? Material.OAK_PLANKS : Material.COBBLESTONE, 24 + r.nextInt(17)));
        if (r.nextInt(100) < 45) l.add(new ItemStack(Material.SNOWBALL, 8));
        if (r.nextInt(100) < 22) {
            l.add(new ItemStack(Material.BOW));
            l.add(new ItemStack(Material.ARROW, 6));
        }
        if (r.nextInt(100) < 25) l.add(new ItemStack(Material.GOLDEN_APPLE));
        if (r.nextInt(100) < 30) l.add(new ItemStack(Material.STONE_AXE));
        return l;
    }

    private static List<ItemStack> centerLoot() {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<ItemStack> l = new ArrayList<>();
        int s = r.nextInt(100);
        l.add(new ItemStack(s < 15 ? Material.DIAMOND_SWORD : s < 65 ? Material.IRON_SWORD : Material.STONE_SWORD));
        Material[] armor = {Material.IRON_HELMET, Material.IRON_CHESTPLATE, Material.IRON_LEGGINGS, Material.IRON_BOOTS, Material.DIAMOND_CHESTPLATE,
                Material.DIAMOND_HELMET};
        l.add(new ItemStack(armor[r.nextInt(armor.length)]));
        l.add(new ItemStack(armor[r.nextInt(armor.length)]));
        l.add(new ItemStack(Material.OAK_PLANKS, 16 + r.nextInt(17)));
        if (r.nextInt(100) < 55) l.add(new ItemStack(Material.GOLDEN_APPLE, 1 + r.nextInt(2)));
        if (r.nextInt(100) < 35) l.add(new ItemStack(Material.ENDER_PEARL));
        if (r.nextInt(100) < 45) {
            l.add(new ItemStack(Material.BOW));
            l.add(new ItemStack(Material.ARROW, 12));
        }
        if (r.nextInt(100) < 50) l.add(new ItemStack(Material.SNOWBALL, 12));
        return l;
    }

    // ------------------------------------------------------------ the match

    @Override
    void prepareArena() {
        plugin.maps().rebuildArena(type, slot);
        fillChests();
    }

    @Override
    Location waitingSpot(int index) {
        double a = Math.toRadians(index * 137.5);
        double r = 1 + (index % 3) * 1.0;
        Location l = origin.clone().add(0.5 - Math.sin(a) * r, LOBBY + 1, 0.5 + Math.cos(a) * r);
        l.setYaw((float) (index * 137.5 % 360));
        return l;
    }

    @Override
    boolean lobbyWalkable(Location a, Location b) {
        return Math.abs(b.getX() - origin.getX() - 0.5) < 3.2 && Math.abs(b.getZ() - origin.getZ() - 0.5) < 3.2 && super.lobbyWalkable(a, b);
    }

    Location spawnOf(int i) {
        int[] c = islandAt(i);
        Location l = origin.clone().add(c[0] + 0.5, 1, c[1] + 0.5);
        l.setYaw((float) Math.toDegrees(Math.atan2(c[0], -c[1])));
        return l;
    }

    Location spectatorSpot() {
        Location l = origin.clone().add(0.5, 14, RING + 4);
        l.setYaw(180);
        l.setPitch(35);
        return l;
    }

    boolean inArena(Location l) {
        if (l == null || l.getWorld() != origin.getWorld()) return false;
        double dx = l.getX() - origin.getX(), dz = l.getZ() - origin.getZ(), dy = l.getY() - origin.getY();
        return Math.abs(dx) <= BOUND && Math.abs(dz) <= BOUND && dy >= DEATH && dy <= 12;
    }

    int islandOf(Participant p) {
        return island.getOrDefault(p, 0);
    }

    @Override
    void onBotJoined(Participant p) {
        brains.put(p, new SkyBrain(this, p));
    }

    @Override
    void onStart() {
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < ISLANDS; i++) free.add(i);
        Collections.shuffle(free);
        int k = 0;
        graceUntil = t + 20 * 5;
        suddenAt = t + 20L * Math.max(60, cfg().getInt("sudden-death-seconds", 240));
        endTick = t + 20L * Math.max(120, cfg().getInt("round-seconds", 360));
        for (Participant p : alive()) {
            int i = free.get(k++ % free.size());
            island.put(p, i);
            LivingEntity e = p.entity();
            if (e != null) e.teleport(spawnOf(i));
            Player pl = p.player();
            if (pl != null) {
                pl.getInventory().clear();
                pl.setGameMode(GameMode.SURVIVAL);
                pl.setSaturation(0);
                pl.getInventory().setItem(0, new ItemStack(WOOL[i % WOOL.length], 16));
                pl.getInventory().setItem(8, Items.leave());
                pl.showTitle(Title.title(Component.text("FIGHT!", NamedTextColor.AQUA, TextDecoration.BOLD),
                        Component.text("Loot your chest, bridge over, knock them off", NamedTextColor.GRAY),
                        Title.Times.times(Duration.ZERO, Duration.ofSeconds(3), Duration.ofMillis(500))));
            }
            if (p.isBot()) brains.computeIfAbsent(p, x -> new SkyBrain(this, x)).start(i);
        }
        broadcast(Component.text("» ", NamedTextColor.GOLD).append(Component.text("Go! No hitting for 5 seconds. The middle island has the best chests.", NamedTextColor.YELLOW)));
    }

    @Override
    void tickGame() {
        int deathY = origin.getBlockY() + DEATH;
        for (Participant p : players) {
            if (!p.alive || p.gone) continue;
            LivingEntity e = p.entity();
            if (e == null) continue;
            if (e.getLocation().getY() < deathY || e.getWorld() != origin.getWorld()) kill(p, recentAttacker(p), "void");
        }
        for (SkyBrain b : new ArrayList<>(brains.values())) b.tick(t);
        if (!sudden && t >= suddenAt) {
            sudden = true;
            for (Participant p : alive()) {
                LivingEntity e = p.entity();
                if (e != null) e.setGlowing(true);
            }
            broadcast(Component.text("☠ SUDDEN DEATH! ", NamedTextColor.DARK_RED, TextDecoration.BOLD).append(Component.text("Everyone glows now. Finish it!", NamedTextColor.RED)));
            for (Player pl : humansOnline()) pl.playSound(pl.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1.2f);
        }
        if (t == graceUntil) actionBar(Component.text("PvP is on!", NamedTextColor.RED, TextDecoration.BOLD));
        List<Participant> alive = alive();
        if (alive.size() <= 1) {
            List<Participant> winners = new ArrayList<>(alive);
            if (winners.isEmpty() && !outOrder.isEmpty()) winners.add(outOrder.get(outOrder.size() - 1));
            finish(winners, Component.text("Sky Islands", NamedTextColor.AQUA, TextDecoration.BOLD).append(Component.text(" is over!", NamedTextColor.YELLOW)));
        } else if (t >= endTick) {
            finish(alive, Component.text("Time's up!", NamedTextColor.AQUA, TextDecoration.BOLD).append(Component.text(" Everyone still up wins.", NamedTextColor.YELLOW)));
        } else if (t % 20 == 0) {
            for (Player pl : humansOnline()) {
                Participant me = of(pl);
                if (me != null && me.alive) pl.sendActionBar(Component.text(alive.size() + " left · " + me.kills + " kills", NamedTextColor.YELLOW));
            }
        }
    }

    Participant recentAttacker(Participant v) {
        Object[] h = lastHit.get(v);
        if (h == null || t - (long) h[1] > 20 * 12) return null;
        Participant a = (Participant) h[0];
        return a.gone ? null : a;
    }

    /** Someone in this match takes damage: PvP is real here. Returns true when this match dealt with the event. */
    boolean handleDamage(EntityDamageEvent e) {
        Participant v = ofEntity(e.getEntity());
        if (v == null) return false;
        if (state != State.PLAYING || !v.alive) {
            e.setCancelled(true);
            return true;
        }
        switch (e.getCause()) {
            case VOID, FALL, SUFFOCATION, CRAMMING, FLY_INTO_WALL -> {
                e.setCancelled(true);
                return true;
            }
            default -> {
            }
        }
        Participant attacker = null;
        if (e instanceof EntityDamageByEntityEvent ee) {
            Entity d = ee.getDamager();
            if (d instanceof Projectile pr && pr.getShooter() instanceof Entity se) d = se;
            attacker = ofEntity(d);
            if (attacker == null || attacker == v || !attacker.alive || t < graceUntil) {
                e.setCancelled(true);
                return true;
            }
            lastHit.put(v, new Object[] {attacker, t});
            SkyBrain vb = brains.get(v);
            if (vb != null) vb.hitBy(attacker);
        }
        e.setCancelled(false);
        if (e.getEntity() instanceof LivingEntity le && e.getFinalDamage() >= le.getHealth() + le.getAbsorptionAmount()) {
            e.setCancelled(true);
            kill(v, attacker != null ? attacker : recentAttacker(v), "killed");
        }
        return true;
    }

    void kill(Participant v, Participant by, String how) {
        if (!v.alive) return;
        v.alive = false;
        v.outAt = t;
        outOrder.add(v);
        if (by != null && by != v) by.kills++;
        Location at = v.loc();
        int left = alive().size();
        Component msg = v.display(NamedTextColor.RED).append(Component.text(how.equals("void")
                ? (by != null ? " was knocked into the void by " : " fell into the void") : " was killed by ", NamedTextColor.GRAY));
        if (by != null && by != v) msg = msg.append(by.display(NamedTextColor.GREEN));
        broadcast(msg.append(Component.text(" · " + left + " left", NamedTextColor.YELLOW)));
        if (at != null) {
            at.getWorld().playSound(at, Sound.ENTITY_PLAYER_DEATH, 1f, 1f);
            at.getWorld().spawnParticle(Particle.CLOUD, at.clone().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
        }
        Player bp = by == null ? null : by.player();
        if (bp != null) bp.playSound(bp.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.2f);
        brains.remove(v);
        if (v.isBot()) {
            v.bot.remove();
            if (chance(plugin.getConfig().getDouble("bots.chat-chance", 0.35) * 0.6)) botSay(v, pick("gg", "rip", "lag", "bruh", "how", "ugh", "nooo"), 10 + rnd(40));
        } else {
            Player pl = v.player();
            if (pl != null) {
                if (at != null && !how.equals("void") && inArena(at)) {
                    for (ItemStack it : pl.getInventory().getContents()) {
                        if (it == null || it.getType().isAir() || Items.id(it) != null) continue;
                        Item dropped = at.getWorld().dropItemNaturally(at, it);
                        dropped.setPickupDelay(10);
                    }
                }
                pl.setGlowing(false);
                pl.showTitle(Title.title(Component.text("YOU DIED!", NamedTextColor.RED, TextDecoration.BOLD),
                        Component.text("Place: #" + (left + 1), NamedTextColor.GRAY),
                        Title.Times.times(Duration.ZERO, Duration.ofSeconds(2), Duration.ofMillis(500))));
                spectate(pl, spectatorSpot());
                pl.getInventory().setItem(0, Items.again());
                pl.getInventory().setItem(8, Items.leave());
            }
        }
    }

    /** The leave bed in a fight: tap it twice so nobody leaves by accident while building. */
    boolean confirmLeave(Player pl) {
        Participant p = of(pl);
        if (p == null || !p.alive || state != State.PLAYING) return true;
        long now = t;
        Long first = leaveConfirm.get(pl.getUniqueId());
        if (first != null && now - first < 60) return true;
        leaveConfirm.put(pl.getUniqueId(), now);
        pl.sendActionBar(Component.text("Tap the bed again to leave the game", NamedTextColor.RED));
        return false;
    }

    @Override
    void onOut(Participant p, String why) {
        if (why.equals("left") && state == State.PLAYING) {
            outOrder.add(p);
            broadcast(p.display(NamedTextColor.GRAY).append(Component.text(" left · " + alive().size() + " left", NamedTextColor.YELLOW)));
        }
        brains.remove(p);
        Player pl = p.player();
        if (pl != null) pl.setGlowing(false);
    }

    @Override
    void onFinish(List<Participant> winners) {
        List<Participant> order = new ArrayList<>(winners);
        for (int i = outOrder.size() - 1; i >= 0; i--) if (!order.contains(outOrder.get(i))) order.add(outOrder.get(i));
        for (int i = 0; i < Math.min(3, order.size()); i++) {
            Participant p = order.get(i);
            broadcast(Component.text("  #" + (i + 1) + " ", i == 0 ? NamedTextColor.GOLD : NamedTextColor.GRAY).append(p.display())
                    .append(Component.text(" (" + p.kills + " kills)", NamedTextColor.DARK_GRAY)));
        }
        for (Participant w : winners) {
            Location l = w.loc();
            if (l != null) l.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 1, 0), 60, 0.5, 1, 0.5, 0.3);
            if (w.isBot()) w.bot.stop();
        }
        for (Player pl : humansOnline()) {
            pl.setGlowing(false);
            if (pl.getGameMode() == GameMode.SURVIVAL) pl.setGameMode(GameMode.ADVENTURE);
        }
        brains.clear();
    }

    @Override
    void onCleanup() {
        brains.clear();
        for (Player pl : humansOnline()) pl.setGlowing(false);
        for (Entity e : origin.getWorld().getNearbyEntities(origin, BOUND, 20, BOUND)) {
            if (e instanceof Item || e instanceof Projectile) e.remove();
        }
    }

    @Override
    List<Component> sidebar(Participant viewer) {
        List<Component> lines = new ArrayList<>();
        List<Participant> alive = alive();
        lines.add(Component.empty());
        lines.add(Component.text("Alive: ", NamedTextColor.GRAY).append(Component.text(alive.size() + "/" + players.size(), NamedTextColor.GREEN)));
        lines.add(Component.text("Kills: ", NamedTextColor.GRAY).append(Component.text(String.valueOf(viewer.kills), NamedTextColor.GOLD)));
        lines.add(Component.empty());
        if (!sudden) {
            long s = secondsLeft(suddenAt);
            lines.add(Component.text("Sudden death: ", NamedTextColor.GRAY).append(Component.text(String.format("%d:%02d", s / 60, s % 60), NamedTextColor.RED)));
        } else {
            long s = secondsLeft(endTick);
            lines.add(Component.text("Ends in: ", NamedTextColor.GRAY).append(Component.text(String.format("%d:%02d", s / 60, s % 60), NamedTextColor.RED)));
        }
        lines.add(Component.empty());
        int shown = 0;
        for (Participant p : alive) {
            if (shown++ >= 6) break;
            lines.add(Component.text("  ").append(p.display(p == viewer ? NamedTextColor.GREEN : NamedTextColor.WHITE)));
        }
        lines.add(Component.empty());
        lines.add(Component.text("play.moddedrealms.net", NamedTextColor.YELLOW));
        return lines;
    }

    boolean graceOver() {
        return t >= graceUntil;
    }
}
