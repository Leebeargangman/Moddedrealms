package net.moddedrealms.hub;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Biome;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * A small hub: one platform, one NPC + pad per game mode with a live player count, and a compass menu. Nothing else
 * to read or do, so a player who lands here picks a game in a few seconds. Only the modes in `front` stand in front of
 * spawn; the others wait on the "More games" square down the path behind spawn (and behind a button in the menu).
 * Players are sent through the proxy's moddedrealms:hub channel (ModdedrealmsNetwork 1.1.0), which also sends back
 * the counts and the most liked mode.
 */
public final class HubPlugin extends JavaPlugin implements Listener {

    static final String CHANNEL = "moddedrealms:hub";

    record Mode(String id, String server, String name, String pitch, TextColor color, Material icon, Material pad, String skin) {
    }

    /** A station: its mode, the centre of its pad, and which way its NPC faces when nobody is near. */
    record Station(Mode mode, int x, int z, float yaw) {
    }

    // the "More games" square: centre z, radius; its pads sit at BACK_PAD_Z, its NPCs 3 blocks further
    static final int BACK_Z = 29, BACK_R = 9, BACK_PAD_Z = 31;

    private final List<Mode> modes = new ArrayList<>();
    private final List<Mode> front = new ArrayList<>(), back = new ArrayList<>();
    private final List<Station> stations = new ArrayList<>();
    private final Map<UUID, Float> homeYaw = new HashMap<>();
    private final Map<String, Integer> online = new HashMap<>();
    private String best = "";
    private World world;
    private int y;
    private NamespacedKey tagKey;
    private final Map<String, TextDisplay> signs = new HashMap<>();
    private final Map<UUID, Long> lastSend = new HashMap<>();
    private Perms perms;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        tagKey = new NamespacedKey(this, "hub");
        y = getConfig().getInt("y", 100);
        loadModes();
        world = Bukkit.getWorld("hub");
        if (world == null) world = new WorldCreator("hub").generator(new Empty()).createWorld();
        world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setTime(6000);
        world.setSpawnLocation(spawn());
        // keep the platform loaded: the NPCs and signs aren't saved, so an unloaded chunk would lose them
        for (int cx = -2; cx <= 1; cx++) for (int cz = -2; cz <= 2; cz++) world.getChunkAt(cx, cz).addPluginChunkTicket(this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
        getServer().getMessenger().registerIncomingPluginChannel(this, CHANNEL, (ch, p, data) -> counts(new String(data, StandardCharsets.UTF_8)));
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTask(this, this::build);
        // the NPCs keep facing whoever is nearest, so the hub feels alive
        Bukkit.getScheduler().runTaskTimer(this, this::lookAtPlayers, 40, 10);
        Bukkit.getScheduler().runTaskTimer(this, this::checkPads, 40, 10);
        perms = new Perms(this);
        perms.hook();
        Bukkit.getScheduler().runTaskTimer(this, this::consoleIn, 20, 20);
    }

    @Override
    public void onDisable() {
        clearEntities();
    }

    private void loadModes() {
        modes.clear();
        ConfigurationSection s = getConfig().getConfigurationSection("modes");
        if (s == null) return;
        for (String id : s.getKeys(false)) {
            ConfigurationSection m = s.getConfigurationSection(id);
            if (m == null) continue;
            NamedTextColor c = NamedTextColor.NAMES.value(m.getString("color", "white").toLowerCase(Locale.ROOT));
            modes.add(new Mode(id, m.getString("server", id), m.getString("name", id.toUpperCase(Locale.ROOT)),
                    m.getString("pitch", ""), c == null ? NamedTextColor.WHITE : c, mat(m.getString("icon"), Material.COMPASS),
                    mat(m.getString("pad"), Material.GOLD_BLOCK), m.getString("skin", "steve")));
        }
        // `front` lists the modes in front of spawn; without it every mode is in front (the 1.2 layout)
        front.clear();
        back.clear();
        List<String> f = getConfig().isList("front") ? getConfig().getStringList("front") : null;
        for (Mode m : modes) {
            boolean inFront = f == null || f.stream().anyMatch(id -> id.equalsIgnoreCase(m.id));
            (inFront ? front : back).add(m);
        }
        if (front.isEmpty() && !back.isEmpty()) front.add(back.remove(0)); // never an empty front row
    }

    private static Material mat(String name, Material def) {
        Material m = name == null ? null : Material.matchMaterial(name);
        return m == null ? def : m;
    }

    Location spawn() {
        return new Location(world, 0.5, y + 1, 4.5, 180, 0);
    }

    /** Station i of n in a row: spaced `spacing` apart, centred on x = 0, shifted by `offset`. */
    private static int rowX(int i, int n, double spacing, double offset) {
        return (int) Math.floor((i - (n - 1) / 2.0) * spacing + offset);
    }

    // ---------------------------------------------------------------- building

    void build() {
        clearEntities();
        int r = 13;
        for (int x = -r - 1; x <= r + 1; x++)
            for (int z = -r - 1; z <= r + 1; z++) {
                double d = Math.sqrt(x * x + z * z);
                for (int h = 1; h <= 6; h++) world.getBlockAt(x, y + h, z).setType(Material.AIR, false);
                if (d > r + 0.5) {
                    world.getBlockAt(x, y, z).setType(Material.AIR, false);
                    continue;
                }
                Material m = d > r - 0.7 ? Material.POLISHED_ANDESITE : (((x + z) & 1) == 0 ? Material.SMOOTH_QUARTZ : Material.QUARTZ_BRICKS);
                if (d < 2.6) m = Material.SEA_LANTERN;
                world.getBlockAt(x, y, z).setType(m, false);
                world.getBlockAt(x, y - 1, z).setType(Material.STONE_BRICKS, false);
            }
        if (!back.isEmpty()) buildBack(r); // only touches that area when some mode lives there
        stations.clear();
        double spacing = getConfig().getDouble("spacing", 7), offset = getConfig().getDouble("offset", 0);
        for (int i = 0; i < front.size(); i++) station(front.get(i), rowX(i, front.size(), spacing, offset), -6, 0);
        for (int i = 0; i < back.size(); i++)
            station(back.get(i), rowX(i, back.size(), getConfig().getDouble("back-spacing", 5), 0), BACK_PAD_Z, 180);
        text(new Location(world, 0.5, y + 7.5, -11.5), Component.text(getConfig().getString("title", "MODDEDREALMS"),
                NamedTextColor.GOLD, TextDecoration.BOLD), 4f);
        text(new Location(world, 0.5, y + 6.2, -11.5), Component.text(getConfig().getString("subtitle", "Pick a game!"),
                NamedTextColor.YELLOW), 1.8f);
        refreshSigns();
    }

    /** A pad centred on (x, z) with its NPC 3 blocks behind it, facing `yaw` (0 = towards +z) when nobody is near. */
    private void station(Mode m, int x, int z, float yaw) {
        int behind = yaw == 0 ? -3 : 3;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) world.getBlockAt(x + dx, y, z + dz).setType(m.pad, false);
        world.getBlockAt(x, y, z + behind).setType(Material.CHISELED_QUARTZ_BLOCK, false);
        Mannequin n = spawnNpc(m, new Location(world, x + 0.5, y + 1, z + behind + 0.5, yaw, 0));
        homeYaw.put(n.getUniqueId(), yaw);
        signs.put(m.id, text(new Location(world, x + 0.5, y + 3.3, z + behind + 0.5), Component.empty(), 1.2f));
        stations.add(new Station(m, x, z, yaw));
    }

    /** The path south from the main platform (behind spawn) to a smaller square with the other modes. */
    private void buildBack(int r) {
        int startZ = r - 1, endZ = BACK_Z - BACK_R + 1;
        for (int z = startZ; z <= endZ; z++) {
            for (int x = -1; x <= 1; x++) {
                world.getBlockAt(x, y, z).setType(x == 0 ? Material.SMOOTH_QUARTZ : Material.POLISHED_ANDESITE, false);
                world.getBlockAt(x, y - 1, z).setType(Material.STONE_BRICKS, false);
                for (int h = 1; h <= 6; h++) world.getBlockAt(x, y + h, z).setType(Material.AIR, false);
            }
            if (z > r && z < endZ - 1)
                for (int x : new int[]{-2, 2}) {
                    world.getBlockAt(x, y, z).setType(Material.POLISHED_ANDESITE, false);
                    world.getBlockAt(x, y + 1, z).setType(Material.ANDESITE_WALL, false);
                }
        }
        for (int x = -BACK_R - 1; x <= BACK_R + 1; x++)
            for (int z = BACK_Z - BACK_R - 1; z <= BACK_Z + BACK_R + 1; z++) {
                double d = Math.sqrt(x * x + (z - BACK_Z) * (z - BACK_Z));
                if (d > BACK_R + 0.5) continue;
                Material m = d > BACK_R - 0.7 ? Material.POLISHED_ANDESITE : (((x + z) & 1) == 0 ? Material.SMOOTH_QUARTZ : Material.QUARTZ_BRICKS);
                world.getBlockAt(x, y, z).setType(m, false);
                world.getBlockAt(x, y - 1, z).setType(Material.STONE_BRICKS, false);
                for (int h = 1; h <= 6; h++) world.getBlockAt(x, y + h, z).setType(Material.AIR, false);
            }
        text(new Location(world, 0.5, y + 6.5, BACK_Z + BACK_R - 1.5), Component.text("MORE GAMES", NamedTextColor.AQUA, TextDecoration.BOLD), 3f);
        // a small sign where the path leaves the main platform, so players who turn round see where it goes
        text(new Location(world, 0.5, y + 2.6, r - 0.5), Component.text("▼ More games ▼", NamedTextColor.AQUA, TextDecoration.BOLD), 1.2f);
    }

    private void clearEntities() {
        if (world == null) return;
        for (Entity e : world.getEntities()) if (e.getPersistentDataContainer().has(tagKey)) e.remove();
        signs.clear();
        homeYaw.clear();
    }

    private Mannequin spawnNpc(Mode m, Location at) {
        return world.spawn(at, Mannequin.class, n -> {
            n.setPersistent(false);
            n.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, m.id);
            n.customName(Component.text("CLICK", NamedTextColor.YELLOW, TextDecoration.BOLD));
            n.setCustomNameVisible(true);
            n.setDescription(null);
            n.setInvulnerable(true);
            n.setImmovable(true);
            n.setGravity(false);
            n.setSilent(true);
            n.getEquipment().setItemInMainHand(new ItemStack(m.icon));
            boolean slim = List.of("alex", "ari", "makena", "noor", "sunny", "zuri").contains(m.skin);
            n.setProfile(ResolvableProfile.resolvableProfile().name(m.id).uuid(UUID.nameUUIDFromBytes(m.id.getBytes()))
                    .skinPatch(p -> p.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + m.skin))
                            .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC)).build());
        });
    }

    private TextDisplay text(Location at, Component c, float scale) {
        return world.spawn(at, TextDisplay.class, t -> {
            t.setPersistent(false);
            t.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, "text");
            t.text(c);
            t.setBillboard(Display.Billboard.CENTER);
            t.setShadowed(true);
            t.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
            t.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
    }

    private void refreshSigns() {
        for (Mode m : modes) {
            TextDisplay t = signs.get(m.id);
            if (t == null || !t.isValid()) continue;
            int n = online.getOrDefault(m.server.toLowerCase(Locale.ROOT), -1);
            Component c = Component.empty();
            if (m.server.equalsIgnoreCase(best))
                c = c.append(Component.text("★ MOST POPULAR ★", NamedTextColor.LIGHT_PURPLE, TextDecoration.BOLD)).appendNewline();
            c = c.append(Component.text(m.name, m.color, TextDecoration.BOLD)).appendNewline()
                    .append(Component.text(m.pitch, NamedTextColor.WHITE)).appendNewline()
                    .append(Component.text(n < 0 ? "" : "● " + n + " playing", NamedTextColor.GREEN));
            t.text(c);
        }
    }

    /** From the proxy: "counts SMP=3,box=5,minigames=0,;best=box". */
    private void counts(String msg) {
        if (!msg.startsWith("counts ")) return;
        String[] parts = msg.substring(7).split(";best=", 2);
        online.clear();
        for (String kv : parts[0].split(",")) {
            String[] p = kv.split("=");
            if (p.length == 2) try {
                online.put(p[0].trim().toLowerCase(Locale.ROOT), Integer.parseInt(p[1].trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        best = parts.length > 1 ? parts[1].trim() : "";
        refreshSigns();
    }

    private void lookAtPlayers() {
        for (Entity e : world.getEntities()) {
            if (!(e instanceof Mannequin n) || !n.getPersistentDataContainer().has(tagKey)) continue;
            Player near = null;
            double bestD = 100;
            for (Player p : world.getPlayers()) {
                double d = p.getLocation().distanceSquared(n.getLocation());
                if (d < bestD) {
                    bestD = d;
                    near = p;
                }
            }
            Location l = n.getLocation();
            if (near == null) {
                l.setYaw(homeYaw.getOrDefault(n.getUniqueId(), 0f));
                l.setPitch(0);
            } else {
                Location eye = near.getEyeLocation();
                double dx = eye.getX() - l.getX(), dz = eye.getZ() - l.getZ(), dy = eye.getY() - (l.getY() + 1.6);
                l.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
                l.setPitch((float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz))));
            }
            n.setRotation(l.getYaw(), l.getPitch());
        }
    }

    // ---------------------------------------------------------------- sending

    void send(Player p, Mode m) {
        long now = System.currentTimeMillis();
        if (now - lastSend.getOrDefault(p.getUniqueId(), 0L) < 2500) return;
        lastSend.put(p.getUniqueId(), now);
        p.sendMessage(Component.text("Sending you to ", NamedTextColor.GRAY).append(Component.text(m.name, m.color, TextDecoration.BOLD))
                .append(Component.text("...", NamedTextColor.GRAY)));
        p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.6f, 1.4f);
        p.sendPluginMessage(this, CHANNEL, ("go " + m.server).getBytes(StandardCharsets.UTF_8));
    }

    private Mode modeById(String id) {
        for (Mode m : modes) if (m.id.equals(id)) return m;
        return null;
    }

    private static final class Menu implements InventoryHolder {
        Inventory inv;
        boolean more;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    void openMenu(Player p) {
        openMenu(p, false);
    }

    /** The main menu holds the front modes and a More games button; `more` opens the other modes. */
    void openMenu(Player p, boolean more) {
        Menu h = new Menu();
        h.more = more;
        List<Mode> list = more ? back : front;
        h.inv = Bukkit.createInventory(h, 9, Component.text(more ? "More games" : "Choose a game"));
        int[] slots = switch (list.size()) {
            case 1 -> new int[]{4};
            case 2 -> new int[]{3, 5};
            case 3 -> new int[]{2, 4, 6};
            case 4 -> new int[]{1, 3, 5, 7};
            default -> new int[]{1, 2, 3, 4, 5, 6, 7};
        };
        if (more) h.inv.setItem(0, button(Material.ARROW, "Back", NamedTextColor.GRAY, "back", List.of()));
        else if (!back.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Mode m : back) names.add(m.name);
            h.inv.setItem(8, button(Material.CHEST, "More games", NamedTextColor.AQUA, "more", List.of(String.join(", ", names))));
        }
        for (int i = 0; i < list.size() && i < slots.length; i++) {
            Mode m = list.get(i);
            ItemStack it = new ItemStack(m.icon);
            ItemMeta meta = it.getItemMeta();
            meta.displayName(Component.text(m.name, m.color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(m.pitch, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
            int n = online.getOrDefault(m.server.toLowerCase(Locale.ROOT), -1);
            if (n >= 0) lore.add(Component.text("● " + n + " playing", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
            if (m.server.equalsIgnoreCase(best))
                lore.add(Component.text("★ Most popular", NamedTextColor.LIGHT_PURPLE).decoration(TextDecoration.ITALIC, false));
            lore.add(Component.text("Click to play!", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            meta.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, m.id);
            it.setItemMeta(meta);
            h.inv.setItem(slots[i], it);
        }
        p.openInventory(h.inv);
    }

    private ItemStack button(Material icon, String name, NamedTextColor color, String tag, List<String> lore) {
        ItemStack it = new ItemStack(icon);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Component.text(name, color, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        List<Component> l = new ArrayList<>();
        for (String line : lore) l.add(Component.text(line, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        meta.lore(l);
        meta.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, tag);
        it.setItemMeta(meta);
        return it;
    }

    private ItemStack compass() {
        ItemStack c = new ItemStack(Material.COMPASS);
        ItemMeta m = c.getItemMeta();
        m.displayName(Component.text("Choose a game", NamedTextColor.GOLD, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(Component.text("Right-click", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, "menu");
        c.setItemMeta(m);
        return c;
    }

    private boolean isAdmin(Player p) {
        return p.hasPermission("hub.admin") && p.getGameMode() == GameMode.CREATIVE;
    }

    // ---------------------------------------------------------------- events

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        e.joinMessage(null);
        if (p.getGameMode() != GameMode.CREATIVE) p.setGameMode(GameMode.ADVENTURE);
        p.teleport(spawn());
        p.getInventory().clear();
        p.getInventory().setItem(4, compass());
        p.getInventory().setHeldItemSlot(4);
        perms.refresh(p);
        p.playerListName(perms.prefix(p).append(Component.text(p.getName(), NamedTextColor.WHITE)));
        p.setFoodLevel(20);
        p.setHealth(p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
        p.showTitle(Title.title(Component.text(getConfig().getString("title", "MODDEDREALMS"), NamedTextColor.GOLD, TextDecoration.BOLD),
                Component.text("Walk onto a pad or click an NPC", NamedTextColor.YELLOW)));
    }

    @EventHandler
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        Component prefix = perms.prefix(e.getPlayer());
        e.renderer((src, name, msg, viewer) -> prefix.append(name.colorIfAbsent(NamedTextColor.WHITE))
                .append(Component.text(": ", NamedTextColor.GRAY)).append(msg));
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        e.quitMessage(null);
        perms.forget(e.getPlayer());
    }

    /** Console commands from plugins/ModdedrealmsHub/console.in (for staff tools on the VPS). */
    private void consoleIn() {
        java.io.File f = new java.io.File(getDataFolder(), "console.in");
        if (!f.exists() || f.length() == 0) return;
        try {
            List<String> lines = java.nio.file.Files.readAllLines(f.toPath());
            java.nio.file.Files.writeString(f.toPath(), "");
            for (String line : lines) if (!line.isBlank()) Bukkit.dispatchCommand(Bukkit.getConsoleSender(), line.trim());
        } catch (java.io.IOException ex) {
            getLogger().warning("console.in: " + ex.getMessage());
        }
    }

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getBlockX() == e.getFrom().getBlockX() && e.getTo().getBlockZ() == e.getFrom().getBlockZ()
                && e.getTo().getBlockY() == e.getFrom().getBlockY()) return;
        Player p = e.getPlayer();
        if (e.getTo().getY() < y - 20) {
            p.teleport(spawn());
            return;
        }
    }

    /** Twice a second: anyone standing on a pad goes to its game (works after a teleport too, and on Bedrock). */
    private void checkPads() {
        for (Player p : world.getPlayers()) {
            if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) continue;
            Location at = p.getLocation();
            if (Math.abs(at.getY() - (y + 1)) > 0.6) continue;
            int bx = at.getBlockX(), bz = at.getBlockZ();
            Material under = world.getBlockAt(bx, y, bz).getType();
            for (Station s : stations) {
                if (under == s.mode().pad && Math.abs(bx - s.x()) <= 1 && Math.abs(bz - s.z()) <= 1) {
                    getLogger().fine(p.getName() + " stepped on the " + s.mode().id + " pad");
                    send(p, s.mode());
                    break;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClickNpc(PlayerInteractEntityEvent e) {
        String id = e.getRightClicked().getPersistentDataContainer().get(tagKey, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Mode m = modeById(id);
        if (m != null) send(e.getPlayer(), m);
    }

    @EventHandler
    public void onHitNpc(EntityDamageEvent e) {
        e.setCancelled(true); // nothing gets hurt in the hub; hitting an NPC also picks its game
        if (e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent d && d.getDamager() instanceof Player p) {
            String id = e.getEntity().getPersistentDataContainer().get(tagKey, PersistentDataType.STRING);
            Mode m = id == null ? null : modeById(id);
            if (m != null) send(p, m);
        }
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        ItemStack it = e.getItem();
        if (it == null || !"menu".equals(it.getItemMeta() == null ? null
                : it.getItemMeta().getPersistentDataContainer().get(tagKey, PersistentDataType.STRING))) {
            if (!isAdmin(e.getPlayer())) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        openMenu(e.getPlayer());
    }

    @EventHandler
    public void onMenu(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && isAdmin(p) && !(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getInventory().getHolder() instanceof Menu) || !(e.getWhoClicked() instanceof Player p)) return;
        ItemStack it = e.getCurrentItem();
        if (it == null || it.getItemMeta() == null) return;
        String tag = it.getItemMeta().getPersistentDataContainer().get(tagKey, PersistentDataType.STRING);
        if ("more".equals(tag) || "back".equals(tag)) {
            openMenu(p, "more".equals(tag));
            return;
        }
        Mode m = modeById(tag);
        if (m != null) {
            p.closeInventory();
            send(p, m);
        }
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (!isAdmin(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        if (!isAdmin(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (!isAdmin(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        e.setCancelled(true);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("hubadmin")) {
            if (args.length > 0 && args[0].equalsIgnoreCase("rebuild")) {
                reloadConfig();
                y = getConfig().getInt("y", 100);
                loadModes();
                build();
                sender.sendMessage(Component.text("Hub rebuilt.", NamedTextColor.GREEN));
            } else sender.sendMessage(Component.text("/hubadmin rebuild", NamedTextColor.GRAY));
            return true;
        }
        if (sender instanceof Player p) openMenu(p);
        return true;
    }

    /** An empty world: the plugin builds the platform. */
    static final class Empty extends ChunkGenerator {
        @Override
        public boolean shouldGenerateNoise() {
            return false;
        }

        @Override
        public boolean shouldGenerateSurface() {
            return false;
        }

        @Override
        public boolean shouldGenerateCaves() {
            return false;
        }

        @Override
        public boolean shouldGenerateDecorations() {
            return false;
        }

        @Override
        public boolean shouldGenerateMobs() {
            return false;
        }

        @Override
        public boolean shouldGenerateStructures() {
            return false;
        }

        @Override
        public BiomeProvider getDefaultBiomeProvider(WorldInfo info) {
            return new BiomeProvider() {
                @Override
                public Biome getBiome(WorldInfo i, int x, int y, int z) {
                    return Biome.PLAINS;
                }

                @Override
                public List<Biome> getBiomes(WorldInfo i) {
                    return List.of(Biome.PLAINS);
                }
            };
        }

        @Override
        public Location getFixedSpawnLocation(World w, Random r) {
            return new Location(w, 0.5, 101, 4.5);
        }
    }
}
