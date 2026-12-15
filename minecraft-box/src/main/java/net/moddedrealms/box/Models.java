package net.moddedrealms.box;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Machines and vehicles, drawn three ways from the same cuboids (box-models.json):
 * <ul>
 *   <li>Java players with the Box resource pack see one smooth item model (moddedrealms:&lt;id&gt;), animated.</li>
 *   <li>Java players without it (declined, failed) see the cuboids as block displays.</li>
 *   <li>Bedrock players can't see display entities, so a still model (a machine) is sent to them as real-looking
 *       blocks (client-side only), and a moving one (a vehicle) is made of invisible armor stands wearing blocks.</li>
 * </ul>
 * Every part is hidden by default and shown only to the players it's meant for.
 */
final class Models {

    enum View { PACK, DISPLAY, BEDROCK }

    record Cuboid(Material m, float[] from, float[] to) {
    }

    static final class Def {
        String id, pack; // pack: the item model it uses (variants share one)
        float scale = 1;
        final List<Cuboid> parts = new ArrayList<>();
        final List<Cuboid> anim = new ArrayList<>();
        String animType = "";
        char axis = 'y';
        float[] pivot = {8, 8, 8};
        float speed, amplitude, bob;
    }

    static final class Instance {
        final Def def;
        Location origin;
        final boolean moving; // vehicles: armor stands for Bedrock; machines: fake blocks
        ItemDisplay packBase, packAnim;
        final List<BlockDisplay> fbBase = new ArrayList<>();
        final List<BlockDisplay> fbAnim = new ArrayList<>();
        final List<ArmorStand> bedrock = new ArrayList<>();
        final List<float[]> bedrockAt = new ArrayList<>(); // model-unit centre + size for each stand
        final Map<Location, BlockData> fakeBlocks = new HashMap<>();
        double phase;

        Instance(Def def, Location origin, boolean moving) {
            this.def = def;
            this.origin = origin.clone();
            this.moving = moving;
        }

        List<Entity> all() {
            List<Entity> l = new ArrayList<>();
            if (packBase != null) l.add(packBase);
            if (packAnim != null) l.add(packAnim);
            l.addAll(fbBase);
            l.addAll(fbAnim);
            l.addAll(bedrock);
            return l;
        }
    }

    private final BoxPlugin plugin;
    final Map<String, Def> defs = new HashMap<>();
    private final List<Instance> instances = new ArrayList<>();
    final Set<UUID> packUsers = new HashSet<>();
    final NamespacedKey modelKey;

    Models(BoxPlugin plugin) {
        this.plugin = plugin;
        modelKey = new NamespacedKey(plugin, "model");
        try (InputStream in = plugin.getResource("box-models.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (String id : root.keySet()) {
                if (id.startsWith("_")) continue;
                JsonObject o = root.getAsJsonObject(id);
                if (o.has("copy")) { // a bigger or smaller copy of another model
                    JsonObject base = root.getAsJsonObject(o.get("copy").getAsString()).deepCopy();
                    for (String k : o.keySet()) base.add(k, o.get(k));
                    o = base;
                }
                Def d = new Def();
                d.id = id;
                d.pack = o.has("pack") ? o.get("pack").getAsString() : id;
                d.scale = o.has("scale") ? o.get("scale").getAsFloat() : 1;
                read(o.getAsJsonArray("parts"), d.parts);
                if (o.has("anim")) {
                    JsonObject a = o.getAsJsonObject("anim");
                    read(a.getAsJsonArray("parts"), d.anim);
                    d.animType = a.get("type").getAsString();
                    d.axis = a.get("axis").getAsString().charAt(0);
                    d.pivot = floats(a.getAsJsonArray("pivot"));
                    d.speed = a.has("speed") ? a.get("speed").getAsFloat() : 0;
                    d.amplitude = a.has("amplitude") ? a.get("amplitude").getAsFloat() : 0;
                    d.bob = a.has("bob") ? a.get("bob").getAsFloat() : 0;
                }
                defs.put(id, d);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't read box-models.json: " + e);
        }
    }

    private static void read(JsonArray arr, List<Cuboid> out) {
        if (arr == null) return;
        for (JsonElement el : arr) {
            JsonObject c = el.getAsJsonObject();
            Material m = Material.matchMaterial(c.get("m").getAsString());
            out.add(new Cuboid(m == null ? Material.STONE : m, floats(c.getAsJsonArray("from")), floats(c.getAsJsonArray("to"))));
        }
    }

    private static float[] floats(JsonArray a) {
        return new float[]{a.get(0).getAsFloat(), a.get(1).getAsFloat(), a.get(2).getAsFloat()};
    }

    /** What this player sees. */
    View view(Player p) {
        if (BoxPack.bedrock(p.getUniqueId(), p.getName())) return View.BEDROCK;
        return packUsers.contains(p.getUniqueId()) ? View.PACK : View.DISPLAY;
    }

    // ---------------------------------------------------------------- making and moving

    /** A model's size in blocks: {width (x), height (y), length (z)}, still and moving parts together. */
    float[] size(String id) {
        Def d = defs.get(id);
        if (d == null) return new float[]{1, 1, 1};
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE}, hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (List<Cuboid> list : List.of(d.parts, d.anim))
            for (Cuboid c : list)
                for (int i = 0; i < 3; i++) {
                    lo[i] = Math.min(lo[i], Math.min(c.from()[i], c.to()[i]));
                    hi[i] = Math.max(hi[i], Math.max(c.from()[i], c.to()[i]));
                }
        if (lo[0] > hi[0]) return new float[]{1, 1, 1};
        return new float[]{(hi[0] - lo[0]) / 16 * d.scale, (hi[1] - lo[1]) / 16 * d.scale, (hi[2] - lo[2]) / 16 * d.scale};
    }

    Instance spawn(String id, Location at, boolean moving) {
        Def d = defs.get(id);
        if (d == null) return null;
        Instance in = new Instance(d, at, moving);
        float s = d.scale;
        in.packBase = at.getWorld().spawn(at, ItemDisplay.class, e -> {
            prep(e);
            e.setItemStack(modelItem(d.pack));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            e.setTransformation(new Transformation(new Vector3f(0, 0.5f * s, 0), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
        });
        if (!d.anim.isEmpty()) in.packAnim = at.getWorld().spawn(at, ItemDisplay.class, e -> {
            prep(e);
            e.setItemStack(modelItem(d.pack + "_anim"));
            e.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        });
        for (Cuboid c : d.parts) in.fbBase.add(at.getWorld().spawn(at, BlockDisplay.class, e -> {
            prep(e);
            e.setBlock(c.m().createBlockData());
            e.setTransformation(new Transformation(new Vector3f((c.from()[0] - 8) / 16 * s, c.from()[1] / 16 * s, (c.from()[2] - 8) / 16 * s),
                    new AxisAngle4f(), new Vector3f((c.to()[0] - c.from()[0]) / 16 * s, (c.to()[1] - c.from()[1]) / 16 * s, (c.to()[2] - c.from()[2]) / 16 * s),
                    new AxisAngle4f()));
        }));
        for (Cuboid c : d.anim) in.fbAnim.add(at.getWorld().spawn(at, BlockDisplay.class, e -> {
            prep(e);
            e.setBlock(c.m().createBlockData());
        }));
        if (moving) bedrockStands(in);
        else fakeBlocks(in);
        animate(in, 0);
        instances.add(in);
        for (Player p : Bukkit.getOnlinePlayers()) showTo(p, in);
        return in;
    }

    private void prep(Display e) {
        e.setPersistent(false);
        e.setVisibleByDefault(false);
        e.setTeleportDuration(2);
        e.setInterpolationDuration(2);
        e.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, "part");
        e.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "model");
    }

    private ItemStack modelItem(String id) {
        ItemStack it = new ItemStack(Material.PAPER);
        it.editMeta(m -> m.setItemModel(new NamespacedKey("moddedrealms", id)));
        return it;
    }

    /** Bedrock players' version of a vehicle: one armor stand wearing a block for each part (roughly). */
    private void bedrockStands(Instance in) {
        for (Cuboid c : in.def.parts) {
            float sx = c.to()[0] - c.from()[0], sy = c.to()[1] - c.from()[1], sz = c.to()[2] - c.from()[2];
            float size = Math.max(sx, Math.max(sy, sz)) / 16 * in.def.scale;
            if (size < 0.2) continue;
            float[] centre = {(c.from()[0] + c.to()[0]) / 2, (c.from()[1] + c.to()[1]) / 2, (c.from()[2] + c.to()[2]) / 2};
            in.bedrockAt.add(new float[]{centre[0], centre[1], centre[2], size});
            in.bedrock.add(in.origin.getWorld().spawn(in.origin, ArmorStand.class, a -> {
                a.setPersistent(false);
                a.setVisibleByDefault(false);
                a.setInvisible(true);
                a.setInvulnerable(true);
                a.setGravity(false);
                a.setCollidable(false);
                a.setSilent(true);
                a.setMarker(true);
                a.getEquipment().setItem(EquipmentSlot.HEAD, new ItemStack(c.m()));
                a.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "model");
            }));
        }
        placeStands(in);
    }

    private void placeStands(Instance in) {
        double yaw = Math.toRadians(in.origin.getYaw());
        for (int i = 0; i < in.bedrock.size(); i++) {
            ArmorStand a = in.bedrock.get(i);
            float[] at = in.bedrockAt.get(i);
            float s = in.def.scale;
            double lx = (at[0] - 8) / 16 * s, ly = at[1] / 16 * s, lz = (at[2] - 8) / 16 * s;
            // entity yaw 0 faces +z; turn the offset with the model
            double wx = lx * Math.cos(yaw) - lz * Math.sin(yaw), wz = lx * Math.sin(yaw) + lz * Math.cos(yaw);
            double scale = Math.max(0.3, Math.min(3, at[3] / 0.62));
            var attr = a.getAttribute(Attribute.SCALE);
            if (attr != null && Math.abs(attr.getBaseValue() - scale) > 0.01) attr.setBaseValue(scale);
            // a marker's head block is drawn about 1.45 blocks above its feet (times its scale)
            Location l = in.origin.clone().add(wx, ly - 1.45 * scale + 0.31 * scale, wz);
            l.setYaw(in.origin.getYaw());
            a.teleport(l);
        }
    }

    /** Bedrock players' version of a machine: the cuboids filled in as blocks only they see. */
    private void fakeBlocks(Instance in) {
        in.fakeBlocks.clear();
        float s = in.def.scale;
        int turns = Math.floorMod(Math.round(in.origin.getYaw() / 90f), 4);
        List<Cuboid> all = new ArrayList<>(in.def.parts);
        all.addAll(in.def.anim);
        for (Cuboid c : all) {
            double x1 = (c.from()[0] - 8) / 16 * s, x2 = (c.to()[0] - 8) / 16 * s;
            double y1 = c.from()[1] / 16 * s, y2 = c.to()[1] / 16 * s;
            double z1 = (c.from()[2] - 8) / 16 * s, z2 = (c.to()[2] - 8) / 16 * s;
            for (int bx = (int) Math.floor(x1); bx <= (int) Math.floor(x2 - 1e-3); bx++)
                for (int by = (int) Math.floor(y1); by <= (int) Math.floor(y2 - 1e-3); by++)
                    for (int bz = (int) Math.floor(z1); bz <= (int) Math.floor(z2 - 1e-3); bz++) {
                        // a cell counts if the cuboid covers its centre (thin parts still get one row)
                        double cx = bx + 0.5, cy = by + 0.5, cz = bz + 0.5;
                        boolean covers = (cx >= x1 && cx <= x2 || x2 - x1 < 1) && (cy >= y1 && cy <= y2 || y2 - y1 < 1) && (cz >= z1 && cz <= z2 || z2 - z1 < 1);
                        if (!covers) continue;
                        int rx = bx, rz = bz;
                        for (int t = 0; t < turns; t++) {
                            int tmp = rx;
                            rx = -rz - 1;
                            rz = tmp;
                        }
                        Location l = new Location(in.origin.getWorld(), in.origin.getBlockX() + rx, in.origin.getBlockY() + by, in.origin.getBlockZ() + rz);
                        if (l.getBlock().getType().isAir()) in.fakeBlocks.put(l, c.m().createBlockData());
                    }
        }
    }

    void move(Instance in, Location to) {
        in.origin = to.clone();
        for (Entity e : in.all()) if (!(e instanceof ArmorStand)) e.teleport(to);
        if (in.moving) placeStands(in);
    }

    /** Called every 2 ticks for machines that are working and every tick for vehicles that are moving. */
    void animate(Instance in, double dt) {
        Def d = in.def;
        if (d.anim.isEmpty()) return;
        in.phase += dt;
        float angle = d.animType.equals("swing") ? (float) (Math.sin(in.phase * Math.toRadians(d.speed)) * Math.toRadians(d.amplitude))
                : (float) Math.toRadians(d.speed * in.phase);
        float bob = (float) (d.bob * Math.sin(in.phase * 0.15));
        float s = d.scale;
        Quaternionf rot = new Quaternionf().rotateAxis(angle, d.axis == 'x' ? 1 : 0, d.axis == 'y' ? 1 : 0, d.axis == 'z' ? 1 : 0);
        Vector3f pivot = new Vector3f((d.pivot[0] - 8) / 16 * s, (d.pivot[1] + bob) / 16 * s, (d.pivot[2] - 8) / 16 * s);
        if (in.packAnim != null && in.packAnim.isValid()) {
            in.packAnim.setInterpolationDelay(0);
            in.packAnim.setTransformation(new Transformation(pivot, rot, new Vector3f(s, s, s), new Quaternionf()));
        }
        for (int i = 0; i < d.anim.size() && i < in.fbAnim.size(); i++) {
            Cuboid c = d.anim.get(i);
            Matrix4f m = new Matrix4f().translate(pivot).rotate(rot)
                    .translate((c.from()[0] - d.pivot[0]) / 16 * s, (c.from()[1] - d.pivot[1]) / 16 * s, (c.from()[2] - d.pivot[2]) / 16 * s)
                    .scale((c.to()[0] - c.from()[0]) / 16 * s, (c.to()[1] - c.from()[1]) / 16 * s, (c.to()[2] - c.from()[2]) / 16 * s);
            BlockDisplay b = in.fbAnim.get(i);
            b.setInterpolationDelay(0);
            b.setTransformationMatrix(m);
        }
    }

    void remove(Instance in) {
        if (in == null) return;
        for (Entity e : in.all()) e.remove();
        for (Player p : Bukkit.getOnlinePlayers())
            if (view(p) == View.BEDROCK) for (Location l : in.fakeBlocks.keySet()) if (l.getWorld() == p.getWorld()) p.sendBlockChange(l, l.getBlock().getBlockData());
        instances.remove(in);
    }

    // ---------------------------------------------------------------- who sees what

    void showTo(Player p, Instance in) {
        View v = view(p);
        for (Entity e : in.all()) p.hideEntity(plugin, e);
        switch (v) {
            case PACK -> {
                if (in.packBase != null) p.showEntity(plugin, in.packBase);
                if (in.packAnim != null) p.showEntity(plugin, in.packAnim);
            }
            case DISPLAY -> {
                for (Entity e : in.fbBase) p.showEntity(plugin, e);
                for (Entity e : in.fbAnim) p.showEntity(plugin, e);
            }
            case BEDROCK -> {
                for (Entity e : in.bedrock) p.showEntity(plugin, e);
                sendFake(p, in);
            }
        }
    }

    private void sendFake(Player p, Instance in) {
        if (in.fakeBlocks.isEmpty() || p.getWorld() != in.origin.getWorld()) return;
        for (Map.Entry<Location, BlockData> e : in.fakeBlocks.entrySet()) p.sendBlockChange(e.getKey(), e.getValue());
    }

    void joined(Player p) {
        for (Instance in : instances) showTo(p, in);
    }

    /** Every 5 s: the client forgets fake blocks when it reloads a chunk, so Bedrock players get them again. */
    void refreshBedrock() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (view(p) != View.BEDROCK) continue;
            for (Instance in : instances)
                if (!in.moving && in.origin.getWorld() == p.getWorld() && in.origin.distanceSquared(p.getLocation()) < 64 * 64) sendFake(p, in);
        }
    }

    void shutdown() {
        for (Instance in : new ArrayList<>(instances)) remove(in);
    }
}
