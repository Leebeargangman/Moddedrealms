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
        e.setRespawnLocation(plugin.spawn.spawn(plugin.world));
    }

    // ---------------------------------------------------------------- mining and building

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player pl = e.getPlayer();
        Block b = e.getBlock();
        if (b.getWorld() != plugin.world) return;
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
            double v = plugin.mines.value(m, b.getType()) * plugin.econ.sellMult(p) * plugin.econ.fortuneMult(p);
            p.add(v);
            p.blocks++;
            m.left--;
            pl.sendActionBar(Component.text("+" + Econ.money(v), NamedTextColor.GREEN).append(Component.text("   " + Econ.money(p.balance), NamedTextColor.GRAY)));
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
            pl.getInventory().addItem(plugin.plots.genItem(gen.tier));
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
        p.add(v);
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
        if (plugin.isTagged(e.getItem(), "menu") && (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK)) {
            e.setCancelled(true);
            plugin.menus.main(pl);
            return;
        }
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Profile p = plugin.profiles.get(pl);
        Profile.Gen gen = p.genAt(b.getX(), b.getY(), b.getZ());
        if (gen == null) {
            if (!admin(pl) && b.getType().isInteractable()) e.setCancelled(true);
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

    @EventHandler(priority = EventPriority.HIGH)
    public void onNpc(PlayerInteractEntityEvent e) {
        String id = e.getRightClicked().getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        npc(e.getPlayer(), id);
    }

    private void npc(Player pl, String id) {
        switch (id) {
            case "npc:shop" -> plugin.menus.shop(pl);
            case "npc:rankup" -> plugin.menus.rankup(pl);
            case "npc:workers" -> plugin.menus.workers(pl);
            case "npc:plot" -> plugin.toPlot(pl);
            default -> {
            }
        }
    }

    // ---------------------------------------------------------------- fighting

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        String id = e.getEntity().getPersistentDataContainer().get(plugin.tag, PersistentDataType.STRING);
        if (id != null) {
            e.setCancelled(true);
            // hitting an NPC opens it too (easier on Bedrock and touch screens)
            if (e instanceof EntityDamageByEntityEvent d && d.getDamager() instanceof Player pl) npc(pl, id);
            return;
        }
        if (!(e.getEntity() instanceof Player victim)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            victim.teleport(plugin.spawn.spawn(plugin.world));
            return;
        }
        if (e instanceof EntityDamageByEntityEvent d) {
            Player attacker = d.getDamager() instanceof Player a ? a
                    : d.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player a2 ? a2 : null;
            if (attacker == null) return;
            if (!BoxPlugin.inPvp(victim.getLocation()) || !BoxPlugin.inPvp(attacker.getLocation())) {
                e.setCancelled(true);
                attacker.sendActionBar(Component.text("PvP is only inside the red ring around King of the Hill", NamedTextColor.RED));
            }
        } else if (!BoxPlugin.inPvp(victim.getLocation())) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
        Player killer = victim.getKiller();
        if (killer == null || killer == victim) return;
        Profile vp = plugin.profiles.get(victim), kp = plugin.profiles.get(killer);
        double steal = Math.min(vp.balance * plugin.econ.killShare, plugin.econ.rankCost(Math.min(plugin.econ.maxRank, kp.rank + 1)));
        if (steal > 0) {
            vp.balance -= steal;
            kp.add(steal);
        }
        kp.kills++;
        killer.sendActionBar(Component.text("You knocked out " + victim.getName() + " +" + Econ.money(steal), NamedTextColor.GOLD));
        victim.sendMessage(Component.text(killer.getName() + " took " + Econ.money(steal) + " from you", NamedTextColor.RED));
    }

    @EventHandler
    public void onHunger(FoodLevelChangeEvent e) {
        e.setCancelled(true);
        e.getEntity().setFoodLevel(20);
    }

    // ---------------------------------------------------------------- items

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        ItemStack it = e.getItemDrop().getItemStack();
        if (plugin.isTagged(it, "pickaxe") || plugin.isTagged(it, "menu")) e.setCancelled(true);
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
        int x = to.getBlockX(), z = to.getBlockZ();
        boolean spawnArea = Math.abs(x) <= 90 && Math.abs(z) <= 90;
        boolean plotArea = x >= Plots.ORIGIN - 8 && z >= Plots.ORIGIN - 8;
        if (!spawnArea && !plotArea) {
            e.setCancelled(true);
            plugin.deny(e.getPlayer(), "That's the edge of the Box!");
        }
    }

    @EventHandler
    public void onChat(AsyncChatEvent e) {
        Profile p = plugin.profiles.get(e.getPlayer());
        int rank = p.rank;
        e.renderer((src, name, msg, viewer) -> Component.text("[" + rank + "] ", NamedTextColor.LIGHT_PURPLE)
                .append(name.colorIfAbsent(NamedTextColor.WHITE)).append(Component.text(": ", NamedTextColor.GRAY)).append(msg));
    }
}
