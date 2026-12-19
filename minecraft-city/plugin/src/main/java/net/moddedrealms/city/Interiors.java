package net.moddedrealms.city;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Extra furniture per lot, separate from the original design and its editable furniture. */
final class Interiors {
    private record Piece(String model, double x, double y, double z, float rot) {}
    private final CityPlugin plugin;
    private final Gson gson = new Gson();
    private final Path state;
    private final Map<Integer, Integer> complete = new HashMap<>(); // lot -> building
    private final Map<String, List<Piece>> sets = new HashMap<>();
    private final Set<Integer> existing;
    private final Set<String> warned = new HashSet<>();
    private final ArrayDeque<Job> queue = new ArrayDeque<>();
    private boolean ready;

    Interiors(CityPlugin plugin) {
        this.plugin = plugin;
        existing = Set.copyOf(plugin.designs.buildings.keySet());
        Path layouts = plugin.getDataFolder().toPath().resolve("interiors.json");
        state = layouts.resolveSibling("interiors-state.json");
        try {
            if (!Files.exists(layouts)) plugin.saveResource("interiors.json", false);
            sets.putAll(gson.fromJson(Files.readString(layouts), new TypeToken<Map<String, List<Piece>>>() {}.getType()));
            if (sets.containsValue(null)) throw new IOException("Expected a list of placements per design");
            if (Files.exists(state))
                complete.putAll(gson.fromJson(Files.readString(state), new TypeToken<Map<Integer, Integer>>() {}.getType()));
            ready = true;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().warning("Interiors disabled, check layouts and state: " + e.getMessage());
        }
    }

    private void save() {
        try {
            Path tmp = state.resolveSibling("interiors-state.json.tmp");
            Files.writeString(tmp, gson.toJson(complete));
            Files.move(tmp, state, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().warning("Can't save interiors-state.json: " + e.getMessage());
        }
    }

    boolean filled(Lots.Lot lot) {
        return lot.building >= 0 && Integer.valueOf(lot.building).equals(complete.get(lot.id));
    }

    /** Generator entry point. Only staff explicitly naming a lot can override the existing-building guard. */
    boolean fill(Lots.Lot lot) {
        return enqueue(lot, false, false);
    }

    boolean clear(Lots.Lot lot) {
        return enqueue(lot, true, true);
    }

    private boolean eligible(Lots.Lot lot, Designs.Building b) {
        return !existing.contains(b.id) && !lot.handEdited && b.edits.isEmpty() && b.owner == null && !b.landmark;
    }

    private boolean enqueue(Lots.Lot lot, boolean clear, boolean named) {
        if (!ready || !plugin.getConfig().getBoolean("interiors.enabled")) return false;
        Designs.Building b = plugin.designs.buildings.get(lot.building);
        if (b == null || !b.world.equals(lot.world) || plugin.editor.editing(b) != null) return false;
        if (!clear && (filled(lot) || sets.getOrDefault(b.design, List.of()).isEmpty() || (!named && !eligible(lot, b)))) return false;
        for (Job j : queue) if (j.b == b) return false;
        queue.add(new Job(lot, b, clear, named));
        return true;
    }

    private final class Job {
        final Lots.Lot lot;
        final Designs.Building b;
        final boolean clear, named;
        int index, placed;
        int cx, cz;
        final ArrayDeque<Entity> removals = new ArrayDeque<>();

        Job(Lots.Lot lot, Designs.Building b, boolean clear, boolean named) {
            this.lot = lot;
            this.b = b;
            this.clear = clear;
            this.named = named;
            cx = b.x >> 4;
            cz = b.z >> 4;
        }

        // Load entities even when the player is far away. Scan at most one chunk per tick.
        boolean remove(World w, int budget) {
            int lastZ = (b.z + b.sizeZ() - 1) >> 4;
            if (removals.isEmpty() && cz <= lastZ) {
                for (Entity e : w.getChunkAt(cx, cz).getEntities())
                    if (belongs(e, b, lot.id)) removals.add(e);
                if (++cx > ((b.x + b.sizeX() - 1) >> 4)) {
                    cx = b.x >> 4;
                    cz++;
                }
            }
            while (budget-- > 0 && !removals.isEmpty()) removals.remove().remove();
            return removals.isEmpty() && cz > lastZ;
        }
    }

    private boolean belongs(Entity e, Designs.Building b, int lot) {
        return Integer.valueOf(lot).equals(e.getPersistentDataContainer().get(plugin.kInteriorLot, PersistentDataType.INTEGER))
                && Integer.valueOf(b.id).equals(plugin.furniture.building(e));
    }

    /** Called before /design remove or demolish. Unloaded entities use the normal stray cleanup. */
    void unlink(Designs.Building b) {
        for (Lots.Lot lot : plugin.lots.lots) if (lot.building == b.id) {
            World w = plugin.designs.world(b);
            if (w != null) for (Entity e : w.getNearbyEntities(b.box())) if (belongs(e, b, lot.id)) e.remove();
            if (ready && complete.remove(lot.id, b.id)) save();
        }
    }

    void tick() {
        // Designs.place queues blocks, then the design's own furniture. Let it finish first.
        if (queue.isEmpty() || plugin.designs.busy()) return;
        Job j = queue.element();
        Designs.Building b = j.b;
        World w = plugin.designs.world(b);
        if (w == null || j.lot.building != b.id || plugin.designs.buildings.get(b.id) != b
                || !plugin.lots.lots.contains(j.lot) || plugin.editor.editing(b) != null
                || (!j.named && !eligible(j.lot, b))) {
            queue.remove();
            return;
        }
        int budget = Math.max(1, plugin.getConfig().getInt("interiors.max-per-tick"));
        if (j.clear) {
            if (!j.remove(w, budget)) return;
            complete.remove(j.lot.id);
        } else {
            List<Piece> pieces = sets.get(b.design);
            while (budget-- > 0 && j.index < pieces.size()) {
                if (place(w, j, pieces.get(j.index++))) j.placed++;
            }
            if (j.index < pieces.size()) return;
            if (j.placed > 0) complete.put(j.lot.id, b.id);
        }
        queue.remove();
        save();
    }

    private boolean place(World w, Job j, Piece p) {
        Designs.Building b = j.b;
        if (p == null || p.model == null || !plugin.catalog.models.containsKey(p.model)
                || !Double.isFinite(p.x + p.y + p.z) || !Float.isFinite(p.rot)) {
            warn("Bad interior placement in " + b.design + ": " + p);
            return false;
        }
        double[] xyz = b.toWorld(p.x, p.y, p.z);
        Location at = new Location(w, xyz[0], xyz[1], xyz[2]);
        float yaw = p.rot + 90 * b.rot;
        if (!b.box().contains(at.toVector()) || !at.getBlock().getType().isAir()
                || !seatsInside(b, at, plugin.catalog.models.get(p.model), yaw)) {
            warn("Skipped blocked or outside interior in lot " + j.lot.id + ": " + p);
            return false;
        }
        // A restart mid-fill can leave saved displays without a completed state entry.
        for (Entity e : at.getChunk().getEntities()) {
            if (e instanceof ItemDisplay d && Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(e))
                    && plugin.furniture.bottomCentre(d).toVector().equals(at.toVector()))
                return belongs(e, b, j.lot.id);
        }
        plugin.furniture.spawn(at, p.model, yaw, b.id, j.lot.id);
        return true;
    }

    // Clear scans the building's chunks. Don't let a custom layout strand seats outside them.
    private boolean seatsInside(Designs.Building b, Location at, Catalog.Model model, float yaw) {
        for (double[] s : model.seats) {
            if (!b.box().contains(Furniture.seatLocation(at, yaw, s[0], s[1]).toVector())) return false;
        }
        return true;
    }

    private void warn(String message) {
        if (warned.add(message)) plugin.getLogger().warning(message);
    }

    void command(CommandSender s, String[] a) {
        if (!ready || !plugin.getConfig().getBoolean("interiors.enabled")) {
            plugin.deny(s, "Interiors are disabled.");
            return;
        }
        if (a.length == 3 && a[1].equalsIgnoreCase("near") && s instanceof Player player) {
            int radius = Integer.parseInt(a[2]);
            if (radius <= 0) { plugin.deny(s, "Use a positive radius."); return; }
            Location here = player.getLocation();
            int count = 0;
            for (Lots.Lot lot : plugin.lots.lots) {
                if (lot.world.equals(here.getWorld().getName())
                        && Math.hypot(lot.x + lot.sx / 2.0 - here.getX(), lot.z + lot.sz / 2.0 - here.getZ()) <= radius
                        && fill(lot)) count++;
            }
            plugin.tell(s, "Queued " + count + " new lot(s). For existing buildings name a lot ID.");
        } else if (a.length == 3 && (a[1].equalsIgnoreCase("fill") || a[1].equalsIgnoreCase("clear"))) {
            int id = Integer.parseInt(a[2]);
            for (Lots.Lot lot : plugin.lots.lots) if (lot.id == id) {
                boolean ok = a[1].equalsIgnoreCase("clear") ? clear(lot) : enqueue(lot, false, true);
                if (ok) plugin.tell(s, "Queued interior " + a[1] + " for lot " + id + ".");
                else plugin.deny(s, "Lot " + id + " is busy, already filled or missing a building or layout.");
                return;
            }
            plugin.deny(s, "No lot " + id + ".");
        } else plugin.deny(s, "/city interiors fill|clear <lotId> or /city interiors near <radius> (in game)");
    }
}
