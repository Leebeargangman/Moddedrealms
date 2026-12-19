package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/** Escrow by victim. Each placement has its own deadline so a top-up can't delay someone else's refund. */
final class Bounties implements CommandExecutor {
    private record Stake(UUID placer, double amount, long expires) {}

    private final BoxPlugin plugin;
    private final File file;
    private final Map<UUID, List<Stake>> pots = new HashMap<>();
    /** Refunds a balance couldn't take exactly yet (see Econ.credit), paid on a later check; a rebirth forfeits them. */
    private final Map<UUID, List<Double>> owed = new HashMap<>();
    private boolean ready, dirty;

    Bounties(BoxPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "bounties.yml");
    }

    void load() {
        if (ready) return;
        try {
            YamlConfiguration y = new YamlConfiguration();
            if (file.exists()) y.load(file);
            var owedSection = y.getConfigurationSection("owed");
            if (owedSection != null) for (String key : owedSection.getKeys(false)) {
                UUID id = UUID.fromString(key);
                // Also accept the original single refund per player.
                Object raw = owedSection.get(key);
                List<?> amounts = raw instanceof List<?> list ? list : List.of(owedSection.getDouble(key));
                if (plugin.profiles.get(id) == null || amounts.isEmpty()) throw new IllegalArgumentException("owed." + key);
                for (Object value : amounts) {
                    if (!(value instanceof Number n) || !(n.doubleValue() > 0) || !Double.isFinite(n.doubleValue()))
                        throw new IllegalArgumentException("owed." + key);
                    owe(id, n.doubleValue());
                }
            }
            for (String key : y.getKeys(false)) {
                if (key.equals("owed")) continue;
                UUID victim = UUID.fromString(key);
                var section = y.getConfigurationSection(key);
                if (section == null) throw new IllegalArgumentException(key);
                for (String index : section.getKeys(false)) {
                    String path = index + ".";
                    UUID from = UUID.fromString(section.getString(path + "placer", ""));
                    double amount = section.getDouble(path + "amount");
                    long expires = section.getLong(path + "expires");
                    if (!(amount > 0) || !Double.isFinite(amount) || expires <= 0 || victim.equals(from)
                            || plugin.profiles.get(from) == null || plugin.profiles.get(victim) == null)
                        throw new IllegalArgumentException(key + "." + index);
                    pots.computeIfAbsent(victim, k -> new ArrayList<>()).add(new Stake(from, amount, expires));
                }
            }
            ready = true;
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException e) {
            pots.clear();
            owed.clear();
            plugin.getLogger().severe("Bounties disabled. Check bounties.yml: " + e.getMessage());
            return;
        }
        expire();
        long interval = 20L * Math.max(1, plugin.getConfig().getInt("bounties.check-seconds", 60));
        Bukkit.getScheduler().runTaskTimer(plugin, this::expire, interval, interval);
    }

    /** Call alongside every profiles.save(), including the admin save and shutdown. */
    void save() {
        if (!ready || !dirty) return;
        YamlConfiguration y = new YamlConfiguration();
        pots.forEach((victim, stakes) -> {
            int i = 0;
            for (Stake s : stakes) {
                String key = victim + "." + i++ + ".";
                y.set(key + "placer", s.placer.toString());
                y.set(key + "amount", s.amount);
                y.set(key + "expires", s.expires);
            }
        });
        owed.forEach((id, amounts) -> y.set("owed." + id, amounts));
        File tmp = new File(file.getParentFile(), "bounties.yml.tmp");
        try {
            y.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().severe("Couldn't save bounties.yml: " + e.getMessage());
        }
    }

    private void expire() {
        long now = System.currentTimeMillis();
        pots.values().removeIf(stakes -> {
            refundDue(stakes, now);
            return stakes.isEmpty();
        });
        owed.entrySet().removeIf(e -> {
            Profile owner = plugin.profiles.get(e.getKey());
            e.getValue().removeIf(amount -> {
                double after = Econ.credit(owner.balance, amount);
                if (Double.isNaN(after)) return false;
                owner.balance = after;
                dirty = true;
                Player online = Bukkit.getPlayer(e.getKey());
                if (online != null) online.sendMessage(Component.text("Bounty refund paid: " + Econ.money(amount) + ".", NamedTextColor.GREEN));
                return true;
            });
            return e.getValue().isEmpty();
        });
    }

    // Adding unrelated stakes into one double can lose a small refund before credit() ever sees it.
    private void owe(UUID id, double amount) {
        owed.computeIfAbsent(id, ignored -> new ArrayList<>()).add(amount);
    }

    /** A rebirth sets money to $0; refunds still owed go the same way (they'd otherwise land after the reset). */
    void reborn(UUID id) {
        if (owed.remove(id) != null) dirty = true;
    }

    private void refundDue(List<Stake> stakes, long now) {
        stakes.removeIf(s -> {
            if (s.expires > now) return false;
            Profile owner = plugin.profiles.get(s.placer);
            double after = Econ.credit(owner.balance, s.amount);
            dirty = true;
            Player online = Bukkit.getPlayer(s.placer);
            if (Double.isNaN(after)) { // their balance can't take it exactly now: keep it owed instead of losing or inflating it
                owe(s.placer, s.amount);
                if (online != null) online.sendMessage(Component.text("Bounty expired. " + Econ.money(s.amount)
                        + " is owed back to you and paid once your balance can take it exactly.", NamedTextColor.YELLOW));
                return true;
            }
            owner.balance = after; // their own money, not new earnings
            if (online != null) online.sendMessage(Component.text("Bounty expired. Refunded " + Econ.money(s.amount) + ".", NamedTextColor.GREEN));
            return true;
        });
    }

    boolean hasPlaced(UUID id) {
        return pots.values().stream().anyMatch(stakes -> stakes.stream().anyMatch(s -> s.placer.equals(id)));
    }

    private double total(List<Stake> stakes) {
        return stakes.stream().mapToDouble(Stake::amount).sum();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player pl)) return true;
        if (!ready) return error(pl, "Bounties are unavailable.");
        if (args.length == 0) {
            expire();
            menu(pl);
            return true;
        }
        if (args.length != 2) return error(pl, "/bounty <player> <amount>");
        Player online = Bukkit.getPlayerExact(args[0]);
        Profile target = online == null ? plugin.profiles.byName(args[0]) : plugin.profiles.get(online);
        if (target == null) return error(pl, "That player hasn't played Box.");
        Profile from = plugin.profiles.get(pl);
        if (from.id.equals(target.id)) return error(pl, "You can't place a bounty on yourself.");
        if (plugin.gangs.sameGang(from.id, target.id)) return error(pl, "You can't place a bounty on someone in your gang.");
        double amount = BoxPlugin.parse(args[1]);
        if (!Double.isFinite(amount) || amount < minimum()) return error(pl, "Minimum bounty is " + Econ.money(minimum()) + ".");
        List<Stake> stakes = pots.get(target.id);
        if (stakes == null) stakes = new ArrayList<>();
        long now = System.currentTimeMillis();
        refundDue(stakes, now);
        if (amount > from.balance || !Double.isFinite(from.balance)) return error(pl, "You don't have that much.");
        long duration = Math.round(plugin.getConfig().getDouble("bounties.expiry-days", 7) * 86_400_000);
        if (duration <= 0 || duration > Long.MAX_VALUE - now) return error(pl, "Invalid bounty duration.");
        if (stakes.size() >= plugin.getConfig().getInt("bounties.max-stakes", 256)) return error(pl, "This bounty is full.");
        // Never create money that wasn't debited. Above ~$9 quadrillion a double can't hold every whole dollar, so the
        // debit and the pot's growth are checked against the typed amount; the stake is what the pot really gained.
        double sum = total(stakes);
        Econ.Move mv = Econ.move(from.balance, sum, amount);
        if (mv == null) return error(pl, "That amount is too small to count against your balance or this bounty. Try a bigger one.");
        from.balance = Math.max(0, mv.from());
        amount = mv.to() - sum;
        pots.put(target.id, stakes);
        stakes.add(new Stake(from.id, amount, now + duration));
        dirty = true;
        pl.sendMessage(Component.text("Placed " + Econ.money(amount) + " on " + target.name + ". Total " + Econ.money(total(stakes)), NamedTextColor.GOLD));
        pl.playSound(pl.getLocation(), "moddedrealms:bounty.placed", 1, 1);
        return true;
    }

    private double minimum() {
        return Math.max(1, plugin.getConfig().getDouble("bounties.minimum", 1000));
    }

    private boolean error(Player pl, String message) {
        pl.sendMessage(Component.text(message, NamedTextColor.RED));
        return true;
    }

    /** Called after a qualifying PvP knockout. No contributor can take any part of this pot. */
    public void claimed(Player killer, Player victim) {
        if (!ready || killer == null || victim == null || killer.getUniqueId().equals(victim.getUniqueId())) return;
        if (plugin.gangs.sameGang(killer, victim)) return; // no cashing in on a gang mate
        UUID id = victim.getUniqueId();
        List<Stake> stakes = pots.get(id);
        if (stakes == null) return;
        refundDue(stakes, System.currentTimeMillis());
        if (stakes.isEmpty()) {
            pots.remove(id);
            return;
        }
        if (stakes.stream().anyMatch(s -> s.placer.equals(killer.getUniqueId()))) return;
        double payout = total(stakes);
        Profile winner = plugin.profiles.get(killer);
        double after = Econ.credit(winner.balance, payout);
        if (Double.isNaN(after)) {
            error(killer, "Your balance can't take this bounty exactly. The bounty is still open.");
            return;
        }
        pots.remove(id);
        dirty = true;
        winner.balance = after;
        winner.earned += payout;
        Bukkit.broadcast(Component.text(killer.getName() + " claimed the " + Econ.money(payout) + " bounty on " + victim.getName() + "!", NamedTextColor.GOLD));
        killer.playSound(killer.getLocation(), "moddedrealms:bounty.claimed", 1, 1);
    }

    private void menu(Player pl) {
        Menus menus = plugin.menus;
        Menus.Menu m = menus.open(pl, 6, "Biggest bounties");
        ItemStack hint = Menus.item(Material.PAPER, Menus.t("Place a bounty", NamedTextColor.GOLD),
                List.of(Menus.t("/bounty <player> <amount>", NamedTextColor.YELLOW),
                        Menus.t("Minimum " + Econ.money(minimum()), NamedTextColor.GRAY),
                        Menus.t("Placers cannot collect the reward.", NamedTextColor.GRAY)));
        hint.editMeta(meta -> meta.setItemModel(new NamespacedKey("moddedrealms", "bounty_poster")));
        menus.set(m, 49, hint, null);
        Map<UUID, Double> totals = new HashMap<>();
        pots.forEach((id, stakes) -> totals.put(id, total(stakes)));
        int slot = 0;
        for (UUID id : totals.keySet().stream().sorted(Comparator.comparingDouble(totals::get).reversed()).limit(45).toList()) {
            var names = new LinkedHashSet<String>();
            for (Stake s : pots.get(id)) names.add(plugin.profiles.get(s.placer).name);
            List<Component> lore = new ArrayList<>();
            lore.add(Menus.t("Reward " + Econ.money(totals.get(id)), NamedTextColor.GREEN));
            lore.add(Menus.t("Placed by", NamedTextColor.GRAY));
            int lines = Math.max(1, plugin.getConfig().getInt("bounties.names-shown", 8));
            names.stream().limit(lines).forEach(n -> lore.add(Menus.t(n, NamedTextColor.WHITE)));
            if (names.size() > lines) lore.add(Menus.t("and " + (names.size() - lines) + " more", NamedTextColor.GRAY));
            ItemStack head = Menus.item(Material.PLAYER_HEAD, Menus.t(plugin.profiles.get(id).name, NamedTextColor.GOLD), lore);
            head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(Bukkit.getOfflinePlayer(id)));
            menus.set(m, slot++, head, null);
        }
        pl.openInventory(m.inv);
    }
}
