package net.moddedrealms.box;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Projectile;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class Listeners implements Listener {

    private final BoxPlugin plugin;

    Listeners(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean admin(Player p) {
        return p.getGameMode() == GameMode.CREATIVE && p.hasPermission("box.admin");
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        plugin.joined(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.left(e.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        plugin.storm.protect(e.getPlayer());
        Location d = plugin.dungeon.respawn(e.getPlayer());
        if (d == null) { // died in one of the bigger boxes (or Frostpeak): back at that box's spawn
            Location died = e.getPlayer().getLastDeathLocation();
            int tier = died == null ? 1 : plugin.realms.tierAt(died);
            Realms.Realm r = plugin.realms.get(tier);
            if (tier >= 2 && r.spawn != null && plugin.realms.ready(r) && plugin.profiles.get(e.getPlayer()).rank >= Realms.tierRank(tier)) d = r.spawn;
        }
        e.setRespawnLocation(d != null ? d : plugin.spawn.spawn(plugin.world));
    }

    // ---------------------------------------------------------------- mining and building

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player pl = e.getPlayer();
        Block b = e.getBlock();
        if (b.getWorld() != plugin.world) {
            // the Dungeon, the Rifts and any other world: built, not mined (admins in creative can still edit)
            if (!admin(pl)) e.setCancelled(true);
            return;
        }
        Profile p = plugin.profiles.get(pl);
        Mines.Mine m = plugin.mines.at(b.getX(), b.getY(), b.getZ());
        if (m != null && m.isMineBlock(b.getType())) {
            if (pl.getGameMode() == GameMode.CREATIVE) return;
            int need = Mines.rankFor(m.n);
            if (p.rank < need) {
                e.setCancelled(true);
                plugin.deny(pl, "Mine #" + m.n + " needs Rank " + need + " (you're Rank " + p.rank + ") - /rankup");
                return;
            }
            e.setDropItems(false);
            e.setExpToDrop(0);
            double v = plugin.blockPay(pl, p, m, b.getType());
            p.add(v);
            p.blocks++;
            p.mined++;
            m.left--;
            plugin.hunger.mined(pl);
            double[] tok = new double[1];
            v += plugin.enchants.afterBreak(pl, p, m, b, tok);
            Component bar = Component.text("+" + Econ.money(v), NamedTextColor.GREEN);
            if (tok[0] > 0) bar = bar.append(Component.text("  +" + Enchants.tokens(tok[0]) + " tokens", NamedTextColor.AQUA));
            pl.sendActionBar(bar.append(Component.text("   " + Econ.money(p.balance), NamedTextColor.GRAY)));
            return;
        }
        int plot = Plots.plotAt(b.getX(), b.getZ());
        if (plot >= 0 && Plots.isGenBlock(b.getType())) {
            Profile.Gen gen = p.plot == plot ? p.genAt(b.getX(), b.getY(), b.getZ()) : null;
            if (gen == null) {
                if (!admin(pl)) e.setCancelled(true);
                return;
            }
            e.setDropItems(false);
            collect(pl, p, gen);
            p.gens.remove(gen);
            plugin.plots.removeGenLabel(p, gen);
            plugin.storage.give(pl, plugin.plots.genItem(gen.tier));
            pl.sendActionBar(Component.text("Picked up your gen", NamedTextColor.YELLOW));
            return;
        }
        if (!admin(pl)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player pl = e.getPlayer();
        ItemStack it = e.getItemInHand();
        Integer tier = it.hasItemMeta() ? it.getItemMeta().getPersistentDataContainer().get(plugin.genKey, PersistentDataType.INTEGER) : null;
        if (tier == null) {
            if (!admin(pl)) e.setCancelled(true);
            return;
        }
        Profile p = plugin.profiles.get(pl);
        Block b = e.getBlock();
        if (b.getWorld() != plugin.world || Plots.plotAt(b.getX(), b.getZ()) != p.plot || p.plot < 0
                || !Plots.inGenArea(p.plot, b.getX(), b.getZ()) || b.getY() != BoxPlugin.GROUND + 1) {
            e.setCancelled(true);
            plugin.deny(pl, "Place gens on the grass of your own plot - /plot");
            return;
        }
        if (p.gens.size() >= plugin.econ.maxGens(p)) {
            e.setCancelled(true);
            plugin.deny(pl, "You can have " + plugin.econ.maxGens(p) + " gens at your rank. Rank up for more!");
            return;
        }
        Profile.Gen g = new Profile.Gen(b.getX(), b.getY(), b.getZ(), tier, 0);
        p.gens.add(g);
        plugin.plots.genLabel(plugin.world, p, g);
        pl.playSound(b.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 0.6f, 1.6f);
        pl.sendActionBar(Component.text("Gen placed! Right-click to collect, shift-right-click to upgrade", NamedTextColor.GREEN));
    }

    private void collect(Player pl, Profile p, Profile.Gen gen) {
        if (gen.stored <= 0) return;
        double v = gen.stored;
        gen.stored = 0;
        p.genCollects++;
        plugin.bank.income(p, v);
        plugin.plots.genLabel(plugin.world, p, gen);
        pl.playSound(pl.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.4f);
        pl.sendActionBar(Component.text("+" + Econ.money(v), NamedTextColor.GREEN));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Player pl = e.getPlayer();
        if (e.getAction() == Action.PHYSICAL) {
            e.setCancelled(true);
            return;
        }
        if (e.getHand() != EquipmentSlot.HAND) return;
        boolean right = e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK;
        Power.Rarity crate = plugin.crates.crateAt(e.getClickedBlock());
        if (crate != null) {
            e.setCancelled(true);
            if (e.getAction() == Action.RIGHT_CLICK_BLOCK) plugin.crates.open(pl, crate);
            else if (e.getAction() == Action.LEFT_CLICK_BLOCK) plugin.crates.preview(pl, crate);
            return;
        }
        if (plugin.medical.isDowned(pl)) {
            e.setCancelled(true);
            return;
        }
        Medical.Kind med = plugin.medical.kindOf(e.getItem());
        if (med != null && right) {
            e.setCancelled(true);
            plugin.medical.startTreatment(pl, pl, med);
            return;
        }
        Block cb = e.getClickedBlock();
        if (cb != null && plugin.dungeon.isDungeon(cb.getWorld())) {
            if (cb.getType() == Material.LEVER && plugin.rifts.lever(pl, cb)) {
                e.setCancelled(true);
                return;
            }
            if (cb.getType() == Material.VAULT) {
                e.setCancelled(true);
                if (right) plugin.rifts.treasure(pl, cb);
                return;
            }
        }
        if (plugin.bank.isDrill(e.getItem()) && right) {
            e.setCancelled(true);
            plugin.bank.tryRob(pl);
            return;
        }
        if (cb != null && right && plugin.machines.itemType(e.getItem()) != null) {
            e.setCancelled(true);
            plugin.machines.place(pl, e.getItem(), cb);
            return;
        }
        if (cb != null && cb.getType() == Material.BARRIER && cb.getWorld() == plugin.world) {
            if (right && plugin.machines.click(pl, cb)) {
                e.setCancelled(true);
                return;
            }
            if (e.getAction() == Action.LEFT_CLICK_BLOCK && pl.isSneaking() && plugin.machines.pickUp(pl, cb)) {
                e.setCancelled(true);
                return;
            }
        }
        if (plugin.isTagged(e.getItem(), "power")) {
            e.setCancelled(true);
            plugin.powers.click(pl, (right ? 0 : 2) + (pl.isSneaking() ? 1 : 0));
            return;
        }
        if (plugin.guns.gunTier(e.getItem()) != null) {
            e.setCancelled(true);
            if (right) plugin.guns.trigger(pl, e.getItem());
            return;
        }
        if (plugin.launchers.kind(e.getItem()) != null) {
            e.setCancelled(true);
            if (right && e.getHand() == EquipmentSlot.HAND) plugin.launchers.trigger(pl, pl.getInventory().getItemInMainHand());
            return;
        }
        if (plugin.launchers.isGrenade(e.getItem())) {
            e.setCancelled(true);
            if (right && e.getHand() == EquipmentSlot.HAND) plugin.launchers.throwGrenade(pl, pl.getInventory().getItemInMainHand());
            return;
        }
        if (plugin.launchers.isAmmo(e.getItem())) {
            e.setCancelled(true); // rockets look like fireworks: don't let them fly off on their own
            return;
        }
        if (plugin.isTagged(e.getItem(), "menu") && right) {
            e.setCancelled(true);
            plugin.menus.main(pl);
            return;
        }
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Profile p = plugin.profiles.get(pl);
        Profile.Gen gen = p.genAt(b.getX(), b.getY(), b.getZ());
        if (gen == null) {
            // in the dungeon doors, buttons and levers work (admins may build them); containers never do
            boolean dungeonUse = plugin.dungeon.isDungeon(b.getWorld()) && !(b.getState() instanceof org.bukkit.block.Container);
            if (!admin(pl) && !dungeonUse && b.getType().isInteractable()) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (pl.isSneaking()) {
            if (gen.tier >= plugin.econ.genTiers) {
                plugin.deny(pl, "That gen is already the best tier!");
                return;
            }
            int to = gen.tier + 1;
            if (p.rank < plugin.econ.genRank(to)) {
                plugin.deny(pl, "Upgrading to a " + Plots.GEN_NAMES[to - 1] + " Gen needs Rank " + plugin.econ.genRank(to));
                return;
            }
            double cost = plugin.econ.genCost(to) * 0.6;
            if (!p.take(cost)) {
                plugin.deny(pl, "Upgrade costs " + Econ.money(cost) + " (you need " + Econ.money(cost - p.balance) + " more)");
                return;
            }
            collect(pl, p, gen);
            gen.tier = to;
            b.setType(Plots.GEN_BLOCKS[to - 1], false);
            plugin.plots.genLabel(plugin.world, p, gen);
            pl.playSound(b.getLocation(), Sound.BLOCK_ANVIL_USE, 0.6f, 1.4f);
            pl.sendActionBar(Component.text("Upgraded to a " + Plots.GEN_NAMES[to - 1] + " Gen!", NamedTextColor.GOLD));
        } else collect(pl, p, gen);
    }

    /** Hitting an NPC opens it too (easier on Bedrock and touch screens). NPCs are invulnerable, so no damage event comes for them. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onNpcHit(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        String id = e.getAttacked().getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id == null || !id.startsWith("npc:")) return;
        e.setCancelled(true);
        npc(e.getPlayer(), id);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpc(PlayerInteractEntityEvent e) {
        String id = e.getRightClicked().getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        Player pl = e.getPlayer();
        if (e.getRightClicked() instanceof Minecart) return; // the train: sitting down is handled when you board
        if (e.getHand() == EquipmentSlot.HAND && plugin.bots.is(e.getRightClicked()) && !plugin.isTagged(pl.getInventory().getItemInMainHand(), "power")
                && plugin.guns.def(pl.getInventory().getItemInMainHand()) == null) {
            e.setCancelled(true); // right-click a bot: trade with it
            plugin.bots.open(pl, e.getRightClicked());
            return;
        }
        if (e.getHand() == EquipmentSlot.HAND && plugin.clones.isClone(e.getRightClicked())) {
            Medical.Kind med = plugin.medical.kindOf(pl.getInventory().getItemInMainHand());
            if (med != null) { // patch up a clone in the dungeon, anyone's
                e.setCancelled(true);
                plugin.medical.startCloneTreatment(pl, plugin.clones.of(e.getRightClicked()), med);
                return;
            }
            if (pl.isSneaking() && plugin.clones.handOver(pl, e.getRightClicked())) {
                e.setCancelled(true); // sneak + right-click your clone: give it the weapon in your hand, or take its weapon back
                return;
            }
            if (!pl.isSneaking() && plugin.clones.openOrders(pl, e.getRightClicked())) {
                e.setCancelled(true); // right-click your clone: its orders
                return;
            }
        }
        if (id == null || !id.startsWith("npc:")) {
            if (e.getHand() != EquipmentSlot.HAND) return;
            // right-clicking someone with the power or a gun still uses it
            Medical.Kind med = plugin.medical.kindOf(pl.getInventory().getItemInMainHand());
            if (med != null && e.getRightClicked() instanceof Player patient) {
                e.setCancelled(true);
                plugin.medical.startTreatment(pl, patient, med);
            } else if (plugin.isTagged(pl.getInventory().getItemInMainHand(), "power")) {
                e.setCancelled(true);
                plugin.powers.click(pl, pl.isSneaking() ? 1 : 0);
            } else if (plugin.guns.gunTier(pl.getInventory().getItemInMainHand()) != null) {
                e.setCancelled(true);
                plugin.guns.trigger(pl, pl.getInventory().getItemInMainHand());
            } else if (plugin.launchers.kind(pl.getInventory().getItemInMainHand()) != null) {
                e.setCancelled(true);
                plugin.launchers.trigger(pl, pl.getInventory().getItemInMainHand());
            } else if (plugin.launchers.isGrenade(pl.getInventory().getItemInMainHand())) {
                e.setCancelled(true);
                plugin.launchers.throwGrenade(pl, pl.getInventory().getItemInMainHand());
            } else if (id != null) e.setCancelled(true);
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        npc(pl, id);
    }

    private void npc(Player pl, String id) {
        switch (id) {
            case "npc:drop" -> plugin.drops.claim(pl);
            case "npc:shop" -> plugin.menus.shop(pl);
            case "npc:rankup" -> plugin.menus.rankup(pl);
            case "npc:workers" -> plugin.menus.workers(pl);
            case "npc:plot" -> plugin.toPlot(pl);
            case "npc:rewards" -> plugin.quests.dailyMenu(pl);
            case "npc:pets" -> plugin.pets.menu(pl);
            case "npc:powers" -> plugin.menus.powers(pl);
            case "npc:cosmetics" -> plugin.menus.cosmetics(pl, null);
            case "npc:frostshop" -> plugin.menus.frostShop(pl);
            case "npc:bank" -> plugin.bank.teller(pl);
            case "npc:rshop" -> plugin.realms.shop(pl);
            case "npc:gate" -> plugin.realms.menu(pl);
            case "npc:garage" -> plugin.menus.garage(pl);
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- fighting

    /** Who's really behind this damage: a player, their bullet/fireball/arrow, wolf, clone or turret. */
    private Player source(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (damager == null) return null;
        Player owner = plugin.powers.summonOwner(damager);
        if (owner != null) return owner;
        if (plugin.clones.isClone(damager)) return plugin.clones.ownerOf(damager);
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void debugDamage(EntityDamageEvent e) {
        if (Boolean.getBoolean("box.debugdamage") && e.getEntity() instanceof Player)
            plugin.getLogger().info("DMG " + e.getEntity().getName() + " cause=" + e.getCause() + " dmg=" + e.getDamage() + " final=" + e.getFinalDamage()
                    + " cancelled=" + e.isCancelled() + " by=" + (e instanceof EntityDamageByEntityEvent d ? d.getDamager().getName() : "-"));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        Entity v = e.getEntity();
        Entity damager = e instanceof EntityDamageByEntityEvent d ? d.getDamager() : plugin.pendingBy;
        String id = v.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if ("firework".equals(damager == null ? null : damager.getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING))) {
            e.setCancelled(true);
            return;
        }
        if (v instanceof Player vp && plugin.dungeon.shielded(vp) && plugin.dungeon.mobBehind(damager) != null) { // safe area / arrival grace
            e.setCancelled(true);
            return;
        }
        if (plugin.dungeon.isMob(v) && source(damager) instanceof Player sp && plugin.dungeon.inSafe(sp.getLocation())) { // no farming from the safe area
            e.setCancelled(true);
            sp.sendActionBar(net.kyori.adventure.text.Component.text("Step out of the safe area to fight", net.kyori.adventure.text.format.NamedTextColor.YELLOW));
            return;
        }
        if (plugin.clones.isClone(v)) {
            e.setCancelled(true);
            Player by = source(damager);
            Player cloneOwner = plugin.clones.ownerOf(v);
            if (plugin.gangs.sameGang(by, cloneOwner)) return; // a gang mate's clone: no PvP flag, no damage
            if (by != null && cloneOwner != null && cloneOwner != by && v.getWorld() == plugin.world && !plugin.inPit(v.getLocation()) && !plugin.hurting())
                plugin.flagPvp(by, "attacked " + cloneOwner.getName() + "'s clone");
            if (by != null && plugin.canTarget(by, (LivingEntity) v)) {
                plugin.combat(by, cloneOwner);
                if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
                plugin.clones.damage(v, plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()), by);
            } else if (by == null && !plugin.hurting()) plugin.clones.mobHit(v, e.getDamage(), damager, e.getCause()); // mobs, bosses, arrows, fire
            return;
        }
        Player disguised = plugin.powers.disguiseOwner(v);
        if (disguised != null) {
            e.setCancelled(true);
            Player by = source(damager);
            if (by == disguised) {
                if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
            } else if (e.getCause() != EntityDamageEvent.DamageCause.SUFFOCATION) disguised.damage(e.getDamage(), by != null ? by : damager);
            return;
        }
        if (plugin.golem.is(v)) {
            Player by = source(damager);
            if (by == null) {
                if (e.getCause() != EntityDamageEvent.DamageCause.FIRE_TICK && e.getCause() != EntityDamageEvent.DamageCause.LIGHTNING) e.setCancelled(true);
                return;
            }
            if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
            e.setDamage(plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()) / plugin.golem.armor());
            plugin.golem.hit(by, e.getFinalDamage());
            return;
        }
        if (plugin.storm.is(v)) {
            e.setCancelled(false);
            Player by = source(damager);
            if (by == null) {
                e.setCancelled(true);
                return;
            }
            if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
            e.setDamage(plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()) / plugin.storm.armor());
            plugin.storm.hit(by, e.getFinalDamage());
            return;
        }
        if (plugin.boxBosses.is(v)) {
            e.setCancelled(true);
            Player by = source(damager);
            if (by == null || plugin.medical.isDowned(by)) return;
            if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
            plugin.boxBosses.hit(v, by, plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()));
            return;
        }
        if (plugin.bots.is(v)) {
            e.setCancelled(true);
            Player by = source(damager);
            if (by == null) {
                if (!plugin.hurting() && damager != null && !plugin.bots.is(damager)) plugin.bots.hurt(v, e.getDamage(), null); // mobs, fire
                return;
            }
            if (plugin.medical.isDowned(by)) return;
            if (damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
            plugin.bots.hit(v, by, plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()));
            return;
        }
        if (plugin.bank.isGuard(v)) {
            e.setCancelled(true);
            Player by = source(damager);
            if (by != null && plugin.bank.robber != null) plugin.bank.guardHit((org.bukkit.entity.Mannequin) v, by, e.getDamage());
            return;
        }
        if (id != null) {
            e.setCancelled(true);
            // hitting an NPC opens it too (easier on Bedrock and touch screens)
            if (damager instanceof Player pl && id.startsWith("npc:")) npc(pl, id);
            return;
        }
        if (!(v instanceof Player victim)) {
            Player by = source(damager), owner = plugin.powers.summonOwner(v);
            if (by != null && plugin.medical.isDowned(by)) {
                e.setCancelled(true);
                return;
            }
            if (plugin.dungeon.isDungeon(v.getWorld())) {
                // dungeon mobs and bosses: anything players do counts; bosses share out rewards by damage
                if (owner != null) {
                    if (by != null) e.setCancelled(true);
                    return;
                }
                if (by != null && damager == by && !plugin.hurting() && plugin.isTagged(by.getInventory().getItemInMainHand(), "power")) plugin.powers.click(by, by.isSneaking() ? 3 : 2);
                if (by != null && damager == by) e.setDamage(plugin.dgear.blade(by, e.getDamage()));
                if (by != null && !plugin.bosses.isBoss(v)) e.setDamage(e.getDamage() * plugin.getConfig().getDouble("dungeon.player-damage-bonus", 1.5)); // most Box players fight with pickaxes
                if (by != null) e.setDamage(plugin.powers.dealing(by, (LivingEntity) v, e.getDamage()) / plugin.bosses.armor(v));
                if (by != null) plugin.bosses.hit(v, by, e.getFinalDamage());
                return;
            }
            // summons (wolves) and the like: other players' things only in the Pit, or between PvP players; never a gang mate's
            if (owner != null && plugin.gangs.sameGang(by, owner)) {
                e.setCancelled(true);
                return;
            }
            if (owner != null && by != null && by != owner && !(plugin.inPit(v.getLocation()) && plugin.inPit(by.getLocation()))) {
                if (!plugin.hurting()) plugin.flagPvp(by, "attacked " + owner.getName() + "'s " + Dungeon.nice(v.getType()).toLowerCase());
                if (!plugin.pvpOk(by, owner)) e.setCancelled(true);
                else plugin.combat(by, owner);
            } else if (owner != null && by == owner) e.setCancelled(true);
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            victim.teleport(plugin.spawn.spawn(plugin.world));
            return;
        }
        Player attacker = source(damager);
        boolean dungeon = plugin.dungeon.isDungeon(victim.getWorld());
        if (attacker != null && plugin.medical.isDowned(attacker)) {
            e.setCancelled(true);
            return;
        }
        if (dungeon) {
            if (attacker != null && attacker != victim) { // no PvP in the dungeon
                e.setCancelled(true);
                return;
            }
            double after = plugin.powers.taking(victim, damager, null, e.getDamage());
            if (after < 0) {
                e.setCancelled(true);
                return;
            }
            e.setDamage(plugin.dgear.armour(victim, after));
            if (victim.getHealth() - e.getFinalDamage() <= 0 && !plugin.medical.isDowned(victim) && plugin.powers.revive(victim)) {
                e.setCancelled(true);
                return;
            }
            plugin.medical.damaged(e, victim, damager);
            return;
        }
        if (damager != null && plugin.storm.isStorm(damager) && !plugin.storm.canHurt(victim)) {
            e.setCancelled(true); // the plaza is safe, and you get a moment after (re)spawning
            return;
        }
        if (damager != null && (plugin.golem.is(damager) || plugin.storm.isStorm(damager) || plugin.bank.isGuard(damager)
                || plugin.boxBosses.is(damager) || plugin.bots.is(damager))) {
            // the golem's slams and ore rain, the storm's skulls and beams, bank guards hitting a robber: fine anywhere
        } else if (attacker != null) {
            if (attacker == victim) {
                e.setCancelled(true);
                return;
            }
            if (plugin.gangs.sameGang(attacker, victim)) { // no friendly fire, the Battle Pit included
                e.setCancelled(true);
                attacker.sendActionBar(Component.text(victim.getName() + " is in your gang", NamedTextColor.YELLOW));
                return;
            }
            boolean zone = (plugin.inPit(victim.getLocation()) && plugin.inPit(attacker.getLocation())) || plugin.bank.heistFight(victim.getLocation(), attacker.getLocation());
            if (!zone) {
                // anyone not in /pvp who goes for another player is put in PvP; players not in PvP can't be hurt
                if (!plugin.hurting()) plugin.flagPvp(attacker, "attacked " + victim.getName());
                if (!plugin.pvpOk(attacker, victim)) {
                    e.setCancelled(true);
                    attacker.sendActionBar(Component.text(victim.getName() + " isn't in PvP, so they're protected (fight in the Battle Pit, or both use /pvp)", NamedTextColor.RED));
                    return;
                }
            }
            plugin.combat(attacker, victim);
            if (damager == attacker && !plugin.hurting() && plugin.isTagged(attacker.getInventory().getItemInMainHand(), "power")) plugin.powers.click(attacker, attacker.isSneaking() ? 3 : 2);
            e.setDamage(plugin.powers.dealing(attacker, victim, e.getDamage()));
        } else if (!plugin.inPit(victim.getLocation()) && !(plugin.storm.alive() && plugin.storm.fighting(victim)) && !(plugin.golem.alive() && plugin.golem.entity().getLocation().distanceSquared(victim.getLocation()) < 30 * 30)) {
            e.setCancelled(true); // no stray damage outside the fighting areas
            return;
        }
        double after = plugin.powers.taking(victim, damager, attacker, e.getDamage());
        if (after < 0) {
            e.setCancelled(true);
            return;
        }
        e.setDamage(after);
        if (victim.getHealth() - e.getFinalDamage() <= 0 && plugin.powers.revive(victim)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onProjectile(ProjectileHitEvent e) {
        Projectile pr = e.getEntity();
        Location at = e.getHitEntity() != null ? e.getHitEntity().getLocation() : e.getHitBlock() != null
                ? e.getHitBlock().getLocation().add(0.5, 1, 0.5) : pr.getLocation();
        if (plugin.storm.skullHit(pr, e.getHitEntity()) || plugin.guns.hit(pr, e.getHitEntity()) || plugin.powers.projectileHit(pr, e.getHitEntity(), at))
            e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
        plugin.powers.endAll(victim);
        plugin.rifts.died(victim);
        plugin.dungeon.died(victim);
        plugin.bank.died(victim);
        Player killer = victim.getKiller();
        if (killer == null || killer == victim || !(plugin.inPit(victim.getLocation()) || plugin.pvpOk(killer, victim))) return;
        Profile vp = plugin.profiles.get(victim), kp = plugin.profiles.get(killer);
        double steal = Math.min(vp.balance * plugin.econ.killShare, plugin.econ.rankCost(Math.min(plugin.econ.maxRank, kp.rank + 1)));
        if (steal > 0) {
            vp.balance -= steal;
            kp.add(steal);
        }
        kp.kills++;
        plugin.cosmetics.killEffect(killer, victim.getLocation());
        killer.sendActionBar(Component.text("You knocked out " + victim.getName() + " +" + Econ.money(steal), NamedTextColor.GOLD));
        victim.sendMessage(Component.text(killer.getName() + " took " + Econ.money(steal) + " from you", NamedTextColor.RED));
        plugin.bounties.claimed(killer, victim);
    }

    @EventHandler
    public void onMobDeath(EntityDeathEvent e) {
        if (e.getEntity() instanceof Player) return;
        plugin.bosses.died(e);
        plugin.dungeon.mobDied(e);
        e.getDrops().clear();
        e.setDroppedExp(0);
    }

    @EventHandler
    public void onDismount(org.bukkit.event.entity.EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p) plugin.vehicles.dismounted(p, e.getDismounted());
    }

    @EventHandler
    public void onFish(org.bukkit.event.player.PlayerFishEvent e) {
        if (e.getState() == org.bukkit.event.player.PlayerFishEvent.State.IN_GROUND || e.getState() == org.bukkit.event.player.PlayerFishEvent.State.REEL_IN)
            plugin.dgear.grapple(e.getPlayer(), e.getHook());
    }

    @EventHandler
    public void onTarget(org.bukkit.event.entity.EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && (plugin.medical.isDowned(p) || plugin.dungeon.isMob(e.getEntity()) && plugin.dungeon.shielded(p))) e.setCancelled(true);
        else if (plugin.clones.isClone(e.getTarget()) && plugin.clones.untargetable(e.getTarget())) e.setCancelled(true);
    }

    @EventHandler
    public void onSwap(org.bukkit.event.player.PlayerSwapHandItemsEvent e) {
        if (plugin.guns.gunTier(e.getPlayer().getInventory().getItemInMainHand()) == null) return;
        e.setCancelled(true);
        plugin.guns.swapKey(e.getPlayer());
    }

    @EventHandler
    public void onHeld(org.bukkit.event.player.PlayerItemHeldEvent e) {
        plugin.guns.switched(e.getPlayer());
        plugin.launchers.switched(e.getPlayer());
    }

    @EventHandler
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().clear();
    }

    // ---------------------------------------------------------------- the train

    @EventHandler
    public void onBoard(VehicleEnterEvent e) {
        if (e.getVehicle() instanceof Minecart cart && e.getEntered() instanceof Player p && !plugin.train.board(p, cart)) e.setCancelled(true);
    }

    @EventHandler
    public void onRide(VehicleMoveEvent e) {
        if (e.getVehicle() instanceof Minecart cart) plugin.train.moved(cart);
    }

    @EventHandler
    public void onGetOff(VehicleExitEvent e) {
        if (e.getVehicle() instanceof Minecart cart) plugin.train.left(cart);
    }

    @EventHandler
    public void onCartHit(VehicleDamageEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onCartBreak(VehicleDestroyEvent e) {
        e.setCancelled(true);
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        if (plugin.hunger.enabled()) return; // eating works; Hunger drains food in the Box world, vanilla in the Dungeon
        e.setCancelled(true);
        e.getEntity().setFoodLevel(20);
    }

    // ---------------------------------------------------------------- items

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        ItemStack it = e.getItemDrop().getItemStack();
        if (plugin.guns.gunTier(it) != null && e.getPlayer().getOpenInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING) {
            // Q with a gun reloads it (dropping still works from the inventory screen)
            e.setCancelled(true);
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> plugin.guns.reloadKey(e.getPlayer()));
            return;
        }
        if (plugin.launchers.kind(it) != null && e.getPlayer().getOpenInventory().getType() == org.bukkit.event.inventory.InventoryType.CRAFTING) {
            e.setCancelled(true); // Q with a launcher reloads it too
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> plugin.launchers.reloadKey(e.getPlayer()));
            return;
        }
        if (plugin.isTagged(it, "pickaxe") || plugin.isTagged(it, "menu") || plugin.isTagged(it, "power")) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Menus.Menu m) {
            e.setCancelled(true);
            if (e.getClickedInventory() != e.getView().getTopInventory()) return;
            var action = m.actions.get(e.getRawSlot());
            if (action != null) action.accept(e.getClick());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menus.Menu) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- keeping players in the playable area

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to.getBlockX() == e.getFrom().getBlockX() && to.getBlockZ() == e.getFrom().getBlockZ()) return;
        if (to.getWorld() != plugin.world || admin(e.getPlayer())) return;
        if (!plugin.allowedArea(to)) {
            e.setCancelled(true);
            plugin.deny(e.getPlayer(), "That's the edge of the Box!");
        }
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        Player who = e.getPlayer();
        if (plugin.gangs.chatting.contains(who.getUniqueId())) { // gang chat mode (/g): to the gang only
            e.setCancelled(true);
            String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.message());
            Gangs.Gang sent = plugin.gangs.of(who.getUniqueId());
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> plugin.gangs.chat(who, text, sent));
            return;
        }
        Profile p = plugin.profiles.get(e.getPlayer());
        int rank = p.rank;
        Component prefix = plugin.perms.prefix(e.getPlayer()).append(plugin.cosmetics.title(p)).append(BoxPlugin.rebirthBadge(p))
                .append(plugin.gangs.tag(who.getUniqueId()));
        e.renderer((src, name, msg, viewer) -> prefix.append(Component.text("[" + rank + "] ", NamedTextColor.LIGHT_PURPLE))
                .append(name.colorIfAbsent(NamedTextColor.WHITE)).append(Component.text(": ", NamedTextColor.GRAY)).append(msg));
    }
}
