package net.moddedrealms.city;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the resource pack holds, read from furniture.json (written by minecraft-city/models/catalog.py): every
 * furniture model with its display scale, size and seats, the editor's menu groups, and the car layout (where the
 * doors, seats, wheels and steering wheel sit, in car-model units: 1/16 block at scale 1).
 */
final class Catalog {

    static final class Model {
        final String name, about;
        final double scale, base;
        final double[] bounds; // blocks from the bottom centre: minx, miny, minz, maxx, maxy, maxz
        final List<double[]> seats = new ArrayList<>(); // x, z in blocks from the bottom centre
        final double seatHeight;

        Model(String name, JsonObject o) {
            this.name = name;
            about = o.has("about") ? o.get("about").getAsString() : name;
            scale = o.get("scale").getAsDouble();
            base = o.has("base") ? o.get("base").getAsDouble() : 0;
            bounds = nums(o.getAsJsonArray("bounds"));
            if (o.has("seats")) for (JsonElement e : o.getAsJsonArray("seats")) seats.add(nums(e.getAsJsonArray()));
            seatHeight = o.has("seat_height") ? o.get("seat_height").getAsDouble() : 0;
        }

        String label() {
            String s = name.replace('_', ' ');
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
        }
    }

    static final class Door {
        final String model;
        final double hingeX, hingeZ, length;
        final int side, seat;

        Door(JsonObject o) {
            model = o.get("model").getAsString();
            double[] h = nums(o.getAsJsonArray("hinge"));
            hingeX = h[0];
            hingeZ = h[1];
            side = o.get("side").getAsInt();
            seat = o.get("seat").getAsInt();
            length = o.get("length").getAsDouble();
        }
    }

    /** An engine type: its sound (bands and piece lengths, sounds.py) and how it drives. */
    static final class Engine {
        final String id, name;
        final double idle, redline, pull, top;
        final double[] bands, pieces;

        Engine(String id, JsonObject o) {
            this.id = id;
            name = o.get("name").getAsString();
            idle = o.get("idle").getAsDouble();
            redline = o.get("redline").getAsDouble();
            pull = o.get("pull").getAsDouble();
            top = o.get("top").getAsDouble();
            bands = nums(o.getAsJsonArray("bands"));
            pieces = nums(o.getAsJsonArray("pieces"));
        }
    }

    final Map<String, Engine> engines = new LinkedHashMap<>();
    String defaultEngine;

    Engine engine(String id) {
        Engine e = id == null ? null : engines.get(id);
        return e != null ? e : engines.get(defaultEngine);
    }

    final Map<String, Model> models = new LinkedHashMap<>();
    final Map<String, List<String>> groups = new LinkedHashMap<>();

    /**
     * A vehicle's layout (furniture.json "car" for the original saloon, "vehicles" for the 1.16 fleet): where the doors,
     * seats, wheels and steering wheel sit, in its own model units (1/16 block at scale 1, (8, 0, 8) = bottom centre).
     */
    static final class Layout {
        final String id, name, kind, body, engine, wheelModel, steeringModel;
        final String damaged; // the wrecked body (pattern veh_x_<colour>_wrecked, 1.17)
        final double scale, wheelRadius, length, width, height, steeringTilt;
        final List<double[]> wheels = new ArrayList<>(), seats = new ArrayList<>();
        final List<Door> doors = new ArrayList<>();
        final double[] steering, exhaust; // steering null: handlebars (no steering wheel)
        final double kitShift; // a police car's extras (push bar, light bar) sit this many units forward of the body
        final List<String> colours = new ArrayList<>();
        final double wheelbase, frontZ; // wheels with z above frontZ steer

        Layout(String id, JsonObject o, String body, String engine) {
            this.id = id;
            name = o.has("name") ? o.get("name").getAsString() : "Saloon";
            kind = o.has("kind") ? o.get("kind").getAsString() : "car";
            this.body = o.has("body") && body == null ? o.get("body").getAsString() : body;
            this.engine = o.has("engine") && engine == null ? o.get("engine").getAsString() : engine;
            // the original saloon's wreck is drawn as the 1.16 saloon's (models/README.md, vehicle damage)
            damaged = o.has("damaged") && !o.get("damaged").isJsonNull() ? o.get("damaged").getAsString()
                    : "saloon".equals(id) ? "veh_saloon_<colour>_wrecked" : null;
            scale = o.get("scale").getAsDouble();
            wheelRadius = o.get("wheel_radius").getAsDouble();
            length = o.get("length").getAsDouble();
            width = o.get("width").getAsDouble();
            height = o.get("height").getAsDouble();
            wheelModel = o.has("wheel_model") ? o.get("wheel_model").getAsString() : "car_wheel";
            for (JsonElement e : o.getAsJsonArray("wheels")) wheels.add(nums(e.getAsJsonArray()));
            for (JsonElement e : o.getAsJsonArray("seats")) seats.add(nums(e.getAsJsonArray()));
            for (JsonElement e : o.getAsJsonArray("doors")) doors.add(new Door(e.getAsJsonObject()));
            if (o.has("steering") && o.get("steering").isJsonObject()) {
                JsonObject st = o.getAsJsonObject("steering");
                steering = nums(st.getAsJsonArray("centre"));
                steeringTilt = st.get("tilt").getAsDouble();
                steeringModel = st.has("model") ? st.get("model").getAsString() : "car_steering";
            } else {
                steering = null;
                steeringTilt = 0;
                steeringModel = null;
            }
            exhaust = nums(o.getAsJsonArray("exhaust"));
            kitShift = o.has("kit_shift") ? o.get("kit_shift").getAsDouble() : 2;
            for (JsonElement e : o.getAsJsonArray("colours")) colours.add(e.getAsString());
            double lo = 1e9, hi = -1e9;
            for (double[] w : wheels) {
                lo = Math.min(lo, w[2]);
                hi = Math.max(hi, w[2]);
            }
            wheelbase = Math.max(0.5, (hi - lo) / 16 * scale);
            frontZ = (lo + hi) / 2;
        }

        /** Model units to blocks (relative to the bottom centre, model (8, 0, 8)). */
        double x(double units) {
            return (units - 8) / 16 * scale;
        }

        double y(double units) {
            return units / 16 * scale;
        }

        boolean electric() {
            return "electric".equals(engine);
        }

        boolean twoWheeler() {
            return "bike".equals(kind) || "scooter".equals(kind);
        }

        /** The body model for a colour (pattern veh_x_<colour>). */
        String body(String colour) {
            return body.replace("<colour>", colour);
        }

        /** The wrecked body for a colour (the plain body if there is none). */
        String wreck(String colour) {
            return damaged == null ? body(colour) : damaged.replace("<colour>", colour);
        }
    }

    /** The original saloon (furniture.json "car"): every car made before 1.16, police and job cars. */
    Layout car;
    final Map<String, Layout> vehicles = new LinkedHashMap<>();
    final List<String> colours = new ArrayList<>(); // the saloon's

    Catalog(CityPlugin plugin) {
        try (var in = plugin.getResource("furniture.json")) {
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : root.getAsJsonObject("furniture").entrySet())
                models.put(e.getKey(), new Model(e.getKey(), e.getValue().getAsJsonObject()));
            for (JsonElement g : root.getAsJsonArray("groups")) {
                List<String> names = new ArrayList<>();
                for (JsonElement n : g.getAsJsonObject().getAsJsonArray("models")) names.add(n.getAsString());
                groups.put(g.getAsJsonObject().get("title").getAsString(), names);
            }
            JsonObject car = root.getAsJsonObject("car");
            this.car = new Layout("saloon", car, "car_saloon_<colour>", null);
            colours.addAll(this.car.colours);
            for (Map.Entry<String, JsonElement> e : car.getAsJsonObject("engines").entrySet())
                engines.put(e.getKey(), new Engine(e.getKey(), e.getValue().getAsJsonObject()));
            defaultEngine = car.get("default_engine").getAsString();
            if (root.has("vehicles")) for (var e : root.getAsJsonObject("vehicles").entrySet())
                if (!e.getKey().equals("saloon")) // the saloon is the original "car" layout
                    vehicles.put(e.getKey(), new Layout(e.getKey(), e.getValue().getAsJsonObject(), null, null));
        } catch (Exception e) {
            throw new IllegalStateException("furniture.json is missing or broken", e);
        }
    }

    /** A vehicle's layout by id (null or unknown: the saloon). */
    Layout layout(String id) {
        Layout l = id == null ? null : vehicles.get(id);
        return l != null ? l : car;
    }

    static double[] nums(JsonArray a) {
        double[] d = new double[a.size()];
        for (int i = 0; i < d.length; i++) d[i] = a.get(i).getAsDouble();
        return d;
    }
}
