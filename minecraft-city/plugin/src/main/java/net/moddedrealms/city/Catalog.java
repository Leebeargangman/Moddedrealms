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
    // car layout
    double carScale, wheelRadius, carLength, carWidth, carHeight, steeringTilt;
    final List<double[]> wheels = new ArrayList<>(), seats = new ArrayList<>();
    final List<Door> doors = new ArrayList<>();
    double[] steering, exhaust;
    double kitShift = 2; // a police car's extras (push bar, light bar) sit this many car units forward of the body
    final List<String> colours = new ArrayList<>();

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
            carScale = car.get("scale").getAsDouble();
            wheelRadius = car.get("wheel_radius").getAsDouble();
            carLength = car.get("length").getAsDouble();
            carWidth = car.get("width").getAsDouble();
            carHeight = car.get("height").getAsDouble();
            for (JsonElement e : car.getAsJsonArray("wheels")) wheels.add(nums(e.getAsJsonArray()));
            for (JsonElement e : car.getAsJsonArray("seats")) seats.add(nums(e.getAsJsonArray()));
            for (JsonElement e : car.getAsJsonArray("doors")) doors.add(new Door(e.getAsJsonObject()));
            JsonObject st = car.getAsJsonObject("steering");
            steering = nums(st.getAsJsonArray("centre"));
            steeringTilt = st.get("tilt").getAsDouble();
            exhaust = nums(car.getAsJsonArray("exhaust"));
            if (car.has("kit_shift")) kitShift = car.get("kit_shift").getAsDouble();
            for (JsonElement e : car.getAsJsonArray("colours")) colours.add(e.getAsString());
            for (Map.Entry<String, JsonElement> e : car.getAsJsonObject("engines").entrySet())
                engines.put(e.getKey(), new Engine(e.getKey(), e.getValue().getAsJsonObject()));
            defaultEngine = car.get("default_engine").getAsString();
        } catch (Exception e) {
            throw new IllegalStateException("furniture.json is missing or broken", e);
        }
    }

    /** Car-model units to blocks (relative to the car's bottom centre, model (8, 0, 8)). */
    double carX(double units) {
        return (units - 8) / 16 * carScale;
    }

    double carY(double units) {
        return units / 16 * carScale;
    }

    static double[] nums(JsonArray a) {
        double[] d = new double[a.size()];
        for (int i = 0; i < d.length; i++) d[i] = a.get(i).getAsDouble();
        return d;
    }
}
