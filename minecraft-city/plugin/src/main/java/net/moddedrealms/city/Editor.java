package net.moddedrealms.city;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * The design editor. An admin stands in any building of a design and types /design edit: the building shows the
 * pure design (an owner's hand edits are put aside), they fix it with normal blocks plus the furniture menu and the
 * furniture tool, and /design save writes the next version and rebuilds every building of that design. /design
 * cancel puts the building back as it was.
 */
final class Editor implements Listener {

    static final class Session {
        final Designs.Building building;
        final BlockData[] before;
        final List<Designs.Piece> furnitureBefore;
        final List<UUID> hitboxes = new ArrayList<>();
        ItemDisplay selected;
        boolean ready;

        Session(Designs.Building building, BlockData[] before, List<Designs.Piece> furnitureBefore) {
            this.building = building;
            this.before = before;
            this.furnitureBefore = furnitureBefore;
        }
    }

    private static final class Menu implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final CityPlugin plugin;
    final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Location[]> selections = new HashMap<>();

    Editor(CityPlugin plugin) {
        this.plugin = plugin;
    }

    Session editing(Designs.Building b) {
        for (Session s : sessions.values()) if (s.building == b) return s;
        return null;
    }

    Session session(Player p) {
        return sessions.get(p.getUniqueId());
    }

    Location[] selection(Player p) {
        return selections.computeIfAbsent(p.getUniqueId(), k -> new Location[2]);
    }

    // ---------------------------------------------------------------------------------------------- tools

    ItemStack wand() {
        return tool(Material.GOLDEN_HOE, "wand", "Design wand", "Left-click a block: first corner", "Right-click a block: second corner",
                "Then /design create <id> <name>");
    }

    ItemStack furnitureTool() {
        return tool(Material.STICK, "furniture", "Furniture tool", "Right-click furniture: turn it 45°", "Sneak + right-click: turn it back",
                "Left-click furniture: pick it up", "/design nudge x y z moves the last one you touched");
    }

    ItemStack removerTool() {
        return tool(Material.SHEARS, "remover", "Furniture remover", "Right-click: remove the furniture you look at",
                "Works on any building, anywhere", "/design removefurniture <radius> clears an area");
    }

    /** The furniture piece the player is looking at, within 8 blocks, or null. */
    ItemDisplay lookedAt(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        ItemDisplay best = null;
        double bestD = 1.2;
        for (Entity e : p.getWorld().getNearbyEntities(eye, 8, 8, 8, x -> x instanceof ItemDisplay)) {
            if (!Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(e))) continue;
            Vector to = plugin.furniture.bottomCentre((ItemDisplay) e).toVector().add(new Vector(0, 0.5, 0)).subtract(eye.toVector());
            double along = to.dot(dir);
            if (along < 0 || along > 8) continue;
            double off = to.clone().subtract(dir.clone().multiply(along)).length();
            if (off < bestD) { bestD = off; best = (ItemDisplay) e; }
        }
        return best;
    }

    /** Removes every furniture piece (with its seats) within r blocks of the player; returns how many. */
    int removeNear(Player p, double r) {
        int n = 0;
        for (Entity e : p.getWorld().getNearbyEntities(p.getLocation(), r, r, r, x -> x instanceof ItemDisplay))
            if (Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(e)) && e.getLocation().distance(p.getLocation()) <= r) {
                plugin.furniture.remove((ItemDisplay) e);
                n++;
            }
        return n;
    }

    private void removeOne(Player p, ItemDisplay d) {
        String model = plugin.furniture.model(d);
        Catalog.Model m = model == null ? null : plugin.catalog.models.get(model);
        Location l = d.getLocation();
        plugin.furniture.remove(d);
        l.getWorld().spawnParticle(Particle.POOF, l.add(0, 0.5, 0), 6, 0.3, 0.3, 0.3, 0.01);
        p.playSound(l, Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.0f);
        p.sendActionBar(Component.text("Removed " + (m == null ? "furniture" : m.label()), NamedTextColor.GOLD));
    }

    /** The remover: right-click (air, block or a seat) takes away the furniture piece you look at. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRemover(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick() || !"remover".equals(toolOf(e.getItem()))) return;
        Player p = e.getPlayer();
        if (!p.hasPermission("realmcity.admin")) return;
        e.setCancelled(true);
        ItemDisplay d = lookedAt(p);
        if (d == null) p.sendActionBar(Component.text("Look at a piece of furniture", NamedTextColor.RED));
        else removeOne(p, d);
    }

    ItemStack placer(String model) {
        Catalog.Model m = plugin.catalog.models.get(model);
        ItemStack it = Furniture.modelItem(model);
        it.editMeta(meta -> {
            meta.displayName(Component.text("Place: " + m.label(), NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            meta.lore(List.of(gray(m.about), gray("Right-click a floor: it faces you"), gray("Right-click a wall: its back to the wall")));
            meta.getPersistentDataContainer().set(plugin.kTool, PersistentDataType.STRING, "place:" + model);
        });
        return it;
    }

    private ItemStack tool(Material mat, String id, String name, String... lore) {
        ItemStack it = new ItemStack(mat);
        it.editMeta(meta -> {
            meta.displayName(Component.text(name, NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> l = new ArrayList<>();
            for (String s : lore) l.add(gray(s));
            meta.lore(l);
            meta.getPersistentDataContainer().set(plugin.kTool, PersistentDataType.STRING, id);
        });
        return it;
    }

    private static Component gray(String s) {
        return Component.text(s, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
    }

    String toolOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(plugin.kTool, PersistentDataType.STRING);
    }

    void openMenu(Player p) {
        Menu holder = new Menu();
        Inventory inv = plugin.getServer().createInventory(holder, 54, Component.text("Furniture"));
        holder.inv = inv;
        int slot = 0;
        for (var g : plugin.catalog.groups.entrySet()) {
            for (String name : g.getValue()) {
                if (slot >= 54) break;
                ItemStack it = placer(name);
                it.editMeta(meta -> {
                    List<Component> lore = new ArrayList<>(meta.lore());
                    lore.addFirst(Component.text(g.getKey(), NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
                    meta.lore(lore);
                });
                inv.setItem(slot++, it);
            }
        }
        p.openInventory(inv);
    }

    @EventHandler
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) return;
        String t = toolOf(e.getCurrentItem());
        if (t != null && t.startsWith("place:")) {
            p.getInventory().addItem(placer(t.substring(6)));
            p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
        }
    }

    // ---------------------------------------------------------------------------------------------- edit sessions

    void start(Player p) {
        if (session(p) != null) {
            plugin.deny(p, "You are already editing. /design save or /design cancel first");
            return;
        }
        Designs.Building b = plugin.designs.at(p.getLocation());
        if (b == null) {
            plugin.deny(p, "Stand inside a building to edit its design");
            return;
        }
        if (editing(b) != null) {
            plugin.deny(p, "Someone is already editing this building");
            return;
        }
        Designs.Design d = plugin.designs.designs.get(b.design);
        Designs.Version cur = plugin.designs.current(d);
        if (b.version != d.current) {
            plugin.deny(p, "This building is still being rebuilt to the newest version; try again in a moment");
            plugin.designs.update(b);
            return;
        }
        Designs.Version now = plugin.designs.capture(b, p.getName(), "");
        Session s = new Session(b, plugin.designs.snapshot(b), now.furniture);
        sessions.put(p.getUniqueId(), s);
        Runnable ready = () -> {
            s.ready = true;
            showHitboxes(s);
            plugin.tell(p, "Editing design " + d.name + " (" + d.id + ", version " + d.current + "). Every "
                    + plugin.designs.ofDesign(d.id).size() + " building of it will change when you save.");
            plugin.tell(p, "Fix blocks as normal. /design furniture adds furniture; the Furniture tool turns (right-click) and picks up (left-click) furniture.");
            plugin.tell(p, "/design save <what you fixed> when it looks right, or /design cancel to undo.");
        };
        if (!b.edits.isEmpty()) { // show the pure design: the owner's own changes come back after
            plugin.tell(p, "The owner changed " + b.edits.size() + " block(s) here; showing the design without them while you edit.");
            plugin.designs.build(b, cur, false, ready);
        } else ready.run();
        give(p, furnitureTool());
    }

    private void give(Player p, ItemStack it) {
        String id = toolOf(it);
        for (ItemStack i : p.getInventory().getContents()) if (id != null && id.equals(toolOf(i))) return;
        p.getInventory().addItem(it);
    }

    void save(Player p, String note) {
        Session s = session(p);
        if (s == null) {
            plugin.deny(p, "You aren't editing anything. Stand in a building and type /design edit");
            return;
        }
        if (!s.ready) {
            plugin.deny(p, "Wait a moment, the building is still being set up");
            return;
        }
        Designs.Building b = s.building;
        clearHitboxes(s);
        sessions.remove(p.getUniqueId());
        Designs.Version v = plugin.designs.saveVersion(b, p.getName(), note.isBlank() ? "Fixed by " + p.getName() : note);
        if (!b.edits.isEmpty()) plugin.designs.restoreEdits(b, s.before);
        int others = plugin.designs.ofDesign(b.design).size() - 1;
        plugin.tell(p, "Saved " + b.design + " version " + v.number + ". Rebuilding " + others + " other building(s): the loaded ones now, the rest when they next load.");
        plugin.getLogger().info(p.getName() + " saved design " + b.design + " v" + v.number + ": " + v.note);
        for (String line : plugin.survey.report(plugin.designs.designs.get(b.design))) plugin.tell(p, line);
    }

    void cancel(Player p) {
        Session s = session(p);
        if (s == null) {
            plugin.deny(p, "You aren't editing anything");
            return;
        }
        end(s);
        sessions.remove(p.getUniqueId());
        plugin.tell(p, "Edit cancelled; the building is back as it was.");
    }

    private void end(Session s) {
        clearHitboxes(s);
        plugin.designs.restore(s.building, s.before);
        plugin.designs.respawnFurniture(s.building, s.furnitureBefore);
    }

    void shutdown() {
        for (Session s : sessions.values()) {
            plugin.getLogger().warning("Server stopping: an unsaved edit of building " + s.building.id + " was undone");
            end(s);
        }
        sessions.clear();
    }

    /** While editing, furniture without seats gets a click box so the tool can reach it. */
    private void showHitboxes(Session s) {
        Designs.Building b = s.building;
        var w = plugin.designs.world(b);
        for (Entity e : plugin.furniture.ofBuilding(w, b.box(), b.id))
            if (e instanceof ItemDisplay d && Furniture.KIND_FURNITURE.equals(plugin.furniture.kind(d))) hitbox(s, d);
    }

    private void hitbox(Session s, ItemDisplay d) {
        Catalog.Model m = plugin.catalog.models.get(plugin.furniture.model(d));
        if (m == null || !m.seats.isEmpty()) return;
        Location bc = plugin.furniture.bottomCentre(d);
        double[] bb = m.bounds;
        double cx = (bb[0] + bb[3]) / 2, cz = (bb[2] + bb[5]) / 2, a = Math.toRadians(bc.getYaw());
        Location at = bc.clone().add(cx * Math.cos(a) - cz * Math.sin(a), Math.max(0, bb[1]), cx * Math.sin(a) + cz * Math.cos(a));
        float width = (float) Math.max(0.3, Math.min(2.5, Math.max(bb[3] - bb[0], bb[5] - bb[2])));
        float height = (float) Math.max(0.2, bb[4] - Math.max(0, bb[1]));
        Interaction i = at.getWorld().spawn(at, Interaction.class, it -> {
            it.setInteractionWidth(width);
            it.setInteractionHeight(height);
            it.setPersistent(false);
            it.getPersistentDataContainer().set(plugin.kKind, PersistentDataType.STRING, Furniture.KIND_EDIT_HIT);
            it.getPersistentDataContainer().set(plugin.kLink, PersistentDataType.STRING, d.getUniqueId().toString());
            it.getPersistentDataContainer().set(plugin.kBuilding, PersistentDataType.INTEGER, s.building.id);
        });
        s.hitboxes.add(i.getUniqueId());
    }

    private void clearHitboxes(Session s) {
        for (UUID id : s.hitboxes) {
            Entity e = plugin.getServer().getEntity(id);
            if (e != null) e.remove();
        }
        s.hitboxes.clear();
    }

    // ---------------------------------------------------------------------------------------------- furniture

    private ItemDisplay place(Session s, Location bottomCentre, String model, float yaw) {
        ItemDisplay d = plugin.furniture.spawn(bottomCentre, model, snap(yaw, 45), s.building.id);
        hitbox(s, d);
        s.selected = d;
        bottomCentre.getWorld().playSound(bottomCentre, Sound.BLOCK_WOOD_PLACE, 0.8f, 1.1f);
        return d;
    }

    private ItemDisplay move(Session s, ItemDisplay d, Location bottomCentre) {
        String model = plugin.furniture.model(d);
        clearHitboxFor(s, d);
        plugin.furniture.remove(d);
        return place(s, bottomCentre, model, bottomCentre.getYaw());
    }

    private void clearHitboxFor(Session s, ItemDisplay d) {
        String id = d.getUniqueId().toString();
        s.hitboxes.removeIf(u -> {
            Entity e = plugin.getServer().getEntity(u);
            if (e == null) return true;
            if (id.equals(e.getPersistentDataContainer().get(plugin.kLink, PersistentDataType.STRING))) {
                e.remove();
                return true;
            }
            return false;
        });
    }

    void nudge(Player p, double dx, double dy, double dz) {
        Session s = session(p);
        if (s == null || s.selected == null || !s.selected.isValid()) {
            plugin.deny(p, "Touch a piece of furniture with the Furniture tool first");
            return;
        }
        Location bc = plugin.furniture.bottomCentre(s.selected).add(dx, dy, dz);
        if (!s.building.box().expand(0.01).contains(bc.toVector())) {
            plugin.deny(p, "That would move it outside the building");
            return;
        }
        move(s, s.selected, bc);
    }

    static float snap(float yaw, float step) {
        return (float) ((Math.round(yaw / step) * step % 360 + 360) % 360);
    }

    private static double snap(double v, double step) {
        return Math.round(v / step) * step;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        Player p = e.getPlayer();
        String tool = toolOf(e.getItem());
        if (tool == null) return;
        if (tool.equals("wand") && p.hasPermission("realmcity.admin")) {
            e.setCancelled(true);
            boolean first = e.getAction() == Action.LEFT_CLICK_BLOCK;
            Location l = e.getClickedBlock().getLocation();
            selection(p)[first ? 0 : 1] = l;
            plugin.tell(p, (first ? "First" : "Second") + " corner: " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ() + sizeNote(p));
            return;
        }
        if (!tool.startsWith("place:") || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        e.setCancelled(true);
        Session s = session(p);
        if (s == null || !s.ready) {
            plugin.deny(p, "Furniture can only be placed while editing a design (/design edit)");
            return;
        }
        Block b = e.getClickedBlock();
        BlockFace face = e.getBlockFace();
        Location hit = e.getInteractionPoint() != null ? e.getInteractionPoint() : b.getLocation().add(0.5, 1, 0.5);
        Location at;
        float yaw;
        if (face == BlockFace.UP) { // on a floor, facing the player
            at = new Location(b.getWorld(), snap(hit.getX(), 0.25), b.getBoundingBox().getMaxY(), snap(hit.getZ(), 0.25));
            yaw = p.getLocation().getYaw() + 180;
        } else if (face.getModY() == 0) { // against a wall, back to the wall
            Block in = b.getRelative(face);
            at = new Location(b.getWorld(), in.getX() + 0.5, Math.floor(hit.getY()), in.getZ() + 0.5);
            yaw = yawOf(face);
        } else return;
        if (!s.building.box().expand(0.01).contains(at.toVector())) {
            plugin.deny(p, "Place furniture inside the building you are editing");
            return;
        }
        at.setYaw(yaw);
        place(s, at, tool.substring(6), yaw);
    }

    /** The yaw that faces out of a wall face (the furniture's front, +z, points that way). */
    static float yawOf(BlockFace f) {
        return switch (f) {
            case SOUTH -> 0;
            case WEST -> 90;
            case NORTH -> 180;
            case EAST -> 270;
            default -> 0;
        };
    }

    private String sizeNote(Player p) {
        Location[] s = selection(p);
        if (s[0] == null || s[1] == null || s[0].getWorld() != s[1].getWorld()) return "";
        return " (selection " + (Math.abs(s[0].getBlockX() - s[1].getBlockX()) + 1) + " x " + (Math.abs(s[0].getBlockY() - s[1].getBlockY()) + 1)
                + " x " + (Math.abs(s[0].getBlockZ() - s[1].getBlockZ()) + 1) + ")";
    }

    /** Placing on top of furniture (a TV on its stand): the click lands on the furniture's click box. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteractAt(PlayerInteractAtEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction box)) return;
        Player p = e.getPlayer();
        String tool = toolOf(p.getInventory().getItemInMainHand());
        if (tool == null || !tool.startsWith("place:")) return;
        Session s = session(p);
        if (s == null || !s.ready) return;
        e.setCancelled(true);
        Vector v = e.getClickedPosition();
        Location at = box.getLocation().add(snap(v.getX(), 0.25), box.getInteractionHeight(), snap(v.getZ(), 0.25));
        if (!s.building.box().expand(0.01).contains(at.toVector())) return;
        float yaw = p.getLocation().getYaw() + 180;
        at.setYaw(yaw);
        place(s, at, tool.substring(6), yaw);
    }

    /** The furniture tool: right-click turns a piece (sneak: the other way). Seats and edit click boxes. */
    boolean onToolUse(Player p, Interaction box) {
        String tool = toolOf(p.getInventory().getItemInMainHand());
        Session s = session(p);
        if (tool == null || s == null || !s.ready) return false;
        if (!tool.equals("furniture") && !tool.startsWith("place:")) return false;
        ItemDisplay d = plugin.furniture.linked(box);
        if (d == null || !Integer.valueOf(s.building.id).equals(plugin.furniture.building(d))) return true;
        if (tool.equals("furniture")) {
            Location bc = plugin.furniture.bottomCentre(d);
            bc.setYaw(bc.getYaw() + (p.isSneaking() ? -45 : 45));
            ItemDisplay moved = move(s, d, bc);
            p.sendActionBar(Component.text(plugin.catalog.models.get(plugin.furniture.model(moved)).label() + " turned to "
                    + (int) snap(bc.getYaw(), 45) + "°", NamedTextColor.GOLD));
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction box)) return;
        if (e instanceof PlayerInteractAtEntityEvent) return;
        String k = plugin.furniture.kind(box);
        Player rp = e.getPlayer();
        if (k != null && "remover".equals(toolOf(rp.getInventory().getItemInMainHand())) && rp.hasPermission("realmcity.admin")) {
            e.setCancelled(true);
            ItemDisplay d = plugin.furniture.linked(box);
            if (d == null) d = lookedAt(rp);
            if (d != null) removeOne(rp, d);
            return;
        }
        if (!Furniture.KIND_EDIT_HIT.equals(k) && !Furniture.KIND_SEAT.equals(k)) return;
        if (onToolUse(e.getPlayer(), box)) e.setCancelled(true);
    }

    /** Left-click furniture with the tool: picks it up. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        if (!(e.getAttacked() instanceof Interaction box)) return;
        Player p = e.getPlayer();
        String tool = toolOf(p.getInventory().getItemInMainHand());
        Session s = session(p);
        if (tool == null || s == null || !tool.equals("furniture")) return;
        ItemDisplay d = plugin.furniture.linked(box);
        if (d == null || !Integer.valueOf(s.building.id).equals(plugin.furniture.building(d))) return;
        e.setCancelled(true);
        String model = plugin.furniture.model(d);
        clearHitboxFor(s, d);
        Location l = d.getLocation();
        plugin.furniture.remove(d);
        l.getWorld().spawnParticle(Particle.POOF, l.add(0, 0.5, 0), 6, 0.3, 0.3, 0.3, 0.01);
        p.playSound(l, Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.0f);
        p.sendActionBar(Component.text("Picked up " + plugin.catalog.models.get(model).label(), NamedTextColor.GOLD));
    }

    // ---------------------------------------------------------------------------------------------- owners' hand edits

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        handEdit(e.getPlayer(), e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        handEdit(e.getPlayer(), e.getBlock());
    }

    /** A building's owner changing a block of their own building by hand: that block is theirs from now on. */
    private void handEdit(Player p, Block block) {
        Designs.Building b = plugin.designs.at(block.getWorld(), block.getX(), block.getY(), block.getZ());
        if (b == null || editing(b) != null || b.owner == null) return;
        if (!b.owner.equals(p.getUniqueId().toString())) return;
        plugin.designs.handEdit(b, block.getX(), block.getY(), block.getZ());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Session s = session(e.getPlayer());
        if (s != null) plugin.tell(e.getPlayer(), "You are still editing building " + s.building.id + " (" + s.building.design
                + "): /design save or /design cancel.");
    }
}
