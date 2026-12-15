package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Every player's own plot: one chunk with a fence, an ore patch for their miners, and room for gens. While the
 * owner is online the plot stays loaded, gens fill up every 5 s, miners swing at the patch (each block they break
 * pays like the owner's best mine), and a collector empties the gens into the owner's balance.
 */
final class Plots {

    static final int SIZE = 16, GAP = 48, ROW = 25, ORIGIN = 1008;
    static final Material[] GEN_BLOCKS = {Material.COAL_BLOCK, Material.COPPER_BLOCK, Material.IRON_BLOCK, Material.LAPIS_BLOCK,
            Material.GOLD_BLOCK, Material.DIAMOND_BLOCK, Material.EMERALD_BLOCK, Material.NETHERITE_BLOCK,
            Material.SEA_LANTERN, Material.SCULK_CATALYST, Material.END_PORTAL_FRAME, Material.BEACON,
            // one per new box (Box 3 to Box 17), sold in that box's shop
            Material.SHROOMLIGHT, Material.VERDANT_FROGLIGHT, Material.CHISELED_SANDSTONE, Material.PURPLE_GLAZED_TERRACOTTA, Material.WET_SPONGE,
            Material.RED_MUSHROOM_BLOCK, Material.WAXED_OXIDIZED_COPPER, Material.GILDED_BLACKSTONE, Material.PEARLESCENT_FROGLIGHT, Material.CHISELED_DEEPSLATE,
            Material.CHISELED_QUARTZ_BLOCK, Material.CRYING_OBSIDIAN, Material.RAW_GOLD_BLOCK, Material.LIGHT_BLUE_GLAZED_TERRACOTTA, Material.LODESTONE};
    static final String[] GEN_NAMES = {"Coal", "Copper", "Iron", "Lapis", "Gold", "Diamond", "Emerald", "Netherite",
            "Prismarine", "Sculk", "Ender", "Celestial",
            "Ember", "Verdant", "Pharaoh", "Crystal", "Tidal", "Shroom", "Patina", "Gilded", "Blossom", "Echo", "Skyward", "Void", "Hoard", "Astral", "Omega"};
    static final String[] MINER_SKINS = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny"};

    /** What's spawned on an online owner's plot. */
    static final class Live {
        final List<Mannequin> miners = new ArrayList<>();
        Mannequin collector;
        final Map<String, TextDisplay> genLabels = new HashMap<>();
        TextDisplay sign;
    }

    private final BoxPlugin plugin;
    final Map<UUID, Live> live = new HashMap<>();

    Plots(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    static int ox(int plot) {
        return ORIGIN + (plot % ROW) * GAP;
    }

    static int oz(int plot) {
        return ORIGIN + (plot / ROW) * GAP;
    }

    /** The plot index that this block is on, or -1. */
    static int plotAt(int x, int z) {
        if (x < ORIGIN || z < ORIGIN) return -1;
        int ix = (x - ORIGIN) / GAP, iz = (z - ORIGIN) / GAP;
        if (ix >= ROW || (x - ORIGIN) % GAP >= SIZE || (z - ORIGIN) % GAP >= SIZE) return -1;
        return iz * ROW + ix;
    }

    static boolean inGenArea(int plot, int x, int z) {
        int dx = x - ox(plot), dz = z - oz(plot);
        return dx >= 1 && dx <= 14 && dz >= 1 && dz <= 14 && !(dx <= 5 && dz <= 5);
    }

    static boolean inPatch(int plot, int x, int y, int z) {
        int dx = x - ox(plot), dz = z - oz(plot);
        return dx >= 2 && dx <= 4 && dz >= 2 && dz <= 4 && y > BoxPlugin.GROUND && y <= BoxPlugin.GROUND + 2;
    }

    Location home(World w, Profile p) {
        return new Location(w, ox(p.plot) + 8, BoxPlugin.GROUND + 1, oz(p.plot) + 13.5, 180, 0);
    }

    void assign(World w, Profile p) {
        if (p.plot >= 0) return;
        int next = 0;
        for (Profile o : plugin.profiles.all()) next = Math.max(next, o.plot + 1);
        p.plot = next;
        build(w, p);
    }

    void build(World w, Profile p) {
        int ox = ox(p.plot), oz = oz(p.plot), g = BoxPlugin.GROUND;
        for (int x = 0; x < SIZE; x++)
            for (int z = 0; z < SIZE; z++) {
                w.getBlockAt(ox + x, g, oz + z).setType(Material.GRASS_BLOCK, false);
                for (int y = 1; y < 8; y++) {
                    Block b = w.getBlockAt(ox + x, g + y, oz + z);
                    if (!isGenBlock(b.getType())) b.setType(Material.AIR, false);
                }
                boolean edge = x == 0 || z == 0 || x == SIZE - 1 || z == SIZE - 1;
                boolean gate = z == SIZE - 1 && (x == 7 || x == 8);
                if (edge && !gate) w.getBlockAt(ox + x, g + 1, oz + z).setType(Material.OAK_FENCE, false);
            }
        for (int x = 1; x <= 5; x++) for (int z = 1; z <= 5; z++) w.getBlockAt(ox + x, g, oz + z).setType(Material.STONE_BRICKS, false);
        refreshPatch(w, p);
    }

    void refreshPatch(World w, Profile p) {
        Mines.Mine best = plugin.mines.best(p.rank);
        int ox = ox(p.plot), oz = oz(p.plot), g = BoxPlugin.GROUND;
        for (int x = 2; x <= 4; x++)
            for (int z = 2; z <= 4; z++)
                for (int y = 1; y <= 2; y++) w.getBlockAt(ox + x, g + y, oz + z).setType(best.blocks[0], false);
    }

    static boolean isGenBlock(Material m) {
        for (Material g : GEN_BLOCKS) if (g == m) return true;
        return false;
    }

    // ---------------------------------------------------------------- online owners

    void ownerOnline(World w, Profile p) {
        if (p.plot < 0) assign(w, p);
        w.getChunkAt(ox(p.plot) >> 4, oz(p.plot) >> 4).addPluginChunkTicket(plugin);
        despawn(p.id);
        Live l = new Live();
        live.put(p.id, l);
        int ox = ox(p.plot), oz = oz(p.plot), g = BoxPlugin.GROUND;
        l.sign = plugin.spawn.label(new Location(w, ox + 8, g + 3.2, oz + 15.5),
                Component.text(p.name + "'s Plot", NamedTextColor.GOLD, TextDecoration.BOLD), 1.4f);
        // gens: make sure their blocks are there (a rebuilt world) and give them labels
        for (Profile.Gen gen : p.gens) {
            Block b = w.getBlockAt(gen.x, gen.y, gen.z);
            if (b.getType() != GEN_BLOCKS[gen.tier - 1]) b.setType(GEN_BLOCKS[gen.tier - 1], false);
            genLabel(w, p, gen);
        }
        respawnWorkers(w, p);
    }

    void respawnWorkers(World w, Profile p) {
        Live l = live.get(p.id);
        if (l == null) return;
        for (Mannequin m : l.miners) m.remove();
        l.miners.clear();
        if (l.collector != null) l.collector.remove();
        l.collector = null;
        int ox = ox(p.plot), oz = oz(p.plot), g = BoxPlugin.GROUND;
        int[][] spots = {{1, 3}, {5, 3}, {3, 1}, {3, 5}, {1, 1}, {5, 1}, {1, 5}, {5, 5}};
        int i = 0;
        for (Profile.Worker wk : p.workers) {
            if (wk.type.equals("miner") && i < spots.length) {
                Location at = new Location(w, ox + spots[i][0] + 0.5, g + 1, oz + spots[i][1] + 0.5);
                at.setDirection(new Location(w, ox + 3.5, g + 1, oz + 3.5).toVector().subtract(at.toVector()));
                int idx = i;
                l.miners.add(worker(w, at, "Miner " + (idx + 1), MINER_SKINS[idx % MINER_SKINS.length], Material.DIAMOND_PICKAXE, wk.level));
                i++;
            } else if (wk.type.equals("collector") && l.collector == null) {
                l.collector = worker(w, new Location(w, ox + 12.5, g + 1, oz + 3.5, 180, 0), "Collector", "noor", Material.HOPPER, wk.level);
            }
        }
    }

    private Mannequin worker(World w, Location at, String name, String skin, Material tool, int level) {
        return w.spawn(at, Mannequin.class, n -> {
            n.setPersistent(false);
            n.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "worker");
            n.customName(Component.text(name + " ", NamedTextColor.GREEN).append(Component.text("Lv " + level, NamedTextColor.YELLOW)));
            n.setCustomNameVisible(true);
            n.setDescription(null);
            n.setInvulnerable(true);
            n.setImmovable(true);
            n.setSilent(true);
            n.getEquipment().setItem(EquipmentSlot.HAND, new ItemStack(tool));
            n.setProfile(Spawn.profile(name.replace(" ", ""), skin));
        });
    }

    void ownerOffline(World w, Profile p) {
        despawn(p.id);
        if (p.plot >= 0) w.getChunkAt(ox(p.plot) >> 4, oz(p.plot) >> 4).removePluginChunkTicket(plugin);
    }

    void despawn(UUID id) {
        Live l = live.remove(id);
        if (l == null) return;
        for (Mannequin m : l.miners) m.remove();
        if (l.collector != null) l.collector.remove();
        for (TextDisplay t : l.genLabels.values()) t.remove();
        if (l.sign != null) l.sign.remove();
    }

    void genLabel(World w, Profile p, Profile.Gen gen) {
        Live l = live.get(p.id);
        if (l == null) return;
        String key = gen.x + "," + gen.y + "," + gen.z;
        TextDisplay t = l.genLabels.get(key);
        if (t == null || !t.isValid()) {
            t = plugin.spawn.label(new Location(w, gen.x + 0.5, gen.y + 1.3, gen.z + 0.5), Component.empty(), 0.8f);
            l.genLabels.put(key, t);
        }
        t.text(Component.text(GEN_NAMES[gen.tier - 1] + " Gen", NamedTextColor.YELLOW, TextDecoration.BOLD).appendNewline()
                .append(Component.text(Econ.money(gen.stored), NamedTextColor.GREEN)).appendNewline()
                .append(Component.text("Click to collect", NamedTextColor.GRAY)));
    }

    void removeGenLabel(Profile p, Profile.Gen gen) {
        Live l = live.get(p.id);
        if (l == null) return;
        TextDisplay t = l.genLabels.remove(gen.x + "," + gen.y + "," + gen.z);
        if (t != null) t.remove();
    }

    /** Every 5 s: gens fill up (at most an hour's worth waits in a gen). */
    void genTick(World w) {
        for (Player pl : w.getPlayers()) {
            Profile p = plugin.profiles.get(pl);
            for (Profile.Gen g : p.gens) {
                double rate = plugin.econ.genRate(g.tier);
                g.stored = Math.min(g.stored + rate, rate * 720);
                genLabel(w, p, g);
            }
        }
    }

    /** Every tick: miners and collectors work. */
    void workerTick(World w) {
        for (Player pl : w.getPlayers()) {
            Profile p = plugin.profiles.get(pl);
            Live l = live.get(p.id);
            int mi = 0;
            for (Profile.Worker wk : p.workers) {
                wk.timer += 0.05;
                if (wk.type.equals("miner")) {
                    Mannequin body = l == null || mi >= l.miners.size() ? null : l.miners.get(mi);
                    mi++;
                    if (wk.timer < plugin.econ.minerSeconds(wk.level)) continue;
                    wk.timer = 0;
                    double v = minerSwing(w, p, body, wk.level);
                    p.add(v);
                    p.blocks++;
                } else if (wk.type.equals("collector")) {
                    if (wk.timer < plugin.econ.collectorSeconds(wk.level)) continue;
                    wk.timer = 0;
                    double sum = 0;
                    for (Profile.Gen g : p.gens) {
                        sum += g.stored;
                        g.stored = 0;
                        genLabel(w, p, g);
                        if (l != null) w.spawnParticle(Particle.HAPPY_VILLAGER, g.x + 0.5, g.y + 1.2, g.z + 0.5, 5, 0.3, 0.3, 0.3);
                    }
                    sum += plugin.machines.collectAll(p);
                    if (sum > 0) {
                        sum *= 1 + 0.02 * wk.level;
                        plugin.bank.income(p, sum);
                        if (l != null && l.collector != null) l.collector.swingMainHand();
                        pl.sendActionBar(Component.text("Your collector banked ", NamedTextColor.GRAY)
                                .append(Component.text("+" + Econ.money(sum), NamedTextColor.GREEN)));
                    }
                }
            }
        }
    }

    /** One miner swing: breaks a patch block (it grows back), pays like a block of the owner's best mine. */
    private double minerSwing(World w, Profile p, Mannequin body, int level) {
        Mines.Mine best = plugin.mines.best(p.rank);
        double value = plugin.econ.blockValue(best.n) * 2 * plugin.econ.sellMult(p) * (1 + 0.1 * (level - 1));
        if (body == null || !body.isValid()) return value;
        int ox = ox(p.plot), oz = oz(p.plot), g = BoxPlugin.GROUND;
        List<Block> solid = new ArrayList<>();
        for (int x = 2; x <= 4; x++)
            for (int z = 2; z <= 4; z++)
                for (int y = 1; y <= 2; y++) {
                    Block b = w.getBlockAt(ox + x, g + y, oz + z);
                    if (b.getType() != Material.AIR) solid.add(b);
                }
        body.swingMainHand();
        if (solid.isEmpty()) return value;
        Block b = solid.get(ThreadLocalRandom.current().nextInt(solid.size()));
        Location look = body.getLocation();
        look.setDirection(b.getLocation().add(0.5, 0.5, 0.5).toVector().subtract(body.getEyeLocation().toVector()));
        body.setRotation(look.getYaw(), look.getPitch());
        Material type = b.getType();
        w.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 18, 0.3, 0.3, 0.3, type.createBlockData());
        w.playSound(b.getLocation(), Sound.BLOCK_STONE_BREAK, 0.6f, 1.1f);
        b.setType(Material.AIR, false);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (b.getType() == Material.AIR) b.setType(plugin.mines.best(p.rank).blocks[0], false);
        }, 60);
        return value;
    }

    /** What workers and gens made while the owner was away (a share of it, capped). */
    double offline(Profile p, long millisAway) {
        double minutes = Math.min(millisAway / 60000.0, plugin.econ.offlineCapMinutes);
        if (minutes < 1) return 0;
        double share = plugin.econ.offlineShare;
        double genIncome = 0;
        for (Profile.Gen g : p.gens) {
            double add = plugin.econ.genRate(g.tier) * 12 * minutes * share;
            double cap = plugin.econ.genRate(g.tier) * 720;
            double before = g.stored;
            g.stored = Math.min(cap, g.stored + add);
            genIncome += g.stored - before;
        }
        double minerIncome = 0;
        Mines.Mine best = plugin.mines.best(p.rank);
        for (Profile.Worker wk : p.workers)
            if (wk.type.equals("miner")) {
                double perSwing = plugin.econ.blockValue(best.n) * 2 * plugin.econ.sellMult(p) * (1 + 0.1 * (wk.level - 1));
                minerIncome += perSwing * (minutes * 60 / plugin.econ.minerSeconds(wk.level)) * share;
            }
        p.add(minerIncome);
        double machineIncome = plugin.machines.offline(p, minutes, share);
        return minerIncome + genIncome + machineIncome;
    }

    ItemStack genItem(int tier) {
        ItemStack it = new ItemStack(GEN_BLOCKS[tier - 1]);
        it.editMeta(m -> {
            m.displayName(Component.text(GEN_NAMES[tier - 1] + " Gen", NamedTextColor.YELLOW, TextDecoration.BOLD)
                    .decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(
                    Component.text("Makes " + Econ.money(plugin.econ.genRate(tier)) + " every 5 seconds", NamedTextColor.GREEN)
                            .decoration(TextDecoration.ITALIC, false),
                    Component.text("Place it on your plot (/plot)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(plugin.genKey, PersistentDataType.INTEGER, tier);
        });
        return it;
    }
}
