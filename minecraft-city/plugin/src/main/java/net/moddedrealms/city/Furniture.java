package net.moddedrealms.city;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Furniture: a resource-pack model shown by an item display, plus an invisible click box for every seat. Right-click
 * a seat to sit (a tiny invisible armour stand at seat height), sneak to stand up.
 *
 * Facing: a model's front is +z, and Minecraft draws an item display's model turned half a turn, so the entity yaw
 * is always the yaw we want plus 180.
 */
final class Furniture {

    static final String KIND_FURNITURE = "furniture", KIND_SEAT = "seat", KIND_EDIT_HIT = "edithit", KIND_SEAT_STAND = "seatstand";

    private final CityPlugin plugin;
    private final Set<UUID> stands = new HashSet<>();

    Furniture(CityPlugin plugin) {
        this.plugin = plugin;
    }

    /** An item display holding paper with the realmcity:<model> item model. */
    static ItemStack modelItem(String model) {
        ItemStack it = new ItemStack(Material.PAPER);
        it.editMeta(m -> m.setItemModel(new NamespacedKey("realmcity", model)));
        return it;
    }

    /** A model display whose model bottom centre sits at loc (translation half the scale up) or, centred, at its
     *  middle (wheels, steering wheel). */
    static ItemDisplay display(Location loc, String model, double scale, boolean centred, int teleportTicks) {
        return loc.getWorld().spawn(loc, ItemDisplay.class, d -> {
            d.setItemStack(modelItem(model));
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setTransformation(new Transformation(new Vector3f(0, centred ? 0 : (float) (0.5 * scale), 0), new Quaternionf(),
                    new Vector3f((float) scale), new Quaternionf()));
            d.setTeleportDuration(teleportTicks);
            d.setViewRange(1.5f);
            d.setPersistent(false);
        });
    }

    /** Places a piece of furniture for a building (persistent: it is saved with the chunk). Returns the display. */
    ItemDisplay spawn(Location bottomCentre, String model, float yaw, int building) {
        return spawn(bottomCentre, model, yaw, building, null);
    }

    ItemDisplay spawn(Location bottomCentre, String model, float yaw, int building, Integer lot) {
        Catalog.Model m = plugin.catalog.models.get(model);
        double scale = m == null ? 1 : m.scale, base = m == null ? 0 : m.base;
        Location at = bottomCentre.clone().subtract(0, base, 0);
        at.setYaw(yaw + 180);
        at.setPitch(0);
        ItemDisplay d = display(at, model, scale, false, 0);
        d.setPersistent(true);
        PersistentDataContainer pdc = d.getPersistentDataContainer();
        pdc.set(plugin.kKind, PersistentDataType.STRING, KIND_FURNITURE);
        pdc.set(plugin.kModel, PersistentDataType.STRING, model);
        pdc.set(plugin.kBuilding, PersistentDataType.INTEGER, building);
        if (lot != null) pdc.set(plugin.kInteriorLot, PersistentDataType.INTEGER, lot);
        if (m != null) for (double[] s : m.seats) {
            seat(bottomCentre, yaw, s[0], s[1], m.seatHeight, d.getUniqueId(), building, lot);
        }
        return d;
    }

    static Location seatLocation(Location bottomCentre, float yaw, double sx, double sz) {
        double a = Math.toRadians(yaw);
        Location at = bottomCentre.clone().add(sx * Math.cos(a) - sz * Math.sin(a), 0, sx * Math.sin(a) + sz * Math.cos(a));
        at.setYaw(yaw);
        return at;
    }

    private void seat(Location bottomCentre, float yaw, double sx, double sz, double h, UUID link, int building, Integer lot) {
        Location at = seatLocation(bottomCentre, yaw, sx, sz);
        at.getWorld().spawn(at, Interaction.class, i -> {
            i.setInteractionWidth(0.7f);
            i.setInteractionHeight((float) h);
            i.setResponsive(true);
            PersistentDataContainer pdc = i.getPersistentDataContainer();
            pdc.set(plugin.kKind, PersistentDataType.STRING, KIND_SEAT);
            if (lot != null) pdc.set(plugin.kInteriorLot, PersistentDataType.INTEGER, lot);
            pdc.set(plugin.kLink, PersistentDataType.STRING, link.toString());
            pdc.set(plugin.kHeight, PersistentDataType.DOUBLE, h);
            pdc.set(plugin.kBuilding, PersistentDataType.INTEGER, building);
        });
    }

    /** Where a furniture display's model stands (bottom centre) and which way it faces. */
    Location bottomCentre(ItemDisplay d) {
        String model = model(d);
        Catalog.Model m = model == null ? null : plugin.catalog.models.get(model);
        Location l = d.getLocation().add(0, m == null ? 0 : m.base, 0);
        l.setYaw(l.getYaw() - 180);
        return l;
    }

    String model(Entity e) {
        return e.getPersistentDataContainer().get(plugin.kModel, PersistentDataType.STRING);
    }

    String kind(Entity e) {
        return e.getPersistentDataContainer().get(plugin.kKind, PersistentDataType.STRING);
    }

    Integer building(Entity e) {
        return e.getPersistentDataContainer().get(plugin.kBuilding, PersistentDataType.INTEGER);
    }

    /** The furniture display a seat or edit click box belongs to. */
    ItemDisplay linked(Entity hitbox) {
        String s = hitbox.getPersistentDataContainer().get(plugin.kLink, PersistentDataType.STRING);
        if (s == null) return null;
        Entity e = plugin.getServer().getEntity(UUID.fromString(s));
        return e instanceof ItemDisplay d ? d : null;
    }

    /** Removes a piece of furniture with its seats and edit click boxes. */
    void remove(ItemDisplay d) {
        String id = d.getUniqueId().toString();
        for (Entity e : d.getWorld().getNearbyEntities(d.getLocation(), 4, 4, 4, e -> e instanceof Interaction))
            if (id.equals(e.getPersistentDataContainer().get(plugin.kLink, PersistentDataType.STRING))) e.remove();
        d.remove();
    }

    /** Only design furniture. Lot interiors must survive rebuilds and stay out of design snapshots. */
    List<Entity> ofBuilding(org.bukkit.World w, org.bukkit.util.BoundingBox box, int building) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : w.getNearbyEntities(box.clone().expand(1)))
            if (Integer.valueOf(building).equals(building(e)) && kind(e) != null
                    && !e.getPersistentDataContainer().has(plugin.kInteriorLot)) out.add(e);
        return out;
    }

    // ---------------------------------------------------------------------------------------------- leftovers

    private int straysNow, straysTotal, strayClock;
    private String strayAt;

    /**
     * Furniture or a seat that no building owns any more, or that stands outside the building that owns it: left
     * behind when a building was taken down while its chunk's entities weren't loaded (the 1.4.0 city rebuild left the
     * old city's furniture standing in the new streets). When unsure (buildings.json not read, or the building's
     * design missing) it isn't a stray.
     */
    boolean stray(Entity e) {
        String k = kind(e);
        if (!KIND_FURNITURE.equals(k) && !KIND_SEAT.equals(k)) return false;
        if (!plugin.designs.buildingsRead) return false;
        Integer id = building(e);
        if (id == null) return true;
        if (plugin.designs.unknown.contains(id)) return false;
        Designs.Building b = plugin.designs.buildings.get(id);
        if (b == null) return true;
        if (b.w <= 0 || b.h <= 0 || b.d <= 0) return false;
        if (!b.world.equals(e.getWorld().getName())) return true;
        Location l = e.getLocation();
        return !b.box().expand(2).contains(l.getX(), l.getY(), l.getZ());
    }

    /** Takes away the strays among these entities; each piece of furniture is written to stray-furniture.jsonl
     *  first (where it stood, its model and building), so it could be put back. */
    void clearStrays(Collection<? extends Entity> es) {
        StringBuilder out = new StringBuilder();
        for (Entity e : es) {
            if (!e.isValid() || !stray(e)) continue;
            if (KIND_FURNITURE.equals(kind(e))) {
                Location l = e.getLocation();
                out.append(String.format(Locale.ROOT, "{\"world\":\"%s\",\"x\":%.3f,\"y\":%.3f,\"z\":%.3f,\"yaw\":%.1f,\"model\":\"%s\",\"building\":%s,\"time\":%d}%n",
                        l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), model(e), building(e), System.currentTimeMillis()));
                straysNow++;
                if (strayAt == null) strayAt = l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ();
            }
            e.remove();
        }
        if (out.length() > 0) try {
            Files.writeString(new File(plugin.getDataFolder(), "stray-furniture.jsonl").toPath(), out, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            plugin.getLogger().warning("Can't write stray-furniture.jsonl: " + ex.getMessage());
        }
    }

    int straysTotal() {
        return straysTotal + straysNow;
    }

    // ---------------------------------------------------------------------------------------------- sitting

    boolean sit(Player p, Interaction seat) {
        if (p.isInsideVehicle() || p.isSneaking()) return false;
        Double h = seat.getPersistentDataContainer().get(plugin.kHeight, PersistentDataType.DOUBLE);
        if (h == null) return false;
        Location at = seat.getLocation().add(0, h, 0);
        for (Entity e : at.getWorld().getNearbyEntities(at, 0.3, 0.3, 0.3, e -> e instanceof ArmorStand))
            if (KIND_SEAT_STAND.equals(kind(e))) return true; // someone is already sitting there
        at.setYaw(seat.getLocation().getYaw());
        ArmorStand stand = at.getWorld().spawn(at, ArmorStand.class, a -> {
            a.setMarker(true);
            a.setSmall(true);
            a.setInvisible(true);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setSilent(true);
            a.setPersistent(false);
            a.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, KIND_SEAT_STAND);
        });
        stand.addPassenger(p);
        stands.add(stand.getUniqueId());
        return true;
    }

    /** Getting up: the seat stand goes. */
    void stoodUp(Entity vehicle) {
        if (KIND_SEAT_STAND.equals(kind(vehicle))) {
            stands.remove(vehicle.getUniqueId());
            plugin.getServer().getScheduler().runTask(plugin, vehicle::remove);
        }
    }

    void tick() {
        if (++strayClock >= 30 && straysNow > 0) { // once every 30 s at most
            straysTotal += straysNow;
            plugin.getLogger().info("Took away " + straysNow + " piece(s) of furniture left over from old buildings (one at " + strayAt
                    + "), " + straysTotal + " since the start; listed in stray-furniture.jsonl");
            straysNow = 0;
            strayAt = null;
            strayClock = 0;
        }
        stands.removeIf(id -> {
            Entity e = plugin.getServer().getEntity(id);
            if (e == null) return true;
            if (e.getPassengers().isEmpty()) {
                e.remove();
                return true;
            }
            return false;
        });
    }

    void shutdown() {
        for (UUID id : stands) {
            Entity e = plugin.getServer().getEntity(id);
            if (e != null) {
                e.eject();
                e.remove();
            }
        }
        stands.clear();
    }
}
