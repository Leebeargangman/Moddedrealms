package net.moddedrealms.box;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * TrenchWar's medical system, in the dungeon: hits land on a body part and bleed. An arm wound stops two-handed
 * guns (both arms: no weapons), a leg wound makes you limp (both legs or the spine: crawl). A torso round can find
 * the heart, a lung or the spine. Bleeding drains blood; with none left, or on a hit that would kill, you go down
 * instead of dying, and a teammate can bring you back with a Field Dressing or a Surgical Kit before you bleed out
 * (or hold sneak to give up). Field Dressings stop the worst bleed, Tourniquets stop limb bleeding, Surgical Kits
 * fix everything, Morphine eases the limp, Transfusions put blood back.
 */
final class Medical {

    enum Organ {
        HEART("heart", 1.4), SPINE("spinal cord", 1.2), LUNG("lung", 1.1);

        final String label;
        final double mult;

        Organ(String label, double mult) {
            this.label = label;
            this.mult = mult;
        }
    }

    enum Kind {
        BANDAGE("Field Dressing", Material.PAPER, "Stops the worst bleed. Gets a downed teammate back up.", 3, 2),
        TOURNIQUET("Tourniquet", Material.RABBIT_HIDE, "Stops bleeding in every arm and leg. The limb stays wounded.", 1.5, 1),
        MEDKIT("Surgical Kit", Material.LEATHER, "Treats every wound, stops all bleeding, revives the downed.", 8, 5),
        MORPHINE("Morphine Syrette", Material.GHAST_TEAR, "Kills the pain: eases a limp and clears your vision for 60s.", 1, 1),
        TRANSFUSION("Blood Transfusion Kit", Material.PRISMARINE_CRYSTALS, "Puts blood back in: +40% blood.", 6, 4);

        final String label;
        final Material material;
        final String description;
        final double selfSeconds, otherSeconds;

        Kind(String label, Material material, String description, double selfSeconds, double otherSeconds) {
            this.label = label;
            this.material = material;
            this.description = description;
            this.selfSeconds = selfSeconds;
            this.otherSeconds = otherSeconds;
        }
    }

    static final class Wounds {
        final EnumSet<Ballistics.Limb> injured = EnumSet.noneOf(Ballistics.Limb.class);
        final EnumMap<Ballistics.Limb, Double> bleeding = new EnumMap<>(Ballistics.Limb.class);
        double blood = 100;
        boolean downed, heart, spine, lung, fatal;
        long bleedOutAt, morphineUntil, sneakSince = -1;
        BossBar bar;

        boolean healthy() {
            return injured.isEmpty() && bleeding.isEmpty() && blood >= 99.5 && !downed && !heart && !spine && !lung;
        }

        double bleedRate() {
            double r = 0;
            for (double v : bleeding.values()) r += v;
            return r;
        }

        boolean armsOut() {
            return injured.contains(Ballistics.Limb.LEFT_ARM) && injured.contains(Ballistics.Limb.RIGHT_ARM);
        }

        boolean oneArm() {
            return injured.contains(Ballistics.Limb.LEFT_ARM) != injured.contains(Ballistics.Limb.RIGHT_ARM);
        }

        boolean legsOut() {
            return spine || (injured.contains(Ballistics.Limb.LEFT_LEG) && injured.contains(Ballistics.Limb.RIGHT_LEG));
        }

        boolean oneLeg() {
            return injured.contains(Ballistics.Limb.LEFT_LEG) != injured.contains(Ballistics.Limb.RIGHT_LEG);
        }
    }

    /** Someone treating a player (patient) or a clone (clone, and patient is null). */
    record Treatment(Player medic, Player patient, Clones.Clone cloneOf, Kind kind, int slot, long end, long total, Location medicAt) {
        Location patientAt() {
            if (cloneOf != null) return cloneOf.body != null && cloneOf.body.isValid() ? cloneOf.body.getLocation() : null;
            return patient.isOnline() ? patient.getLocation() : null;
        }
    }

    private final BoxPlugin plugin;
    final NamespacedKey medKey;
    private final Map<UUID, Wounds> wounds = new HashMap<>();
    private final Map<UUID, Treatment> treating = new HashMap<>();
    private long now;

    Medical(BoxPlugin plugin) {
        this.plugin = plugin;
        medKey = new NamespacedKey(plugin, "med");
    }

    static Organ rollOrgan() {
        double r = ThreadLocalRandom.current().nextDouble();
        if (r < 0.12) return Organ.HEART;
        if (r < 0.24) return Organ.SPINE;
        if (r < 0.59) return Organ.LUNG;
        return null;
    }

    static double bleedOf(Ballistics.Limb l) {
        return switch (l) {
            case HEAD -> 2.0;
            case TORSO -> 1.2;
            case LEFT_ARM, RIGHT_ARM -> 0.6;
            default -> 0.8;
        };
    }

    /** Medical only counts in the dungeon, for players in survival. */
    boolean active(Player p) {
        return plugin.dungeon != null && plugin.dungeon.medical && plugin.dungeon.isDungeon(p.getWorld()) && (p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE);
    }

    private Wounds w(Player p) {
        return wounds.computeIfAbsent(p.getUniqueId(), k -> new Wounds());
    }

    boolean isDowned(Player p) {
        Wounds x = wounds.get(p.getUniqueId());
        return x != null && x.downed;
    }

    // ---------------------------------------------------------------- items

    ItemStack item(Kind k, int amount) {
        ItemStack it = new ItemStack(k.material, amount);
        it.editMeta(m -> {
            m.displayName(Component.text(k.label, NamedTextColor.RED, TextDecoration.BOLD).decoration(TextDecoration.ITALIC, false));
            m.lore(List.of(Component.text(k.description, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                    Component.text("Right-click: treat yourself • right-click a teammate: treat them", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)));
            m.getPersistentDataContainer().set(medKey, PersistentDataType.STRING, k.name());
        });
        return it;
    }

    Kind kindOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String s = it.getItemMeta().getPersistentDataContainer().get(medKey, PersistentDataType.STRING);
        try {
            return s == null ? null : Kind.valueOf(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- getting hurt

    /** How a player stood just before a hit: their health, and whether they were already down. */
    record Hit(double health, boolean downed) {}

    Hit before(Player p) {
        return new Hit(p.getHealth(), isDowned(p));
    }

    /** Did the hit get through? Health went down, or it put them down. A blocked, cancelled or soaked-up hit (no PvP in the
     *  dungeon, a power, armour, absorption hearts) leaves no wound, so no bleeding. */
    boolean tookIt(Player p, Hit before) {
        return before == null || p.getHealth() < before.health() - 0.01 || !before.downed() && isDowned(p);
    }

    /** A round or blade went in. */
    void wound(Player p, Ballistics.Limb limb, double damage, Organ organ) {
        if (!active(p) || p.isDead()) return;
        Wounds x = w(p);
        boolean fresh = x.injured.add(limb);
        double rate = bleedOf(limb) * Math.max(0.5, Math.min(2.0, damage / 8.0));
        x.bleeding.merge(limb, rate, (a, b) -> Math.min(a + b * 0.5, 6.0));
        if (limb.arm() && fresh)
            p.sendMessage(Component.text(x.armsOut() ? "Both arms hit - you can't hold a weapon!" : "Arm hit - two-handed guns are out of action", NamedTextColor.RED));
        else if (limb.leg() && fresh)
            p.sendMessage(Component.text(x.legsOut() ? "Both legs hit - you can only crawl!" : "Leg hit - you're limping", NamedTextColor.RED));
        if (organ != null) {
            switch (organ) {
                case HEART -> {
                    x.heart = true;
                    x.bleeding.merge(Ballistics.Limb.TORSO, 4.0, Double::sum);
                }
                case LUNG -> {
                    x.lung = true;
                    x.bleeding.merge(Ballistics.Limb.TORSO, 2.0, Double::sum);
                }
                case SPINE -> x.spine = true;
            }
            p.sendMessage(Component.text("You've been hit in the " + organ.label + "! Only a Surgical Kit fixes that.", NamedTextColor.DARK_RED));
        }
    }

    /** Any damage to a player in the dungeon (after Box decided it counts). */
    void damaged(EntityDamageEvent e, Player p, Entity damager) {
        if (!active(p)) return;
        switch (e.getCause()) { // these never put anyone down (TrenchWar's rule too)
            case VOID, KILL, SUICIDE, WORLD_BORDER -> {
                return;
            }
            default -> {
            }
        }
        Wounds x = w(p);
        if (x.fatal) {
            x.fatal = false;
            return;
        }
        if (!plugin.hurting() && e.getFinalDamage() >= 1.5) {
            // not one of our bullets (those wound where they land): mobs, arrows, falls, fire
            Ballistics.Limb limb;
            if (damager instanceof Projectile pr) limb = Ballistics.locate(p, pr.getLocation().toVector());
            else if (e.getCause() == EntityDamageEvent.DamageCause.FALL) limb = ThreadLocalRandom.current().nextBoolean() ? Ballistics.Limb.LEFT_LEG : Ballistics.Limb.RIGHT_LEG;
            else {
                int r = ThreadLocalRandom.current().nextInt(100);
                limb = r < 50 ? Ballistics.Limb.TORSO : r < 65 ? Ballistics.Limb.LEFT_ARM : r < 80 ? Ballistics.Limb.RIGHT_ARM
                        : r < 90 ? Ballistics.Limb.LEFT_LEG : Ballistics.Limb.RIGHT_LEG;
            }
            if (e.getCause() != EntityDamageEvent.DamageCause.FIRE_TICK && e.getCause() != EntityDamageEvent.DamageCause.POISON
                    && e.getCause() != EntityDamageEvent.DamageCause.WITHER && e.getCause() != EntityDamageEvent.DamageCause.MAGIC)
                wound(p, limb, e.getFinalDamage(), null);
        }
        if (x.downed) {
            // nothing finishes off someone who's down: they bleed out, give up, or get revived
            if (e.getCause() != EntityDamageEvent.DamageCause.VOID) e.setCancelled(true);
            return;
        }
        if (e.getFinalDamage() < p.getHealth()) return;
        e.setCancelled(true);
        goDown(p, x);
    }

    private void goDown(Player p, Wounds x) {
        x.downed = true;
        x.bleedOutAt = now + 45 * 20;
        x.sneakSince = -1;
        x.bleeding.merge(Ballistics.Limb.TORSO, 1.2, Double::sum);
        p.setHealth(Math.max(1, Math.min(4, p.getAttribute(Attribute.MAX_HEALTH).getValue())));
        p.setFireTicks(0);
        plugin.powers.endAll(p);
        if (plugin.dgear.relic(p)) { // the Relic of Return gets you up
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                Wounds y = wounds.get(p.getUniqueId());
                if (y != null && y.downed && p.isOnline()) {
                    revive(p, y, 8);
                    p.sendMessage(Component.text("Your Relic of Return pulled you back up!", NamedTextColor.GOLD));
                }
            }, 60);
        }
        p.showTitle(Title.title(Component.text("DOWNED", NamedTextColor.DARK_RED, TextDecoration.BOLD),
                Component.text("Wait for a teammate • hold sneak to give up", NamedTextColor.GRAY)));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 1, 0.6f);
        p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, false, false));
        for (org.bukkit.entity.Entity m : p.getNearbyEntities(32, 16, 32)) // mobs lose interest in them
            if (m instanceof org.bukkit.entity.Mob mob && p.equals(mob.getTarget())) mob.setTarget(null);
        Component call = Component.text("✚ " + p.getName() + " is down! ", NamedTextColor.RED)
                .append(Component.text("Right-click them with a Field Dressing or Surgical Kit.", NamedTextColor.GRAY));
        for (Player o : p.getWorld().getPlayers())
            if (o != p && o.getLocation().distanceSquared(p.getLocation()) < 60 * 60) o.sendMessage(call);
    }

    private void die(Player p, Wounds x) {
        x.fatal = true;
        x.downed = false;
        p.setHealth(0);
    }

    boolean canUseWeapon(Player p, boolean twoHanded) {
        if (!active(p)) return true;
        Wounds x = wounds.get(p.getUniqueId());
        if (x == null) return true;
        if (x.downed || x.armsOut()) return false;
        return !(twoHanded && x.oneArm());
    }

    String whyNot(Player p) {
        Wounds x = wounds.get(p.getUniqueId());
        if (x == null) return "";
        if (x.downed) return "You're down - wait for a teammate";
        if (x.armsOut()) return "Both arms are hit - patch yourself up";
        return "An arm is hit - you can only use a sidearm (patch it with a Surgical Kit)";
    }

    // ---------------------------------------------------------------- treating

    /** Right-click with a medical item: on yourself (patient = medic) or a teammate. */
    void startTreatment(Player medic, Player patient, Kind k) {
        if (!active(patient)) {
            plugin.deny(medic, "Medical supplies are for the dungeon");
            return;
        }
        if (isDowned(medic)) {
            plugin.deny(medic, "You're down - you can't treat anyone");
            return;
        }
        if (treating.containsKey(medic.getUniqueId())) return;
        Wounds x = wounds.get(patient.getUniqueId());
        boolean useful = switch (k) {
            case BANDAGE -> x != null && (!x.bleeding.isEmpty() || x.downed);
            case TOURNIQUET -> x != null && x.bleeding.keySet().stream().anyMatch(l -> l.arm() || l.leg());
            case MEDKIT -> (x != null && !x.healthy()) || patient.getHealth() < patient.getAttribute(Attribute.MAX_HEALTH).getValue();
            case MORPHINE -> x != null && (!x.injured.isEmpty() || x.downed);
            case TRANSFUSION -> x != null && x.blood < 95;
        };
        if (!useful) {
            plugin.deny(medic, (medic == patient ? "You don't" : patient.getName() + " doesn't") + " need a " + k.label + " right now");
            return;
        }
        long ticks = Math.round((medic == patient ? k.selfSeconds : k.otherSeconds) * 20);
        treating.put(medic.getUniqueId(), new Treatment(medic, patient, null, k, medic.getInventory().getHeldItemSlot(), now + ticks, ticks, medic.getLocation()));
        medic.playSound(medic.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 1.2f);
    }

    /** Right-click a clone with a medical item: clones in the dungeon get patched up just like players. */
    void startCloneTreatment(Player medic, Clones.Clone c, Kind k) {
        if (c == null || !plugin.clones.medicalOn(c)) {
            plugin.deny(medic, "Clones only need patching up in the dungeon");
            return;
        }
        if (isDowned(medic)) {
            plugin.deny(medic, "You're down - you can't treat anyone");
            return;
        }
        if (treating.containsKey(medic.getUniqueId())) return;
        if (!plugin.clones.useful(c, k)) {
            plugin.deny(medic, "That clone doesn't need a " + k.label + " right now");
            return;
        }
        long ticks = Math.round(k.otherSeconds * 20);
        treating.put(medic.getUniqueId(), new Treatment(medic, null, c, k, medic.getInventory().getHeldItemSlot(), now + ticks, ticks, medic.getLocation()));
        medic.playSound(medic.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, 0.8f, 1.2f);
    }

    private void finish(Treatment t) {
        Player m = t.medic(), p = t.patient();
        ItemStack hand = m.getInventory().getItemInMainHand();
        if (kindOf(hand) != t.kind()) return;
        hand.setAmount(hand.getAmount() - 1);
        if (t.cloneOf() != null) {
            plugin.clones.treated(t.cloneOf(), t.kind());
            m.sendActionBar(Component.text("✚ Treated clone " + (t.cloneOf().index + 1) + " (" + t.kind().label + ")", NamedTextColor.GREEN));
            return;
        }
        Wounds x = w(p);
        double max = p.getAttribute(Attribute.MAX_HEALTH).getValue();
        switch (t.kind()) {
            case BANDAGE -> {
                Ballistics.Limb worst = null;
                for (Map.Entry<Ballistics.Limb, Double> e : x.bleeding.entrySet()) if (worst == null || e.getValue() > x.bleeding.get(worst)) worst = e.getKey();
                if (worst != null) x.bleeding.remove(worst);
                if (x.downed) revive(p, x, 4);
            }
            case TOURNIQUET -> x.bleeding.keySet().removeIf(l -> l.arm() || l.leg());
            case MEDKIT -> {
                x.injured.clear();
                x.bleeding.clear();
                x.heart = x.lung = x.spine = false;
                p.setHealth(Math.min(max, p.getHealth() + 6));
                if (x.downed) revive(p, x, 10);
            }
            case MORPHINE -> x.morphineUntil = now + 60 * 20;
            case TRANSFUSION -> x.blood = Math.min(100, x.blood + 40);
        }
        p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 4, 0.3, 0.2, 0.3);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.8f);
        if (m != p) {
            m.sendActionBar(Component.text("✚ Treated " + p.getName() + " (" + t.kind().label + ")", NamedTextColor.GREEN));
            p.sendActionBar(Component.text("✚ " + m.getName() + " patched you up", NamedTextColor.GREEN));
        } else m.sendActionBar(Component.text("✚ " + t.kind().label + " applied", NamedTextColor.GREEN));
    }

    private void revive(Player p, Wounds x, double health) {
        x.downed = false;
        x.sneakSince = -1;
        x.blood = Math.max(x.blood, 25);
        p.setHealth(Math.min(p.getAttribute(Attribute.MAX_HEALTH).getValue(), health));
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.removePotionEffect(PotionEffectType.WEAKNESS);
        p.showTitle(Title.title(Component.text("BACK UP", NamedTextColor.GREEN, TextDecoration.BOLD), Component.empty()));
    }

    /** Everything healed (leaving the dungeon, dying). */
    /** Medical switched off: anyone downed gets up, and all wounds and bleeding go. */
    void reset(Player p) {
        Wounds x = wounds.get(p.getUniqueId());
        if (x != null && x.downed) revive(p, x, 6);
        clear(p);
    }

    void clear(Player p) {
        Wounds x = wounds.remove(p.getUniqueId());
        if (x != null && x.bar != null) p.hideBossBar(x.bar);
        treating.remove(p.getUniqueId());
    }

    // ---------------------------------------------------------------- every tick

    void tick() {
        now++;
        // treatments in progress
        for (var it = treating.values().iterator(); it.hasNext(); ) {
            Treatment t = it.next();
            Player m = t.medic(), p = t.patient();
            Location pat = t.patientAt();
            boolean broken = !m.isOnline() || pat == null || m.getInventory().getHeldItemSlot() != t.slot()
                    || m.getLocation().getWorld() != t.medicAt().getWorld() || m.getLocation().distanceSquared(t.medicAt()) > 2.25
                    || pat.getWorld() != m.getWorld() || (m != p && m.getLocation().distanceSquared(pat) > 16);
            if (broken) {
                it.remove();
                if (m.isOnline()) plugin.deny(m, "Treatment stopped - stay still and close");
                continue;
            }
            if (now >= t.end()) {
                it.remove();
                finish(t);
                continue;
            }
            int done = (int) Math.round(10.0 * (t.total() - (t.end() - now)) / t.total());
            m.sendActionBar(Component.text("✚ " + t.kind().label + " ", NamedTextColor.RED).append(Component.text("▮".repeat(done), NamedTextColor.GREEN))
                    .append(Component.text("▯".repeat(10 - done), NamedTextColor.DARK_GRAY)));
        }
        if (now % 10 != 0) return;
        for (var it = wounds.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Player p = plugin.getServer().getPlayer(e.getKey());
            Wounds x = e.getValue();
            if (p == null || !active(p)) {
                if (p != null && x.bar != null) p.hideBossBar(x.bar);
                it.remove();
                continue;
            }
            double rate = x.bleedRate();
            x.blood = rate > 0 ? x.blood - rate * 0.5 : Math.min(100, x.blood + 0.15 * 0.5);
            boolean morphine = now < x.morphineUntil;
            if (x.downed) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 15, 5, true, false, false));
                p.addPotionEffect(new PotionEffect(PotionEffectType.WEAKNESS, 15, 4, true, false, false));
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 15, 128, true, false, false));
                if (p.isSneaking()) {
                    if (x.sneakSince < 0) x.sneakSince = now;
                    else if (now - x.sneakSince >= 60) {
                        die(p, x);
                        continue;
                    }
                } else x.sneakSince = -1;
                if (now >= x.bleedOutAt || x.blood <= 0) {
                    die(p, x);
                    continue;
                }
            } else {
                if (x.blood <= 0) {
                    x.blood = 5;
                    goDown(p, x);
                }
                int amp = -1;
                if (x.legsOut()) amp = morphine ? 1 : 3;
                else if (x.oneLeg()) amp = morphine ? -1 : 0;
                if (x.lung && !morphine) amp = Math.max(amp, 0);
                if (amp >= 0) p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 15, amp, true, false, false));
                if (x.blood < 50 && !morphine && now % 60 == 0) p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 40, 0, true, false, false));
                if (rate > 0 && now % 20 == 0) p.getWorld().spawnParticle(Particle.BLOCK, p.getLocation().add(0, 0.6, 0), 6, 0.2, 0.3, 0.2,
                        Material.REDSTONE_BLOCK.createBlockData());
            }
            if (x.healthy()) {
                if (x.bar != null) p.hideBossBar(x.bar);
                it.remove();
                continue;
            }
            StringBuilder s = new StringBuilder(x.downed ? "DOWNED " + Math.max(0, (x.bleedOutAt - now) / 20) + "s • " : "");
            s.append("Blood ").append((int) Math.round(x.blood)).append("%");
            if (!x.bleeding.isEmpty()) {
                s.append(" • Bleeding:");
                for (Ballistics.Limb l : x.bleeding.keySet()) s.append(' ').append(l.label());
            }
            if (x.legsOut()) s.append(" • Crawling");
            else if (x.oneLeg()) s.append(" • Limping");
            if (x.armsOut()) s.append(" • No weapons");
            else if (x.oneArm()) s.append(" • Sidearm only");
            if (x.heart || x.lung || x.spine) s.append(" • Organ wound");
            if (morphine) s.append(" • Morphine");
            Component title = Component.text("✚ " + s, x.downed ? NamedTextColor.DARK_RED : NamedTextColor.RED);
            if (x.bar == null) {
                x.bar = BossBar.bossBar(title, 1, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
                p.showBossBar(x.bar);
            }
            x.bar.name(title);
            x.bar.progress((float) Math.max(0, Math.min(1, x.blood / 100)));
        }
    }
}
