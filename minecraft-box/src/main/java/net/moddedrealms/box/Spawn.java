package net.moddedrealms.box;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.List;
import java.util.Random;
import java.util.UUID;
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

    static final int SPAWN_Z = 50, KOTH_R = 4, PVP_R = 11;

    private final BoxPlugin plugin;
    TextDisplay leaderboard;
    TextDisplay kothSign;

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
        // PvP ring round the hill, red so it's obvious where fighting is on
        for (int x = -PVP_R - 1; x <= PVP_R + 1; x++)
            for (int z = -PVP_R - 1; z <= PVP_R + 1; z++) {
                double d = Math.hypot(x, z);
                if (d <= PVP_R + 0.5 && d > PVP_R - 0.5) w.getBlockAt(x, g, z).setType(Material.RED_CONCRETE, false);
                else if (d <= PVP_R - 0.5) w.getBlockAt(x, g, z).setType(Material.PODZOL, false);
            }
        // the hill: two steps up to a purple top
        for (int x = -KOTH_R - 2; x <= KOTH_R + 2; x++)
            for (int z = -KOTH_R - 2; z <= KOTH_R + 2; z++) {
                int edge = Math.max(Math.abs(x), Math.abs(z));
                for (int y = 1; y <= 4; y++) w.getBlockAt(x, g + y, z).setType(Material.AIR, false);
                if (edge <= KOTH_R + 2) w.getBlockAt(x, g + 1, z).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
                if (edge <= KOTH_R) w.getBlockAt(x, g + 2, z).setType(edge == KOTH_R ? Material.CRYING_OBSIDIAN : Material.PURPUR_BLOCK, false);
            }
        w.getBlockAt(0, g + 2, 0).setType(Material.BEACON, false);
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) w.getBlockAt(x, g + 1, z).setType(Material.IRON_BLOCK, false);
        if (firstTime) trees(w);

        // signs and NPCs
        label(new Location(w, 0.5, g + 3.3, SPAWN_Z - 2.5), Component.text("BOX", NamedTextColor.GOLD, TextDecoration.BOLD), 3f);
        label(new Location(w, 0.5, g + 2.4, SPAWN_Z - 2.5), Component.text("Mine ➜ Earn ➜ Rank up ➜ Hire workers", NamedTextColor.YELLOW), 1f);
        kothSign = label(new Location(w, 0.5, g + 8, 0.5), Component.empty(), 2.6f);
        leaderboard = label(new Location(w, 0.5, g + 4.5, SPAWN_Z + 9.5), Component.empty(), 1f);
        npc(w, new Location(w, -6.5, g + 1, SPAWN_Z - 4.5, 225, 0), "shop", "Shop", NamedTextColor.AQUA, "kai", Material.DIAMOND_PICKAXE);
        npc(w, new Location(w, 7.5, g + 1, SPAWN_Z - 4.5, 135, 0), "rankup", "Rank Up", NamedTextColor.LIGHT_PURPLE, "zuri", Material.NETHER_STAR);
        npc(w, new Location(w, -8.5, g + 1, SPAWN_Z + 2.5, 270, 0), "workers", "Workers", NamedTextColor.GREEN, "efe", Material.IRON_PICKAXE);
        npc(w, new Location(w, 9.5, g + 1, SPAWN_Z + 2.5, 90, 0), "plot", "My Plot", NamedTextColor.GOLD, "sunny", Material.GOLD_BLOCK);
        updateKothSign(null, 0);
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

    void updateKothSign(String holder, int capture) {
        if (kothSign == null || !kothSign.isValid()) return;
        Component c = Component.text("KING OF THE HILL", NamedTextColor.YELLOW, TextDecoration.BOLD).appendNewline();
        if (holder == null) c = c.append(Component.text(capture > 0 ? "Capturing... " + capture + "%" : "Unclaimed", NamedTextColor.GRAY));
        else c = c.append(Component.text("♛ " + holder, NamedTextColor.GOLD));
        kothSign.text(c);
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
