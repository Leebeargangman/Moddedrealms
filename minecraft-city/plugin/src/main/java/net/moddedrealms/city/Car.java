package net.moddedrealms.city;

import io.papermc.paper.entity.TeleportFlag;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * One car: its saved state, the display entities that draw it (body, four doors, four wheels, steering wheel), the
 * click boxes on its doors, the seats, and the driving model.
 *
 * Driving: an automatic five-speed gearbox. The engine's rpm comes from the wheel speed and the gear (with clutch
 * slip pulling away), it changes up near the red line under power and early when cruising, and the engine sound is
 * picked from that rpm and whether you are on the throttle. Steering is a bicycle model: the car turns about its
 * rear axle by speed x tan(steer angle) / wheelbase, with less steering lock the faster you go.
 */
final class Car {

    /** What the driver (a player or an NPC) asks for this tick. */
    static final class Controls {
        double throttle, brake, steer; // 0..1, 0..1, -1 (left)..1 (right)
        boolean reverse, handbrake, horn;

        void clear() {
            throttle = brake = steer = 0;
            reverse = handbrake = horn = false;
        }
    }

    static final double[] GEAR_TOP = {0.28, 0.48, 0.68, 0.88, 1.08}; // speed at the red line, blocks per tick
    static final double[] GEAR_PULL = {0.020, 0.012, 0.0085, 0.0062, 0.0046};
    static final double DOOR_OPEN = 68;
    static final String[] SEAT_NAMES = {"driver's seat", "front passenger seat", "back seat", "back seat"};

    // saved
    String id, owner, colour, world;
    String engine; // engine type (Catalog.engines); null = the default
    String model; // the vehicle (Catalog.vehicles: "hatch", "scooter", ...); null = the original saloon
    double fuel = 100; // percent of a full tank (or battery)
    boolean rental; // a hired e-scooter: taken away once the rider gets off
    double x, y, z;
    float yaw;
    boolean locked = true;
    long impoundFine; // at the impound lot until the owner pays this
    transient boolean windowSmashed; // the police smashed a window: it won't lock again until a restart
    boolean work; // a job's car, lent for one shift (taxi, delivery van): removed when the shift ends
    double health = 100; // crash damage (1.17): smoke under 50, a wreck at 0 (Wrecks)
    int lostDoors; // doors that came off in crashes (bit i: door i), until it is repaired
    String stolenBy; // who broke into it (Theft), until the owner gets it back
    boolean reported; // the owner reported it stolen: whoever drives it is wanted
    long reportedAt; // when (epoch ms; a comprehensive policy pays out if it isn't found)
    // (1.20.1) it was fully comprehensive when it was reported: only then does a theft pay out. null: reported before
    // 1.20.1, decided once from the cover it has on the first check after the update (what 1.20.0 would have used)
    Boolean theftCovered;
    // insurance (1.20): "third" or "comp" until coverUntil (epoch ms; 0 = never insured, so the free first week is
    // due), renewing by itself each week unless coverRenew is off
    String cover;
    long coverUntil;
    boolean coverRenew = true;
    transient boolean npc;

    // runtime
    transient final Controls controls = new Controls();
    transient ItemDisplay body, steeringWheel;
    transient ItemDisplay[] doors, wheels, seats;
    transient Interaction[] hitboxes;
    transient LivingEntity npcDriver;
    // an emergency car ("police", "ambulance", "fire"): a flashing light on the roof and a sign over it
    transient String service;
    transient boolean siren;
    transient org.bukkit.entity.BlockDisplay beacon;
    transient org.bukkit.entity.TextDisplay badge;
    // police business: flat tyres (shot out; by wheel, as Catalog.wheels: rear right, rear left, front right, front
    // left), a spin (a PIT manoeuvre: the yaw keeps turning for a moment), and a suspect fleeing the police
    transient boolean[] flat;
    transient int spinTicks, stallTicks;
    // crash physics: a sideways slide (blocks a tick, world x and z) and a spin (degrees a tick) from being hit or
    // spun out, carried on by the car's momentum and scrubbed off by the tyres (Car.impact)
    transient double slideX, slideZ, spinVel;
    // a police vehicle's kind: null (a patrol car), "interceptor" (fast, push bar and spoiler) or "van" (the police
    // van: prisoners, or the armed response team); "swat" marks the armed response van
    transient String kind;
    transient boolean swat;
    transient ItemDisplay kit; // the push bar (and spoiler) on a police car, or a city bus's route board
    transient int route; // a city bus on a route (Buses): 1..4, shown on the board above the windscreen; 0 = none
    transient boolean fleeing;
    // 1.19: the electric car driving itself (Autopilot: a Traffic driver steers it, the owner aboard or not), what its
    // dashboard screen shows ("off", "on", "arrive"), and a wreck on a tow truck's hook (each draws the other along)
    transient boolean autopilot;
    transient String screen = "off";
    transient Car hitched;
    transient boolean pursuit; // a police car chasing someone: the fast siren
    transient int sirenAt;
    transient double speed, vy, steer, rpm, wheelSpin;
    transient String bump; // what stopped the car moving last tick, if anything (for /traffic)
    transient int gear = 1, shiftCut, startTicks, stopTicks, nextEngineSound, skidCooldown, hornCooldown, crashCooldown, stillTicks;
    transient boolean engineOn, hornWasDown;
    transient double[] doorAngle;
    transient int[] doorCloseAt;
    transient int lastTransformTick = -1;
    transient int wreckedAt; // when it became a wreck (Wrecks tows it away after a while)
    transient java.util.List<ItemDisplay> debris; // doors lying in the road

    boolean wrecked() {
        return health <= 0;
    }

    int flats() {
        int n = 0;
        if (flat != null) for (boolean b : flat) if (b) n++;
        return n;
    }

    /** A tyre shot out: a bang, a puff of rubber, and from now on the car drags and pulls to that side. */
    void burst(CityPlugin plugin, int wheel) {
        if (flat == null) flat = new boolean[lay(plugin.catalog).wheels.size()];
        if (wheel < 0 || wheel >= flat.length || flat[wheel]) return;
        flat[wheel] = true;
        sound(plugin, "car.tyre", 1f, 0.95f + (float) Math.random() * 0.1f);
        Catalog c = plugin.catalog;
        double[] wc = lay(c).wheels.get(wheel), p = at(c, wc[0], wc[1], wc[2]);
        if (spawned()) body.getWorld().spawnParticle(Particle.LARGE_SMOKE, p[0], p[1], p[2], 6, 0.2, 0.1, 0.2, 0.02);
    }

    /** Sent into a spin (dir -1: nose swings left, +1: right): the driver loses control, the car carries on the way
     *  it was going while it turns, and the engine stalls when it stops. */
    void spinOut(double dir) {
        if (spinTicks > 0) return;
        spinVel = dir * (11 + Math.random() * 4);
        spinTicks = 40;
    }

    /** The flashing light: on the roof, or on top of the van's box. */
    double beaconY() {
        return "van".equals(kind) ? 28.6 : "police".equals(service) ? 20.6 : 19;
    }

    double mass() {
        if (model != null) {
            Catalog.Layout l = layout;
            if (l != null) return Math.max(0.25, l.length * l.width * l.scale * l.scale / (48 * 19 * 1.5 * 1.5));
        }
        return "van".equals(kind) ? 1.9 : "interceptor".equals(kind) ? 1.15 : 1.0;
    }

    /** The body model: the vehicle in its colour, or the police van. */
    String bodyModel(Catalog c) {
        if ("van".equals(kind) && model == null) return "car_van_" + colour + (wrecked() ? "_wrecked" : "");
        return wrecked() ? lay(c).wreck(colour) : lay(c).body(colour);
    }

    /** Where the kit sits: a route board lines up with the bus body; a police kit sits kitShift forward. */
    private double[] kitPoint(Catalog c) {
        return at(c, 8, 0, route > 0 || Autopilot.MODEL.equals(model) ? 8 : 8 + lay(c).kitShift);
    }

    /** This vehicle's layout (set when it is first looked up; the saloon if the model is unknown). */
    transient Catalog.Layout layout;

    Catalog.Layout lay(Catalog c) {
        if (layout == null) layout = c.layout(model);
        return layout;
    }

    /** The autopilot screen shows "off", "on" or "arrive". */
    void screen(String state) {
        if (state.equals(screen)) return;
        screen = state;
        if (kit != null && Autopilot.MODEL.equals(model)) kit.setItemStack(Furniture.modelItem("autopilot_screen_" + state));
    }

    /** Has a fuel tank (or battery) that runs down: players' own cars and rentals, not NPC, job or police cars. */
    boolean usesFuel(CityPlugin plugin) {
        return !npc && !work && !rental && service == null && owner != null && plugin.fuel.enabled();
    }

    /**
     * Car `a` drove into car `b`: a collision impulse at the point of contact, so each car gets a push along the
     * contact normal by their masses, and a spin from where it was hit (a hit on the back corner swings the tail
     * out: a PIT). Rigid boxes, a little bounce (restitution 0.15), no friction between the bodies. False if they
     * were hardly closing (a nudge in a queue, handled the old way).
     */
    static boolean impact(Catalog cat, Car a, Car b) {
        double[] fa = a.forward(), la = a.left(), fb = b.forward(), lb = b.left();
        double wa = Math.toRadians(a.spinVel), wb = Math.toRadians(b.spinVel);
        double vax = fa[0] * a.speed + a.slideX, vaz = fa[1] * a.speed + a.slideZ;
        double vbx = fb[0] * b.speed + b.slideX, vbz = fb[1] * b.speed + b.slideZ;
        // the contact: the end of `a` that leads, at the point across it nearest b's middle
        double hla = a.halfLength(cat), hwa = a.halfWidth(cat), hlb = b.halfLength(cat), hwb = b.halfWidth(cat);
        double lead = a.speed >= 0 ? 1 : -1;
        double off = Math.max(-hwa, Math.min(hwa, (b.x - a.x) * la[0] + (b.z - a.z) * la[1]));
        double px = a.x + fa[0] * hla * lead + la[0] * off, pz = a.z + fa[1] * hla * lead + la[1] * off;
        // the normal: from the face of b that point is against, into b
        double rbx = px - b.x, rbz = pz - b.z;
        double along = rbx * fb[0] + rbz * fb[1], across = rbx * lb[0] + rbz * lb[1];
        double nx, nz;
        if (Math.abs(along) / hlb > Math.abs(across) / hwb) {
            nx = -fb[0] * Math.signum(along);
            nz = -fb[1] * Math.signum(along);
        } else {
            nx = -lb[0] * Math.signum(across);
            nz = -lb[1] * Math.signum(across);
        }
        double rax = px - a.x, raz = pz - a.z;
        // how fast the two points are closing (a spinning body's point moves at w x r: (-rz, rx) for yaw-positive w)
        double pvax = vax + wa * -raz, pvaz = vaz + wa * rax, pvbx = vbx + wb * -rbz, pvbz = vbz + wb * rbx;
        double vn = (pvax - pvbx) * nx + (pvaz - pvbz) * nz;
        if (vn < 0.06) return false;
        double ma = a.mass(), mb = b.mass();
        double ia = ma * (4 * hla * hla + 4 * hwa * hwa) / 12, ib = mb * (4 * hlb * hlb + 4 * hwb * hwb) / 12;
        double ca = rax * nz - raz * nx, cb = rbx * nz - rbz * nx;
        double j = (1 + 0.15) * vn / (1 / ma + 1 / mb + ca * ca / ia + cb * cb / ib);
        vax -= j / ma * nx;
        vaz -= j / ma * nz;
        vbx += j / mb * nx;
        vbz += j / mb * nz;
        a.spinVel = Math.max(-18, Math.min(18, a.spinVel - Math.toDegrees(ca * j / ia)));
        b.spinVel = Math.max(-18, Math.min(18, b.spinVel + Math.toDegrees(cb * j / ib)));
        a.speed = vax * fa[0] + vaz * fa[1];
        a.slideX = vax - fa[0] * a.speed;
        a.slideZ = vaz - fa[1] * a.speed;
        b.speed = vbx * fb[0] + vbz * fb[1];
        b.slideX = vbx - fb[0] * b.speed;
        b.slideZ = vbz - fb[1] * b.speed;
        return true;
    }

    boolean spawned() {
        return body != null && body.isValid();
    }

    World bukkitWorld(CityPlugin plugin) {
        return plugin.getServer().getWorld(world);
    }

    Location location(CityPlugin plugin) {
        return new Location(bukkitWorld(plugin), x, y, z, yaw, 0);
    }

    // ---------------------------------------------------------------------------------------------- geometry

    /** A point given in car-model units (1/16 block at scale 1, (8, 0, 8) = the car's bottom centre) in the world. */
    double[] at(Catalog c, double ux, double uy, double uz) {
        Catalog.Layout L = lay(c);
        double lx = L.x(ux), ly = L.y(uy), lz = L.x(uz);
        double a = Math.toRadians(yaw), cos = Math.cos(a), sin = Math.sin(a);
        return new double[]{x + lx * cos - lz * sin, y + ly, z + lx * sin + lz * cos};
    }

    double[] forward() {
        double a = Math.toRadians(yaw);
        return new double[]{-Math.sin(a), Math.cos(a)};
    }

    /** The car's left, seen from the driver's seat (model +x). */
    double[] left() {
        double a = Math.toRadians(yaw);
        return new double[]{Math.cos(a), Math.sin(a)};
    }

    double halfLength(Catalog c) {
        return lay(c).length / 2 / 16 * lay(c).scale;
    }

    double halfWidth(Catalog c) {
        return lay(c).width / 2 / 16 * lay(c).scale;
    }

    /** Does this car's footprint (a turned rectangle) overlap another's? Separating-axis test in two dimensions. */
    boolean overlaps(Catalog c, double ox, double oz, float oyaw, Car other) {
        double[][] axes = new double[4][];
        double a1 = Math.toRadians(oyaw), a2 = Math.toRadians(other.yaw);
        axes[0] = new double[]{-Math.sin(a1), Math.cos(a1)};
        axes[1] = new double[]{Math.cos(a1), Math.sin(a1)};
        axes[2] = new double[]{-Math.sin(a2), Math.cos(a2)};
        axes[3] = new double[]{Math.cos(a2), Math.sin(a2)};
        double hl = halfLength(c) - 0.1, hw = halfWidth(c) - 0.05, ohl = other.halfLength(c) - 0.1, ohw = other.halfWidth(c) - 0.05;
        double dx = other.x - ox, dz = other.z - oz;
        for (double[] ax : axes) {
            double r1 = hl * Math.abs(axes[0][0] * ax[0] + axes[0][1] * ax[1]) + hw * Math.abs(axes[1][0] * ax[0] + axes[1][1] * ax[1]);
            double r2 = ohl * Math.abs(axes[2][0] * ax[0] + axes[2][1] * ax[1]) + ohw * Math.abs(axes[3][0] * ax[0] + axes[3][1] * ax[1]);
            if (Math.abs(dx * ax[0] + dz * ax[1]) > r1 + r2) return false;
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------- entities

    void spawn(CityPlugin plugin) {
        if (spawned()) return;
        World w = bukkitWorld(plugin);
        Catalog c = plugin.catalog;
        Catalog.Layout L = lay(c);
        double s = L.scale;
        body = tag(plugin, Furniture.display(loc(w, x, y, z, yaw + 180), bodyModel(c), s, false, 2), "body", -1);
        if ("police".equals(service) && !"van".equals(kind) && model == null && !wrecked()) {
            double[] kp = kitPoint(c);
            kit = tag(plugin, Furniture.display(loc(w, kp[0], kp[1], kp[2], yaw + 180), "interceptor".equals(kind) ? "car_kit_interceptor" : "car_kit_police", s, false, 2), "kit", -1);
        }
        if (route > 0 && !wrecked()) {
            double[] kp = kitPoint(c);
            kit = tag(plugin, Furniture.display(loc(w, kp[0], kp[1], kp[2], yaw + 180), "bus_board_" + route, s, false, 2), "kit", -1);
        }
        if (Autopilot.MODEL.equals(model) && !wrecked()) { // the autopilot's dashboard screen, drawn over the body
            double[] kp = kitPoint(c);
            kit = tag(plugin, Furniture.display(loc(w, kp[0], kp[1], kp[2], yaw + 180), "autopilot_screen_" + screen, s, false, 2), "kit", -1);
        }
        int n = L.doors.size();
        doors = new ItemDisplay[n];
        hitboxes = new Interaction[Math.max(1, n)]; // a two-wheeler: one box by the seat to climb on
        if (doorAngle == null || doorAngle.length != Math.max(1, n)) { // at least one, so a doorless bike's door 0 is harmless
            doorAngle = new double[Math.max(1, n)];
            doorCloseAt = new int[Math.max(1, n)];
        }
        for (int i = 0; i < n; i++) {
            Catalog.Door d = L.doors.get(i);
            double[] h = at(c, d.hingeX, 0, d.hingeZ);
            if ((lostDoors & 1 << i) == 0) doors[i] = tag(plugin, Furniture.display(loc(w, h[0], h[1], h[2], yaw + 180), d.model + "_" + colour, s, false, 2), "door", i);
            if (doors[i] != null) doorTransform(c, i, 0);
            hitboxes[i] = doorHitbox(plugin, w, doorBox(c, i), i, 0.9f, 1.5f);
        }
        if (n == 0) hitboxes[0] = doorHitbox(plugin, w, doorBox(c, -1), 0, (float) Math.max(0.9, halfWidth(c) * 2 + 0.2), 1.4f);
        wheels = new ItemDisplay[L.wheels.size()];
        for (int i = 0; i < wheels.length; i++) {
            double[] wc = L.wheels.get(i), p = at(c, wc[0], wc[1], wc[2]);
            wheels[i] = tag(plugin, Furniture.display(loc(w, p[0], p[1], p[2], yaw + 180), L.wheelModel, s, true, 2), "wheel", i);
        }
        if (L.steering != null) {
            double[] sc = L.steering, p = at(c, sc[0], sc[1], sc[2]);
            steeringWheel = tag(plugin, Furniture.display(loc(w, p[0], p[1], p[2], yaw + 180), L.steeringModel, s, true, 2), "steering", -1);
        }
        seats = new ItemDisplay[L.seats.size()];
        partTransforms(c, plugin.ticks());
        if (service != null) {
            double[] r = at(c, 8, beaconY(), 5);
            beacon = w.spawn(loc(w, r[0], r[1], r[2], 0), org.bukkit.entity.BlockDisplay.class, b -> {
                b.setBlock(org.bukkit.Material.BLUE_CONCRETE.createBlockData());
                b.setTransformation(new Transformation(new Vector3f(-0.22f, 0, -0.22f), new Quaternionf(), new Vector3f(0.44f, 0.14f, 0.44f), new Quaternionf()));
                b.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
                b.setTeleportDuration(2);
                b.setPersistent(false);
                b.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "carbeacon");
            });
            badge = w.spawn(loc(w, r[0], r[1] + 0.5, r[2], 0), org.bukkit.entity.TextDisplay.class, t -> {
                t.text(net.kyori.adventure.text.Component.text(swat ? "ARMED POLICE" : service.toUpperCase(), switch (service) {
                    case "police" -> net.kyori.adventure.text.format.NamedTextColor.BLUE;
                    case "fire" -> net.kyori.adventure.text.format.NamedTextColor.RED;
                    default -> net.kyori.adventure.text.format.NamedTextColor.DARK_GREEN;
                }, net.kyori.adventure.text.format.TextDecoration.BOLD));
                t.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                t.setBackgroundColor(org.bukkit.Color.fromARGB(160, 255, 255, 255));
                t.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.7f), new Quaternionf()));
                t.setTeleportDuration(2);
                t.setViewRange(0.6f);
                t.setPersistent(false);
                t.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "carbadge");
            });
        }
    }

    /** A click box to get in by: beside a door, or (a two-wheeler, door -1 in doorBox) over the seat. */
    private Interaction doorHitbox(CityPlugin plugin, World w, double[] m, int door, float width, float height) {
        return w.spawn(loc(w, m[0], m[1], m[2], 0), Interaction.class, it -> {
            it.setInteractionWidth(width);
            it.setInteractionHeight(height);
            it.setResponsive(true);
            it.setPersistent(false);
            it.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "cardoor");
            it.getPersistentDataContainer().set(plugin.kCar, PersistentDataType.STRING, id);
            it.getPersistentDataContainer().set(plugin.kDoor, PersistentDataType.INTEGER, door);
        });
    }

    private <T extends Entity> T tag(CityPlugin plugin, T e, String part, int index) {
        e.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "car");
        e.getPersistentDataContainer().set(plugin.kCar, PersistentDataType.STRING, id);
        return e;
    }

    private static Location loc(World w, double x, double y, double z, float yaw) {
        return new Location(w, x, y, z, yaw, 0);
    }

    /** Where a door's click box stands: beside the middle of the door, just outside the car (no doors: the seat). */
    double[] doorBox(Catalog c, int i) {
        Catalog.Layout L = lay(c);
        if (i < 0 || L.doors.isEmpty()) {
            double[] st = L.seats.getFirst();
            return at(c, 8, 0, st[2]);
        }
        Catalog.Door d = L.doors.get(i);
        double ux = d.hingeX + d.side * 3.0, uz = d.hingeZ - d.length / 2;
        return at(c, ux, 0, uz);
    }

    /** The seat entity a passenger rides (an empty item display: it moves as smoothly as the car's displays). */
    ItemDisplay seat(CityPlugin plugin, int i) {
        if (seats[i] != null && seats[i].isValid()) return seats[i];
        Catalog c = plugin.catalog;
        double[] st = lay(c).seats.get(i), p = at(c, st[0], st[1], st[2]);
        World w = bukkitWorld(plugin);
        seats[i] = w.spawn(loc(w, p[0], p[1], p[2], yaw), ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setTeleportDuration(2);
            d.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, "carseat");
            d.getPersistentDataContainer().set(plugin.kCar, PersistentDataType.STRING, id);
            d.getPersistentDataContainer().set(plugin.kDoor, PersistentDataType.INTEGER, i);
        });
        return seats[i];
    }

    Entity rider(int i) {
        if (seats == null || seats[i] == null || !seats[i].isValid()) return null;
        var l = seats[i].getPassengers();
        return l.isEmpty() ? null : l.getFirst();
    }

    boolean occupied() {
        if (seats == null) return false;
        for (int i = 0; i < seats.length; i++) if (rider(i) != null) return true;
        return false;
    }

    void despawn() {
        if (seats != null) for (ItemDisplay s : seats) if (s != null) {
            s.eject();
            s.remove();
        }
        if (npcDriver != null) npcDriver.remove();
        npcDriver = null;
        for (Entity e : new Entity[]{body, steeringWheel, beacon, badge, kit}) if (e != null) e.remove();
        kit = null;
        beacon = null;
        badge = null;
        if (doors != null) for (Entity e : doors) if (e != null) e.remove();
        if (debris != null) for (Entity e : debris) e.remove();
        debris = null;
        if (wheels != null) for (Entity e : wheels) if (e != null) e.remove();
        if (hitboxes != null) for (Entity e : hitboxes) if (e != null) e.remove();
        body = steeringWheel = null;
        doors = wheels = seats = null;
        hitboxes = null;
        speed = vy = 0;
        slideX = slideZ = spinVel = 0;
        engineOn = false;
    }

    private void doorTransform(Catalog c, int i, int interpolate) {
        Catalog.Door d = lay(c).doors.get(i);
        float s = (float) lay(c).scale;
        Quaternionf q = new Quaternionf().rotateY((float) Math.toRadians(-d.side * doorAngle[i]));
        doors[i].setInterpolationDelay(0);
        doors[i].setInterpolationDuration(interpolate);
        doors[i].setTransformation(new Transformation(new Vector3f(0, 0.5f * s, 0), q, new Vector3f(s), new Quaternionf()));
    }

    /** Opens (or closes) a door with a swing over a few ticks. */
    void swing(CityPlugin plugin, int i, boolean open) {
        if (!spawned() || i < 0 || i >= doors.length || doors[i] == null) return;
        double want = open ? DOOR_OPEN : 0;
        if (doorAngle[i] == want) return;
        doorAngle[i] = want;
        doorTransform(plugin.catalog, i, 6);
        Location l = doors[i].getLocation();
        if (open) l.getWorld().playSound(l, "realmcity:car.door_open", SoundCategory.NEUTRAL, 0.9f, 1f);
        else plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (spawned() && doors[i] != null) l.getWorld().playSound(doors[i].getLocation(), "realmcity:car.door_close", SoundCategory.NEUTRAL, 1f, 0.95f + (float) Math.random() * 0.1f);
        }, 5);
    }

    /** Wheels (spin and steer) and the steering wheel. */
    private void partTransforms(Catalog c, int tick) {
        Catalog.Layout L = lay(c);
        float s = (float) L.scale;
        double lock = maxSteer(c) * steer;
        for (int i = 0; i < wheels.length; i++) {
            Quaternionf q = new Quaternionf();
            if (L.wheels.get(i)[2] > L.frontZ) q.rotateY((float) Math.toRadians(-lock));
            q.rotateX((float) -wheelSpin);
            wheels[i].setInterpolationDelay(0);
            wheels[i].setInterpolationDuration(1);
            Vector3f sink = new Vector3f(0, flat != null && i < flat.length && flat[i] ? -0.12f : 0, 0);
            wheels[i].setTransformation(new Transformation(sink, q, new Vector3f(s), new Quaternionf()));
        }
        if (steeringWheel != null) {
            Quaternionf q = new Quaternionf().rotateX((float) Math.toRadians(-L.steeringTilt)) // top leans towards the windscreen
                   .rotateZ((float) (-steer * 2.2));
            steeringWheel.setInterpolationDelay(0);
            steeringWheel.setInterpolationDuration(2);
            steeringWheel.setTransformation(new Transformation(new Vector3f(), q, new Vector3f(s), new Quaternionf()));
        }
        lastTransformTick = tick;
    }

    double maxSteer(Catalog c) {
        return 35 - 22 * Math.min(1, Math.abs(speed) / GEAR_TOP[4]);
    }

    /** Moves every entity to where the car is now. */
    void place(CityPlugin plugin) {
        Catalog c = plugin.catalog;
        Catalog.Layout L = lay(c);
        World w = bukkitWorld(plugin);
        body.teleport(loc(w, x, y, z, yaw + 180));
        if (kit != null) {
            double[] kp = kitPoint(c);
            kit.teleport(loc(w, kp[0], kp[1], kp[2], yaw + 180));
        }
        for (int i = 0; i < doors.length; i++) {
            if (doors[i] == null) continue; // came off in a crash
            Catalog.Door d = L.doors.get(i);
            double[] h = at(c, d.hingeX, 0, d.hingeZ);
            doors[i].teleport(loc(w, h[0], h[1], h[2], yaw + 180));
        }
        for (int i = 0; i < hitboxes.length; i++) {
            double[] m = doorBox(c, doors.length == 0 ? -1 : i);
            hitboxes[i].teleport(loc(w, m[0], m[1], m[2], 0));
        }
        for (int i = 0; i < wheels.length; i++) {
            double[] wc = L.wheels.get(i), p = at(c, wc[0], wc[1], wc[2]);
            wheels[i].teleport(loc(w, p[0], p[1], p[2], yaw + 180));
        }
        if (steeringWheel != null) {
            double[] sc = L.steering, p = at(c, sc[0], sc[1], sc[2]);
            steeringWheel.teleport(loc(w, p[0], p[1], p[2], yaw + 180));
        }
        if (beacon != null) {
            double[] r = at(c, 8, beaconY(), 5);
            beacon.teleport(loc(w, r[0], r[1], r[2], 0));
            if (badge != null) badge.teleport(loc(w, r[0], r[1] + 0.5, r[2], 0));
        }
        for (int i = 0; i < seats.length; i++) if (seats[i] != null && seats[i].isValid()) {
            double[] st = L.seats.get(i), q = at(c, st[0], st[1], st[2]);
            seats[i].teleport(loc(w, q[0], q[1], q[2], yaw), TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
    }

    // ---------------------------------------------------------------------------------------------- driving

    /** One tick of driving. Returns false if nothing moved (a parked car with nobody in it). */
    boolean tick(CityPlugin plugin, int now) {
        Catalog c = plugin.catalog;
        Catalog.Layout L = lay(c);
        Catalog.Engine eng = c.engine(engine);
        final double IDLE = eng.idle, RED_LINE = eng.redline;
        Controls in = controls;
        boolean hasDriver = rider(0) != null;
        // each vehicle type can be set faster or slower (config vehicles.<id>.speed and .pull)
        double kindTop = plugin.getConfig().getDouble("vehicles." + L.id + ".speed", Cars.SPEED.getOrDefault(L.id, 1.0));
        double kindPull = plugin.getConfig().getDouble("vehicles." + L.id + ".pull", Cars.PULL.getOrDefault(L.id, 1.0));
        double gearing = eng.top * kindTop * ("interceptor".equals(kind) ? 1.38 : "van".equals(kind) ? 0.95 : 1);
        double top = plugin.getConfig().getDouble("cars.top-speed", 1.05) * gearing;
        double enginePull = eng.pull * kindPull * ("interceptor".equals(kind) ? 1.8 : "van".equals(kind) ? 0.85 : 1);
        int flats = flats();
        if (flats > 0) top *= Math.max(0.3, 1 - 0.22 * flats);
        // engine: starting, running, stopping
        if (startTicks > 0 && --startTicks == 0) {
            engineOn = true;
            rpm = IDLE;
            gear = 1;
        }
        boolean driven = npc || autopilot; // something other than a player at the wheel
        if (!hasDriver && engineOn && !driven && ++stopTicks > 30) {
            engineOn = false;
            stopTicks = 0;
            sound(plugin, "car.stop", 0.9f, 1f);
        }
        if (hasDriver) stopTicks = 0;
        if (stallTicks > 0 && --stallTicks == 0 && hasDriver) startEngine(plugin);
        if (usesFuel(plugin) && fuel <= 0 && autopilot) plugin.autopilot.stop(this, "The battery went flat. Call roadside rescue: phone, Fuel."); // never drives itself on empty
        if (engineOn && usesFuel(plugin) && fuel <= 0) { // out of fuel: it splutters and dies
            engineOn = false;
            sound(plugin, "car.stop", 0.9f, 0.8f);
            if (rider(0) instanceof org.bukkit.entity.Player p)
                plugin.deny(p, (L.electric() ? "The battery is flat." : "Out of fuel.") + " Call roadside rescue: phone, Fuel (or /car refuel).");
        }
        if (!engineOn) {
            in.throttle = 0;
            in.reverse = false;
        }
        if (!hasDriver && !driven) in.clear();
        if (!hasDriver && !driven) in.brake = 0.4; // the handbrake goes on when you get out
        if (Math.abs(speed) < 0.001 && in.throttle == 0 && vy == 0 && !hasDriver && !driven && steer == 0 && spinVel == 0 && slideX == 0 && slideZ == 0) return false;

        // throttle the other way to the car's motion brakes it first (it only reverses with reverse selected)
        if (in.throttle > 0 && (in.reverse ? speed > 0.02 : speed < -0.02)) {
            in.brake = Math.max(in.brake, 1);
            in.throttle = 0;
        }

        // gearbox and engine speed
        double v = Math.abs(speed);
        if (in.reverse) gear = 0;
        else if (gear == 0 && speed >= -0.01) gear = 1;
        double wheelRpm = gear == 0 ? RED_LINE * v / 0.25 : RED_LINE * v / (GEAR_TOP[gear - 1] * gearing);
        if (gear >= 1) {
            if (gear < 5 && wheelRpm > (in.throttle > 0.5 ? RED_LINE * 0.93 : RED_LINE * 0.45)) {
                gear++;
                shiftCut = 4;
            } else if (gear > 1 && wheelRpm < RED_LINE * 0.25) gear--;
            wheelRpm = RED_LINE * v / (GEAR_TOP[gear - 1] * gearing);
        }
        double target = engineOn ? Math.max(wheelRpm, IDLE + (gear <= 1 && v < 0.2 ? 2000 * in.throttle : 300 * in.throttle)) : 0;
        target = Math.min(target, RED_LINE + 150);
        rpm += (target - rpm) * (target > rpm ? 0.35 : 0.2);

        // forces
        double torque = 0.78 + 0.22 * Math.sin(Math.PI * Math.min(1, Math.max(0, (rpm - IDLE) / (RED_LINE - IDLE))));
        if (shiftCut > 0) shiftCut--;
        if (gear >= 1 && in.throttle > 0 && speed > -0.02) {
            speed += in.throttle * GEAR_PULL[gear - 1] * enginePull * torque * (shiftCut > 0 ? 0.25 : 1);
        } else if (gear == 0 && in.throttle > 0 && speed < 0.02) {
            speed -= in.throttle * 0.010;
            speed = Math.max(speed, -0.24);
        }
        double drag = 0.0006 + 0.0035 * speed * speed + (in.throttle == 0 && engineOn ? 0.0015 : 0) + (!engineOn ? 0.002 : 0) + 0.004 * flats;
        double stop = drag + 0.022 * in.brake + (in.handbrake ? 0.025 : 0);
        if (speed > 0) speed = Math.max(0, speed - stop);
        else if (speed < 0) speed = Math.min(0, speed + stop);
        speed = Math.min(speed, top);

        // steering (a flat tyre pulls the car to its side; the front ones more)
        double want = in.steer;
        if (flats > 0 && v > 0.05 && flat.length == 4) {
            double pull = (flat[2] ? 0.3 : 0) - (flat[3] ? 0.3 : 0) + (flat[0] ? 0.12 : 0) - (flat[1] ? 0.12 : 0);
            want = Math.max(-1, Math.min(1, want + pull * Math.min(1, v / 0.3)));
        }
        double rate = want == 0 ? 0.15 : 0.1;
        steer += Math.max(-rate, Math.min(rate, want - steer));
        if (Math.abs(steer) < 0.01 && want == 0) steer = 0;
        double wheelbase = L.wheelbase;
        double yawRate = Math.toDegrees(speed / wheelbase * Math.tan(Math.toRadians(maxSteer(c) * steer)));
        if (in.handbrake && v > 0.25) yawRate *= 1.6;
        // a handbrake turn: the back wheels lock and the tail steps out, so the car swings round as it slides on
        if (in.handbrake && speed > 0.25 && Math.abs(steer) > 0.6 && spinTicks == 0)
            spinVel = Math.max(-8, Math.min(8, spinVel + Math.signum(steer) * 0.6));
        if (spinTicks > 0) { // spun round (a PIT): the driver has no say until it stops
            spinTicks--;
            yawRate *= 0.1;
            if (now % 3 == 0) {
                double[] r = at(c, 8, 0.5, -10);
                bukkitWorld(plugin).spawnParticle(Particle.CLOUD, r[0], r[1], r[2], 3, 0.6, 0.05, 0.6, 0.02);
            }
            if (spinTicks == 0) {
                engineOn = false;
                startTicks = 0;
                stallTicks = 30;
                sound(plugin, "car.stop", 0.9f, 1.1f);
            }
        }
        float newYaw = (float) (yaw + yawRate + spinVel);

        // move, unless something is in the way
        double[] f = {-Math.sin(Math.toRadians(newYaw)), Math.cos(Math.toRadians(newYaw))};
        double mx = f[0] * speed, mz = f[1] * speed;
        boolean skidding = spinTicks > 0 || spinVel != 0 || slideX != 0 || slideZ != 0;
        if (skidding) {
            // skidding: the car keeps going the way it was going while its nose turns; the part of that which is now
            // sideways is scrubbed off by the tyres (slowly while it spins, fast once it is only sliding)
            double[] fo = forward();
            double vx = fo[0] * speed + slideX, vz = fo[1] * speed + slideZ;
            double along = vx * f[0] + vz * f[1];
            double sx = vx - f[0] * along, sz = vz - f[1] * along;
            double sideways = Math.hypot(sx, sz), total = Math.hypot(vx, vz);
            double keep = (spinTicks > 0 || Math.abs(spinVel) > 3 ? 0.92 : 0.78) - (flats > 0 ? 0.04 : 0);
            slideX = sx * keep;
            slideZ = sz * keep;
            speed = along;
            // oversteer: going fast with the nose well off the way it's going, the back has let go and it keeps
            // turning; otherwise the spin dies away, faster as the car slows
            double slip = total > 1e-3 ? Math.toDegrees(Math.asin(Math.min(1, sideways / total))) : 0;
            if (total > 0.35 && slip > 25 && Math.abs(spinVel) > 1.5) spinVel = Math.signum(spinVel) * Math.min(16, Math.abs(spinVel) + 0.5);
            else spinVel *= total > 0.25 ? 0.93 : 0.8;
            if (Math.abs(spinVel) < 0.3) spinVel = 0;
            if (Math.hypot(slideX, slideZ) < 0.01) slideX = slideZ = 0;
            mx = f[0] * speed + slideX;
            mz = f[1] * speed + slideZ;
            if (sideways > 0.08) {
                if (skidCooldown <= 0) {
                    sound(plugin, "car.skid", (float) Math.min(1, 0.5 + sideways), 0.85f + (float) Math.random() * 0.2f);
                    skidCooldown = 14;
                }
                if (now % 2 == 0) {
                    double[] r = at(c, 8, 0.5, -6);
                    bukkitWorld(plugin).spawnParticle(Particle.CLOUD, r[0], r[1], r[2], 2, 0.7, 0.05, 0.7, 0.01);
                }
            }
        }
        double nx = x + mx, nz = z + mz;
        World w = bukkitWorld(plugin);
        Car hitCar = plugin.cars.blocking(this, nx, nz, newYaw);
        double ground = groundUnder(c, w, nx, nz, newYaw);
        boolean blocked = hitCar != null || bodyHits(c, w, nx, nz, newYaw);
        if (!blocked && ground > y + 0.6) {
            if (ground <= y + 1.05 && v < 0.3) speed *= 0.5; // a kerb or a step: bump up it slowly
            else blocked = true;
        }
        if (blocked) {
            bump = hitCar != null ? "touching car " + hitCar.id : ground > y + 0.6 && ground <= y + 3 ? "kerb or step too high" : "against a wall";
            if (v > 0.22 && crashCooldown <= 0) {
                sound(plugin, "car.crash", (float) Math.min(1, v * 1.4), 0.9f + (float) Math.random() * 0.2f);
                w.spawnParticle(Particle.CRIT, x + f[0] * halfLength(c), y + 0.6, z + f[1] * halfLength(c), 12, 0.4, 0.3, 0.4, 0.2);
                crashCooldown = 10;
                plugin.wrecks.crash(this, hitCar, v);
            }
            if (skidding) { // back to how it was moving relative to where it still points
                double[] fo = forward();
                double vx = f[0] * speed + slideX, vz = f[1] * speed + slideZ;
                speed = vx * fo[0] + vz * fo[1];
                slideX = vx - fo[0] * speed;
                slideZ = vz - fo[1] * speed;
            }
            if (hitCar != null && impact(c, this, hitCar)) {
                plugin.police.collision(this, hitCar, v);
            } else {
                if (hitCar != null) plugin.police.collision(this, hitCar, v);
                speed = -speed * 0.25;
                slideX *= -0.2;
                slideZ *= -0.2;
                spinVel *= 0.4;
                if (hitCar != null && !hitCar.npc && !hitCar.occupied()) hitCar.speed += speed * -0.5; // a nudge
            }
            ground = groundUnder(c, w, x, z, yaw);
        } else {
            x = nx;
            z = nz;
            yaw = newYaw;
            if (v > 0.005) bump = null;
        }
        if (crashCooldown > 0) crashCooldown--;
        // ground and gravity
        if (ground >= y - 0.02) {
            y += Math.min(ground - y, 0.6);
            vy = 0;
        } else {
            vy -= 0.08;
            y = Math.max(ground, y + vy);
            if (y == ground) vy = 0;
        }

        // people in the way
        if (v > 0.12) hitPeople(plugin, c, w, f);

        // sound
        if (engineOn && now >= nextEngineSound && !L.electric()) engineSound(plugin, in.throttle > 0.1, now);
        if (engineOn && L.electric() && in.throttle > 0.1 && now >= nextEngineSound) { // a quiet electric whine
            sound(plugin, "car.engine.i3.off0", npc ? 0.08f : 0.18f, (float) Math.min(2, 1.4 + v));
            nextEngineSound = now + 8;
        }
        if (engineOn && usesFuel(plugin) && v > 0.01) // a full tank lasts about fuel.range blocks
            fuel = Math.max(0, fuel - v * 100 / plugin.getConfig().getDouble("fuel.range." + (L.electric() ? "electric" : L.twoWheeler() ? "bike" : "car"), L.electric() ? 9000 : 12000)
                    * (in.throttle > 0.5 ? 1.3 : 1));
        if (in.horn && !hornWasDown && hornCooldown <= 0) {
            sound(plugin, "car.horn", 1f, 1f);
            hornCooldown = 8;
        }
        hornWasDown = in.horn;
        if (hornCooldown > 0) hornCooldown--;
        if (skidCooldown > 0) skidCooldown--;
        if (((in.handbrake && v > 0.25) || (in.brake > 0.5 && v > 0.6)) && skidCooldown <= 0) {
            sound(plugin, "car.skid", 0.8f, 0.9f + (float) Math.random() * 0.2f);
            skidCooldown = 16;
        }
        if (flats > 0 && v > 0.15 && now % 2 == 0)
            for (int i = 0; i < flat.length; i++) if (flat[i]) {
                double[] wc = L.wheels.get(i), p = at(c, wc[0], 0.3, wc[2]);
                w.spawnParticle(Particle.ELECTRIC_SPARK, p[0], p[1], p[2], 2, 0.15, 0.02, 0.15, 0.05);
            }
        if (in.handbrake && v > 0.25 && now % 2 == 0) {
            double[] r = at(c, 8, 0.5, -10);
            w.spawnParticle(Particle.CLOUD, r[0], r[1], r[2], 2, 0.5, 0.05, 0.5, 0.01);
        }
        if (engineOn && in.throttle > 0.6 && now % 6 == 0 && !L.electric()) {
            double[] e = at(c, L.exhaust[0], L.exhaust[1], L.exhaust[2]);
            w.spawnParticle(Particle.SMOKE, e[0], e[1], e[2], 1, 0.02, 0.02, 0.02, 0.005);
        }

        wheelSpin += Math.max(-0.9, Math.min(0.9, speed / (L.wheelRadius / 16 * L.scale)));
        wheelSpin %= Math.PI * 2;
        stillTicks = v < 0.005 ? stillTicks + 1 : 0;
        return true;
    }

    /** The highest ground under the four wheels. */
    private double groundUnder(Catalog c, World w, double cx, double cz, float cyaw) {
        double best = -1e9;
        double a = Math.toRadians(cyaw), cos = Math.cos(a), sin = Math.sin(a);
        Catalog.Layout L = lay(c);
        for (double[] wh : L.wheels) {
            double lx = L.x(wh[0]) * 0.85, lz = L.x(wh[2]);
            best = Math.max(best, groundAt(w, cx + lx * cos - lz * sin, cz + lx * sin + lz * cos, y));
        }
        return best;
    }

    static double groundAt(World w, double px, double pz, double fromY) {
        int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
        for (int by = (int) Math.floor(fromY + 1.05); by >= (int) Math.floor(fromY) - 6; by--) {
            Block b = w.getBlockAt(bx, by, bz);
            if (b.isPassable()) continue;
            BoundingBox bb = b.getBoundingBox();
            if (bb.getHeight() <= 0) continue;
            return bb.getMaxY();
        }
        return fromY - 6;
    }

    /** Anything solid where the body would be (above step height). */
    private boolean bodyHits(Catalog c, World w, double cx, double cz, float cyaw) {
        double a = Math.toRadians(cyaw), cos = Math.cos(a), sin = Math.sin(a);
        double hl = halfLength(c) - 0.1, hw = halfWidth(c) - 0.1;
        double[][] pts = {{hw, hl}, {0, hl}, {-hw, hl}, {hw, -hl}, {0, -hl}, {-hw, -hl}, {hw, 0}, {-hw, 0}, {hw, hl / 2}, {-hw, hl / 2}, {hw, -hl / 2}, {-hw, -hl / 2}};
        for (double[] p : pts) {
            double px = cx + p[0] * cos - p[1] * sin, pz = cz + p[0] * sin + p[1] * cos;
            for (double h : new double[]{0.75, 1.4}) {
                Block b = w.getBlockAt((int) Math.floor(px), (int) Math.floor(y + h), (int) Math.floor(pz));
                if (!b.isPassable() && b.getBoundingBox().getMaxY() > y + 0.6 && b.getBoundingBox().getMinY() < y + 1.7) return true;
            }
        }
        return false;
    }

    private void hitPeople(CityPlugin plugin, Catalog c, World w, double[] f) {
        double hl = halfLength(c) + 0.3, hw = halfWidth(c) + 0.3;
        double[] l = left();
        org.bukkit.entity.Player driver = rider(0) instanceof org.bukkit.entity.Player dp ? dp : null;
        for (Entity e : w.getNearbyEntities(new Location(w, x, y + 0.8, z), hl + 1, 1.5, hl + 1)) {
            if (driver != null && e instanceof org.bukkit.entity.Mannequin m && e.getVehicle() == null && Police.onFoot(plugin, m)) {
                double dx = e.getX() - x, dz = e.getZ() - z;
                double along = dx * f[0] + dz * f[1], side = dx * l[0] + dz * l[1];
                if (Math.abs(along) <= hl && Math.abs(side) <= hw && along * speed >= 0) {
                    plugin.police.knocked(driver, this, m);
                    speed *= 0.85;
                }
                continue;
            }
            if (!(e instanceof LivingEntity le) || e instanceof org.bukkit.entity.ArmorStand || e instanceof org.bukkit.entity.Mannequin) continue;
            if (e.getVehicle() != null && plugin.cars.carOf(e.getVehicle()) != null) continue;
            if (e instanceof org.bukkit.entity.Player p && (p.getGameMode() == org.bukkit.GameMode.SPECTATOR || p.getGameMode() == org.bukkit.GameMode.CREATIVE)) continue;
            double dx = e.getX() - x, dz = e.getZ() - z;
            double along = dx * f[0] + dz * f[1], side = dx * l[0] + dz * l[1];
            if (Math.abs(along) > hl || Math.abs(side) > hw || along * speed < 0) continue;
            if (le.getNoDamageTicks() > 0) continue;
            double v = Math.abs(speed);
            org.bukkit.util.Vector push = new org.bukkit.util.Vector(f[0] * speed * 1.6 + l[0] * Math.signum(side) * 0.35, 0.35 + v * 0.3,
                    f[1] * speed * 1.6 + l[1] * Math.signum(side) * 0.35);
            le.setVelocity(push);
            if (plugin.getConfig().getBoolean("cars.hit-damage", true) && v > 0.35) {
                // (1.21) a bumper takes the legs; a fast car throws them onto the bonnet (torso)
                if (e instanceof org.bukkit.entity.Player hit)
                    plugin.police.injure(hit, Math.min(10, v * 8), null, v > 0.7 ? "torso" : side > 0 ? "right_leg" : "left_leg", "car");
                else le.damage(Math.min(10, v * 8));
            }
            le.setNoDamageTicks(20);
            if (driver != null && e instanceof org.bukkit.entity.Player victim && v > 0.2) plugin.police.ranOver(driver, victim);
            speed *= 0.85;
            sound(plugin, "car.crash", 0.4f, 1.4f);
        }
    }

    /** Plays the engine piece nearest the rpm, pitched the rest of the way; the next piece overlaps its fade. */
    private void engineSound(CityPlugin plugin, boolean onThrottle, int now) {
        Catalog.Engine e = plugin.catalog.engine(engine);
        double r = Math.max(e.idle * 0.9, rpm);
        int best = 0;
        double bestD = 1e9;
        for (int i = 0; i < e.bands.length; i++) {
            double d = Math.abs(Math.log(r / e.bands[i]));
            if (d < bestD) {
                bestD = d;
                best = i;
            }
        }
        float pitch = (float) Math.max(0.5, Math.min(2.0, r / e.bands[best]));
        // NPC cars hum in the background so a street full of them doesn't drown out the car you're in
        sound(plugin, "car.engine." + e.id + "." + (onThrottle ? "on" : "off") + best, npc ? 0.3f : (onThrottle ? 0.9f : 0.65f), pitch);
        nextEngineSound = now + Math.max(2, (int) Math.round((e.pieces[best] / pitch - Cars.FADE) * 20));
    }

    void sound(CityPlugin plugin, String name, float volume, float pitch) {
        if (spawned()) body.getWorld().playSound(body, "realmcity:" + name, SoundCategory.NEUTRAL, volume, pitch);
    }

    void startEngine(CityPlugin plugin) {
        if (engineOn || startTicks > 0) return;
        if (wrecked()) {
            sound(plugin, "car.start", 0.4f, 0.6f);
            return;
        }
        if (usesFuel(plugin) && fuel <= 0) {
            sound(plugin, "car.start", 0.5f, 0.7f);
            return;
        }
        Catalog.Layout L = lay(plugin.catalog);
        if (L.electric()) {
            sound(plugin, "car.lock", 0.6f, 1.6f); // a beep, no engine
            startTicks = 4;
            return;
        }
        sound(plugin, "car.start", 1f, 1f);
        startTicks = L.twoWheeler() ? 10 : 24;
    }

    /** After the move: entities follow, wheels and steering wheel update. */
    void afterTick(CityPlugin plugin, int now) {
        place(plugin);
        partTransforms(plugin.catalog, now);
    }

    static String newId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
