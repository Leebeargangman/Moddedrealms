package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.function.Function;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/** Builds the shared spawn: plaza with the CLICK NPCs, the path, King of the Hill, trees, the money leaderboard. */
final class Spawn {

    static final int SPAWN_Z = 50, HILL_R = 4, ARENA_R = 11, PIT_X = 0, PIT_Z = -62, PIT_R = 12;

    private final BoxPlugin plugin;
    TextDisplay leaderboard, stormBoard;
    TextDisplay golemSign;

    Spawn(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    Location spawn(World w) {
        return new Location(w, 0.5, BoxPlugin.GROUND + 1, SPAWN_Z + 0.5, 180, 0);
    }

    void clear(World w) {
        for (Entity e : w.getEntities()) if (e.getPersistentDataContainer().has(plugin.tag)) e.remove();
    }

    void build(World w, boolean firstTime) {
        int g = BoxPlugin.GROUND;
        // plaza
        for (int x = -11; x <= 11; x++)
            for (int z = SPAWN_Z - 11; z <= SPAWN_Z + 11; z++) {
                double d = Math.hypot(x, z - SPAWN_Z);
                if (d > 11.5) continue;
                w.getBlockAt(x, g, z).setType(d < 2.5 ? Material.GLOWSTONE : d > 10.5 ? Material.POLISHED_ANDESITE
                        : ((x + z) & 3) == 0 ? Material.COARSE_DIRT : Material.DIRT_PATH, false);
                for (int y = 1; y < 6; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
            }
        // path to the hill
        for (int z = 6; z < SPAWN_Z - 10; z++)
            for (int x = -2; x <= 2; x++) w.getBlockAt(x, g, z).setType(Math.abs(x) == 2 ? Material.COARSE_DIRT : Material.DIRT_PATH, false);
        // the Golem Arena in the middle: where the Ore Golem wakes up
        for (int x = -ARENA_R - 1; x <= ARENA_R + 1; x++)
            for (int z = -ARENA_R - 1; z <= ARENA_R + 1; z++) {
                double d = Math.hypot(x, z);
                if (d <= ARENA_R + 0.5 && d > ARENA_R - 0.5) w.getBlockAt(x, g, z).setType(Material.GOLD_BLOCK, false);
                else if (d <= ARENA_R - 0.5) w.getBlockAt(x, g, z).setType(((x * 3 + z) & 3) == 0 ? Material.RAW_IRON_BLOCK : Material.COBBLED_DEEPSLATE, false);
            }
        for (int x = -HILL_R - 2; x <= HILL_R + 2; x++)
            for (int z = -HILL_R - 2; z <= HILL_R + 2; z++) {
                int edge = Math.max(Math.abs(x), Math.abs(z));
                for (int y = 1; y <= 4; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
                if (edge <= HILL_R + 2) w.getBlockAt(x, g + 1, z).setType(Material.POLISHED_DEEPSLATE, false);
                if (edge <= HILL_R) w.getBlockAt(x, g + 2, z).setType(edge == HILL_R ? Material.DEEPSLATE_TILES : Material.IRON_ORE, false);
            }
        // the Battle Pit, north through the gap between the mines: the only place for PvP
        for (int z = -HILL_R - 3; z > PIT_Z + PIT_R; z--)
            for (int x = -1; x <= 1; x++) {
                w.getBlockAt(x, g, z).setType(Material.DIRT_PATH, false);
                for (int y = 1; y < 6; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
            }
        for (int x = PIT_X - PIT_R - 3; x <= PIT_X + PIT_R + 3; x++)
            for (int z = PIT_Z - PIT_R - 3; z <= PIT_Z + PIT_R + 3; z++) {
                double d = Math.hypot(x - PIT_X, z - PIT_Z);
                if (d > PIT_R + 3.5) continue;
                for (int y = 1; y <= 16; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
                if (d > PIT_R + 0.5) {
                    w.getBlockAt(x, g, z).setType(Material.GRASS_BLOCK, false);
                    continue;
                }
                w.getBlockAt(x, g, z).setType(d > PIT_R - 0.6 ? Material.RED_CONCRETE : ((x + z) & 1) == 0 ? Material.RED_NETHER_BRICKS : Material.NETHER_BRICKS, false);
                boolean gate = z > PIT_Z && Math.abs(x - PIT_X) <= 1;
                if (d > PIT_R - 0.6 && !gate) {
                    w.getBlockAt(x, g + 1, z).setType(Material.RED_NETHER_BRICK_WALL, false);
                    w.getBlockAt(x, g + 2, z).setType(Material.RED_NETHER_BRICK_WALL, false);
                }
            }
        for (int[] c : new int[][]{{-5, -5}, {5, 5}, {-5, 5}, {5, -5}}) // a little cover
            for (int y = 1; y <= 2; y++) w.getBlockAt(PIT_X + c[0], g + y, PIT_Z + c[1]).setType(Material.NETHER_BRICK_FENCE, false);
        if (firstTime) trees(w);

        // signs and NPCs
        label(new Location(w, 0.5, g + 3.3, SPAWN_Z - 2.5), Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD), 3f);
        label(new Location(w, 0.5, g + 2.4, SPAWN_Z - 2.5), Component.text("Mine ➜ Rank up ➜ Rebirth • tap the ★ for everything", NamedTextColor.YELLOW), 1f);
        golemSign = label(new Location(w, 0.5, g + 9, 0.5), Component.empty(), 2.6f);
        label(new Location(w, PIT_X + 0.5, g + 6, PIT_Z + 0.5), Component.text("BATTLE PIT", NamedTextColor.RED, TextDecoration.BOLD), 3.5f);
        label(new Location(w, PIT_X + 0.5, g + 4.6, PIT_Z + 0.5), Component.text("PvP • Guns • Powers • Clones", NamedTextColor.WHITE), 1.3f);
        label(new Location(w, 0.5, g + 3, -HILL_R - 6.5), Component.text("⚔ Battle Pit this way", NamedTextColor.RED), 1.2f);
        leaderboard = label(new Location(w, 0.5, g + 4.5, SPAWN_Z + 9.5), Component.empty(), 1f);
        stormBoard = label(new Location(w, -9.5, g + 4.5, SPAWN_Z + 8.5), Component.empty(), 1f);
        npc(w, new Location(w, -6.5, g + 1, SPAWN_Z - 4.5, 225, 0), "shop", "Shop", NamedTextColor.AQUA, "kai", Material.DIAMOND_PICKAXE);
        npc(w, new Location(w, 7.5, g + 1, SPAWN_Z - 4.5, 135, 0), "rankup", "Rank Up", NamedTextColor.LIGHT_PURPLE, "zuri", Material.NETHER_STAR);
        // just four at spawn: everything else lives in the ★ menu
        npc(w, new Location(w, -8.5, g + 1, SPAWN_Z + 2.5, 270, 0), "rewards", "Daily & Quests", NamedTextColor.GREEN, "efe", Material.CHEST);
        npc(w, new Location(w, 9.5, g + 1, SPAWN_Z + 2.5, 90, 0), "pets", "Pets", NamedTextColor.GOLD, "sunny", Material.EGG);
        // straight ahead of where you spawn, under the BOX sign: the way to your gens
        npc(w, new Location(w, 0.5, g + 1, SPAWN_Z - 8.5, 0, 0), "plot", "My Gens", NamedTextColor.GOLD, "makena", Material.GOLD_BLOCK);
        updateGolemSign(plugin.golem);
    }

    private void trees(World w) {
        Random r = new Random(7);
        TreeType[] kinds = {TreeType.CHERRY, TreeType.TREE, TreeType.BIRCH, TreeType.CHERRY, TreeType.BIG_TREE};
        for (int i = 0; i < 70; i++) {
            double a = r.nextDouble() * Math.PI * 2;
            double d = 52 + r.nextDouble() * 30;
            int x = (int) (Math.sin(a) * d), z = (int) (Math.cos(a) * d);
            if (Math.abs(x) < 14 && z > 30) continue; // keep the plaza clear
            w.generateTree(new Location(w, x, BoxPlugin.GROUND + 1, z), r, kinds[r.nextInt(kinds.length)]);
        }
    }

    TextDisplay label(Location at, Component text, float scale) {
        return at.getWorld().spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "label");
            t.text(text);
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
    }

    Mannequin npc(World w, Location at, String id, String name, TextColor color, String skin, Material hand) {
        label(at.clone().add(0, 2.35, 0), Component.text(name, color, TextDecoration.BOLD), 1.2f);
        return w.spawn(at, Mannequin.class, n -> {
            n.setPersistent(false);
            n.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "npc:" + id);
            n.customName(Component.text("CLICK", NamedTextColor.YELLOW, TextDecoration.BOLD));
            n.setCustomNameVisible(true);
            n.setDescription(null);
            n.setInvulnerable(true);
            n.setImmovable(true);
            n.setGravity(false);
            n.setSilent(true);
            if (hand != null) n.getEquipment().setItemInMainHand(new ItemStack(hand));
            n.setProfile(profile(id, skin));
        });
    }

    static ResolvableProfile profile(String name, String skin) {
        boolean slim = List.of("alex", "ari", "makena", "noor", "sunny", "zuri").contains(skin);
        return ResolvableProfile.resolvableProfile().name(name.length() > 16 ? name.substring(0, 16) : name)
                .uuid(UUID.nameUUIDFromBytes(name.getBytes()))
                .skinPatch(p -> p.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                        .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build();
    }

    private Location face(double x, double z) {
        Location l = new Location(plugin.world, x, BoxPlugin.GROUND + 1, z);
        l.setDirection(new org.bukkit.util.Vector(0.5 - x, 0, SPAWN_Z + 0.5 - z));
        return l;
    }

    void updateGolemSign(Golem golem) {
        if (golemSign == null || !golemSign.isValid() || golem == null) return;
        Component c = Component.text("ORE GOLEM", NamedTextColor.GOLD, TextDecoration.BOLD).appendNewline();
        if (golem.alive()) c = c.append(Component.text("AWAKE! Fight it!", NamedTextColor.RED, TextDecoration.BOLD));
        else {
            long s = golem.secondsLeft();
            c = c.append(Component.text("Wakes up in " + (s / 60) + ":" + String.format("%02d", s % 60), NamedTextColor.GRAY));
        }
        golemSign.text(c);
    }

    void updateStormBoard(List<Profile> top) {
        if (stormBoard == null || !stormBoard.isValid()) return;
        Component c = Component.text("WITHER STORM SLAYERS", NamedTextColor.DARK_PURPLE, TextDecoration.BOLD);
        int i = 1;
        for (Profile p : top)
            c = c.appendNewline().append(Component.text("#" + i++ + " ", NamedTextColor.LIGHT_PURPLE)).append(Component.text(p.name + " ", NamedTextColor.WHITE))
                    .append(Component.text(p.stormKills + " slain", NamedTextColor.GOLD)).append(Component.text(" • " + Econ.num(p.stormDamage) + " dmg", NamedTextColor.GRAY));
        if (top.isEmpty()) c = c.appendNewline().append(Component.text("Nobody has beaten it yet!", NamedTextColor.GRAY));
        stormBoard.text(c);
    }

    /** Any other board on the rotating spawn leaderboard: title, players, and the text after each name. */
    void updateBoard(String title, NamedTextColor color, List<Profile> top, Function<Profile, String> value) {
        if (leaderboard == null || !leaderboard.isValid()) return;
        Component c = Component.text(title, color, TextDecoration.BOLD);
        int i = 1;
        for (Profile p : top)
            c = c.appendNewline().append(Component.text("#" + i++ + " ", NamedTextColor.YELLOW))
                    .append(Component.text(p.name + " ", NamedTextColor.WHITE))
                    .append(Component.text(value.apply(p), color));
        if (top.isEmpty()) c = c.appendNewline().append(Component.text("Be the first!", NamedTextColor.GRAY));
        leaderboard.text(c);
    }

    void updateLeaderboard(List<Profile> top) {
        if (leaderboard == null || !leaderboard.isValid()) return;
        Component c = Component.text("RICHEST PLAYERS", NamedTextColor.GOLD, TextDecoration.BOLD);
        int i = 1;
        for (Profile p : top) {
            c = c.appendNewline().append(Component.text("#" + i++ + " ", NamedTextColor.YELLOW))
                    .append(Component.text(p.name + " ", NamedTextColor.WHITE))
                    .append(Component.text(Econ.money(p.balance), NamedTextColor.GREEN));
        }
        if (top.isEmpty()) c = c.appendNewline().append(Component.text("Be the first!", NamedTextColor.GRAY));
        leaderboard.text(c);
    }
}
