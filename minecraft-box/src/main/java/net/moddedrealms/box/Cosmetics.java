package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
import org.bukkit.FireworkEffect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Firework;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.persistence.PersistentDataType;
import org.joml.Matrix4f;

/**
 * Cosmetics: particle trails, auras round your head, hats, kill effects, and chat titles. Same five rarities as powers.
 * Bought with money (the price grows a lot with rarity) or dropped by the Ore Golem and the Luck power's Jackpot.
 */
final class Cosmetics implements Listener {

    enum Type {
        TRAIL("Trails"), AURA("Auras"), KILL("Kill effects"), TITLE("Titles"), HAT("Hats");

        final String label;

        Type(String label) {
            this.label = label;
        }
    }

    record Cos(String id, Type type, String name, Power.Rarity rarity, Material icon, Particle particle, TextColor color) {
    }

    static final Map<String, Cos> ALL = new LinkedHashMap<>();

    static {
        add("hat_top", Type.HAT, "Top Hat", Power.Rarity.RARE, Material.BLACK_WOOL, null, NamedTextColor.BLUE);
        add("hat_crown", Type.HAT, "Ruby Crown", Power.Rarity.LEGENDARY, Material.GOLDEN_HELMET, null, NamedTextColor.GOLD);
        add("hat_cowboy", Type.HAT, "Cowboy Hat", Power.Rarity.RARE, Material.LEATHER_HELMET, null, NamedTextColor.YELLOW);
        add("hat_wizard", Type.HAT, "Star Wizard", Power.Rarity.EPIC, Material.AMETHYST_SHARD, null, NamedTextColor.LIGHT_PURPLE);
        add("hat_party", Type.HAT, "Party Hat", Power.Rarity.COMMON, Material.FIREWORK_ROCKET, null, NamedTextColor.AQUA);
        add("hat_viking", Type.HAT, "Viking Helmet", Power.Rarity.EPIC, Material.IRON_HELMET, null, NamedTextColor.GRAY);
        add("hat_chef", Type.HAT, "Chef's Hat", Power.Rarity.COMMON, Material.CAKE, null, NamedTextColor.WHITE);
        add("hat_halo", Type.HAT, "Sun Halo", Power.Rarity.MYTHICAL, Material.END_CRYSTAL, null, NamedTextColor.YELLOW);
        add("trail_hearts", Type.TRAIL, "Hearts", Power.Rarity.COMMON, Material.RED_DYE, Particle.HEART, NamedTextColor.RED);
        add("trail_flame", Type.TRAIL, "Flames", Power.Rarity.COMMON, Material.BLAZE_POWDER, Particle.FLAME, NamedTextColor.GOLD);
        add("trail_notes", Type.TRAIL, "Music Notes", Power.Rarity.RARE, Material.NOTE_BLOCK, Particle.NOTE, NamedTextColor.GREEN);
        add("trail_cherry", Type.TRAIL, "Cherry Petals", Power.Rarity.RARE, Material.CHERRY_LEAVES, Particle.CHERRY_LEAVES, NamedTextColor.LIGHT_PURPLE);
        add("trail_snow", Type.TRAIL, "Snowfall", Power.Rarity.RARE, Material.SNOWBALL, Particle.SNOWFLAKE, NamedTextColor.WHITE);
        add("trail_soul", Type.TRAIL, "Soul Fire", Power.Rarity.EPIC, Material.SOUL_LANTERN, Particle.SOUL_FIRE_FLAME, NamedTextColor.AQUA);
        add("trail_enchant", Type.TRAIL, "Enchanted", Power.Rarity.EPIC, Material.ENCHANTING_TABLE, Particle.ENCHANT, NamedTextColor.DARK_PURPLE);
        add("trail_glow", Type.TRAIL, "Glow Squid", Power.Rarity.LEGENDARY, Material.GLOW_INK_SAC, Particle.GLOW, NamedTextColor.AQUA);
        add("trail_totem", Type.TRAIL, "Totem Sparks", Power.Rarity.LEGENDARY, Material.TOTEM_OF_UNDYING, Particle.TOTEM_OF_UNDYING, NamedTextColor.YELLOW);
        add("trail_dragon", Type.TRAIL, "Dragon's Breath", Power.Rarity.MYTHICAL, Material.DRAGON_BREATH, Particle.DRAGON_BREATH, NamedTextColor.LIGHT_PURPLE);
        add("aura_halo", Type.AURA, "Golden Halo", Power.Rarity.EPIC, Material.GOLDEN_HELMET, Particle.WAX_ON, NamedTextColor.GOLD);
        add("aura_fire", Type.AURA, "Fire Crown", Power.Rarity.LEGENDARY, Material.FIRE_CHARGE, Particle.FLAME, NamedTextColor.RED);
        add("aura_void", Type.AURA, "Void Ring", Power.Rarity.MYTHICAL, Material.ENDER_EYE, Particle.REVERSE_PORTAL, NamedTextColor.DARK_PURPLE);
        add("kill_blood", Type.KILL, "Blood Splash", Power.Rarity.COMMON, Material.REDSTONE, Particle.DUST, NamedTextColor.DARK_RED);
        add("kill_lightning", Type.KILL, "Lightning", Power.Rarity.RARE, Material.LIGHTNING_ROD, Particle.ELECTRIC_SPARK, NamedTextColor.YELLOW);
        add("kill_firework", Type.KILL, "Firework", Power.Rarity.EPIC, Material.FIREWORK_ROCKET, Particle.FIREWORK, NamedTextColor.LIGHT_PURPLE);
        add("kill_boom", Type.KILL, "Big Boom", Power.Rarity.LEGENDARY, Material.TNT, Particle.EXPLOSION_EMITTER, NamedTextColor.RED);
        add("title_miner", Type.TITLE, "Miner", Power.Rarity.COMMON, Material.IRON_PICKAXE, null, NamedTextColor.GRAY);
        add("title_grinder", Type.TITLE, "Grinder", Power.Rarity.RARE, Material.GRINDSTONE, null, NamedTextColor.BLUE);
        add("title_tycoon", Type.TITLE, "Tycoon", Power.Rarity.EPIC, Material.GOLD_BLOCK, null, NamedTextColor.GOLD);
        add("title_gunslinger", Type.TITLE, "Gunslinger", Power.Rarity.EPIC, Material.IRON_HOE, null, NamedTextColor.RED);
        add("title_legend", Type.TITLE, "Legend", Power.Rarity.LEGENDARY, Material.NETHER_STAR, null, NamedTextColor.YELLOW);
        add("title_mythic", Type.TITLE, "Mythic", Power.Rarity.MYTHICAL, Material.DRAGON_EGG, null, NamedTextColor.LIGHT_PURPLE);
        add("title_storm", Type.TITLE, "Storm Slayer", Power.Rarity.MYTHICAL, Material.WITHER_SKELETON_SKULL, null, NamedTextColor.DARK_PURPLE);
    }

    private static void add(String id, Type t, String name, Power.Rarity r, Material icon, Particle p, TextColor c) {
        ALL.put(id, new Cos(id, t, name, r, icon, p, c));
    }

    private final BoxPlugin plugin;
    private final Map<UUID, Location> last = new HashMap<>();

    private static final String HAT_TAG = "box_hat";
    private record Hat(String id, ItemDisplay display, float scale) {}
    private final Map<UUID, Hat> hats = new HashMap<>();
    private final NamespacedKey selection;

    Cosmetics(BoxPlugin plugin) {
        this.plugin = plugin;
        selection = new NamespacedKey(plugin, "equipped_hat");
        Bukkit.getPluginManager().registerEvents(this, plugin);
        for (var world : Bukkit.getWorlds())
            for (ItemDisplay display : world.getEntitiesByClass(ItemDisplay.class))
                if (display.getScoreboardTags().contains(HAT_TAG)) display.remove();
    }

    @EventHandler
    public void loaded(EntitiesLoadEvent event) {
        for (var entity : event.getEntities())
            if (entity instanceof ItemDisplay && entity.getScoreboardTags().contains(HAT_TAG)) entity.remove();
    }

    @EventHandler
    public void joined(PlayerJoinEvent event) {
        Player viewer = event.getPlayer();
        if (plugin.models.packUsers.contains(viewer.getUniqueId()))
            hats.forEach((id, hat) -> {
                if (!id.equals(viewer.getUniqueId())) viewer.showEntity(plugin, hat.display);
            });
    }

    @EventHandler
    public void died(PlayerDeathEvent event) {
        unhat(event.getEntity());
    }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent event) {
        unhat(event.getPlayer());
    }

    @EventHandler
    public void disabled(PluginDisableEvent event) {
        if (event.getPlugin() != plugin) return;
        hats.values().forEach(h -> h.display.remove());
        hats.clear();
    }

    private void unhat(Player pl) {
        Hat old = hats.remove(pl.getUniqueId());
        if (old != null) old.display.remove();
    }

    // Follow the head with an interpolated display. Paper refuses cross-world
    // teleports with passengers, which would trap the wearer outside the dungeon.
    private void hat(Player pl, Cos cos) {
        if (cos == null || pl.isDead() || pl.getWorld() != plugin.world || pl.isGliding() || pl.isSwimming()
                || pl.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
            unhat(pl);
            return;
        }
        float scale = (float) pl.getAttribute(Attribute.SCALE).getValue();
        Location at = pl.getLocation().add(0, pl.getHeight() + scale * plugin.getConfig().getDouble("hats.offset", 0.04), 0);
        at.setPitch(0);
        scale *= (float) plugin.getConfig().getDouble("hats.scale", 1.0);
        Hat old = hats.get(pl.getUniqueId());
        if (old != null && old.display.isValid() && old.id.equals(cos.id()) && old.scale == scale) {
            if (!at.equals(old.display.getLocation())) old.display.teleport(at);
            return;
        }
        unhat(pl);
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(m -> m.setItemModel(new NamespacedKey("moddedrealms", cos.id())));
        ItemDisplay display = plugin.world.spawn(at, ItemDisplay.class, d -> {
            d.setPersistent(false);
            d.setVisibleByDefault(false);
            d.addScoreboardTag(HAT_TAG);
            d.setTeleportDuration(2); // same cadence as Cosmetics.tick
            d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            d.setItemStack(item);
        });
        display.setTransformationMatrix(new Matrix4f().scale(scale));
        hats.put(pl.getUniqueId(), new Hat(cos.id(), display, scale));
        for (Player viewer : Bukkit.getOnlinePlayers())
            if (viewer != pl && plugin.models.packUsers.contains(viewer.getUniqueId())) viewer.showEntity(plugin, display);
    }

    /** Cosmetics you can't buy: only earned. */
    static boolean earnedOnly(Cos c) {
        return c.id().equals("title_storm");
    }

    double price(Cos c) {
        if (earnedOnly(c)) return 0;
        return switch (c.rarity()) {
            case COMMON -> 2_000;
            case RARE -> 50_000;
            case EPIC -> 2_000_000;
            case LEGENDARY -> 250_000_000;
            default -> 50_000_000_000.0;
        };
    }

    Cos equipped(Profile p, Type t) {
        String id = switch (t) {
            case TRAIL -> p.trail;
            case AURA -> p.aura;
            case KILL -> p.killfx;
            case TITLE -> p.title;
            case HAT -> {
                Player pl = Bukkit.getPlayer(p.id);
                String hat = pl == null ? null : pl.getPersistentDataContainer().get(selection, PersistentDataType.STRING);
                yield hat != null && p.cosmetics.contains(hat) ? hat : null;
            }
        };
        return id == null ? null : ALL.get(id);
    }

    void equip(Profile p, Cos c, boolean on) {
        String v = on ? c.id() : null;
        switch (c.type()) {
            case TRAIL -> p.trail = v;
            case AURA -> p.aura = v;
            case KILL -> p.killfx = v;
            case TITLE -> p.title = v;
            case HAT -> {
                Player pl = Bukkit.getPlayer(p.id);
                if (pl == null) return;
                if (on) pl.getPersistentDataContainer().set(selection, PersistentDataType.STRING, v);
                else pl.getPersistentDataContainer().remove(selection);
                hat(pl, on ? c : null);
            }
        }
    }

    /** A random cosmetic the player doesn't have yet, weighted towards the common ones. */
    Cos grantRandom(Player pl) {
        Profile p = plugin.profiles.get(pl);
        List<Cos> pool = new ArrayList<>();
        for (Cos c : ALL.values()) if (!p.cosmetics.contains(c.id()) && !earnedOnly(c)) for (int i = 0; i < 5 - c.rarity().ordinal(); i++) pool.add(c);
        if (pool.isEmpty()) return null;
        Cos got = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        p.cosmetics.add(got.id());
        pl.sendMessage(Component.text("New cosmetic: ", NamedTextColor.GRAY).append(Component.text(got.name(), got.color(), TextDecoration.BOLD))
                .append(Component.text(" (" + got.rarity().label + " " + got.type().label.toLowerCase().replaceAll("s$", "") + ") - /cosmetics", got.rarity().color)));
        if (got.rarity().ordinal() >= 3)
            Bukkit.broadcast(Component.text(pl.getName() + " found the " + got.rarity().label + " ", NamedTextColor.GRAY).append(Component.text(got.name(), got.color(), TextDecoration.BOLD))
                    .append(Component.text(" cosmetic!", NamedTextColor.GRAY)));
        return got;
    }

    /** The title in front of a name in chat and the tab list, or empty. */
    Component title(Profile p) {
        Cos c = equipped(p, Type.TITLE);
        return c == null ? Component.empty() : Component.text("[" + c.name() + "] ", c.color());
    }

    /** Every 2 ticks: trails while moving, auras always. */
    void tick(int tick) {
        for (Player pl : Bukkit.getOnlinePlayers()) {
            if (pl.isInvisible() || pl.hasPotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY)) {
                unhat(pl);
                continue;
            }
            Profile p = plugin.profiles.get(pl);
            hat(pl, equipped(p, Type.HAT));
            Cos trail = equipped(p, Type.TRAIL);
            Location was = last.put(pl.getUniqueId(), pl.getLocation());
            boolean moved = was != null && was.getWorld() == pl.getWorld() && was.distanceSquared(pl.getLocation()) > 0.002;
            if (trail != null && (moved || tick % 10 == 0)) {
                Location l = pl.getLocation().add(0, 0.15, 0);
                if (trail.particle() == Particle.NOTE) pl.getWorld().spawnParticle(Particle.NOTE, l.add(0, 0.3, 0), 1, 0.2, 0.1, 0.2, 1);
                else pl.getWorld().spawnParticle(trail.particle(), l, 2, 0.15, 0.05, 0.15, 0.01);
            }
            Cos aura = equipped(p, Type.AURA);
            if (aura != null && tick % 4 == 0) {
                Location head = pl.getEyeLocation().add(0, 0.55, 0);
                for (int i = 0; i < 8; i++) {
                    double a = i * Math.PI / 4 + tick * 0.05;
                    pl.getWorld().spawnParticle(aura.particle(), head.clone().add(Math.cos(a) * 0.4, 0, Math.sin(a) * 0.4), 1, 0, 0, 0, 0);
                }
            }
        }
    }

    void quit(Player p) {
        unhat(p);
        last.remove(p.getUniqueId());
    }

    /** The killer's kill effect at a spot. */
    void killEffect(Player killer, Location at) {
        Cos c = equipped(plugin.profiles.get(killer), Type.KILL);
        if (c == null) return;
        Location l = at.clone().add(0, 1, 0);
        switch (c.id()) {
            case "kill_blood" -> l.getWorld().spawnParticle(Particle.DUST, l, 60, 0.4, 0.6, 0.4, new Particle.DustOptions(Color.RED, 1.6f));
            case "kill_lightning" -> l.getWorld().strikeLightningEffect(at);
            case "kill_firework" -> {
                Firework fw = l.getWorld().spawn(l, Firework.class, f -> {
                    FireworkMeta m = f.getFireworkMeta();
                    m.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE).withColor(Color.FUCHSIA, Color.AQUA).withFade(Color.WHITE).build());
                    m.setPower(0);
                    f.setFireworkMeta(m);
                    f.getPersistentDataContainer().set(plugin.tag, org.bukkit.persistence.PersistentDataType.STRING, "firework");
                });
                Bukkit.getScheduler().runTaskLater(plugin, fw::detonate, 2);
            }
            case "kill_boom" -> {
                l.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l, 1);
                l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 1, 0.8f);
            }
            default -> {
            }
        }
    }
}
