package net.moddedrealms.city;

import com.google.gson.Gson;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** City injuries. The clock runs only while playing. Death still goes through Services and Police. */
final class Medical implements Listener {
    private enum Part {
        HEAD, TORSO, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG;

        boolean arm() { return this == LEFT_ARM || this == RIGHT_ARM; }
        boolean leg() { return this == LEFT_LEG || this == RIGHT_LEG; }
        String label() { return name().toLowerCase(Locale.ROOT).replace('_', ' '); }
    }

    private enum Supply {
        FIELD_DRESSING("Field Dressing", "Stops the worst bleed or revives someone."),
        TOURNIQUET("Tourniquet", "Stops all arm and leg bleeding."),
        SURGICAL_KIT("Surgical Kit", "Fully heals wounds and revives someone."),
        MORPHINE("Morphine", "Temporarily eases a limp and dim vision."),
        TRANSFUSION("Transfusion", "Replaces lost blood.");

        final String label, help;
        Supply(String label, String help) {
            this.label = label;
            this.help = help;
        }
        String id() { return name().toLowerCase(Locale.ROOT); }
        String key(String setting) { return "items." + id() + "." + setting; }
    }

    private static final class Wounds {
        EnumSet<Part> injured = EnumSet.noneOf(Part.class);
        EnumMap<Part, Double> bleeding = new EnumMap<>(Part.class);
        EnumMap<Part, Integer> clotTicks = new EnumMap<>(Part.class);
        double blood = 100;
        boolean heart, lung, spine;
        int remaining, relief, ambulanceTicks;
        transient UUID downedBy;
        transient int downedAt, sneak;
        transient BossBar bar;
        transient boolean prone;

        void stopBleed(Part part) {
            bleeding.remove(part);
            clotTicks.remove(part);
        }

        boolean down() { return remaining > 0; }
        boolean crawl() { return spine || injured.contains(Part.LEFT_LEG) && injured.contains(Part.RIGHT_LEG); }
        boolean limp() { return injured.contains(Part.LEFT_LEG) || injured.contains(Part.RIGHT_LEG); }
        boolean armsOut() { return injured.contains(Part.LEFT_ARM) && injured.contains(Part.RIGHT_ARM); }
    }

    private record Treatment(Player medic, Player patient, Supply item, int slot, Location start, int end) {}

    private final CityPlugin plugin;
    private final NamespacedKey supply, saved;
    private final Map<UUID, Wounds> wounds = new HashMap<>();
    private final Map<UUID, Treatment> treating = new HashMap<>();
    private final Gson gson = new Gson();

    Medical(CityPlugin plugin) {
        this.plugin = plugin;
        supply = new NamespacedKey(plugin, "medical");
        saved = new NamespacedKey(plugin, "wounds");
    }

    private double cfg(String key) { return Math.max(0, plugin.getConfig().getDouble("medical." + key)); }
    private int ticks(String key) { return Math.max(1, (int) Math.round(20 * cfg(key))); }
    boolean enabled() { return plugin.getConfig().getBoolean("medical.enabled", true); }

    private boolean active(Player p) {
        return enabled() && p.isOnline() && !p.isDead() && p.getWorld() == plugin.city.world()
                && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    private Wounds get(Player p) { return wounds.get(p.getUniqueId()); }

    boolean isDowned(Player p) {
        Wounds w = get(p);
        return w != null && w.down();
    }

    /** Count the pause once per collapse, across retries and replacement crews. */
    boolean canWaitForAmbulance(Player p) {
        Wounds w = get(p);
        return w != null && w.down() && w.ambulanceTicks < ticks("ambulance.max-wait-seconds");
    }

    /** The player who landed the downing hit, or null for other causes and after revival. */
    UUID downedBy(Player p) {
        Wounds w = get(p);
        return w != null && w.down() ? w.downedBy : null;
    }

    boolean canFight(Player p) {
        Wounds w = get(p);
        return w == null || !(w.down() || w.armsOut());
    }

    boolean canUseTwoHanded(Player p) {
        Wounds w = get(p);
        return w == null || !(w.down() || w.injured.contains(Part.LEFT_ARM) || w.injured.contains(Part.RIGHT_ARM));
    }

    String summary(Player p) {
        Wounds w = get(p);
        if (w == null) return "No injuries";
        List<String> bits = new ArrayList<>();
        if (w.down()) bits.add("Down " + seconds(w.remaining) + "s");
        if (!w.bleeding.isEmpty()) bits.add("Bleeding: " + w.bleeding.keySet().stream().map(Part::label).collect(Collectors.joining(", ")));
        else if (!w.injured.isEmpty()) bits.add("Wounded: " + w.injured.stream().map(Part::label).collect(Collectors.joining(", ")));
        if (w.heart) bits.add("heart");
        if (w.lung) bits.add("lung");
        if (w.spine) bits.add("spine");
        bits.add("Blood " + Math.round(w.blood) + "%");
        return String.join(" • ", bits);
    }

    private int seconds(int ticks) { return (int) Math.ceil(ticks / 20.0); }

    /** Called after a hit gets through. A lethal hit may already have put the patient down. */
    void wound(Player p, String part, double damage, String cause) {
        if (!active(p) || !(damage > 0) || !Double.isFinite(damage)) return;
        Part hit;
        if (part == null) hit = Part.values()[ThreadLocalRandom.current().nextInt(Part.values().length)];
        else try {
            hit = Part.valueOf(part.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            plugin.getLogger().warning("Unknown wound location " + part + " from " + cause);
            return;
        }
        Wounds w = wounds.computeIfAbsent(p.getUniqueId(), id -> new Wounds());
        boolean fresh = w.injured.add(hit);
        double scale = Math.min(cfg("bleeding.max-scale"), Math.max(cfg("bleeding.min-scale"),
                damage / Math.max(Double.MIN_NORMAL, cfg("bleeding.damage-unit"))));
        double rate = scale * cfg("bleeding." + (hit.arm() ? "arm" : hit.leg() ? "leg" : hit.label()));
        if (w.bleeding.containsKey(hit)) rate *= cfg("bleeding.repeat-scale");
        if (hit == Part.TORSO) {
            double roll = ThreadLocalRandom.current().nextDouble();
            if ((roll -= cfg("heart-chance")) < 0) {
                w.heart = true;
                rate += cfg("bleeding.heart-extra");
            } else if ((roll -= cfg("spine-chance")) < 0) w.spine = true;
            else if (roll < cfg("lung-chance")) {
                w.lung = true;
                rate += cfg("bleeding.lung-extra");
            }
        }
        double loss = Math.min(cfg("bleeding.max-per-part"), w.bleeding.getOrDefault(hit, 0.0) + rate);
        if (loss > 0) {
            w.bleeding.put(hit, loss);
            if ((hit.arm() || hit.leg()) && loss <= cfg("bleeding.clot-max"))
                w.clotTicks.put(hit, ticks("bleeding.clot-seconds"));
            else w.clotTicks.remove(hit);
        }
        if (fresh && hit.arm()) plugin.deny(p, w.armsOut() ? "Both arms hit. You can't fight." : "Arm hit. Sidearms only.");
        if (fresh && hit.leg()) plugin.deny(p, w.crawl() ? "Both legs hit. You can only crawl." : "Leg hit. You're limping.");
        if (fresh && w.injured.size() == 1) plugin.tell(p, "Right-click with a Field Dressing to stop bleeding or a Surgical Kit to heal.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void damage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !active(p)) return;
        switch (e.getCause()) {
            case KILL, SUICIDE, VOID, WORLD_BORDER -> { return; }
            default -> {}
        }
        if (isDowned(p)) {
            e.setCancelled(true);
            return;
        }
        double damage = e.getFinalDamage();
        if (damage >= cfg("min-impact")) switch (e.getCause()) {
            case FALL -> wound(p, ThreadLocalRandom.current().nextBoolean() ? "left_leg" : "right_leg", damage, "fall");
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION -> wound(p, null, damage, "explosion");
            default -> {}
        }
        if (damage < p.getHealth()) return;
        e.setCancelled(true);
        Player attacker = null;
        if (e instanceof EntityDamageByEntityEvent hit) {
            if (hit.getDamager() instanceof Player direct) attacker = direct;
            else if (hit.getDamager() instanceof Projectile shot && shot.getShooter() instanceof Player shooter)
                attacker = shooter;
        }
        down(p, wounds.computeIfAbsent(p.getUniqueId(), id -> new Wounds()), attacker);
    }

    @EventHandler(ignoreCancelled = true)
    public void heal(EntityRegainHealthEvent e) {
        if (e.getEntity() instanceof Player p && isDowned(p)) e.setCancelled(true);
    }

    private void sound(Player p, String name) {
        p.getWorld().playSound(p.getLocation(), "realmcity:medical." + name, SoundCategory.PLAYERS,
                (float) cfg("sound-volume"), 1f);
    }

    private void pose(Player p, Wounds w) {
        boolean prone = (w.down() || w.crawl()) && !p.isInsideVehicle();
        if (prone != w.prone) {
            p.setPose(prone ? Pose.SWIMMING : Pose.STANDING, prone);
            w.prone = prone;
        }
    }

    private double downHealth(Player p) {
        return Math.min(maxHealth(p), Math.max(1, cfg("down-health")));
    }

    private void down(Player p, Wounds w, Player attacker) {
        w.downedBy = attacker != null && attacker != p ? attacker.getUniqueId() : null;
        w.downedAt = plugin.ticks();
        w.remaining = ticks("bleed-out-seconds");
        w.ambulanceTicks = 0;
        treating.remove(p.getUniqueId());
        p.closeInventory();
        p.setHealth(downHealth(p));
        p.setFireTicks(0);
        pose(p, w);
        p.showTitle(Title.title(Component.text("DOWNED", NamedTextColor.DARK_RED),
                Component.text("Wait for help or hold sneak to give up", NamedTextColor.WHITE)));
        sound(p, "down");
        double radius = cfg("alert-radius");
        for (Player other : p.getWorld().getPlayers())
            if (other != p && other.getLocation().distanceSquared(p.getLocation()) <= radius * radius)
                plugin.tell(other, p.getName() + " is down! Right-click them with a Field Dressing or Surgical Kit.");
    }

    private void giveUp(Player p, Wounds w) {
        Player killer = w.downedBy == null ? null : plugin.getServer().getPlayer(w.downedBy);
        plugin.police.bleedOut(p, w.downedAt);
        clear(p);
        if (killer != null && killer.isOnline()) p.setKiller(killer);
        p.setHealth(0);
    }

    private double maxHealth(Player p) { return p.getAttribute(Attribute.MAX_HEALTH).getValue(); }

    /** Cuffs prevent self-treatment. Stop every bleed but keep the injuries and partial revival health. */
    void stabilise(Player p) {
        Wounds w = get(p);
        if (w == null || !w.down()) return;
        w.bleeding.clear();
        w.clotTicks.clear();
        revive(p, null, false);
    }

    /** A dressing stops one bleed. A surgical kit (or full paramedic treatment) restores everything. */
    void revive(Player p, Player by, boolean full) {
        if (!active(p)) return;
        Wounds w = get(p);
        boolean down = w != null && w.down();
        if (full) {
            clear(p);
            p.setHealth(maxHealth(p));
        } else {
            if (w == null) return;
            w.bleeding.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).ifPresent(w::stopBleed);
            if (!down) return;
            plugin.ambulance.cancel(p);
            w.downedBy = null;
            w.downedAt = w.sneak = w.remaining = 0;
            w.blood = Math.min(100, Math.max(w.blood, cfg("revive-blood")));
            p.setHealth(Math.min(maxHealth(p), Math.max(1, cfg("revive-health"))));
            pose(p, w);
        }
        if (down) {
            p.showTitle(Title.title(Component.text("BACK UP", NamedTextColor.GREEN),
                    Component.text("Treated by " + (by == null ? "a paramedic" : by.getName()))));
            sound(p, "revive");
        }
    }

    private ItemStack item(Supply kind, String hint) {
        ItemStack it = Phone.icon(Material.PAPER, kind.label, NamedTextColor.GREEN, kind.help, hint);
        it.editMeta(m -> {
            m.setItemModel(new NamespacedKey("realmcity", kind.id()));
            m.getPersistentDataContainer().set(supply, PersistentDataType.STRING, kind.id());
        });
        return it;
    }

    private Supply kind(ItemStack it) {
        if (it == null || it.getType() != Material.PAPER) return null;
        String id = it.getPersistentDataContainer().get(supply, PersistentDataType.STRING);
        if (id != null) for (Supply k : Supply.values()) if (k.id().equals(id)) return k;
        return null;
    }

    private boolean available(Player p) {
        return active(p) && !isDowned(p) && !plugin.police.isHeld(p);
    }

    void openPharmacy(Player p) {
        if (!available(p)) {
            plugin.deny(p, "You can't use the pharmacy right now.");
            return;
        }
        Phone.Screen s = plugin.phone.screen("Pharmacy");
        int slot = 11;
        for (Supply k : Supply.values()) {
            long price = plugin.getConfig().getLong("medical." + k.key("price"), -1);
            if (price < 0) continue;
            plugin.phone.set(s, slot++, item(k, "Buy one for " + Money.fmt(price)), () -> {
                // Phone actions are scheduled for the following tick.
                if (!available(p) || p.getOpenInventory().getTopInventory().getHolder(false) != s) return;
                if (p.getInventory().firstEmpty() < 0) plugin.deny(p, "Free an inventory slot first.");
                else if (!plugin.money.take(p, price)) plugin.deny(p, "You need " + Money.fmt(price) + ".");
                else {
                    p.getInventory().addItem(item(k, "Right-click to use on yourself or another player."));
                    plugin.tell(p, "Bought " + k.label + " for " + Money.fmt(price) + ".");
                }
            });
        }
        plugin.phone.set(s, 26, Phone.icon(Material.ARROW, "Back", NamedTextColor.WHITE), () -> {
            if (available(p)) plugin.phone.open(p);
        });
        p.openInventory(s.inv);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void self(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (isDowned(p)) {
            e.setCancelled(true);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick() || !active(p)) return;
        Supply k = kind(e.getItem());
        if (k == null) return;
        e.setCancelled(true);
        start(p, p, k);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void other(PlayerInteractEntityEvent e) {
        Player p = e.getPlayer();
        if (isDowned(p)) {
            e.setCancelled(true);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Player patient) || !active(p)) return;
        Supply k = kind(p.getInventory().getItemInMainHand());
        if (k == null) return;
        e.setCancelled(true);
        start(p, patient, k);
    }

    private boolean useful(Player p, Supply k) {
        Wounds w = get(p);
        if (k == Supply.SURGICAL_KIT) return w != null || p.getHealth() < maxHealth(p);
        if (w == null) return false;
        return switch (k) {
            case FIELD_DRESSING -> w.down() || !w.bleeding.isEmpty();
            case TOURNIQUET -> w.bleeding.keySet().stream().anyMatch(part -> part.arm() || part.leg());
            case MORPHINE -> !w.down() && w.relief == 0 && (w.limp() || w.spine || w.lung || w.blood < cfg("low-blood"));
            case TRANSFUSION -> w.blood < 100;
            default -> false;
        };
    }

    private void start(Player medic, Player patient, Supply k) {
        if (!available(medic) || !active(patient) || treating.containsKey(medic.getUniqueId())) return;
        if (!useful(patient, k)) {
            plugin.deny(medic, k.label + " isn't needed right now.");
            return;
        }
        int end = plugin.ticks() + ticks(k.key(medic == patient ? "self" : "other"));
        treating.put(medic.getUniqueId(), new Treatment(medic, patient, k, medic.getInventory().getHeldItemSlot(), medic.getLocation(), end));
        plugin.tell(medic, "Using " + k.label + " on " + patient.getName() + ". Stay still.");
    }

    private void treat(Treatment t) {
        Player m = t.medic, p = t.patient;
        ItemStack hand = m.getInventory().getItemInMainHand();
        double reach = cfg("treatment-reach"), movement = cfg("treatment-movement");
        if (!available(m) || !active(p) || t.start.getWorld() != m.getWorld() || p.getWorld() != m.getWorld()
                || m.getLocation().distanceSquared(t.start) > movement * movement
                || m.getLocation().distanceSquared(p.getLocation()) > reach * reach
                || m.getInventory().getHeldItemSlot() != t.slot || kind(hand) != t.item || !useful(p, t.item)) {
            treating.remove(m.getUniqueId());
            plugin.deny(m, "Treatment stopped. No supplies used.");
            return;
        }
        int left = t.end - plugin.ticks();
        if (left > 0) {
            if (left % 20 == 0) m.sendActionBar(Component.text(t.item.label + " • " + seconds(left) + "s", NamedTextColor.GREEN));
            return;
        }
        treating.remove(m.getUniqueId());
        hand.setAmount(hand.getAmount() - 1);
        Wounds w = get(p);
        switch (t.item) {
            case FIELD_DRESSING -> revive(p, m, false);
            case SURGICAL_KIT -> revive(p, m, true);
            case TOURNIQUET -> {
                w.bleeding.keySet().removeIf(part -> part.arm() || part.leg());
                w.clotTicks.clear();
            }
            case MORPHINE -> w.relief = ticks("morphine-seconds");
            case TRANSFUSION -> w.blood = Math.min(100, w.blood + cfg("transfusion-blood"));
        }
        sound(p, t.item == Supply.MORPHINE || t.item == Supply.TRANSFUSION ? "inject" : "bandage");
        plugin.tell(m, "Applied " + t.item.label + ". " + summary(p));
        if (m != p) plugin.tell(p, m.getName() + " treated you with a " + t.item.label + ".");
    }

    /** Run every tick. Only injured players and treatments in progress need work. */
    void tick() {
        if (!treating.isEmpty()) for (Treatment t : List.copyOf(treating.values())) treat(t);
        if (wounds.isEmpty()) return;
        int interval = Math.max(1, (int) cfg("status-interval-ticks"));
        // Death events run synchronously and remove the patient's entry.
        for (UUID id : List.copyOf(wounds.keySet())) {
            Player p = plugin.getServer().getPlayer(id);
            Wounds w = wounds.get(id);
            if (w == null || p == null) continue;
            if (!active(p)) {
                clear(p);
                continue;
            }
            if (w.down()) {
                w.sneak = p.isSneaking() ? w.sneak + 1 : 0;
                if (plugin.ambulance.coming(p)) w.ambulanceTicks++;
                else w.remaining--;
                if (w.remaining <= 0 || w.sneak >= ticks("give-up-seconds")) {
                    giveUp(p, w);
                    continue;
                }
            }
            if (w.relief > 0) w.relief--;
            if (plugin.ticks() % interval == 0) update(p, w, interval);
        }
    }

    private void update(Player p, Wounds w, int interval) {
        // Once down, give rescuers the full countdown even if blood loss caused the collapse.
        if (!w.down()) {
            double loss = 0;
            for (double rate : w.bleeding.values()) loss += rate;
            w.blood = Math.clamp(w.blood + (loss > 0 ? -loss : cfg("bleeding.recovery")) * interval / 20, 0, 100);
            // A new hit restarts just that limb's timer. Clotting leaves the injury in place.
            w.clotTicks.entrySet().removeIf(entry -> {
                int left = entry.getValue() - interval;
                if (left <= 0) {
                    w.bleeding.remove(entry.getKey());
                    return true;
                }
                entry.setValue(left);
                return false;
            });
            if (w.blood <= 0) down(p, w, null);
            else if (w.injured.isEmpty() && w.blood == 100) {
                clear(p);
                return;
            }
        }
        pose(p, w);
        if (w.down()) {
            // Some health changes (e.g. world difficulty changes) bypass regain events.
            if (p.getHealth() > downHealth(p)) p.setHealth(downHealth(p));
        } else {
            int level = (int) (w.crawl() ? cfg(w.relief > 0 ? "eased-crawl" : "crawl")
                    : w.relief == 0 && (w.limp() || w.lung) ? cfg("limp") : 0);
            // Short effects expire on their own. Don't strip other plugins' or police effects.
            if (level > 0) p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, interval + 1, level - 1, true, false, false));
            if (w.relief == 0 && w.blood < cfg("low-blood") && plugin.ticks() % ticks("darkness-interval-seconds") < interval)
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, ticks("darkness-seconds"), 0, true, false, false));
        }
        String label = w.down() ? (plugin.ambulance.coming(p) ? "Down • Ambulance coming" : "Down " + seconds(w.remaining) + "s") + " • Hold sneak to give up " + seconds(ticks("give-up-seconds") - w.sneak) + "s"
                : summary(p) + (w.relief > 0 ? " • Morphine" : "");
        Component title = Component.text(label, NamedTextColor.RED);
        float progress = w.down() ? Math.min(1f, (float) w.remaining / ticks("bleed-out-seconds")) : (float) (w.blood / 100);
        if (w.bar == null) {
            w.bar = BossBar.bossBar(title, progress, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
            p.showBossBar(w.bar);
        } else w.bar.name(title).progress(progress);
    }

    @EventHandler(ignoreCancelled = true)
    public void move(PlayerMoveEvent e) {
        if (!e.hasChangedPosition() || !isDowned(e.getPlayer()) || e.getPlayer().isInsideVehicle()) return;
        Location from = e.getFrom(), to = e.getTo();
        // Allow looking around and falling. Teleports (hospital, arrest) have a separate event.
        if (from.getX() != to.getX() || from.getZ() != to.getZ() || to.getY() > from.getY())
            e.setTo(new Location(from.getWorld(), from.getX(), Math.min(from.getY(), to.getY()), from.getZ(), to.getYaw(), to.getPitch()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void attack(PrePlayerAttackEntityEvent e) {
        if (!canFight(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void dig(BlockBreakEvent e) {
        if (isDowned(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void drop(PlayerDropItemEvent e) {
        if (isDowned(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void swap(PlayerSwapHandItemsEvent e) {
        if (isDowned(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void eat(PlayerItemConsumeEvent e) {
        if (isDowned(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void click(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && isDowned(p)) e.setCancelled(true);
    }

    @EventHandler
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && isDowned(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void command(PlayerCommandPreprocessEvent e) {
        if (!isDowned(e.getPlayer())) return;
        // Phone must show only the ambulance call while down. Court pleas are still allowed.
        String cmd = e.getMessage().split(" ", 2)[0];
        if (!cmd.equalsIgnoreCase("/phone") && !cmd.equalsIgnoreCase("/plead")) e.setCancelled(true);
    }

    private void clear(Player p) {
        Wounds w = wounds.remove(p.getUniqueId());
        if (w == null) return;
        plugin.ambulance.cancel(p);
        if (w.bar != null) p.hideBossBar(w.bar);
        if (w.prone) p.setPose(Pose.STANDING, false);
    }

    private void leave(Player p, boolean save) {
        treating.values().removeIf(t -> t.medic == p || t.patient == p);
        if (save && get(p) != null) p.getPersistentDataContainer().set(saved, PersistentDataType.STRING, gson.toJson(get(p)));
        else p.getPersistentDataContainer().remove(saved);
        clear(p);
    }

    private void restore(Player p) {
        String data = p.getPersistentDataContainer().get(saved, PersistentDataType.STRING);
        if (data == null) return;
        p.getPersistentDataContainer().remove(saved);
        if (!active(p)) return;
        try {
            Wounds w = gson.fromJson(data, Wounds.class);
            wounds.put(p.getUniqueId(), w);
            // A player may regenerate before the join listener runs.
            if (w.down()) {
                w.downedAt = plugin.ticks();
                p.setHealth(downHealth(p));
            }
            pose(p, w);
        } catch (RuntimeException ex) {
            clear(p);
            plugin.getLogger().warning("Can't restore injuries for " + p.getName() + ": " + ex.getMessage());
        }
    }

    @EventHandler
    public void join(PlayerJoinEvent e) { restore(e.getPlayer()); }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Wounds w = get(p);
        if (w != null && w.down() && !p.isDead()) giveUp(p, w);
        leave(p, true);
    }

    @EventHandler(ignoreCancelled = true)
    public void death(PlayerDeathEvent e) { leave(e.getPlayer(), false); }

    @EventHandler
    public void changeWorld(PlayerChangedWorldEvent e) { leave(e.getPlayer(), false); }

    void shutdown() {
        for (Player p : plugin.getServer().getOnlinePlayers()) leave(p, true);
    }
}
