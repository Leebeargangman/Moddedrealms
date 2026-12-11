package net.moddedrealms.box;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Breedable;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;

/**
 * Pets: a little animal that floats along beside you and boosts your money, tokens or gens. They hatch from Pet
 * Eggs (daily rewards, quests, the Token Shop, the Ore Golem and the Wither Storm), level up as you mine, and a pet you
 * hatch again levels up instead. Real (passive) animals, so Bedrock players see them too.
 */
final class Pets {

    enum Stat { MONEY, TOKENS, GENS }

    enum Pet {
        CHICK("Chick", EntityType.CHICKEN, Power.Rarity.COMMON, 0.05, 0, 0, Material.EGG),
        BUNNY("Bunny", EntityType.RABBIT, Power.Rarity.COMMON, 0, 0.05, 0, Material.RABBIT_FOOT),
        PIGLET("Piglet", EntityType.PIG, Power.Rarity.COMMON, 0, 0, 0.10, Material.CARROT),
        FOX("Fox", EntityType.FOX, Power.Rarity.RARE, 0.10, 0, 0, Material.SWEET_BERRIES),
        BEE("Bee", EntityType.BEE, Power.Rarity.RARE, 0, 0.10, 0, Material.HONEYCOMB),
        FROG("Frog", EntityType.FROG, Power.Rarity.RARE, 0, 0, 0.25, Material.SLIME_BALL),
        PANDA("Panda", EntityType.PANDA, Power.Rarity.EPIC, 0.20, 0, 0.10, Material.BAMBOO),
        ALLAY("Allay", EntityType.ALLAY, Power.Rarity.EPIC, 0.05, 0.20, 0, Material.AMETHYST_SHARD),
        AXOLOTL("Axolotl", EntityType.AXOLOTL, Power.Rarity.LEGENDARY, 0.30, 0.10, 0, Material.TROPICAL_FISH_BUCKET),
        SNIFFLET("Snifflet", EntityType.SNIFFER, Power.Rarity.LEGENDARY, 0.15, 0.15, 0.30, Material.TORCHFLOWER),
        GHASTLING("Ghastling", EntityType.HAPPY_GHAST, Power.Rarity.MYTHICAL, 0.50, 0.25, 0.25, Material.GHAST_TEAR);

        final String label;
        final EntityType type;
        final Power.Rarity rarity;
        final double money, tokens, gens;
        final Material icon;

        Pet(String label, EntityType type, Power.Rarity rarity, double money, double tokens, double gens, Material icon) {
            this.label = label;
            this.type = type;
            this.rarity = rarity;
            this.money = money;
            this.tokens = tokens;
            this.gens = gens;
            this.icon = icon;
        }

        static Pet byId(String id) {
            if (id == null) return null;
            try {
                return valueOf(id);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        double stat(Stat s, int level) {
            double base = switch (s) {
                case MONEY -> money;
                case TOKENS -> tokens;
                case GENS -> gens;
            };
            return base * (1 + 0.15 * (Math.max(1, level) - 1));
        }

        String bonuses(int level) {
            List<String> b = new ArrayList<>();
            if (money > 0) b.add("+" + Math.round(stat(Stat.MONEY, level) * 100) + "% money");
            if (tokens > 0) b.add("+" + Math.round(stat(Stat.TOKENS, level) * 100) + "% tokens");
            if (gens > 0) b.add("+" + Math.round(stat(Stat.GENS, level) * 100) + "% gens");
            return String.join(", ", b);
        }
    }

    static final int MAX_LEVEL = 10;

    private final BoxPlugin plugin;
    private final Map<UUID, LivingEntity> out = new HashMap<>();

    Pets(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    static int xpFor(int level) {
        return (int) (60 * Math.pow(level, 1.5));
    }

    double bonus(Profile p, Stat s) {
        Pet pet = Pet.byId(p.pet);
        if (pet == null) return 0;
        int[] lv = p.pets.get(pet.name());
        return pet.stat(s, lv == null ? 1 : lv[0]);
    }

    int level(Profile p, Pet pet) {
        int[] lv = p.pets.get(pet.name());
        return lv == null ? 0 : lv[0];
    }

    // ---------------------------------------------------------------- hatching

    static Pet roll() {
        double r = ThreadLocalRandom.current().nextDouble(100);
        Power.Rarity want = r < 1 ? Power.Rarity.MYTHICAL : r < 6 ? Power.Rarity.LEGENDARY : r < 20 ? Power.Rarity.EPIC : r < 50 ? Power.Rarity.RARE : Power.Rarity.COMMON;
        List<Pet> pool = new ArrayList<>();
        for (Pet p : Pet.values()) if (p.rarity == want) pool.add(p);
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    void hatch(Player pl) {
        Profile p = plugin.profiles.get(pl);
        if (p.petEggs <= 0) {
            plugin.deny(pl, "You have no Pet Eggs. Get them from daily rewards, quests and the Token Shop.");
            return;
        }
        p.petEggs--;
        Pet got = roll();
        pl.closeInventory();
        new BukkitRunnable() {
            int t = 0;

            @Override
            public void run() {
                if (!pl.isOnline()) {
                    cancel();
                    return;
                }
                if (t < 12) {
                    Pet show = Pet.values()[ThreadLocalRandom.current().nextInt(Pet.values().length)];
                    pl.showTitle(Title.title(Component.text("🥚", NamedTextColor.WHITE), Component.text(show.label, show.rarity.color),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(450), Duration.ZERO)));
                    pl.playSound(pl.getLocation(), Sound.ENTITY_TURTLE_EGG_CRACK, 0.7f, 0.8f + t * 0.06f);
                    t++;
                    return;
                }
                cancel();
                int[] lv = p.pets.get(got.name());
                boolean dupe = lv != null;
                if (dupe) lv[0] = Math.min(MAX_LEVEL, lv[0] + 1);
                else p.pets.put(got.name(), new int[]{1, 0});
                if (p.pet == null || !dupe) equip(pl, got.name());
                int level = p.pets.get(got.name())[0];
                pl.showTitle(Title.title(Component.text(got.label, got.rarity.color, TextDecoration.BOLD),
                        Component.text(got.rarity.label + (dupe ? " • Level " + level : " • NEW PET!"), got.rarity.color)));
                pl.playSound(pl.getLocation(), got.rarity.ordinal() >= 3 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
                pl.sendMessage(Component.text(dupe ? "You hatched another " : "You hatched a ", NamedTextColor.GRAY)
                        .append(Component.text(got.label, got.rarity.color, TextDecoration.BOLD))
                        .append(Component.text(" (" + got.rarity.label + ")" + (dupe ? " - it's now Level " + level : "") + ": " + got.bonuses(level) + ". /pets", NamedTextColor.GRAY)));
                if (got.rarity.ordinal() >= 3)
                    Bukkit.broadcast(Component.text(pl.getName() + " hatched a ", NamedTextColor.GRAY)
                            .append(Component.text(got.rarity.label + " " + got.label, got.rarity.color, TextDecoration.BOLD)).append(Component.text(" pet!", NamedTextColor.GRAY)));
            }
        }.runTaskTimer(plugin, 0, 3);
    }

    void equip(Player pl, String id) {
        Profile p = plugin.profiles.get(pl);
        if (id != null && !p.pets.containsKey(id)) return;
        p.pet = id;
        despawn(pl);
        if (id != null) spawn(pl);
    }

    /** XP from mining: a level every so often (max 10). */
    void mined(Player pl, Profile p, int blocks) {
        Pet pet = Pet.byId(p.pet);
        if (pet == null) return;
        int[] lv = p.pets.get(pet.name());
        if (lv == null || lv[0] >= MAX_LEVEL) return;
        lv[1] += blocks;
        if (lv[1] >= xpFor(lv[0])) {
            lv[1] = 0;
            lv[0]++;
            pl.sendMessage(Component.text("🐾 Your " + pet.label + " is now Level " + lv[0] + "! " + pet.bonuses(lv[0]), pet.rarity.color));
            pl.playSound(pl.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.8f);
            LivingEntity e = out.get(pl.getUniqueId());
            if (e != null) {
                e.getWorld().spawnParticle(Particle.HEART, e.getLocation().add(0, 0.6, 0), 6, 0.3, 0.3, 0.3);
                name(e, pl, pet, lv[0]);
            }
        }
    }

    // ---------------------------------------------------------------- the pet beside you

    void spawn(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Pet pet = Pet.byId(p.pet);
        if (pet == null || !pl.isOnline()) return;
        despawn(pl);
        Location at = spot(pl, 0);
        LivingEntity e = (LivingEntity) pl.getWorld().spawn(at, pet.type.getEntityClass(), x -> {
            LivingEntity le = (LivingEntity) x;
            le.setPersistent(false);
            le.getPersistentDataContainer().set(plugin.tag, PersistentDataType.STRING, "pet");
            le.setAI(false);
            le.setInvulnerable(true);
            le.setSilent(true);
            le.setGravity(false);
            le.setCollidable(false);
            le.setRemoveWhenFarAway(false);
            if (le instanceof Ageable a) a.setBaby();
            if (le instanceof Breedable b) b.setAgeLock(true);
            AttributeInstance sc = le.getAttribute(Attribute.SCALE);
            if (sc != null) sc.setBaseValue(switch (pet) {
                case PANDA -> 0.55;
                case SNIFFLET -> 0.45;
                case GHASTLING -> 0.4;
                default -> 0.8;
            });
        });
        name(e, pl, pet, level(p, pet));
        out.put(pl.getUniqueId(), e);
    }

    private void name(LivingEntity e, Player owner, Pet pet, int level) {
        e.customName(Component.text(owner.getName() + "'s " + pet.label, pet.rarity.color).append(Component.text(" Lv" + level, NamedTextColor.GRAY)));
        e.setCustomNameVisible(true);
    }

    void despawn(Player pl) {
        LivingEntity e = out.remove(pl.getUniqueId());
        if (e != null && e.isValid()) e.remove();
    }

    boolean isPet(org.bukkit.entity.Entity e) {
        return "pet".equals(e.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING));
    }

    /** Behind and to the right of the player, bobbing a little. */
    private Location spot(Player pl, int tick) {
        Location l = pl.getLocation();
        double yaw = Math.toRadians(l.getYaw());
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);
        double rx = -fz, rz = fx;
        Location at = l.clone().add(-fx * 1.1 - rx * 0.9, 0.55 + Math.sin(tick / 8.0) * 0.12, -fz * 1.1 - rz * 0.9);
        at.setYaw(l.getYaw());
        at.setPitch(0);
        return at;
    }

    /** Every tick: pets follow their owners. */
    void tick(int tick) {
        for (Map.Entry<UUID, LivingEntity> en : new ArrayList<>(out.entrySet())) {
            Player pl = Bukkit.getPlayer(en.getKey());
            LivingEntity e = en.getValue();
            if (pl == null) {
                if (e.isValid()) e.remove();
                out.remove(en.getKey());
                continue;
            }
            if (!e.isValid()) {
                if (tick % 20 == 0) spawn(pl); // its chunk unloaded or something removed it
                continue;
            }
            Location want = spot(pl, tick);
            Location now = e.getLocation();
            if (now.getWorld() != want.getWorld() || now.distanceSquared(want) > 144) {
                e.teleport(want);
                continue;
            }
            // ease toward the spot so it glides instead of snapping
            Location step = now.clone().add(want.toVector().subtract(now.toVector()).multiply(0.3));
            step.setYaw(want.getYaw());
            step.setPitch(0);
            e.teleport(step);
            if (tick % 40 == 0 && Pet.byId(plugin.profiles.get(pl).pet) instanceof Pet pet && pet.rarity.ordinal() >= 3)
                e.getWorld().spawnParticle(pet.rarity == Power.Rarity.MYTHICAL ? Particle.END_ROD : Particle.HAPPY_VILLAGER, e.getLocation().add(0, 0.4, 0), 2, 0.2, 0.2, 0.2, 0);
        }
    }

    void shutdown() {
        for (LivingEntity e : out.values()) if (e.isValid()) e.remove();
        out.clear();
    }

    // ---------------------------------------------------------------- the menu

    void menu(Player pl) {
        Profile p = plugin.profiles.get(pl);
        Menus mm = plugin.menus;
        Menus.Menu m = mm.open(pl, 5, "Pets - " + p.petEggs + " Pet Egg" + (p.petEggs == 1 ? "" : "s"));
        int slot = 10;
        for (Pet pet : Pet.values()) {
            if (slot % 9 == 8) slot += 2;
            int lvl = level(p, pet);
            boolean active = pet.name().equals(p.pet);
            List<Component> lore = new ArrayList<>();
            lore.add(Menus.t(pet.rarity.label, pet.rarity.color));
            lore.add(Menus.t(pet.bonuses(Math.max(1, lvl)) + (lvl == 0 ? " at Level 1" : ""), NamedTextColor.GREEN));
            if (lvl == 0) lore.add(Menus.t("Not hatched yet", NamedTextColor.RED));
            else {
                lore.add(Menus.t("Level " + lvl + "/" + MAX_LEVEL + (lvl < MAX_LEVEL ? " • XP " + p.pets.get(pet.name())[1] + "/" + xpFor(lvl) : " • MAX"), NamedTextColor.GRAY));
                lore.add(Menus.t(active ? "OUT WITH YOU - tap to put it away" : "Tap to take it with you", active ? NamedTextColor.GOLD : NamedTextColor.YELLOW));
            }
            ItemStack it = Menus.item(lvl == 0 ? Material.GRAY_DYE : pet.icon, Menus.t(pet.label, lvl == 0 ? NamedTextColor.DARK_GRAY : pet.rarity.color).decorate(TextDecoration.BOLD), lore);
            if (active) it.editMeta(x -> x.setEnchantmentGlintOverride(true));
            mm.set(m, slot++, it, lvl == 0 ? null : c -> {
                equip(pl, active ? null : pet.name());
                menu(pl);
            });
        }
        mm.set(m, 39, Menus.item(Material.TURTLE_EGG, Menus.t("Hatch a Pet Egg", NamedTextColor.GREEN).decorate(TextDecoration.BOLD),
                List.of(Menus.t("You have " + p.petEggs, NamedTextColor.GRAY), Menus.t("Common 50% • Rare 30% • Epic 14%", NamedTextColor.DARK_GRAY),
                        Menus.t("Legendary 5% • Mythical 1%", NamedTextColor.DARK_GRAY), Menus.t("Same pet again = it levels up", NamedTextColor.DARK_GRAY),
                        Menus.t("Pets level up as you mine", NamedTextColor.DARK_GRAY))), c -> hatch(pl));
        mm.set(m, 41, Menus.item(Material.ARROW, Menus.t("Back", NamedTextColor.GRAY), List.of()), c -> mm.main(pl));
        pl.openInventory(m.inv);
    }
}
