package net.moddedrealms.box;

import com.destroystokyo.paper.event.player.PlayerElytraBoostEvent;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

/**
 * Nine elytra, from Wood (weakest, cheapest) to Obsidian (strongest, dearest). Each has a weight, a rocket speed,
 * how long a rocket lasts, durability and armour, and one thing of its own.
 *
 * <p>Weight is the player's gravity while gliding (a transient attribute modifier, so the client predicts it and it
 * feels smooth): light Wool sinks slowly and glides furthest; heavy Netherite and Obsidian drop fast and pick up far
 * more speed in a dive. Rockets stay vanilla (the client flies them), but how long one lasts is set on the firework,
 * and while it burns the server sets the player's velocity to the tier's rocket speed every tick: Wool cruises slowly
 * on one long rocket, Obsidian goes fastest but burns through rockets.
 *
 * <p>The look comes from the Box pack: every elytra carries a dyed_color and the pack makes the elytra wings and icon
 * dyeable. Without the pack they are normal elytra with their own names.
 */
final class Elytras implements Listener {

    enum Tier {
        WOOD("Wood", 0x9C6B3C, NamedTextColor.GOLD, 2, 1.00, 1.0, 1.45, 160, 1, 0, 0,
                "Regrows", "Mends itself while you stand on the ground"),
        STONE("Stone", 0x8A8A8A, NamedTextColor.GRAY, 8, 1.30, 0.75, 1.65, 320, 3, 0, 0.05,
                "Ground Slam", "Sneak while gliding to drop like a stone: the landing knocks back and hurts mobs"),
        WOOL("Wool", 0xF4F4F4, NamedTextColor.WHITE, 15, 0.55, 2.2, 1.30, 220, 1, 0, 0,
                "Featherlight", "Lightest: glides furthest, rockets last longest, no crash damage"),
        GOLD("Gold", 0xF5C431, NamedTextColor.YELLOW, 25, 0.90, 1.3, 1.80, 260, 2, 0, 0,
                "Lucky", "40% chance a rocket isn't used up"),
        IRON("Iron", 0xBFC7D0, NamedTextColor.WHITE, 40, 1.15, 0.95, 1.90, 480, 5, 1, 0.05,
                "Armoured", "Tough as a chestplate: half fall and crash damage"),
        COPPER("Copper", 0xD9773F, NamedTextColor.GOLD, 70, 1.00, 1.1, 2.00, 420, 4, 1, 0,
                "Spring Take-off", "Sneak + jump on the ground to spring into the sky, no rocket needed"),
        DIAMOND("Diamond", 0x4FE3D6, NamedTextColor.AQUA, 120, 1.20, 0.9, 2.30, 1000, 6, 2, 0.05,
                "Drill Wings", "Fly through mines you've unlocked and dig a tunnel (paid)"),
        NETHERITE("Netherite", 0x4A3F45, NamedTextColor.DARK_GRAY, 220, 1.45, 0.65, 2.70, 1700, 7, 3, 0.1,
                "Fireproof Ram", "No fire or lava damage, and flying into mobs hits them hard"),
        OBSIDIAN("Obsidian", 0x2E1A4F, NamedTextColor.DARK_PURPLE, 350, 1.65, 0.5, 3.10, 3200, 8, 4, 0.2,
                "Meteor", "Dive into the ground at speed: a blast that hurts mobs and blasts out mine blocks");

        final String label, perk, perkText;
        final int color, rank, durability, armour, toughness;
        final NamedTextColor text;
        /** gravity while gliding (x vanilla), how long a rocket lasts (x vanilla), speed on a rocket (blocks/tick; vanilla about 1.7) */
        final double gravity, rocketTime, speed, knockback;

        Tier(String label, int color, NamedTextColor text, int rank, double gravity, double rocketTime, double speed, int durability, int armour,
             int toughness, double knockback, String perk, String perkText) {
            this.label = label;
            this.color = color;
            this.text = text;
            this.rank = rank;
            this.gravity = gravity;
            this.rocketTime = rocketTime;
            this.speed = speed;
            this.durability = durability;
            this.armour = armour;
            this.toughness = toughness;
            this.knockback = knockback;
            this.perk = perk;
            this.perkText = perkText;
        }

        String title() {
            return label + " Elytra";
        }
    }

    private static final class State {
        Vector lastPos, vel = new Vector(), glideVel = new Vector();
        String world;
        boolean wasGliding;
        long boostUntil, springReady, slamReady, slamUntil, meteorReady, lockedMsg, glideFrom;
        boolean slamming;
        final Map<UUID, Long> rammed = new HashMap<>();
    }

    static final Launchers.Blast METEOR = new Launchers.Blast(4.5, 26, 3.4, 0, 0, false, 0, false, Material.OBSIDIAN, 1f);
    private static final boolean DEBUG = Boolean.getBoolean("box.debugelytra");

    private final BoxPlugin plugin;
    final NamespacedKey tierKey, weightKey, armourKey, toughKey, kbKey;
    private final Map<UUID, State> states = new HashMap<>();
    private long now;

    Elytras(BoxPlugin plugin) {
        this.plugin = plugin;
        tierKey = new NamespacedKey(plugin, "elytra");
        weightKey = new NamespacedKey(plugin, "elytra_weight");
        armourKey = new NamespacedKey(plugin, "elytra_armour");
        toughKey = new NamespacedKey(plugin, "elytra_toughness");
        kbKey = new NamespacedKey(plugin, "elytra_knockback");
    }

    // ---------------------------------------------------------------- items

    ItemStack elytra(Tier t) {
        ItemStack it = new ItemStack(Material.ELYTRA);
        it.editMeta(m -> {
            m.displayName(Component.text(t.title(), t.text, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(lore(t, false));
            m.getPersistentDataContainer().set(tierKey, PersistentDataType.STRING, t.name());
            if (m instanceof Damageable d) d.setMaxDamage(t.durability);
            m.addAttributeModifier(Attribute.ARMOR, new AttributeModifier(armourKey, t.armour, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.CHEST));
            if (t.toughness > 0)
                m.addAttributeModifier(Attribute.ARMOR_TOUGHNESS, new AttributeModifier(toughKey, t.toughness, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.CHEST));
            if (t.knockback > 0)
                m.addAttributeModifier(Attribute.KNOCKBACK_RESISTANCE, new AttributeModifier(kbKey, t.knockback, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.CHEST));
            if (t == Tier.OBSIDIAN || t == Tier.NETHERITE) m.setEnchantmentGlintOverride(true);
            m.setUnbreakable(false);
        });
        it.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(Color.fromRGB(t.color)));
        it.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay()
                .addHiddenComponents(DataComponentTypes.DYED_COLOR, DataComponentTypes.ATTRIBUTE_MODIFIERS).build());
        return it;
    }

    /** Fireworks for flying (flight 1, no stars: no bang, no damage). */
    ItemStack rockets(int amount) {
        ItemStack it = new ItemStack(Material.FIREWORK_ROCKET, amount);
        it.editMeta(FireworkMeta.class, m -> {
            m.setPower(1);
            m.displayName(Component.text("Flight Rocket", NamedTextColor.RED, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(t("Right-click while gliding for a boost", NamedTextColor.GRAY),
                    t("Light elytra need few, heavy ones need lots", NamedTextColor.DARK_GRAY)));
        });
        return it;
    }

    private static String bar(double v) { // 0..1 -> five squares
        int n = (int) Math.max(1, Math.min(5, Math.round(v * 5)));
        return "■".repeat(n) + "□".repeat(5 - n);
    }

    private List<Component> lore(Tier t, boolean shop) {
        List<Component> l = new ArrayList<>();
        l.add(t("Weight   " + bar((t.gravity - 0.4) / 1.3), NamedTextColor.GRAY).append(weightWord(t)));
        l.add(t("Speed    " + bar((t.speed - 1.1) / 2.0), NamedTextColor.GRAY));
        l.add(t("Glide     " + bar((2.0 - t.gravity) / 1.45), NamedTextColor.GRAY));
        l.add(t("Rockets  last " + (t.rocketTime >= 1 ? "x" + fmt(t.rocketTime) : fmt(t.rocketTime) + "x") + (t.rocketTime < 0.8 ? " (bring lots)" : t.rocketTime > 1.5 ? " (need few)" : ""),
                NamedTextColor.GRAY));
        l.add(t("Armour " + t.armour + (t.toughness > 0 ? " +" + t.toughness + " toughness" : "") + " • Durability " + t.durability, NamedTextColor.GRAY));
        l.add(t("★ " + t.perk + ": ", t.text).append(t(t.perkText, NamedTextColor.WHITE)));
        if (!shop) l.add(t("Wear it, jump, then jump again in the air to glide", NamedTextColor.DARK_GRAY));
        return l;
    }

    private static Component weightWord(Tier t) {
        String w = t.gravity < 0.7 ? "  very light" : t.gravity < 0.95 ? "  light" : t.gravity < 1.1 ? "  medium" : t.gravity < 1.4 ? "  heavy" : "  very heavy";
        return Component.text(w, NamedTextColor.DARK_GRAY);
    }

    private static String fmt(double d) {
        return String.format(java.util.Locale.ROOT, d == Math.rint(d) ? "%.0f" : "%.2f", d).replaceAll("(\\.\\d)0$", "$1");
    }

    private static Component t(String s, TextColor c) {
        return Component.text(s, c).decoration(TextDecoration.ITALIC, false);
    }

    Tier tier(ItemStack it) {
        if (it == null || it.getType() != Material.ELYTRA || !it.hasItemMeta()) return null;
        String s = it.getItemMeta().getPersistentDataContainer().get(tierKey, PersistentDataType.STRING);
        if (s == null) return null;
        try {
            return Tier.valueOf(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    Tier wearing(Player p) {
        return tier(p.getInventory().getChestplate());
    }

    double cost(Tier t) {
        return Math.max(1500, plugin.econ.rankCost(Math.max(2, t.rank)) * 0.5);
    }

    double rocketCost(Profile p) {
        double rc = plugin.econ.rankCost(Math.min(plugin.econ.maxRank, Math.max(2, p.rank + 1)));
        return Math.max(15, rc * 0.003);
    }

    // ---------------------------------------------------------------- shop

    /** /elytra opens the shop; admins: /elytra give <tier> [player]. */
    void command(Player pl, String[] args) {
        if (args.length >= 2 && args[0].equalsIgnoreCase("give") && pl.hasPermission("box.admin")) {
            Tier t;
            try {
                t = Tier.valueOf(args[1].toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                pl.sendMessage(Component.text("Tiers: wood stone wool gold iron copper diamond netherite obsidian", NamedTextColor.RED));
                return;
            }
            Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : pl;
            if (to == null) {
                pl.sendMessage(Component.text("Nobody called " + args[2] + " is online.", NamedTextColor.RED));
                return;
            }
            plugin.storage.give(to, elytra(t));
            plugin.storage.give(to, rockets(64));
            pl.sendMessage(Component.text("Gave " + to.getName() + " a " + t.title() + " and 64 rockets.", NamedTextColor.GREEN));
            return;
        }
        menu(pl);
    }

    void menu(Player pl) {
        Menus M = plugin.menus;
        Profile p = plugin.profiles.get(pl);
        Menus.Menu m = M.open(pl, 4, "Elytra - " + Econ.money(p.balance));
        int slot = 9;
        for (Tier t : Tier.values()) {
            boolean locked = p.rank < t.rank;
            double cost = cost(t);
            ItemStack show = locked ? Menus.item(Material.BARRIER, Component.text(t.title(), t.text).decorate(TextDecoration.BOLD), List.of()) : elytra(t);
            List<Component> l = new ArrayList<>(lore(t, true));
            l.add(locked ? t("Needs Rank " + t.rank, NamedTextColor.RED) : M.price(p, cost));
            show.editMeta(meta -> meta.lore(l));
            M.set(m, slot++, show, c -> {
                if (locked) {
                    plugin.deny(pl, "The " + t.title() + " needs Rank " + t.rank);
                    return;
                }
                if (M.buy(pl, p, cost)) {
                    plugin.storage.give(pl, elytra(t));
                    if (t.ordinal() < 3) plugin.storage.give(pl, rockets(16));
                    pl.sendMessage(t("Bought the " + t.title() + "! Wear it, jump, and jump again in the air to glide. Right-click Flight Rockets to boost.", t.text));
                }
                menu(pl);
            });
        }
        double rc = rocketCost(p);
        M.set(m, 21, Menus.item(Material.FIREWORK_ROCKET, Component.text("Flight Rockets x16", NamedTextColor.RED).decorate(TextDecoration.BOLD),
                List.of(t("Boost while gliding", NamedTextColor.GRAY), M.price(p, rc * 16), t("Shift-tap: x64 (" + Econ.money(rc * 64) + ")", NamedTextColor.DARK_GRAY))), c -> {
            int n = c.isShiftClick() ? 64 : 16;
            if (M.buy(pl, p, rc * n)) plugin.storage.give(pl, rockets(n));
            menu(pl);
        });
        ItemStack worn = repairTarget(pl);
        Tier wt = tier(worn);
        double fix = wt == null ? 0 : repairCost(wt, worn);
        M.set(m, 23, Menus.item(Material.ANVIL, Component.text("Repair your elytra", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                wt == null ? List.of(t("Wear (or hold) a Box elytra to repair it", NamedTextColor.GRAY))
                        : fix <= 0 ? List.of(t("Your " + wt.title() + " is as good as new", NamedTextColor.GRAY))
                        : List.of(t(wt.title() + ": " + (wt.durability - damage(worn)) + "/" + wt.durability, NamedTextColor.GRAY), M.price(p, fix))), c -> {
            ItemStack now = repairTarget(pl);
            Tier nt = tier(now);
            if (nt == null) {
                plugin.deny(pl, "Wear or hold one of the Box elytra first");
                return;
            }
            double f = repairCost(nt, now);
            if (f <= 0) return;
            if (M.buy(pl, p, f)) {
                now.editMeta(Damageable.class, d -> d.setDamage(0));
                pl.playSound(pl.getLocation(), Sound.BLOCK_ANVIL_USE, 0.8f, 1.2f);
            }
            menu(pl);
        });
        M.set(m, 31, Menus.item(Material.ARROW, Component.text("Back", NamedTextColor.GRAY), List.of()), c -> M.shop(pl));
        pl.openInventory(m.inv);
    }

    private ItemStack repairTarget(Player pl) {
        ItemStack c = pl.getInventory().getChestplate();
        if (tier(c) != null) return c;
        ItemStack h = pl.getInventory().getItemInMainHand();
        return tier(h) != null ? h : null;
    }

    private static int damage(ItemStack it) {
        return it.getItemMeta() instanceof Damageable d ? d.getDamage() : 0;
    }

    private double repairCost(Tier t, ItemStack it) {
        int dmg = damage(it);
        if (dmg <= 0) return 0;
        return Math.max(50, cost(t) * 0.3 * dmg / t.durability);
    }

    // ---------------------------------------------------------------- flying

    @EventHandler(ignoreCancelled = true)
    public void onBoost(PlayerElytraBoostEvent e) {
        Player p = e.getPlayer();
        Tier t = wearing(p);
        if (t == null) return;
        int life = Math.max(8, (int) Math.round(e.getFirework().getTicksToDetonate() * t.rocketTime));
        if (DEBUG) plugin.getLogger().info("[elytra] " + p.getName() + " " + t + " rocket " + e.getFirework().getTicksToDetonate() + " -> " + life + " ticks");
        e.getFirework().setTicksToDetonate(life);
        State s = state(p);
        s.boostUntil = Math.max(s.boostUntil, now + life);
        if (t == Tier.GOLD && ThreadLocalRandom.current().nextDouble() < 0.4) {
            e.setShouldConsume(false);
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.6f, 1.8f);
            p.sendActionBar(Component.text("✦ Lucky! Rocket saved", NamedTextColor.YELLOW));
        }
    }

    @EventHandler
    public void onJump(PlayerJumpEvent e) {
        Player p = e.getPlayer();
        if (!p.isSneaking() || wearing(p) != Tier.COPPER) return;
        State s = state(p);
        if (now < s.springReady) {
            p.sendActionBar(Component.text("Spring recharging: " + (int) Math.ceil((s.springReady - now) / 20.0) + "s", NamedTextColor.GOLD));
            return;
        }
        s.springReady = now + 120;
        if (DEBUG) plugin.getLogger().info("[elytra] " + p.getName() + " spring take-off");
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() > 1e-4) dir.normalize().multiply(0.45);
        plugin.antiCheat.exempt(p, 5000);
        Bukkit.getScheduler().runTask(plugin, () -> {
            p.setVelocity(dir.setY(1.75));
            p.getWorld().playSound(p.getLocation(), Sound.BLOCK_COPPER_BULB_TURN_ON, 1f, 0.6f);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 1f, 1f);
            p.getWorld().spawnParticle(Particle.WAX_OFF, p.getLocation(), 25, 0.4, 0.1, 0.4, 0.5);
        });
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !p.isOnGround() && wearing(p) == Tier.COPPER && !p.isGliding()) p.setGliding(true);
        }, 12);
    }

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        Player p = e.getPlayer();
        if (!e.isSneaking() || !p.isGliding() || wearing(p) != Tier.STONE) return;
        State s = state(p);
        if (now < s.slamReady || s.slamming) return;
        s.slamming = true;
        s.slamUntil = now + 80;
        s.slamReady = now + 80;
        p.setGliding(false);
        plugin.antiCheat.exempt(p, 5000);
        if (DEBUG) plugin.getLogger().info("[elytra] " + p.getName() + " slam start y=" + p.getLocation().getBlockY());
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.8f, 1.6f);
    }

    /** Wool: no crash or fall damage. Iron: half. Netherite: no fire or lava. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Tier t = wearing(p);
        if (t == null) return;
        EntityDamageEvent.DamageCause c = e.getCause();
        boolean crash = c == EntityDamageEvent.DamageCause.FLY_INTO_WALL || c == EntityDamageEvent.DamageCause.FALL;
        if (t == Tier.WOOL && crash) e.setCancelled(true);
        else if (t == Tier.IRON && crash) e.setDamage(e.getDamage() * 0.5);
        else if (t == Tier.NETHERITE && (c == EntityDamageEvent.DamageCause.FIRE || c == EntityDamageEvent.DamageCause.FIRE_TICK
                || c == EntityDamageEvent.DamageCause.LAVA || c == EntityDamageEvent.DamageCause.HOT_FLOOR)) {
            e.setCancelled(true);
            p.setFireTicks(0);
        } else if ((t == Tier.STONE || t == Tier.OBSIDIAN) && crash) {
            State s = state(p);
            if (s.slamming || s.wasGliding || s.slamUntil + 10 > now) e.setCancelled(true); // slams and meteors never hurt you
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        weight(e.getPlayer(), 0);
        states.remove(e.getPlayer().getUniqueId());
    }

    private State state(Player p) {
        return states.computeIfAbsent(p.getUniqueId(), x -> new State());
    }

    /** Gravity while gliding: a transient modifier (never saved), on only while it's needed. */
    private void weight(Player p, double extra) {
        AttributeInstance g = p.getAttribute(Attribute.GRAVITY);
        if (g == null) return;
        AttributeModifier cur = g.getModifier(weightKey);
        if (extra == 0) {
            if (cur != null) g.removeModifier(weightKey);
            return;
        }
        if (cur != null && Math.abs(cur.getAmount() - extra) < 1e-6) return;
        if (cur != null) g.removeModifier(weightKey);
        g.addTransientModifier(new AttributeModifier(weightKey, extra, AttributeModifier.Operation.ADD_SCALAR));
    }

    void tick() {
        now++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Tier t = wearing(p);
            State s = t == null ? states.get(p.getUniqueId()) : state(p);
            boolean gliding = p.isGliding();
            weight(p, gliding && t != null ? t.gravity - 1 : 0);
            if (s == null) continue;
            Location loc = p.getLocation();
            Vector pos = loc.toVector();
            String w = loc.getWorld().getName();
            s.vel = s.lastPos != null && w.equals(s.world) ? pos.clone().subtract(s.lastPos) : new Vector();
            s.lastPos = pos;
            s.world = w;
            if (t == null) {
                s.boostUntil = 0;
                s.slamming = false;
                s.wasGliding = false;
                continue;
            }
            if (gliding && !s.wasGliding) s.glideFrom = now;
            double speed = s.vel.length();

            // rocket speed: the tier's, not vanilla's
            if (gliding && now < s.boostUntil) p.setVelocity(loc.getDirection().multiply(t.speed));
            if (!gliding) s.boostUntil = 0;

            switch (t) {
                case WOOD -> {
                    if (!gliding && p.isOnGround() && now % 40 == 0) {
                        ItemStack it = p.getInventory().getChestplate();
                        if (damage(it) > 0) it.editMeta(Damageable.class, d -> d.setDamage(d.getDamage() - 1));
                    }
                }
                case STONE -> slam(p, s);
                case DIAMOND -> {
                    if (gliding && speed > 0.5 && now % 2 == 0 && loc.getWorld() == plugin.world) drill(p, s, speed);
                }
                case NETHERITE -> {
                    if (gliding && speed > 0.9) ram(p, s, speed);
                    if (p.getFireTicks() > 0) p.setFireTicks(0);
                }
                case OBSIDIAN -> {
                    if (s.wasGliding && !gliding && now - s.glideFrom > 10 && s.glideVel.getY() < -0.8 && s.glideVel.length() > 1.2 && now >= s.meteorReady) meteor(p, s);
                }
                default -> {
                }
            }
            if (DEBUG && now % 10 == 0 && (gliding || s.wasGliding || s.slamming)) {
                AttributeInstance g = p.getAttribute(Attribute.GRAVITY);
                plugin.getLogger().info(String.format(java.util.Locale.ROOT, "[elytra] %s %s gliding=%s speed=%.2f vy=%.2f gravity=%.4f boost=%d y=%.1f",
                        p.getName(), t, gliding, speed, s.vel.getY(), g == null ? -1 : g.getValue(), Math.max(0, s.boostUntil - now), loc.getY()));
            }
            if (gliding) {
                s.glideVel = s.vel.clone();
                trail(p, t);
            }
            s.wasGliding = gliding;
        }
    }

    private void trail(Player p, Tier t) {
        if (now % 3 != 0) return;
        Location l = p.getLocation().add(0, 0.6, 0);
        switch (t) {
            case WOOL -> p.getWorld().spawnParticle(Particle.WHITE_ASH, l, 3, 0.3, 0.2, 0.3, 0);
            case GOLD -> p.getWorld().spawnParticle(Particle.WAX_ON, l, 2, 0.3, 0.2, 0.3, 0);
            case COPPER -> p.getWorld().spawnParticle(Particle.WAX_OFF, l, 2, 0.3, 0.2, 0.3, 0);
            case DIAMOND -> p.getWorld().spawnParticle(Particle.GLOW, l, 2, 0.3, 0.2, 0.3, 0);
            case NETHERITE -> p.getWorld().spawnParticle(Particle.SMALL_FLAME, l, 3, 0.25, 0.2, 0.25, 0.01);
            case OBSIDIAN -> p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, l, 4, 0.3, 0.2, 0.3, 0.02);
            default -> {
            }
        }
    }

    /** Stone: after sneaking mid-glide, fall hard; the landing is a shockwave. */
    private void slam(Player p, State s) {
        if (!s.slamming) return;
        if (landed(p, 0.6) || now > s.slamUntil || p.isInWater()) {
            s.slamming = false;
            s.slamUntil = now; // fall damage stays off for a moment after
            boolean down = landed(p, 0.6);
            if (DEBUG) plugin.getLogger().info("[elytra] " + p.getName() + " slam end landed=" + down + " y=" + p.getLocation().getBlockY());
            if (!down) return;
            Location at = p.getLocation();
            at.getWorld().spawnParticle(Particle.BLOCK, at, 60, 1.8, 0.2, 1.8, Material.STONE.createBlockData());
            at.getWorld().spawnParticle(Particle.EXPLOSION, at, 2, 0.5, 0.1, 0.5, 0);
            at.getWorld().playSound(at, Sound.BLOCK_ANVIL_LAND, 1f, 0.5f);
            at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 1.3f);
            for (Entity e : at.getWorld().getNearbyEntities(at, 5, 3, 5)) {
                if (!(e instanceof LivingEntity le) || le == p || !plugin.canTarget(p, le)) continue;
                double d = le.getLocation().distance(at);
                if (d > 5) continue;
                double f = 1 - 0.5 * d / 5;
                plugin.hurt(p, le, 12 * f * plugin.guns.damageScale(p, le));
                if (DEBUG) plugin.getLogger().info("[elytra] slam hit " + le.getType() + " health now " + le.getHealth());
                if (!plugin.boxBosses.is(le) && !plugin.golem.is(le) && !plugin.storm.is(le) && !le.isDead()) {
                    Vector away = le.getLocation().toVector().subtract(at.toVector()).setY(0);
                    if (away.lengthSquared() > 1e-4) away.normalize();
                    le.setVelocity(away.multiply(0.9 * f).setY(0.55));
                }
            }
            return;
        }
        p.setVelocity(new Vector(s.vel.getX() * 0.3, -2.2, s.vel.getZ() * 0.3));
        p.getWorld().spawnParticle(Particle.BLOCK, p.getLocation(), 4, 0.2, 0.3, 0.2, Material.STONE.createBlockData());
    }

    /** Diamond: dig out mine blocks just ahead, so you fly a tunnel through a mine. */
    private void drill(Player p, State s, double speed) {
        Vector dir = s.vel.clone().multiply(1 / speed);
        Location base = p.getLocation().add(0, 0.3, 0);
        boolean any = false, locked = false;
        Profile pr = plugin.profiles.get(p);
        for (double ahead : new double[]{1.2, 1.2 + speed * 1.5}) {
            Location at = base.clone().add(dir.clone().multiply(ahead));
            Mines.Mine m = null;
            search:
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Block b = at.clone().add(dx, dy, dz).getBlock();
                        Mines.Mine mm = plugin.mines.at(b.getX(), b.getY(), b.getZ());
                        if (mm != null && mm.isMineBlock(b.getType())) {
                            m = mm;
                            break search;
                        }
                    }
            if (m == null) continue;
            if (pr.rank < Mines.rankFor(m.n)) {
                locked = true;
                continue;
            }
            plugin.launchers.blastMine(p, at, 1.7, "Drill Wings");
            any = true;
        }
        if (any) {
            p.getWorld().playSound(p.getLocation(), Sound.BLOCK_STONE_BREAK, 0.8f, 0.8f);
            p.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, p.getLocation().add(dir.multiply(1.5)), 6, 0.4, 0.4, 0.4, 0.05);
        } else if (locked && now >= s.lockedMsg) {
            s.lockedMsg = now + 60;
            plugin.deny(p, "That mine is locked for you - rank up to drill it");
        }
    }

    /** Netherite: flying into something at speed hits it (once a second per target). */
    private void ram(Player p, State s, double speed) {
        s.rammed.values().removeIf(t -> t < now);
        for (Entity e : p.getWorld().getNearbyEntities(p.getBoundingBox().expand(0.9))) {
            if (!(e instanceof LivingEntity le) || le == p || s.rammed.containsKey(le.getUniqueId()) || !plugin.canTarget(p, le)) continue;
            s.rammed.put(le.getUniqueId(), now + 20);
            plugin.hurt(p, le, (4 + 4 * speed) * plugin.guns.damageScale(p, le));
            if (!plugin.boxBosses.is(le) && !plugin.golem.is(le) && !plugin.storm.is(le) && !le.isDead())
                le.setVelocity(s.vel.clone().normalize().multiply(1.1).setY(0.45));
            p.getWorld().playSound(le.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.6f);
            p.getWorld().spawnParticle(Particle.LAVA, le.getLocation().add(0, 1, 0), 8, 0.3, 0.4, 0.3, 0);
        }
    }

    /** On the ground, or solid ground within `below` blocks under the feet (a fast fall lands between two position updates). */
    private static boolean landed(Player p, double below) {
        if (p.isOnGround()) return true;
        Location l = p.getLocation();
        for (double d = 0.1; d <= below; d += 0.5)
            if (l.clone().subtract(0, d, 0).getBlock().isSolid()) return true;
        return false;
    }

    /** Obsidian: a steep, fast dive that ends on the ground goes off like an RPG (never hurting you). */
    private void meteor(Player p, State s) {
        boolean down = landed(p, 2.5) || p.isInWater();
        if (DEBUG) plugin.getLogger().info("[elytra] " + p.getName() + " meteor? landed=" + down + " vel=" + s.glideVel);
        if (!down) return; // stopped gliding in the air (took it off)
        s.meteorReady = now + 100;
        s.slamUntil = now;
        Location at = p.getLocation();
        at.getWorld().playSound(at, Sound.ENTITY_WITHER_BREAK_BLOCK, 0.8f, 0.6f);
        at.getWorld().spawnParticle(Particle.REVERSE_PORTAL, at, 80, 1.5, 0.5, 1.5, 0.3);
        plugin.antiCheat.exempt(p, 4000);
        plugin.launchers.boom(p, at, METEOR, "Meteor");
    }

    /**
     * The client tints worn equipment only for items in #minecraft:dyeable, so a tiny datapack in the main world adds
     * elytra to it (item tags are sent to clients). Datapacks load at startup: when this writes it for the first time,
     * the colours show after the next restart. Side effect: an elytra can be re-dyed in a crafting grid (looks only).
     */
    void ensureDatapack() {
        try {
            java.io.File dir = new java.io.File(Bukkit.getWorlds().get(0).getWorldFolder(), "datapacks/box_elytra");
            java.io.File tag = new java.io.File(dir, "data/minecraft/tags/item/dyeable.json");
            String want = "{\"replace\": false, \"values\": [\"minecraft:elytra\"]}\n";
            if (tag.isFile() && java.nio.file.Files.readString(tag.toPath()).equals(want)) return;
            tag.getParentFile().mkdirs();
            java.nio.file.Files.writeString(new java.io.File(dir, "pack.mcmeta").toPath(),
                    "{\"pack\": {\"description\": \"Box: elytra take their tier's colour\", \"min_format\": 94, \"max_format\": 120}}\n");
            java.nio.file.Files.writeString(tag.toPath(), want);
            plugin.getLogger().info("Wrote the box_elytra datapack (elytra colours): it loads at the next restart");
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't write the box_elytra datapack: " + e);
        }
    }

    void shutdown() {
        for (Player p : Bukkit.getOnlinePlayers()) weight(p, 0);
        states.clear();
    }
}
