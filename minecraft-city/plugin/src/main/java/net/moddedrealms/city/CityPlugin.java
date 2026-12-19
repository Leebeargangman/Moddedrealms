package net.moddedrealms.city;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Realm City: building designs (fixed once by an admin, every building of the design follows), furniture you can sit
 * on, cars with opening doors, interiors and engine sounds, and NPC traffic on an admin-drawn road network.
 */
public final class CityPlugin extends JavaPlugin implements Listener {

    NamespacedKey kKind, kModel, kBuilding, kLink, kHeight, kTool, kCar, kDoor, kInteriorLot;
    Catalog catalog;
    Furniture furniture;
    Designs designs;
    Editor editor;
    Survey survey;
    CityPlan city;
    CityBuilder builder;
    Lots lots;
    Interiors interiors;
    Cars cars;
    Roads roads;
    Traffic traffic;
    Money money;
    Jobs jobs;
    Phone phone;
    Licences licences;
    Rides rides;
    Buses buses;
    Pedestrians pedestrians;
    Services services;
    Guns guns;
    Police police;
    Crime crime;
    Fingerprints prints;
    Fuel fuel;
    Scooters scooters;
    Wrecks wrecks;
    Theft theft;
    Insurance insurance;
    Autopilot autopilot;
    Signals signals;
    Navigation navigation;
    Medical medical;
    Ambulance ambulance;
    private int ticks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        kKind = key("kind");
        kModel = key("model");
        kBuilding = key("building");
        kLink = key("link");
        kHeight = key("height");
        kTool = key("tool");
        kCar = key("car");
        kDoor = key("door");
        kInteriorLot = key("interior_lot");
        catalog = new Catalog(this);
        furniture = new Furniture(this);
        editor = new Editor(this);
        designs = new Designs(this);
        survey = new Survey(this);
        lots = new Lots(this);
        interiors = new Interiors(this);
        city = new CityPlan(this);
        builder = new CityBuilder(this, city);
        cars = new Cars(this);
        roads = new Roads(this);
        traffic = new Traffic(this);
        money = new Money(this);
        jobs = new Jobs(this);
        phone = new Phone(this);
        licences = new Licences(this);
        rides = new Rides(this);
        buses = new Buses(this);
        pedestrians = new Pedestrians(this);
        services = new Services(this);
        guns = new Guns(this);
        police = new Police(this);
        crime = new Crime(this);
        prints = new Fingerprints(this);
        fuel = new Fuel(this);
        scooters = new Scooters(this);
        wrecks = new Wrecks(this);
        theft = new Theft(this);
        insurance = new Insurance(this);
        autopilot = new Autopilot(this);
        signals = new Signals(this);
        navigation = new Navigation(this);
        medical = new Medical(this);
        ambulance = new Ambulance(this);
        var pm = getServer().getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(editor, this);
        pm.registerEvents(cars, this);
        pm.registerEvents(roads, this);
        pm.registerEvents(jobs, this);
        pm.registerEvents(phone, this);
        pm.registerEvents(licences, this);
        pm.registerEvents(rides, this);
        pm.registerEvents(buses, this);
        pm.registerEvents(pedestrians, this);
        pm.registerEvents(services, this);
        pm.registerEvents(guns, this);
        pm.registerEvents(crime, this);
        pm.registerEvents(prints, this);
        pm.registerEvents(scooters, this);
        getCommand("scooter").setExecutor(scooters);
        getCommand("scooter").setTabCompleter(scooters);
        pm.registerEvents(police, this);
        pm.registerEvents(medical, this);
        for (String c : new String[]{"police", "plead"}) {
            var pc = getCommand(c);
            pc.setExecutor(police);
            pc.setTabCompleter(police);
        }
        getCommand("licence").setExecutor(licences);
        getCommand("licence").setTabCompleter(licences);
        getCommand("taxi").setExecutor(rides);
        getCommand("taxi").setTabCompleter(rides);
        getCommand("bus").setExecutor(buses);
        getCommand("bus").setTabCompleter(buses);
        for (String c : new String[]{"phone", "job", "money", "pay"}) {
            var pc = getCommand(c);
            pc.setExecutor(phone);
            pc.setTabCompleter(phone);
        }
        CityCommand cmd = new CityCommand(this);
        for (String c : new String[]{"design", "car", "roads", "traffic", "city"}) {
            var pc = getCommand(c);
            pc.setExecutor(cmd);
            pc.setTabCompleter(cmd);
        }
        // leftovers from a crash: car parts and seat stands are never saved, but be sure
        for (var w : getServer().getWorlds())
            for (Entity e : w.getEntities()) {
                String k = e.getPersistentDataContainer().get(kKind, PersistentDataType.STRING);
                if (k != null && (k.startsWith("car") || k.equals("driver") || k.equals("passenger") || k.equals(Pedestrians.KIND) || k.equals(Police.OFFICER) || k.equals(Police.SUSPECT) || k.equals(Furniture.KIND_SEAT_STAND) || k.equals(Buses.KIND) || k.equals(Furniture.KIND_EDIT_HIT))) e.remove();
            }
        // furniture left over from buildings that were taken down goes (and more as chunks load: onEntitiesLoad)
        for (var w : getServer().getWorlds()) furniture.clearStrays(w.getEntities());
        designs.queueOutdated();
        getServer().getScheduler().runTaskTimer(this, this::tick, 1, 1);
        getLogger().info(catalog.models.size() + " furniture models, " + catalog.colours.size() + " car colours, "
                + cars.cars.size() + " cars, " + roads.graphs.values().stream().mapToInt(g -> g.nodes.size()).sum() + " road points");
    }

    @Override
    public void onDisable() {
        if (ambulance != null) ambulance.shutdown();
        if (medical != null) medical.shutdown();
        if (police != null) police.shutdown();
        if (crime != null) crime.shutdown();
        if (guns != null) guns.clear();
        if (autopilot != null) autopilot.shutdown();
        if (signals != null) signals.clear();
        if (jobs != null) jobs.shutdown();
        if (licences != null) licences.shutdown();
        if (rides != null) rides.shutdown();
        if (buses != null) buses.shutdown();
        if (money != null) money.save();
        if (editor != null) editor.shutdown();
        if (traffic != null) traffic.clear();
        if (pedestrians != null) pedestrians.clear();
        if (scooters != null) scooters.shutdown();
        if (cars != null) cars.shutdown();
        if (prints != null) prints.save();
        if (furniture != null) furniture.shutdown();
        if (designs != null) {
            designs.markDirty();
            designs.saveBuildings();
        }
    }

    private NamespacedKey key(String k) {
        return new NamespacedKey(this, k);
    }

    int ticks() {
        return ticks;
    }

    private void tick() {
        ticks++;
        designs.tick();
        interiors.tick();
        cars.tick(ticks);
        traffic.tick(ticks);
        pedestrians.tick(ticks);
        guns.tick();
        medical.tick();
        police.tick(ticks);
        if (ticks % 10 == 0) crime.tick(ticks);
        if (ticks % 10 == 0) roads.show();
        if (ticks % 10 == 5) city.tick();
        if (ticks % 10 == 0) jobs.tick();
        if (ticks % 10 == 0) licences.tick();
        if (ticks % 10 == 0) rides.tick();
        if (ticks % 10 == 3) buses.tick();
        if (ticks % 10 == 7) ambulance.tick();
        if (ticks % 200 == 0) {
            money.save();
            prints.save();
        }
        builder.tick();
        if (ticks % 20 == 0) consoleIn();
        if (ticks % 20 == 0) scooters.tick();
        if (ticks % 5 == 0) wrecks.tick(ticks);
        if (ticks % 5 == 2) autopilot.tick(ticks);
        if (ticks % 2 == 0) signals.tick(ticks);
        jobs.towTick();
        if (ticks % 5 == 0) theft.tick(ticks);
        if (ticks % 400 == 7) insurance.tick();
        if (ticks % 20 == 0) furniture.tick();
        if (ticks % 600 == 0) designs.saveBuildings();
    }

    /** Lines written to plugins/ModdedrealmsCity/console.in run as console commands (for deploy scripts). */
    private void consoleIn() {
        java.io.File f = new java.io.File(getDataFolder(), "console.in");
        if (!f.exists()) return;
        try {
            java.util.List<String> lines = java.nio.file.Files.readAllLines(f.toPath());
            f.delete();
            for (String l : lines) if (!l.isBlank()) {
                getLogger().info("console.in: " + l);
                getServer().dispatchCommand(getServer().getConsoleSender(), l.trim());
            }
        } catch (Exception e) {
            getLogger().warning("console.in: " + e.getMessage());
        }
    }

    void tell(CommandSender s, String msg) {
        s.sendMessage(Component.text("[City] ", NamedTextColor.GOLD).append(Component.text(msg, NamedTextColor.YELLOW)));
    }

    void deny(CommandSender s, String msg) {
        s.sendMessage(Component.text("[City] ", NamedTextColor.GOLD).append(Component.text(msg, NamedTextColor.RED)));
    }

    /** A driver moves with the car: no fall damage when they get out. */
    void guard(Player p) {
        p.setFallDistance(0);
    }

    // ---------------------------------------------------------------------------------------------- events

    /** Right-click a seat to sit (after the editor has had its say). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onSeat(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Interaction box)) return;
        if (!Furniture.KIND_SEAT.equals(furniture.kind(box))) return;
        if (furniture.sit(e.getPlayer(), box)) e.setCancelled(true);
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        designs.chunkLoaded(e.getChunk());
    }

    /** A chunk's entities loaded: furniture there that no building owns any more goes (next tick), and so do the farm
     *  animals world generation scattered over the city (cows in the street). */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        List<Entity> mine = new ArrayList<>();
        List<Entity> strays = new ArrayList<>();
        for (Entity x : e.getEntities()) {
            if ((x instanceof ItemDisplay || x instanceof Interaction) && furniture.kind(x) != null) mine.add(x);
            else if (strayAnimal(x)) strays.add(x);
        }
        if (!mine.isEmpty()) getServer().getScheduler().runTask(this, () -> furniture.clearStrays(mine));
        if (!strays.isEmpty()) getServer().getScheduler().runTask(this, () -> { for (Entity x : strays) if (x.isValid()) x.remove(); });
    }

    private static final java.util.Set<org.bukkit.entity.EntityType> FARM_ANIMALS = java.util.EnumSet.of(
            org.bukkit.entity.EntityType.COW, org.bukkit.entity.EntityType.SHEEP, org.bukkit.entity.EntityType.PIG,
            org.bukkit.entity.EntityType.CHICKEN, org.bukkit.entity.EntityType.HORSE, org.bukkit.entity.EntityType.DONKEY,
            org.bukkit.entity.EntityType.MULE, org.bukkit.entity.EntityType.RABBIT, org.bukkit.entity.EntityType.LLAMA,
            org.bukkit.entity.EntityType.GOAT, org.bukkit.entity.EntityType.MOOSHROOM);

    /** A wild farm animal (config animals.clear-wild, on by default): not named, on a lead, tamed or ridden. */
    private boolean strayAnimal(Entity x) {
        if (!FARM_ANIMALS.contains(x.getType()) || !getConfig().getBoolean("animals.clear-wild", true)) return false;
        if (x.customName() != null || !x.getPassengers().isEmpty()) return false;
        if (x instanceof org.bukkit.entity.LivingEntity le && le.isLeashed()) return false;
        return !(x instanceof org.bukkit.entity.Tameable t && t.isTamed());
    }

    /** No new wild farm animals either (world generation puts them in every new chunk, whatever the gamerule says). */
    @EventHandler
    public void onAnimalSpawn(org.bukkit.event.entity.CreatureSpawnEvent e) {
        var why = e.getSpawnReason();
        if (FARM_ANIMALS.contains(e.getEntityType()) && getConfig().getBoolean("animals.clear-wild", true)
                && (why == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CHUNK_GEN || why == org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL))
            e.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        String url = getConfig().getString("resource-pack.url", "");
        if (url == null || url.isBlank()) return;
        String sha1 = getConfig().getString("resource-pack.sha1", "");
        boolean required = getConfig().getBoolean("resource-pack.required", false);
        getServer().getScheduler().runTaskLater(this, () -> {
            if (e.getPlayer().isOnline()) e.getPlayer().setResourcePack(url, sha1 == null || sha1.isBlank() ? null : sha1,
                    required, Component.text("Realm City models, furniture and car sounds"));
        }, 20);
    }
}
