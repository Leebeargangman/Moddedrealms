package net.moddedrealms.city;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;

/** /design, /car, /roads and /traffic. */
final class CityCommand implements TabExecutor {

    private final CityPlugin plugin;

    CityCommand(CityPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase();
        try {
            switch (cmd.getName()) {
                case "design" -> design(s, sub, a);
                case "car" -> car(s, sub, a);
                case "roads" -> roads(s, sub, a);
                case "traffic" -> traffic(s, sub, a);
                case "city" -> city(s, sub, a);
                default -> {}
            }
        } catch (NumberFormatException e) {
            plugin.deny(s, "That needs a number");
        }
        return true;
    }

    private String engineList() {
        StringBuilder b = new StringBuilder("Engines: ");
        for (Catalog.Engine e : plugin.catalog.engines.values()) b.append(e.id).append(" (").append(e.name).append(")  ");
        return b.toString().trim();
    }

    private Player player(CommandSender s) {
        if (s instanceof Player p) return p;
        plugin.deny(s, "Players only");
        return null;
    }

    private boolean admin(CommandSender s) {
        if (s.hasPermission("realmcity.admin")) return true;
        plugin.deny(s, "Admins only");
        return false;
    }

    /** The design named in a[1], else the one of the building you stand in. */
    private Designs.Design designOf(CommandSender s, Player p, String[] a) {
        Designs.Design d = a.length > 1 ? plugin.designs.designs.get(a[1].toLowerCase()) : null;
        if (d == null && p != null) {
            Designs.Building b = plugin.designs.at(p.getLocation());
            if (b != null) d = plugin.designs.designs.get(b.design);
        }
        if (d == null) plugin.deny(s, "Stand inside a building, or name a design: /design survey <id>");
        return d;
    }

    private static String rest(String[] a, int from) {
        return a.length > from ? String.join(" ", Arrays.copyOfRange(a, from, a.length)) : "";
    }

    // ---------------------------------------------------------------------------------------------- /design

    private void design(CommandSender s, String sub, String[] a) {
        if (!admin(s)) return;
        Player p = s instanceof Player pl ? pl : null;
        Designs ds = plugin.designs;
        switch (sub) {
            case "edit" -> { if ((p = player(s)) != null) plugin.editor.start(p); }
            case "save" -> { if ((p = player(s)) != null) plugin.editor.save(p, rest(a, 1)); }
            case "cancel" -> { if ((p = player(s)) != null) plugin.editor.cancel(p); }
            case "furniture" -> {
                if ((p = player(s)) == null) return;
                if (a.length > 1) {
                    if (!plugin.catalog.models.containsKey(a[1])) { plugin.deny(s, "No furniture called " + a[1]); return; }
                    p.getInventory().addItem(plugin.editor.placer(a[1]));
                } else plugin.editor.openMenu(p);
            }
            case "check" -> {
                if ((p = player(s)) == null) return;
                Designs.Building b = ds.at(p.getLocation());
                if (b == null) { plugin.deny(s, "Stand inside a building"); return; }
                int[] d = ds.differences(b);
                plugin.tell(s, "Building #" + b.id + " against " + b.design + " version " + b.version + ": " + d[0] + " block(s) differ, "
                        + b.edits.size() + " owner edit(s) kept, furniture " + d[1] + " of " + d[2] + ".");
                for (String x : ds.examples) plugin.tell(s, "  " + x);
            }
            case "tool" -> { if ((p = player(s)) != null) p.getInventory().addItem(plugin.editor.furnitureTool()); }
            case "remover" -> { if ((p = player(s)) != null) { p.getInventory().addItem(plugin.editor.removerTool()); plugin.tell(s, "Right-click furniture with the shears to remove it."); } }
            case "removefurniture" -> {
                if ((p = player(s)) == null) return;
                if (a.length < 2) {
                    ItemDisplay d = plugin.editor.lookedAt(p);
                    if (d == null) { plugin.deny(s, "Look at a piece of furniture, or /design removefurniture <radius up to 32>"); return; }
                    plugin.furniture.remove(d);
                    plugin.tell(s, "Removed 1 piece of furniture.");
                } else {
                    double r;
                    try { r = Math.min(32, Math.max(1, Double.parseDouble(a[1]))); } catch (NumberFormatException x) { plugin.deny(s, "Radius must be a number"); return; }
                    plugin.tell(s, "Removed " + plugin.editor.removeNear(p, r) + " piece(s) of furniture within " + (int) r + " blocks.");
                }
            }
            case "wand" -> { if ((p = player(s)) != null) p.getInventory().addItem(plugin.editor.wand()); }
            case "nudge" -> {
                if ((p = player(s)) == null) return;
                if (a.length < 4) { plugin.deny(s, "/design nudge <x> <y> <z>  (blocks, e.g. 0.25 0 -0.5)"); return; }
                plugin.editor.nudge(p, Double.parseDouble(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]));
            }
            case "pos1", "pos2" -> {
                if ((p = player(s)) == null) return;
                Location l = a.length >= 4 ? new Location(p.getWorld(), Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]))
                        : p.getLocation().getBlock().getLocation();
                plugin.editor.selection(p)[sub.equals("pos1") ? 0 : 1] = l;
                plugin.tell(s, (sub.equals("pos1") ? "First" : "Second") + " corner: " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ());
            }
            case "create" -> {
                if ((p = player(s)) == null) return;
                if (a.length < 3) { plugin.deny(s, "/design create <id> <name>  (id: lower case letters, digits, _)"); return; }
                String id = a[1].toLowerCase();
                if (!Designs.validId(id)) { plugin.deny(s, "Use lower case letters, digits and _ for the id"); return; }
                if (ds.designs.containsKey(id)) { plugin.deny(s, "There is already a design called " + id); return; }
                Location[] sel = plugin.editor.selection(p);
                if (sel[0] == null || sel[1] == null || sel[0].getWorld() != sel[1].getWorld()) {
                    plugin.deny(s, "Pick two corners first: /design wand (or /design pos1 and pos2)");
                    return;
                }
                long size = (long) (Math.abs(sel[0].getBlockX() - sel[1].getBlockX()) + 1) * (Math.abs(sel[0].getBlockY() - sel[1].getBlockY()) + 1)
                        * (Math.abs(sel[0].getBlockZ() - sel[1].getBlockZ()) + 1);
                if (size > 200_000) { plugin.deny(s, "That box is too big for one design (" + size + " blocks, 200,000 at most)"); return; }
                Designs.Building b = ds.create(id, rest(a, 2), sel[0].getWorld(), sel[0].getBlockX(), sel[0].getBlockY(), sel[0].getBlockZ(),
                        sel[1].getBlockX(), sel[1].getBlockY(), sel[1].getBlockZ(), p.getName(), null);
                plugin.tell(s, "Made design " + id + " (" + b.w + " x " + b.h + " x " + b.d + ", " + ds.current(ds.designs.get(id)).furniture.size()
                        + " furniture). This box is its first building, #" + b.id + ".");
                for (String line : plugin.survey.report(ds.designs.get(id))) plugin.tell(s, line);
            }
            case "place" -> {
                if ((p = player(s)) == null) return;
                Designs.Design d = a.length > 1 ? ds.designs.get(a[1].toLowerCase()) : null;
                if (d == null) { plugin.deny(s, "/design place <id> [turns 0-3]"); return; }
                Designs.Version v = ds.current(d);
                int rot = a.length > 2 ? Integer.parseInt(a[2]) : Math.floorMod(Math.round(p.getLocation().getYaw() / 90f), 4);
                int sx = rot % 2 == 0 ? v.w : v.d, sz = rot % 2 == 0 ? v.d : v.w;
                Location l = p.getLocation();
                double yaw = Math.toRadians(l.getYaw());
                int cx = (int) Math.floor(l.getX() - Math.sin(yaw) * (2 + Math.max(sx, sz) / 2.0));
                int cz = (int) Math.floor(l.getZ() + Math.cos(yaw) * (2 + Math.max(sx, sz) / 2.0));
                Designs.Building b = ds.place(d, p.getWorld(), cx - sx / 2, l.getBlockY(), cz - sz / 2, rot, null);
                plugin.tell(s, "Placed building #" + b.id + " of " + d.id + " (turned " + rot * 90 + "°) at " + b.x + " " + b.y + " " + b.z + ".");
            }
            case "list" -> {
                if (ds.designs.isEmpty()) { plugin.tell(s, "No designs yet. /design wand, pick two corners, /design create <id> <name>"); return; }
                for (Designs.Design d : ds.designs.values())
                    plugin.tell(s, d.id + " - " + d.name + ": version " + d.current + ", " + ds.ofDesign(d.id).size() + " building(s)" + (d.landmark ? ", landmark" : ""));
            }
            case "info" -> {
                if ((p = player(s)) == null) return;
                Designs.Building b = ds.at(p.getLocation());
                if (b == null) { plugin.deny(s, "You aren't inside a building"); return; }
                Designs.Design d = ds.designs.get(b.design);
                OfflinePlayer owner = b.owner == null ? null : plugin.getServer().getOfflinePlayer(java.util.UUID.fromString(b.owner));
                plugin.tell(s, "Building #" + b.id + ": " + d.name + " (" + d.id + ") version " + b.version + " of " + d.current
                        + ", turned " + b.rot * 90 + "°, owner " + (owner == null ? "an NPC" : owner.getName())
                        + (b.landmark ? ", landmark" : "") + ", " + b.edits.size() + " block(s) changed by the owner");
            }
            case "history" -> {
                Designs.Design d = a.length > 1 ? ds.designs.get(a[1].toLowerCase()) : null;
                if (d == null && p != null) {
                    Designs.Building b = ds.at(p.getLocation());
                    if (b != null) d = ds.designs.get(b.design);
                }
                if (d == null) { plugin.deny(s, "/design history <id>"); return; }
                SimpleDateFormat f = new SimpleDateFormat("d MMM HH:mm");
                plugin.tell(s, d.name + " (" + d.id + "):");
                for (Designs.Entry e : d.history)
                    plugin.tell(s, (e.number == d.current ? "* " : "  ") + "v" + e.number + "  " + f.format(new Date(e.time)) + "  " + e.author + ": " + e.note);
            }
            case "rollback" -> {
                Designs.Design d = a.length > 2 ? ds.designs.get(a[1].toLowerCase()) : null;
                if (d == null) { plugin.deny(s, "/design rollback <id> <version>"); return; }
                Designs.Version v = ds.rollback(d, Integer.parseInt(a[2]), s.getName());
                if (v == null) { plugin.deny(s, "There is no version " + a[2]); return; }
                plugin.tell(s, d.id + " is back to version " + a[2] + " (saved as version " + v.number + "); rebuilding its buildings.");
            }
            case "apply" -> {
                Designs.Design d = a.length > 1 ? ds.designs.get(a[1].toLowerCase()) : null;
                if (d == null) { plugin.deny(s, "/design apply <id>"); return; }
                int n = 0;
                for (Designs.Building b : ds.ofDesign(d.id)) {
                    b.version = -1;
                    ds.update(b);
                    n++;
                }
                plugin.tell(s, "Rebuilding " + n + " building(s) of " + d.id + " to version " + d.current + ".");
            }
            case "remove", "demolish" -> {
                if ((p = player(s)) == null) return;
                Designs.Building b = ds.at(p.getLocation());
                if (b == null) { plugin.deny(s, "Stand inside the building"); return; }
                if (b.landmark && sub.equals("demolish")) { plugin.deny(s, "Landmarks are never demolished. /design landmark to change that first"); return; }
                if (plugin.editor.editing(b) != null) { plugin.deny(s, "Someone is editing it"); return; }
                plugin.interiors.unlink(b);
                ds.remove(b, sub.equals("demolish"));
                plugin.tell(s, sub.equals("demolish") ? "Building #" + b.id + " demolished." : "Building #" + b.id + " is no longer linked to its design (the blocks stay).");
            }
            case "owner" -> {
                if ((p = player(s)) == null) return;
                Designs.Building b = ds.at(p.getLocation());
                if (b == null || a.length < 2) { plugin.deny(s, "Stand inside a building: /design owner <player|npc>"); return; }
                if (a[1].equalsIgnoreCase("npc")) b.owner = null;
                else {
                    OfflinePlayer o = plugin.getServer().getOfflinePlayer(a[1]);
                    b.owner = o.getUniqueId().toString();
                }
                b.edits.clear();
                ds.markDirty();
                plugin.tell(s, "Building #" + b.id + " now belongs to " + (b.owner == null ? "an NPC" : a[1]) + ".");
            }
            case "survey" -> {
                Designs.Design d = designOf(s, p, a);
                if (d == null) return;
                for (String line : plugin.survey.report(d)) plugin.tell(s, line);
            }
            case "type" -> {
                Designs.Design d = null;
                String t = null;
                if (a.length >= 3) {
                    d = ds.designs.get(a[1].toLowerCase());
                    t = a[2].toLowerCase();
                } else if (a.length == 2 && p != null) {
                    Designs.Building b = ds.at(p.getLocation());
                    if (b != null) d = ds.designs.get(b.design);
                    t = a[1].toLowerCase();
                }
                if (d == null || t == null) { plugin.deny(s, "/design type <type> inside a building, or /design type <id> <type>  (/design types)"); return; }
                if (!t.equals("none") && !plugin.survey.types.containsKey(t)) { plugin.deny(s, "No type called " + t + ". /design types"); return; }
                d.type = t.equals("none") ? null : t;
                ds.write(d);
                for (String line : plugin.survey.report(d)) plugin.tell(s, line);
            }
            case "types" -> {
                if (a.length > 1 && a[1].equalsIgnoreCase("reload")) {
                    plugin.survey.load();
                    plugin.tell(s, "Read types.yml again: " + plugin.survey.types.size() + " types.");
                    return;
                }
                plugin.tell(s, "Building types (types.yml in the plugin folder; /design types reload after changing it):");
                for (Survey.Type t : plugin.survey.types.values()) {
                    StringBuilder sb = new StringBuilder("  " + t.id + " - " + t.name + ": ");
                    t.needs.forEach((f, c) -> sb.append(c).append(' ').append(f).append(", "));
                    if (!t.rooms.isEmpty()) sb.append("rooms: ").append(String.join(", ", t.rooms));
                    long ready = ds.designs.values().stream().filter(d -> t.id.equals(d.type) && plugin.survey.ready(d)).count();
                    long all = ds.designs.values().stream().filter(d -> t.id.equals(d.type)).count();
                    plugin.tell(s, sb.toString().replaceAll(", $", "") + "  [" + ready + " of " + all + " design(s) ready]");
                }
            }
            case "lot" -> {
                if ((p = player(s)) == null) return;
                String op = a.length > 1 ? a[1].toLowerCase() : "";
                if (op.equals("add")) {
                    Location[] sel = plugin.editor.selection(p);
                    if (sel[0] == null || sel[1] == null || sel[0].getWorld() != sel[1].getWorld()) { plugin.deny(s, "Pick two corners first: /design wand"); return; }
                    String t = a.length > 2 ? a[2].toLowerCase() : null;
                    if (t != null && !plugin.survey.types.containsKey(t)) { plugin.deny(s, "No type called " + t + ". /design types"); return; }
                    int front = Math.floorMod(Math.round(p.getLocation().getYaw() / 90f) + 2, 4);
                    Lots.Lot l = plugin.lots.add(sel[0].getWorld(), sel[0].getBlockX(), Math.min(sel[0].getBlockY(), sel[1].getBlockY()), sel[0].getBlockZ(),
                            sel[1].getBlockX(), sel[1].getBlockZ(), front, t);
                    plugin.tell(s, "Lot " + l.id + ": " + l.sx + " x " + l.sz + " at ground level " + l.y + ", street on the " + Survey.SIDES[front]
                            + " side (the way you face)" + (t != null ? ", for a " + t : ", for any type") + ". /design generate fills it.");
                } else if (op.equals("remove")) {
                    Lots.Lot l = plugin.lots.at(p.getWorld(), p.getLocation().getBlockX(), p.getLocation().getBlockZ());
                    if (l == null) { plugin.deny(s, "Stand on a lot"); return; }
                    plugin.lots.lots.remove(l);
                    plugin.lots.save();
                    plugin.tell(s, "Lot " + l.id + " removed (its building, if any, stays).");
                } else plugin.deny(s, "/design lot add [type]  (two corners with the wand, face the street)  or  /design lot remove");
            }
            case "lots" -> {
                if (plugin.lots.lots.isEmpty()) { plugin.tell(s, "No lots yet. /design wand, two corners, face the street, /design lot add [type]"); return; }
                for (Lots.Lot l : plugin.lots.lots) {
                    Designs.Building b = plugin.lots.empty(l) ? null : ds.buildings.get(l.building);
                    plugin.tell(s, "Lot " + l.id + " at " + l.x + " " + l.y + " " + l.z + ", " + l.sx + " x " + l.sz + ", street " + Survey.SIDES[l.front]
                            + (l.type != null ? ", " + l.type : "") + ": " + (b == null ? "empty" : "#" + b.id + " " + b.design));
                }
            }
            case "generate" -> {
                String t = null;
                int count = Integer.MAX_VALUE;
                for (int i = 1; i < a.length; i++) {
                    if (a[i].matches("\\d+")) count = Integer.parseInt(a[i]);
                    else if (plugin.survey.types.containsKey(a[i].toLowerCase())) t = a[i].toLowerCase();
                    else { plugin.deny(s, "/design generate [type] [how many]"); return; }
                }
                for (String line : plugin.lots.generate(t, count)) plugin.tell(s, line);
            }
            case "landmark" -> {
                if ((p = player(s)) == null) return;
                Designs.Building b = ds.at(p.getLocation());
                if (b == null) { plugin.deny(s, "Stand inside a building"); return; }
                b.landmark = !b.landmark;
                ds.markDirty();
                plugin.tell(s, "Building #" + b.id + (b.landmark ? " is now a landmark: never rebuilt by NPCs, removed or sold." : " is no longer a landmark."));
            }
            default -> {
                plugin.tell(s, "Designs: every NPC-built or generated building is a copy of a design. Fix the design once and every copy follows.");
                plugin.tell(s, "/design edit (inside a building), /design save <what you fixed>, /design cancel, /design furniture, /design tool, /design nudge x y z");
                plugin.tell(s, "/design list, info, check, history <id>, rollback <id> <v>, apply <id>, place <id> [turns], owner <player|npc>, landmark, remove, demolish");
                plugin.tell(s, "New design: /design wand, click two corners, /design create <id> <name>, then /design type <type>");
                plugin.tell(s, "What's inside: /design survey [id], /design types. City: /design lot add [type], /design lots, /design generate [type] [n]");
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- /city

    private void city(CommandSender s, String sub, String[] a) {
        CityPlan c = plugin.city;
        switch (sub) {
            case "interiors" -> {
                if (admin(s)) plugin.interiors.command(s, a);
            }
            case "service", "services" -> {
                if (a.length < 2 || !Services.NAMES.containsKey(a[1].toLowerCase())) {
                    StringBuilder sb = new StringBuilder("Public services (staff mark each with /city service <hospital|police|fire> here|clear):");
                    for (var e : Services.NAMES.entrySet()) {
                        var l = plugin.services.get(e.getKey());
                        sb.append(" ").append(e.getValue()).append(l == null ? " not set;" : " at " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + ";");
                    }
                    plugin.tell(s, sb.toString());
                    return;
                }
                String name = a[1].toLowerCase();
                if (a.length < 3) {
                    var l = plugin.services.get(name);
                    plugin.tell(s, Services.NAMES.get(name) + (l == null ? " isn't set." : " is at " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + "."));
                    return;
                }
                if (!admin(s)) return;
                if (a[2].equalsIgnoreCase("clear")) {
                    plugin.services.set(name, null);
                    plugin.tell(s, Services.NAMES.get(name) + " cleared.");
                    return;
                }
                Player p = player(s);
                if (p == null) return;
                plugin.services.set(name, p.getLocation());
                plugin.tell(s, Services.NAMES.get(name) + " is here now (" + p.getLocation().getBlockX() + " " + p.getLocation().getBlockY() + " "
                        + p.getLocation().getBlockZ() + "). Stand at its front door when you set it." + (name.equals("hospital")
                        ? " Players who die in the city wake up here, and paramedics bring patients to the nearest kerb." : ""));
            }
            case "spawn", "plaza" -> {
                Player p = player(s);
                if (p == null) return;
                if (c.spawn() == null) { plugin.deny(s, "The city hasn't been built yet"); return; }
                if (p.isInsideVehicle()) { // out of the car first (stepping out puts them by the door a tick later)
                    p.leaveVehicle();
                    plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                        if (p.isOnline() && c.spawn() != null) p.teleport(c.spawn());
                    }, 3);
                } else p.teleport(c.spawn());
                plugin.tell(s, "Welcome to City Plaza.");
            }
            case "build" -> {
                if (!admin(s)) return;
                Player p = s instanceof Player pl ? pl : null;
                World w = p != null ? p.getWorld() : (c.world() != null ? c.world() : plugin.getServer().getWorlds().get(0));
                if (a.length < 2 || !a[1].equalsIgnoreCase("confirm")) {
                    plugin.tell(s, "This lays out every street of the plan in " + w.getName() + ": roads, pavements, bridges, lamps, street signs, the spawn plaza, the NPC road network ("
                            + "it replaces this world's road points) and " + (c.plan == null ? 0 : c.plan.lots.size()) + " building lots. Type /city build confirm");
                    return;
                }
                plugin.tell(s, plugin.builder.start(w, s));
            }
            case "rebuild" -> {
                if (!admin(s)) return;
                Player p = s instanceof Player pl ? pl : null;
                World w = p != null ? p.getWorld() : (c.world() != null ? c.world() : plugin.getServer().getWorlds().get(0));
                if (a.length < 2 || !a[1].equalsIgnoreCase("confirm")) {
                    long on = plugin.lots.lots.stream().filter(l -> l.plan && l.world.equals(w.getName()) && !plugin.lots.empty(l)).count();
                    plugin.tell(s, "This replaces the streets of " + w.getName() + " with the plugin's plan: it takes down the " + on
                            + " buildings standing on the old plan's lots (buildings staff placed elsewhere stay), grasses over old streets the new plan doesn't have, "
                            + "and builds " + (c.plan == null ? 0 : c.plan.streets.size()) + " street pieces, " + (c.plan == null ? 0 : c.plan.roundabouts.size())
                            + " roundabouts and " + (c.plan == null ? 0 : c.plan.lots.size()) + " lots. Back the world up first. Type /city rebuild confirm");
                    return;
                }
                plugin.tell(s, plugin.builder.rebuild(w, s));
            }
            case "status" -> {
                if (!admin(s)) return;
                plugin.tell(s, c.built == null ? "Not built yet. /city build" : "Built in " + c.built.world + " at ground level " + c.built.roadY + ", "
                        + c.plan.streets.size() + " street pieces, " + plugin.lots.lots.stream().filter(l -> l.plan).count() + " lots ("
                        + plugin.lots.lots.stream().filter(l -> l.plan && !plugin.lots.empty(l)).count() + " with a building)" + (plugin.builder.running() ? ", building now" : ""));
            }
            default -> {
                Player p = player(s);
                if (p == null) return;
                if (c.built == null) { plugin.tell(s, "The city's streets haven't been built yet."); return; }
                Location l = p.getLocation();
                plugin.tell(s, c.where(l) + "  (" + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + "). /city spawn takes you to City Plaza.");
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- /car

    private void car(CommandSender s, String sub, String[] a) {
        Cars cars = plugin.cars;
        switch (sub) {
            case "list" -> {
                Player p = player(s);
                if (p == null) return;
                List<Car> mine = cars.ownedBy(p);
                if (mine.isEmpty()) { plugin.tell(s, "You don't have a car yet."); return; }
                for (Car c : mine)
                    plugin.tell(s, c.id + ": " + c.colour + " " + c.lay(plugin.catalog).name.toLowerCase() + " (" + (c.lay(plugin.catalog).electric() ? "electric" : plugin.catalog.engine(c.engine).name) + ") " + plugin.fuel.status(c) + " at " + (int) c.x + " " + (int) c.y + " " + (int) c.z + " in " + c.world + (c.locked ? ", locked" : ", unlocked") + ", " + plugin.wrecks.status(c).toLowerCase()
                            + (c.stolenBy != null ? (c.reported ? ", reported stolen" : ", broken into (/car report)") : "")
                            + (plugin.insurance.needs(c) ? ", " + plugin.insurance.status(c).toLowerCase() : ""));
            }
            case "call" -> {
                Player p = player(s);
                if (p == null) return;
                List<Car> mine = cars.ownedBy(p);
                if (mine.isEmpty()) { plugin.deny(s, "You don't have a car"); return; }
                Car c = mine.getFirst();
                // cars don't come to you: the GPS shows the way (staff can still fetch one with /car call here)
                if (!(a.length > 1 && a[1].equalsIgnoreCase("here") && p.hasPermission("realmcity.admin"))) {
                    int dist = (int) Math.hypot(c.x - p.getX(), c.z - p.getZ());
                    if (plugin.jobs.of(p) == null) plugin.city.gps.put(p.getUniqueId(), new CityPlan.Target("Your car", c.x, c.y, c.z));
                    plugin.tell(s, "Your car is " + dist + " blocks away. Follow the GPS arrow at the top to walk to it.");
                    return;
                }
                if (c.occupied()) { plugin.deny(s, "Someone is in your car"); return; }
                Location l = p.getLocation();
                double yaw = Math.toRadians(l.getYaw());
                Location at = new Location(p.getWorld(), l.getX() - Math.sin(yaw) * 4, l.getY(), l.getZ() + Math.cos(yaw) * 4, l.getYaw() + 90, 0);
                cars.moveTo(c, at);
                if (!c.spawned()) c.spawn(plugin);
                plugin.tell(s, "Your car is here.");
            }
            case "lock" -> {
                Player p = player(s);
                if (p == null) return;
                Car c = cars.nearest(p.getLocation(), 10);
                if (c == null || !p.getUniqueId().toString().equals(c.owner)) { plugin.deny(s, "Stand by your car"); return; }
                cars.toggleLock(p, c);
            }
            case "give", "spawn" -> {
                if (!admin(s)) return;
                boolean give = sub.equals("give");
                Player target = give ? (a.length > 1 ? plugin.getServer().getPlayer(a[1]) : null) : player(s);
                if (target == null) { plugin.deny(s, give ? "/car give <online player> [colour] [engine]" : "Players only"); return; }
                int ci = give ? 2 : 1;
                String model = null;
                if (a.length > ci && (plugin.catalog.vehicles.containsKey(a[ci].toLowerCase()) || a[ci].equalsIgnoreCase("saloon")))
                    model = a[ci++].equalsIgnoreCase("saloon") ? null : a[ci - 1].toLowerCase();
                Catalog.Layout lay = plugin.catalog.layout(model);
                String colour = a.length > ci ? a[ci].toLowerCase() : lay.colours.get((int) (Math.random() * lay.colours.size()));
                if (!lay.colours.contains(colour)) { plugin.deny(s, lay.name + " colours: " + String.join(", ", lay.colours)); return; }
                String engine = a.length > ci + 1 ? a[ci + 1].toLowerCase() : model == null ? plugin.catalog.defaultEngine : lay.engine;
                if (!plugin.catalog.engines.containsKey(engine) && !(model != null && lay.electric())) { plugin.deny(s, engineList()); return; }
                if (lay.electric() && model != null) engine = null;
                Location l = target.getLocation();
                double yaw = Math.toRadians(l.getYaw());
                Location at = new Location(target.getWorld(), l.getX() - Math.sin(yaw) * 4, l.getY(), l.getZ() + Math.cos(yaw) * 4, l.getYaw() + 90, 0);
                Car c = cars.add(target.getUniqueId().toString(), model, colour, at, false);
                c.engine = engine;
                cars.moveTo(c, at);
                c.spawn(plugin);
                String what = colour + " " + lay.name.toLowerCase() + (engine == null ? "" : " with the " + plugin.catalog.engine(engine).name);
                plugin.tell(s, "A " + what + " for " + target.getName() + " (" + c.id + ").");
                if (target != s) plugin.tell(target, "You have a new " + what + "! Right-click a door to get in; punch a door to lock or unlock it.");
            }
            case "refuel", "fuel", "charge" -> {
                Player p = player(s);
                if (p != null) plugin.fuel.refuel(p);
            }
            case "repair", "fix" -> {
                Player p = player(s);
                if (p != null) plugin.wrecks.repair(p);
            }
            case "tow" -> {
                Player p = player(s);
                if (p != null) plugin.wrecks.towMine(p);
            }
            case "autopilot", "auto" -> { // the Autopilot car: /car autopilot (the app), /car autopilot <x> <z>, /car autopilot off
                Player p = player(s);
                if (p == null) return;
                Car in = plugin.jobs.riding(p);
                if (a.length > 1 && a[1].equalsIgnoreCase("off")) {
                    if (in != null && in.autopilot) plugin.autopilot.stop(in, "Autopilot off.");
                } else if (a.length > 2 && in != null) {
                    try {
                        plugin.autopilot.go(p, in, (int) Double.parseDouble(a[1]) + " " + (int) Double.parseDouble(a[2]), Double.parseDouble(a[1]), Double.parseDouble(a[2]));
                    } catch (NumberFormatException e) {
                        plugin.deny(s, "/car autopilot <x> <z>");
                    }
                } else plugin.autopilot.open(p);
            }
            case "summon" -> {
                Player p = player(s);
                if (p == null) return;
                Car c = plugin.autopilot.nearestOwn(p);
                if (c == null) plugin.deny(s, "Summon needs the Autopilot car (car dealer).");
                else plugin.autopilot.summon(p, c);
            }
            case "report" -> {
                Player p = player(s);
                if (p != null) plugin.theft.report(p);
            }
            case "insurance", "insure" -> {
                Player p = player(s);
                if (p != null) plugin.insurance.open(p);
            }
            case "damage" -> { // staff, for testing: /car damage <points> hurts the car nearest you (100 wrecks it)
                if (!admin(s)) return;
                Player p = player(s);
                if (p == null) return;
                Car c = cars.nearest(p.getLocation(), 10);
                if (c == null) { plugin.deny(s, "Stand by a car"); return; }
                double pts = a.length > 1 ? Double.parseDouble(a[1]) : 25;
                if (pts < 0) plugin.wrecks.fix(c);
                else plugin.wrecks.hurt(c, pts);
                plugin.tell(s, "Car " + c.id + ": " + plugin.wrecks.status(c) + (plugin.wrecks.takesDamage(c) ? "" : " (this one takes no damage)"));
            }
            case "device" -> { // staff: a hacking device
                if (!admin(s)) return;
                Player p = player(s);
                if (p != null) p.getInventory().addItem(plugin.theft.device(plugin.theft.uses()));
            }
            case "vehicles", "models" -> {
                List<String> out = new ArrayList<>(List.of("saloon"));
                out.addAll(plugin.catalog.vehicles.keySet());
                plugin.tell(s, "Vehicles: " + String.join(", ", out));
            }
            case "park" -> { // an unowned, unlocked car anyone can drive; works from the console
                if (!admin(s)) return;
                String usage = "/car park <colour> <x> <y> <z> <yaw> [engine] [world]";
                if (a.length < 6) { plugin.deny(s, usage); return; }
                String colour = a[1].toLowerCase();
                if (!plugin.catalog.colours.contains(colour)) { plugin.deny(s, "Colours: " + String.join(", ", plugin.catalog.colours)); return; }
                String engine = plugin.catalog.defaultEngine, worldName = null;
                for (int i = 6; i < a.length; i++) {
                    if (plugin.catalog.engines.containsKey(a[i].toLowerCase())) engine = a[i].toLowerCase();
                    else worldName = a[i];
                }
                org.bukkit.World w = worldName != null ? plugin.getServer().getWorld(worldName) : s instanceof Player p ? p.getWorld() : plugin.getServer().getWorlds().getFirst();
                if (w == null) { plugin.deny(s, "No world or engine called " + worldName + ". " + engineList()); return; }
                Location at;
                try {
                    at = new Location(w, Double.parseDouble(a[2]), Double.parseDouble(a[3]), Double.parseDouble(a[4]), Float.parseFloat(a[5]), 0);
                } catch (NumberFormatException e) { plugin.deny(s, usage); return; }
                Car c = cars.add(null, colour, at, false);
                c.engine = engine;
                c.locked = false;
                cars.moveTo(c, at);
                plugin.tell(s, "Parked a " + colour + " saloon with the " + plugin.catalog.engine(engine).name + " (" + c.id + ") at "
                        + (int) at.getX() + " " + (int) c.y + " " + (int) at.getZ() + ".");
            }
            case "remove" -> {
                if (!admin(s)) return;
                Player p = player(s);
                if (p == null) return;
                Car c = cars.nearest(p.getLocation(), 8);
                if (c == null) { plugin.deny(s, "No car near you"); return; }
                if (c.npc) plugin.traffic.remove(c);
                else cars.remove(c);
                plugin.tell(s, "Removed car " + c.id + ".");
            }
            case "colours", "colors" -> plugin.tell(s, "Colours: " + String.join(", ", plugin.catalog.colours));
            case "engines" -> plugin.tell(s, engineList());
            default -> {
                plugin.tell(s, "Right-click a car door to get in, sneak to get out. W/S drive, A/D steer, space handbrake, Ctrl horn. Punch a door to lock or unlock.");
                plugin.tell(s, "/car list, /car call (brings your car), /car lock, /car refuel, /car insurance" + (s.hasPermission("realmcity.admin") ? "; admins: /car give <player> [vehicle] [colour] [engine], /car spawn [vehicle] [colour] [engine], /car park, /car engines, /car vehicles, /car remove" : ""));
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- /roads

    private void roads(CommandSender s, String sub, String[] a) {
        if (!admin(s)) return;
        if (sub.equals("import")) { // works from the console too
            plugin.traffic.clear(); // NPC cars are driving the old network
            String msg = plugin.roads.importFile(a.length > 1 ? a[1] : "roads-scanned.json");
            plugin.getLogger().info(msg);
            plugin.tell(s, msg);
            return;
        }
        Player p = player(s);
        if (p == null) return;
        Roads r = plugin.roads;
        World w = p.getWorld();
        Roads.Graph g = r.graph(w);
        switch (sub) {
            case "tool" -> p.getInventory().addItem(r.tool());
            case "stop" -> { r.stop(p); plugin.tell(s, "Road ended; the next point starts a new one."); }
            case "oneway" -> {
                Roads.Edge e = r.lastEdge(p);
                if (e == null) { plugin.deny(s, "Join two points first"); return; }
                e.oneway = !e.oneway;
                g.out = null;
                r.save();
                plugin.tell(s, "The last link (" + e.a + " to " + e.b + ") is now " + (e.oneway ? "one-way, " + e.a + " to " + e.b : "two-way") + ".");
            }
            case "speed" -> {
                Roads.Edge e = r.lastEdge(p);
                if (e == null || a.length < 2) { plugin.deny(s, "/roads speed <km/h> sets the last link's speed"); return; }
                e.speed = Double.parseDouble(a[1]) / 72.0;
                r.save();
                plugin.tell(s, "Link " + e.a + " to " + e.b + ": " + a[1] + " km/h.");
            }
            case "link", "unlink" -> {
                if (a.length < 3) { plugin.deny(s, "/roads " + sub + " <point> <point>" + (sub.equals("link") ? " [oneway]" : "")); return; }
                int x = Integer.parseInt(a[1]), y = Integer.parseInt(a[2]);
                boolean ok = sub.equals("link") ? r.link(w, x, y, a.length > 3 && a[3].equalsIgnoreCase("oneway")) != null : r.unlink(w, x, y);
                r.save();
                plugin.tell(s, ok ? (sub.equals("link") ? "Joined " : "Unjoined ") + x + " and " + y + "." : "No such points/link.");
            }
            case "add" -> {
                Location l = p.getLocation();
                Roads.Node n = r.add(w, l.getBlockX() + 0.5, l.getY(), l.getBlockZ() + 0.5);
                r.save();
                plugin.tell(s, "Point " + n.id + " added.");
            }
            case "delete" -> {
                if (a.length < 2) { plugin.deny(s, "/roads delete <point>"); return; }
                r.delete(w, Integer.parseInt(a[1]));
                r.save();
                plugin.tell(s, "Deleted point " + a[1] + ".");
            }
            case "list" -> plugin.tell(s, g.nodes.size() + " points, " + g.edges.size() + " links in " + w.getName()
                    + " (" + g.nodes.keySet().stream().filter(id -> g.degree(id) >= 3).count() + " junctions).");
            case "clear" -> {
                if (a.length < 2 || !a[1].equals("confirm")) { plugin.deny(s, "This deletes every road in this world: /roads clear confirm"); return; }
                plugin.traffic.clear();
                r.clear(w);
                plugin.tell(s, "Roads cleared in " + w.getName() + ".");
            }
            default -> {
                plugin.tell(s, "/roads tool, then right-click along the middle of each road (points join as you go). Points where 3+ roads meet are junctions.");
                plugin.tell(s, "/roads stop, oneway (last link), speed <km/h> (last link), link/unlink <a> <b>, add, delete <point>, list, clear confirm");
                plugin.tell(s, "/roads import [file]: load a road scan (default roads-scanned.json in the plugin folder; tools/roadscan.py makes it)");
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- /traffic

    private void traffic(CommandSender s, String sub, String[] a) {
        if (!admin(s)) return;
        switch (sub) {
            case "on", "off" -> {
                plugin.getConfig().set("traffic.enabled", sub.equals("on"));
                plugin.saveConfig();
                if (sub.equals("off")) plugin.traffic.clear();
                plugin.tell(s, "NPC traffic " + sub + ".");
            }
            case "max" -> {
                if (a.length < 2) { plugin.deny(s, "/traffic max <cars per world>"); return; }
                plugin.getConfig().set("traffic.max-cars", Integer.parseInt(a[1]));
                plugin.saveConfig();
                plugin.tell(s, "Up to " + a[1] + " NPC cars per world.");
            }
            case "clear" -> { plugin.traffic.clear(); plugin.tell(s, "NPC cars cleared."); }
            case "emergency" -> {
                Player p = player(s);
                if (p == null) return;
                Roads.Graph g = plugin.roads.graphIfAny(p.getWorld());
                if (g == null) { plugin.deny(s, "No roads here yet: /roads tool"); return; }
                String kind = a.length > 1 ? a[1].toLowerCase() : null;
                if (kind != null && !java.util.List.of(Traffic.SERVICES).contains(kind)) { plugin.deny(s, "/traffic emergency [police|ambulance|fire]"); return; }
                Car c = plugin.traffic.spawnEmergency(p.getWorld(), g, p.getLocation(), kind);
                plugin.tell(s, c == null ? "No room on the roads near you." : "A " + c.service + " car (" + c.id + ") is on its way, siren on.");
            }
            case "people", "pedestrians" -> {
                if (a.length > 1 && (a[1].equalsIgnoreCase("on") || a[1].equalsIgnoreCase("off"))) {
                    plugin.getConfig().set("pedestrians.enabled", a[1].equalsIgnoreCase("on"));
                    plugin.saveConfig();
                }
                plugin.tell(s, "Pedestrians are " + (plugin.getConfig().getBoolean("pedestrians.enabled", true) ? "on" : "off") + ": "
                        + plugin.pedestrians.count() + " walking now. /traffic people on|off");
            }
            case "behind" -> { // staff, for testing overtaking: an NPC car 25 blocks behind you on your lane
                Player p = player(s);
                if (p == null) return;
                Roads.Graph g = plugin.roads.graphIfAny(p.getWorld());
                if (g == null) { plugin.deny(s, "No roads here yet"); return; }
                Car in = plugin.jobs.riding(p);
                Roads.Lane lane = plugin.traffic.laneNear(g, p.getX(), p.getZ(), in != null ? in.yaw : p.getYaw(), 8);
                if (lane == null) { plugin.deny(s, "Stand on a road"); return; }
                double t = Math.max(0, lane.progress(p.getX(), p.getZ()) - 25 / lane.length);
                Car c = plugin.traffic.spawnOn(p.getWorld(), g, lane, t, "silver", plugin.catalog.defaultEngine);
                plugin.tell(s, c == null ? "Couldn't put a car there." : "NPC car " + c.id + " behind you.");
            }
            case "spawn" -> {
                Player p = player(s);
                if (p == null) return;
                Roads.Graph g = plugin.roads.graphIfAny(p.getWorld());
                if (g == null) { plugin.deny(s, "No roads here yet: /roads tool"); return; }
                int n = a.length > 1 ? Integer.parseInt(a[1]) : 1, made = 0;
                for (int i = 0; i < n; i++) if (plugin.traffic.spawnNear(p.getWorld(), g, p.getLocation()) != null) made++;
                plugin.tell(s, made + " NPC car(s) on the road.");
            }
            default -> {
                int n = 0;
                for (Car c : plugin.cars.cars.values()) if (c.npc) n++;
                plugin.tell(s, "NPC traffic is " + (plugin.traffic.enabled() ? "on" : "off") + ": " + n + " car(s) now, up to "
                        + plugin.getConfig().getInt("traffic.max-cars") + " per world; since the start " + plugin.traffic.stuckMoved + " stuck car(s) moved to a quiet road, "
                        + plugin.traffic.stuckRemoved + " taken away. /traffic on|off|max <n>|spawn [n]|clear");
                for (Car c : plugin.cars.cars.values()) {
                    if (!c.npc) continue;
                    Traffic.Driver d = plugin.traffic.drivers.get(c.id);
                    plugin.tell(s, "  " + c.id + " (" + (c.engine == null ? plugin.catalog.defaultEngine : c.engine) + ")" + (c.service != null ? " [" + c.service + "]" : "") + " at " + (int) c.x + " " + (int) c.y + " " + (int) c.z + ", " + Math.round(Math.abs(c.speed) * 72) + " km/h"
                            + (d != null && d.lane != null ? ", heading for point " + d.lane.to.id : "") + (d != null && !d.why.isEmpty() ? ", " + d.why : "")
                            + (d != null && d.holding != null ? ", holds junction " + d.holding + (d.holdPassed ? " (through it)" : "") : "") + (c.bump != null && Math.abs(c.speed) < 0.01 ? ", " + c.bump : ""));
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------- tab

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> opts = new ArrayList<>();
        if (a.length == 1) {
            switch (cmd.getName()) {
                case "design" -> opts.addAll(List.of("edit", "save", "cancel", "furniture", "tool", "remover", "removefurniture", "nudge", "wand", "pos1", "pos2", "create", "place",
                        "list", "info", "check", "history", "rollback", "apply", "owner", "landmark", "remove", "demolish", "survey", "type", "types",
                        "lot", "lots", "generate"));
                case "car" -> {
                    opts.addAll(List.of("list", "call", "lock", "refuel", "repair", "tow", "report", "insurance", "autopilot", "summon"));
                    if (s.hasPermission("realmcity.admin")) opts.addAll(List.of("give", "spawn", "park", "remove", "colours", "engines", "damage", "device"));
                }
                case "roads" -> opts.addAll(List.of("tool", "stop", "oneway", "speed", "link", "unlink", "add", "delete", "list", "clear", "import"));
                case "traffic" -> opts.addAll(List.of("on", "off", "max", "spawn", "behind", "clear", "emergency", "people"));
                case "city" -> {
                    opts.addAll(List.of("where", "spawn", "service"));
                    if (s.hasPermission("realmcity.admin")) opts.addAll(List.of("build", "rebuild", "status", "interiors"));
                }
                default -> {}
            }
        } else if (a.length == 2 && cmd.getName().equals("city") && a[0].equalsIgnoreCase("interiors") && s.hasPermission("realmcity.admin")) {
            opts.addAll(List.of("fill", "clear", "near"));
        } else if (cmd.getName().equals("city") && a[0].toLowerCase().startsWith("service") && (a.length == 2 || a.length == 3)) {
            if (a.length == 2) opts.addAll(Services.NAMES.keySet());
            else if (s.hasPermission("realmcity.admin")) opts.addAll(List.of("here", "clear"));
        } else if (a.length == 2 && cmd.getName().equals("design") && a[0].equalsIgnoreCase("furniture")) {
            opts.addAll(plugin.catalog.models.keySet());
        } else if (cmd.getName().equals("design") && ((a.length == 2 && a[0].equalsIgnoreCase("generate")) || (a.length == 3 && a[0].equalsIgnoreCase("lot"))
                || (a.length == 2 && a[0].equalsIgnoreCase("type")) || (a.length == 3 && a[0].equalsIgnoreCase("type")))) {
            opts.addAll(plugin.survey.types.keySet());
            if (a[0].equalsIgnoreCase("type")) opts.add("none");
            if (a.length == 2 && a[0].equalsIgnoreCase("type")) opts.addAll(plugin.designs.designs.keySet());
        } else if (a.length == 2 && cmd.getName().equals("design") && a[0].equalsIgnoreCase("lot")) {
            opts.addAll(List.of("add", "remove"));
        } else if (a.length == 2 && cmd.getName().equals("design") && List.of("place", "history", "rollback", "apply", "survey").contains(a[0].toLowerCase())) {
            opts.addAll(plugin.designs.designs.keySet());
        } else if (cmd.getName().equals("car") && ((a.length == 2 && a[0].equalsIgnoreCase("spawn")) || (a.length == 3 && a[0].equalsIgnoreCase("give")))) {
            opts.addAll(plugin.catalog.colours);
            opts.add("saloon");
            opts.addAll(plugin.catalog.vehicles.keySet());
        } else if (cmd.getName().equals("car") && ((a.length == 3 && a[0].equalsIgnoreCase("spawn")) || (a.length == 4 && a[0].equalsIgnoreCase("give"))
                || (a.length >= 7 && a[0].equalsIgnoreCase("park")))) {
            opts.addAll(plugin.catalog.engines.keySet());
        } else if (a.length == 2 && cmd.getName().equals("car") && a[0].equalsIgnoreCase("park")) {
            opts.addAll(plugin.catalog.colours);
        } else if (a.length == 2 && cmd.getName().equals("car") && a[0].equalsIgnoreCase("give")) {
            for (Player p : plugin.getServer().getOnlinePlayers()) opts.add(p.getName());
        }
        String last = a[a.length - 1].toLowerCase();
        opts.removeIf(o -> !o.toLowerCase().startsWith(last));
        return opts;
    }
}
