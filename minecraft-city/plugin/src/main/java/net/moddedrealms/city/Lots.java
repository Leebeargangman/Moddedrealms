package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.bukkit.World;

/**
 * Lots: empty plots of the city that staff mark out (the street side included). /design generate fills empty lots
 * with buildings: a random ready design of the lot's type (or any type), turned so its front door faces the street,
 * and sized to fit. Every building placed this way is a normal building of its design, so fixing the design later
 * fixes it too.
 */
final class Lots {

    static final class Lot {
        int id;
        String world, type; // type: what should go here (restaurant, home...), or null for anything
        int x, y, z, sx, sz;
        int front; // the street side: 0 north (-z), 1 east (+x), 2 south (+z), 3 west (-x)
        int building = -1;
        boolean plan; // from the city's street plan (/city build)
        boolean handEdited; // survey flag. A missing flag alone does not make a building safe.
        String district;

        boolean contains(int bx, int bz) {
            return bx >= x && bz >= z && bx < x + sx && bz < z + sz;
        }
    }

    private final CityPlugin plugin;
    private final File file;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    final List<Lot> lots = new ArrayList<>();
    private final Random random = new Random();

    Lots(CityPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "lots.json");
        if (file.exists()) try {
            List<Lot> l = gson.fromJson(Files.readString(file.toPath()), new TypeToken<List<Lot>>() {}.getType());
            if (l != null) lots.addAll(l);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't read lots.json: " + e.getMessage());
        }
    }

    void save() {
        try {
            Files.writeString(file.toPath(), gson.toJson(lots), StandardCharsets.UTF_8);
        } catch (Exception e) {
            plugin.getLogger().warning("Can't save lots.json: " + e.getMessage());
        }
    }

    Lot add(World w, int x0, int y, int z0, int x1, int z1, int front, String type) {
        Lot l = new Lot();
        l.id = lots.stream().mapToInt(o -> o.id + 1).max().orElse(1);
        l.world = w.getName();
        l.x = Math.min(x0, x1);
        l.z = Math.min(z0, z1);
        l.y = y;
        l.sx = Math.abs(x1 - x0) + 1;
        l.sz = Math.abs(z1 - z0) + 1;
        l.front = front;
        l.type = type;
        lots.add(l);
        save();
        return l;
    }

    /** Replaces the lots from an earlier street plan with this one's (lots staff marked by hand stay). */
    int replacePlanLots(World w, List<CityPlan.Lot> plan, int y) {
        Map<String, Lot> kept = new java.util.HashMap<>();
        for (Lot l : lots) if (l.plan) kept.put(l.x + "," + l.z, l);
        lots.removeIf(l -> l.plan);
        int id = lots.stream().mapToInt(o -> o.id + 1).max().orElse(1);
        for (CityPlan.Lot p : plan) {
            Lot l = new Lot();
            l.id = id++;
            l.world = w.getName();
            l.x = p.x;
            l.z = p.z;
            l.y = y;
            l.sx = p.sx;
            l.sz = p.sz;
            l.front = p.front;
            l.type = p.type;
            l.district = p.district;
            l.plan = true;
            Lot previous = kept.get(l.x + "," + l.z);
            if (previous != null) {
                l.building = previous.building;
                l.handEdited = previous.handEdited;
            }
            lots.add(l);
        }
        save();
        return plan.size();
    }

    Lot at(World w, int x, int z) {
        for (Lot l : lots) if (l.world.equals(w.getName()) && l.contains(x, z)) return l;
        return null;
    }

    /** True when the lot's building is gone (removed or demolished), so the lot is free again. */
    boolean empty(Lot l) {
        if (l.building < 0) return true;
        if (!plugin.designs.buildings.containsKey(l.building)) {
            l.building = -1;
            return true;
        }
        return false;
    }

    /** The quarter turns that put a design's front on the lot's street side. */
    static int turns(int designFront, int lotFront) {
        return Math.floorMod(lotFront - (designFront < 0 ? 0 : designFront), 4);
    }

    /** Fills up to count empty lots; type limits the designs (null: the lot's own type, else any). Returns what it did. */
    List<String> generate(String type, int count) {
        List<String> out = new ArrayList<>();
        List<Designs.Design> ready = new ArrayList<>();
        for (Designs.Design d : plugin.designs.designs.values()) if (plugin.survey.ready(d)) ready.add(d);
        if (ready.isEmpty()) {
            out.add("No design is ready yet. /design survey inside a building says what each one still needs.");
            return out;
        }
        List<Lot> free = new ArrayList<>();
        for (Lot l : lots) if (empty(l) && plugin.getServer().getWorld(l.world) != null) free.add(l);
        // nearest the world spawn (the plaza) first, so the city grows outwards from the middle
        free.sort(java.util.Comparator.comparingDouble(l -> {
            var sp = plugin.getServer().getWorld(l.world).getSpawnLocation();
            return Math.hypot(l.x + l.sx / 2.0 - sp.getX(), l.z + l.sz / 2.0 - sp.getZ());
        }));
        int done = 0;
        java.util.Map<String, Integer> placed = new java.util.TreeMap<>(), skipped = new java.util.TreeMap<>();
        for (Lot l : free) {
            if (done >= count) break;
            String want = type != null ? type : l.type;
            List<Designs.Design> fit = new ArrayList<>();
            List<Integer> fitRot = new ArrayList<>();
            for (Designs.Design d : ready) {
                if (want != null && !want.equals(d.type)) continue;
                Designs.Version v = plugin.designs.current(d);
                int rot = turns(plugin.survey.of(d.id, v).front, l.front);
                int sx = rot % 2 == 0 ? v.w : v.d, sz = rot % 2 == 0 ? v.d : v.w;
                if (sx > l.sx || sz > l.sz) continue;
                fit.add(d);
                fitRot.add(rot);
            }
            if (fit.isEmpty()) {
                skipped.merge(want == null ? "any type" : want, 1, Integer::sum);
                continue;
            }
            // the designs that fill the lot best (a tower on a big lot, not a kiosk), then one of those at random
            int bestArea = 0;
            List<Integer> areas = new ArrayList<>();
            for (Designs.Design fd : fit) {
                Designs.Version fv = plugin.designs.current(fd);
                areas.add(fv.w * fv.d);
                bestArea = Math.max(bestArea, fv.w * fv.d);
            }
            List<Integer> good = new ArrayList<>();
            for (int i = 0; i < fit.size(); i++) if (areas.get(i) >= bestArea * 0.6) good.add(i);
            int pick = good.get(random.nextInt(good.size()));
            Designs.Design d = fit.get(pick);
            int rot = fitRot.get(pick);
            Designs.Version v = plugin.designs.current(d);
            int sx = rot % 2 == 0 ? v.w : v.d, sz = rot % 2 == 0 ? v.d : v.w;
            // against the street side, centred along it
            int bx = l.x + (l.sx - sx) / 2, bz = l.z + (l.sz - sz) / 2;
            switch (l.front) {
                case 0 -> bz = l.z;
                case 1 -> bx = l.x + l.sx - sx;
                case 2 -> bz = l.z + l.sz - sz;
                case 3 -> bx = l.x;
                default -> {}
            }
            World w = plugin.getServer().getWorld(l.world);
            Designs.Building b = plugin.designs.place(d, w, bx, l.y, bz, rot, null);
            l.building = b.id;
            placed.merge(d.name, 1, Integer::sum);
            if (count <= 5) out.add("Lot " + l.id + ": " + d.name + " (" + d.id + "), building #" + b.id + " at " + bx + " " + l.y + " " + bz + ".");
            done++;
        }
        save();
        if (done > 0) {
            StringBuilder sb = new StringBuilder("Built " + done + " building(s): ");
            placed.forEach((n, c) -> sb.append(c).append(" x ").append(n).append(", "));
            out.add(sb.toString().replaceAll(", $", "."));
        }
        if (!skipped.isEmpty()) {
            StringBuilder sb = new StringBuilder("Passed over lots waiting for a design of their type: ");
            skipped.forEach((t, c) -> sb.append(c).append(" ").append(t).append(", "));
            out.add(sb.toString().replaceAll(", $", "") + ". Make and save a design of that type (/design type <type>) and generate again.");
        }
        if (done == 0 && out.isEmpty()) out.add("There are no empty lots. Mark some: /design wand, two corners, face the street, /design lot add [type]");
        return out;
    }
}
