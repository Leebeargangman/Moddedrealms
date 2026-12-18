package net.moddedrealms.box;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * Gangs (1.13.0): up to 8 players under a name and a [TAG]. Leader, officers and members; a shared gang bank;
 * gang chat (/g); no friendly fire and no bounties on gang mates. Saved in gangs.yml next to players.yml.
 */
final class Gangs implements CommandExecutor {

    enum Role { MEMBER, OFFICER, LEADER }

    static final class Gang {
        String name, tag;
        UUID leader;
        final Set<UUID> officers = new HashSet<>();
        final Set<UUID> members = new LinkedHashSet<>(); // everyone, the leader and officers too
        double bank;
        /** What each member has put in the bank, minus what they took out (a rebirth forfeits it, see reborn). */
        final Map<UUID, Double> put = new HashMap<>();
        long created;

        Role role(UUID id) {
            return id.equals(leader) ? Role.LEADER : officers.contains(id) ? Role.OFFICER : Role.MEMBER;
        }

        NamedTextColor color() {
            return COLORS[Math.floorMod(tag.hashCode(), COLORS.length)];
        }
    }

    private record Invite(String gang, long expires) {}

    private static final NamedTextColor[] COLORS = {NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.YELLOW, NamedTextColor.GREEN,
            NamedTextColor.AQUA, NamedTextColor.BLUE, NamedTextColor.LIGHT_PURPLE, NamedTextColor.DARK_AQUA, NamedTextColor.DARK_GREEN};
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{3,16}"), TAG = Pattern.compile("[A-Za-z0-9]{2,4}");

    private final BoxPlugin plugin;
    private final File file;
    private final Map<String, Gang> gangs = new LinkedHashMap<>(); // by lower-case name
    /** Who is in which gang. Concurrent because async chat reads it for the [TAG] and gang chat; only the main thread writes. */
    private final Map<UUID, Gang> of = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Invite> invites = new HashMap<>();
    /** Players whose normal chat goes to the gang (/g with no message toggles it). */
    final Set<UUID> chatting = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean dirty;

    Gangs(BoxPlugin plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "gangs.yml");
    }

    void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String key : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(key);
            if (s == null) continue;
            try {
                Gang g = new Gang();
                g.name = s.getString("name", key);
                g.tag = s.getString("tag", "");
                g.leader = UUID.fromString(s.getString("leader", ""));
                for (String m : s.getStringList("members")) g.members.add(UUID.fromString(m));
                for (String m : s.getStringList("officers")) g.officers.add(UUID.fromString(m));
                g.members.add(g.leader);
                g.officers.retainAll(g.members);
                g.officers.remove(g.leader);
                g.bank = Math.max(0, s.getDouble("bank"));
                ConfigurationSection put = s.getConfigurationSection("put");
                if (put != null) for (String m : put.getKeys(false)) if (put.getDouble(m) > 0) g.put.put(UUID.fromString(m), put.getDouble(m));
                g.created = s.getLong("created");
                if (!TAG.matcher(g.tag).matches()) throw new IllegalArgumentException("bad tag " + g.tag);
                gangs.put(g.name.toLowerCase(Locale.ROOT), g);
                for (UUID m : g.members) of.putIfAbsent(m, g);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("gangs.yml: skipped " + key + ": " + e.getMessage());
            }
        }
    }

    /** Called with every profiles.save() (the minute timer, /boxadmin save and shutdown). */
    void save() {
        if (!dirty) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Gang g : gangs.values()) {
            String k = g.name.toLowerCase(Locale.ROOT) + ".";
            y.set(k + "name", g.name);
            y.set(k + "tag", g.tag);
            y.set(k + "leader", g.leader.toString());
            y.set(k + "members", g.members.stream().map(UUID::toString).toList());
            y.set(k + "officers", g.officers.stream().map(UUID::toString).toList());
            y.set(k + "bank", g.bank);
            g.put.forEach((id, v) -> y.set(k + "put." + id, v));
            y.set(k + "created", g.created);
        }
        File tmp = new File(file.getParentFile(), "gangs.yml.tmp");
        try {
            y.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            dirty = false;
        } catch (IOException e) {
            plugin.getLogger().severe("Couldn't save gangs.yml: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- used by the rest of Box

    Gang of(UUID id) {
        return of.get(id);
    }

    boolean sameGang(UUID a, UUID b) {
        if (a == null || b == null || a.equals(b)) return false;
        Gang g = of.get(a);
        return g != null && g == of.get(b);
    }

    boolean sameGang(Player a, Player b) {
        return a != null && b != null && sameGang(a.getUniqueId(), b.getUniqueId());
    }

    /** "[TAG] " in the gang's colour, for chat and the tab list (empty when not in a gang). */
    Component tag(UUID id) {
        Gang g = of.get(id);
        return g == null ? Component.empty() : Component.text("[" + g.tag + "] ", g.color());
    }

    Collection<Gang> all() {
        return gangs.values();
    }

    /** PvP knockouts by everyone in the gang (the website board and /gang top). */
    long kills(Gang g) {
        long n = 0;
        for (UUID m : g.members) {
            Profile p = plugin.profiles.get(m);
            if (p != null) n += p.kills;
        }
        return n;
    }

    /** A rebirth sets money and the Gen Bank to $0; what you parked in the gang bank goes the same way. */
    void reborn(UUID id) {
        Gang g = of.get(id);
        if (g == null) return;
        double mine = g.put.getOrDefault(id, 0.0);
        if (mine > 0) g.bank = Math.max(0, g.bank - mine);
        g.put.remove(id);
        dirty = true;
    }

    /**
     * A withdrawal comes off the withdrawer's own deposits first, then off everyone else's in proportion, so what's
     * recorded as put in never adds up to more than the bank holds and nobody's share goes negative.
     */
    private void tookOut(Gang g, UUID by, double amount) {
        double own = Math.max(0, g.put.getOrDefault(by, 0.0));
        g.put.put(by, own - Math.min(own, amount));
        double total = 0;
        for (Map.Entry<UUID, Double> e : g.put.entrySet()) {
            if (e.getValue() <= 0) e.setValue(0.0);
            total += e.getValue();
        }
        if (total > g.bank && total > 0) {
            double keep = Math.max(0, g.bank) / total;
            g.put.replaceAll((id, v) -> v * keep);
        }
        g.put.values().removeIf(v -> v <= 0);
    }

    /** The gang money a rebirth would take away (shown in the rebirth menu). */
    double parked(UUID id) {
        Gang g = of.get(id);
        return g == null ? 0 : Math.min(g.bank, Math.max(0, g.put.getOrDefault(id, 0.0)));
    }

    void quit(Player p) {
        chatting.remove(p.getUniqueId());
    }

    // ---------------------------------------------------------------- commands

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player pl)) return true;
        if (command.getName().equals("g")) {
            if (args.length == 0) toggleChat(pl);
            else chat(pl, String.join(" ", args), of.get(pl.getUniqueId()));
            return true;
        }
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> menu(pl);
            case "create" -> create(pl, args);
            case "invite" -> invite(pl, args);
            case "join", "accept" -> join(pl, args);
            case "leave" -> leave(pl);
            case "kick" -> kick(pl, args);
            case "promote" -> promote(pl, args, true);
            case "demote" -> promote(pl, args, false);
            case "leader", "transfer" -> transfer(pl, args);
            case "disband" -> disband(pl, args);
            case "deposit", "d" -> deposit(pl, args);
            case "withdraw", "w" -> withdraw(pl, args);
            case "info" -> info(pl, args);
            case "top", "list" -> top(pl);
            case "chat" -> toggleChat(pl);
            default -> help(pl);
        }
        return true;
    }

    private void help(Player pl) {
        msg(pl, "Gangs (up to " + max() + " players)", NamedTextColor.GOLD);
        for (String s : List.of("/gang create <name> <TAG> - " + Econ.money(cost()), "/gang invite <player>", "/gang join <gang>",
                "/gang leave", "/gang kick <player>", "/gang promote|demote <player>", "/gang leader <player>", "/gang disband",
                "/gang deposit|withdraw <amount>", "/gang info [gang]", "/gang top", "/g <message> - gang chat (/g alone toggles)"))
            msg(pl, s, NamedTextColor.YELLOW);
    }

    private void create(Player pl, String[] args) {
        if (of.containsKey(pl.getUniqueId())) {
            deny(pl, "You're already in a gang. /gang leave first.");
            return;
        }
        if (args.length != 3 || !NAME.matcher(args[1]).matches() || !TAG.matcher(args[2]).matches()) {
            deny(pl, "/gang create <name> <TAG>: name 3-16 letters, numbers or _, tag 2-4 letters or numbers");
            return;
        }
        String name = args[1], tag = args[2].toUpperCase(Locale.ROOT);
        if (gangs.containsKey(name.toLowerCase(Locale.ROOT))) {
            deny(pl, "There's already a gang called " + name + ".");
            return;
        }
        if (gangs.values().stream().anyMatch(g -> g.tag.equals(tag))) {
            deny(pl, "Another gang uses [" + tag + "].");
            return;
        }
        Profile p = plugin.profiles.get(pl);
        if (!p.take(cost())) {
            deny(pl, "Starting a gang costs " + Econ.money(cost()) + ".");
            return;
        }
        Gang g = new Gang();
        g.name = name;
        g.tag = tag;
        g.leader = pl.getUniqueId();
        g.members.add(pl.getUniqueId());
        g.created = System.currentTimeMillis();
        gangs.put(name.toLowerCase(Locale.ROOT), g);
        of.put(pl.getUniqueId(), g);
        dirty = true;
        plugin.listName(pl);
        pl.playSound(pl.getLocation(), "moddedrealms:gang.create", 1, 1);
        Bukkit.broadcast(Component.text(pl.getName() + " started the gang ", NamedTextColor.GOLD).append(tag(pl.getUniqueId()))
                .append(Component.text(name, NamedTextColor.GOLD, TextDecoration.BOLD)));
        msg(pl, "Invite friends with /gang invite <player>.", NamedTextColor.YELLOW);
    }

    private void invite(Player pl, String[] args) {
        Gang g = officer(pl);
        if (g == null) return;
        Player to = args.length == 2 ? Bukkit.getPlayerExact(args[1]) : null;
        if (to == null || to == pl) {
            deny(pl, "/gang invite <player> (they need to be online)");
            return;
        }
        if (of.containsKey(to.getUniqueId())) {
            deny(pl, to.getName() + " is already in a gang.");
            return;
        }
        if (g.members.size() >= max()) {
            deny(pl, "Your gang is full (" + max() + ").");
            return;
        }
        invites.put(to.getUniqueId(), new Invite(g.name.toLowerCase(Locale.ROOT), System.currentTimeMillis() + 5 * 60_000));
        msg(pl, "Invited " + to.getName() + " (for 5 minutes).", NamedTextColor.GREEN);
        to.sendMessage(Component.text(pl.getName() + " invited you to the gang ", NamedTextColor.GOLD).append(tag(pl.getUniqueId()))
                .append(Component.text(g.name + ". ", NamedTextColor.GOLD))
                .append(Component.text("[Click to join]", NamedTextColor.GREEN, TextDecoration.BOLD).clickEvent(ClickEvent.runCommand("/gang join " + g.name))));
    }

    private void join(Player pl, String[] args) {
        if (of.containsKey(pl.getUniqueId())) {
            deny(pl, "You're already in a gang.");
            return;
        }
        Invite inv = invites.get(pl.getUniqueId());
        if (inv == null || inv.expires < System.currentTimeMillis() || args.length == 2 && !inv.gang.equals(args[1].toLowerCase(Locale.ROOT))) {
            deny(pl, "You need an invite from that gang first.");
            return;
        }
        Gang g = gangs.get(inv.gang);
        if (g == null) {
            invites.remove(pl.getUniqueId());
            deny(pl, "That gang doesn't exist any more.");
            return;
        }
        if (g.members.size() >= max()) {
            deny(pl, g.name + " is full.");
            return;
        }
        invites.remove(pl.getUniqueId());
        g.members.add(pl.getUniqueId());
        of.put(pl.getUniqueId(), g);
        dirty = true;
        plugin.listName(pl);
        tell(g, pl.getName() + " joined the gang!", NamedTextColor.GREEN);
        pl.playSound(pl.getLocation(), "moddedrealms:gang.create", 1, 1.3f);
    }

    private void leave(Player pl) {
        Gang g = mine(pl);
        if (g == null) return;
        if (g.leader.equals(pl.getUniqueId())) {
            deny(pl, g.members.size() > 1 ? "Make someone else leader first (/gang leader <player>), or /gang disband." : "You're the last one: /gang disband.");
            return;
        }
        remove(g, pl.getUniqueId());
        msg(pl, "You left " + g.name + ".", NamedTextColor.YELLOW);
        tell(g, pl.getName() + " left the gang.", NamedTextColor.YELLOW);
    }

    private void kick(Player pl, String[] args) {
        Gang g = officer(pl);
        if (g == null) return;
        UUID id = args.length == 2 ? member(g, args[1]) : null;
        if (id == null || id.equals(pl.getUniqueId())) {
            deny(pl, "/gang kick <member>");
            return;
        }
        if (g.role(id).ordinal() >= g.role(pl.getUniqueId()).ordinal()) {
            deny(pl, "Only the leader can kick officers.");
            return;
        }
        remove(g, id);
        String name = name(id);
        tell(g, name + " was kicked by " + pl.getName() + ".", NamedTextColor.RED);
        Player kicked = Bukkit.getPlayer(id);
        if (kicked != null) msg(kicked, "You were kicked from " + g.name + ".", NamedTextColor.RED);
    }

    private void promote(Player pl, String[] args, boolean up) {
        Gang g = leaderOf(pl);
        if (g == null) return;
        UUID id = args.length == 2 ? member(g, args[1]) : null;
        if (id == null || id.equals(g.leader)) {
            deny(pl, "/gang " + (up ? "promote" : "demote") + " <member>");
            return;
        }
        if (up ? !g.officers.add(id) : !g.officers.remove(id)) {
            deny(pl, name(id) + (up ? " is already an officer." : " isn't an officer."));
            return;
        }
        dirty = true;
        tell(g, name(id) + (up ? " is now an officer (can invite, kick members and use the bank)." : " is a member again."), NamedTextColor.AQUA);
    }

    private void transfer(Player pl, String[] args) {
        Gang g = leaderOf(pl);
        if (g == null) return;
        UUID id = args.length == 2 ? member(g, args[1]) : null;
        if (id == null || id.equals(pl.getUniqueId())) {
            deny(pl, "/gang leader <member>");
            return;
        }
        g.officers.remove(id);
        g.officers.add(pl.getUniqueId());
        g.leader = id;
        dirty = true;
        tell(g, name(id) + " is the new leader of " + g.name + ".", NamedTextColor.GOLD);
    }

    private void disband(Player pl, String[] args) {
        Gang g = leaderOf(pl);
        if (g == null) return;
        if (args.length < 2 || !args[1].equalsIgnoreCase("confirm")) {
            msg(pl, "This ends " + g.name + " for everyone" + (g.bank > 0 ? " and pays the gang bank (" + Econ.money(g.bank) + ") to you" : "")
                    + ". Type /gang disband confirm", NamedTextColor.RED);
            return;
        }
        Profile p = plugin.profiles.get(pl);
        double after = g.bank > 0 ? Econ.credit(p.balance, g.bank) : p.balance;
        if (Double.isNaN(after)) {
            deny(pl, "Your balance is too big to take the gang bank (" + Econ.money(g.bank) + ") exactly. Have an officer with a smaller balance /gang withdraw all first.");
            return;
        }
        tell(g, g.name + " was disbanded by " + pl.getName() + ".", NamedTextColor.RED);
        p.balance = after; // gang money back in hand, not new earnings
        g.bank = 0;
        gangs.remove(g.name.toLowerCase(Locale.ROOT));
        for (UUID m : g.members) {
            of.remove(m);
            chatting.remove(m);
            Player online = Bukkit.getPlayer(m);
            if (online != null) plugin.listName(online);
        }
        invites.values().removeIf(i -> i.gang.equals(g.name.toLowerCase(Locale.ROOT)));
        dirty = true;
    }

    private void deposit(Player pl, String[] args) {
        Gang g = mine(pl);
        if (g == null) return;
        double amt = args.length == 2 ? BoxPlugin.parse(args[1]) : -1;
        Profile p = plugin.profiles.get(pl);
        if (!(amt > 0) || !Double.isFinite(amt)) {
            deny(pl, "/gang deposit <amount>");
            return;
        }
        if (p.balance + 1e-6 < amt) {
            deny(pl, "You don't have that much.");
            return;
        }
        Econ.Move mv = Econ.move(p.balance, g.bank, amt);
        if (mv == null) {
            deny(pl, "That amount is too small to count against your balance or the gang bank.");
            return;
        }
        p.balance = Math.max(0, mv.from());
        g.bank = mv.to();
        amt = mv.amount();
        g.put.merge(pl.getUniqueId(), amt, Double::sum);
        dirty = true;
        tell(g, pl.getName() + " put " + Econ.money(amt) + " in the gang bank (" + Econ.money(g.bank) + ").", NamedTextColor.GREEN);
    }

    private void withdraw(Player pl, String[] args) {
        Gang g = officer(pl);
        if (g == null) return;
        double amt = args.length == 2 ? (args[1].equalsIgnoreCase("all") ? g.bank : BoxPlugin.parse(args[1])) : -1;
        if (!(amt > 0) || !Double.isFinite(amt)) {
            deny(pl, "/gang withdraw <amount|all>");
            return;
        }
        if (amt > g.bank + 1e-6) {
            deny(pl, "The gang bank only has " + Econ.money(g.bank) + ".");
            return;
        }
        amt = Math.min(amt, g.bank);
        Profile p = plugin.profiles.get(pl);
        Econ.Move mv = Econ.move(g.bank, p.balance, amt); // moved, not earned
        if (mv == null) {
            deny(pl, "That amount is too small to count against the gang bank or your balance.");
            return;
        }
        g.bank = Math.max(0, mv.from());
        p.balance = mv.to();
        amt = mv.amount();
        tookOut(g, pl.getUniqueId(), amt);
        dirty = true;
        tell(g, pl.getName() + " took " + Econ.money(amt) + " from the gang bank (" + Econ.money(g.bank) + " left).", NamedTextColor.YELLOW);
    }

    private void info(Player pl, String[] args) {
        Gang g = args.length >= 2 ? gangs.get(args[1].toLowerCase(Locale.ROOT)) : of.get(pl.getUniqueId());
        if (g == null) {
            deny(pl, args.length >= 2 ? "No gang called " + args[1] + "." : "You're not in a gang. /gang for help.");
            return;
        }
        pl.sendMessage(Component.text("[" + g.tag + "] ", g.color()).append(Component.text(g.name, NamedTextColor.GOLD, TextDecoration.BOLD))
                .append(Component.text("  " + g.members.size() + "/" + max() + " members, " + kills(g) + " PvP kills, bank " + Econ.money(g.bank), NamedTextColor.GRAY)));
        for (UUID m : sorted(g))
            msg(pl, " " + roleName(g.role(m)) + " " + name(m) + (Bukkit.getPlayer(m) != null ? " (online)" : ""), NamedTextColor.YELLOW);
    }

    private void top(Player pl) {
        msg(pl, "Top gangs (PvP kills)", NamedTextColor.GOLD);
        List<Gang> list = new ArrayList<>(gangs.values());
        list.sort(Comparator.comparingLong(this::kills).reversed());
        int i = 1;
        for (Gang g : list.subList(0, Math.min(10, list.size())))
            pl.sendMessage(Component.text(i++ + ". ", NamedTextColor.GRAY).append(Component.text("[" + g.tag + "] ", g.color()))
                    .append(Component.text(g.name + " - " + kills(g) + " kills, " + g.members.size() + " members", NamedTextColor.WHITE)));
        if (list.isEmpty()) msg(pl, "No gangs yet. /gang create <name> <TAG>", NamedTextColor.GRAY);
    }

    // ---------------------------------------------------------------- gang chat

    private void toggleChat(Player pl) {
        if (mine(pl) == null) return;
        boolean on = chatting.add(pl.getUniqueId());
        if (!on) chatting.remove(pl.getUniqueId());
        msg(pl, on ? "Gang chat ON: what you type goes to your gang. /g again to turn it off." : "Gang chat off.", NamedTextColor.AQUA);
    }

    /**
     * On the main thread (Listeners.onChat hands gang-chat lines over with the scheduler). `sent` is the gang the player
     * was in when they typed it; if they've left or switched since, the line is dropped rather than sent to a new gang.
     */
    void chat(Player pl, String text, Gang sent) {
        Gang g = mine(pl);
        if (g == null) return;
        if (g != sent) {
            deny(pl, "You changed gangs, so that gang chat message wasn't sent.");
            return;
        }
        Component line = Component.text("[Gang] ", g.color()).append(Component.text(pl.getName() + ": ", NamedTextColor.AQUA))
                .append(Component.text(text, NamedTextColor.WHITE));
        for (UUID m : g.members) {
            Player online = Bukkit.getPlayer(m);
            if (online != null) online.sendMessage(line);
        }
        plugin.getLogger().info("[Gang " + g.tag + "] " + pl.getName() + ": " + text);
    }

    // ---------------------------------------------------------------- menu

    private void menu(Player pl) {
        Gang g = of.get(pl.getUniqueId());
        if (g == null) {
            help(pl);
            return;
        }
        Menus menus = plugin.menus;
        Menus.Menu m = menus.open(pl, 3, "Gang: " + g.name);
        ItemStack banner = Menus.item(Material.WHITE_BANNER, Component.text("[" + g.tag + "] " + g.name, g.color()).decorate(TextDecoration.BOLD),
                List.of(Menus.t(g.members.size() + "/" + max() + " members", NamedTextColor.GRAY), Menus.t(kills(g) + " PvP kills", NamedTextColor.RED),
                        Menus.t("Gang bank " + Econ.money(g.bank), NamedTextColor.GREEN), Menus.t("You: " + roleName(g.role(pl.getUniqueId())), NamedTextColor.YELLOW)));
        banner.editMeta(meta -> meta.setItemModel(new NamespacedKey("moddedrealms", "gang_banner")));
        menus.set(m, 4, banner, null);
        int slot = 9;
        for (UUID id : sorted(g)) {
            if (slot > 17) break;
            boolean online = Bukkit.getPlayer(id) != null;
            ItemStack head = Menus.item(Material.PLAYER_HEAD, Menus.t(name(id), online ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                    List.of(Menus.t(roleName(g.role(id)), NamedTextColor.GOLD), Menus.t(online ? "Online" : "Offline", NamedTextColor.GRAY)));
            head.editMeta(SkullMeta.class, meta -> meta.setOwningPlayer(Bukkit.getOfflinePlayer(id)));
            menus.set(m, slot++, head, null);
        }
        menus.set(m, 19, Menus.item(Material.GOLD_INGOT, Menus.t("Gang bank: " + Econ.money(g.bank), NamedTextColor.GREEN),
                List.of(Menus.t("/gang deposit <amount>", NamedTextColor.YELLOW), Menus.t("/gang withdraw <amount> (leader, officers)", NamedTextColor.GRAY))), null);
        boolean on = chatting.contains(pl.getUniqueId());
        menus.set(m, 21, Menus.item(on ? Material.LIME_DYE : Material.GRAY_DYE, Menus.t("Gang chat: " + (on ? "ON" : "off"), NamedTextColor.AQUA),
                List.of(Menus.t("Click to switch, or /g <message>", NamedTextColor.GRAY))), c -> {
            toggleChat(pl);
            menu(pl);
        });
        menus.set(m, 23, Menus.item(Material.DIAMOND_SWORD, Menus.t("Top gangs", NamedTextColor.GOLD), List.of(Menus.t("/gang top", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            top(pl);
        });
        menus.set(m, 25, Menus.item(Material.BOOK, Menus.t("Commands", NamedTextColor.YELLOW), List.of(Menus.t("invite, kick, promote, leave...", NamedTextColor.GRAY))), c -> {
            pl.closeInventory();
            help(pl);
        });
        pl.openInventory(m.inv);
    }

    // ---------------------------------------------------------------- helpers

    private void remove(Gang g, UUID id) {
        g.members.remove(id);
        g.officers.remove(id);
        g.put.remove(id); // what they put in stays with the gang
        of.remove(id);
        chatting.remove(id);
        dirty = true;
        Player online = Bukkit.getPlayer(id);
        if (online != null) plugin.listName(online);
    }

    private List<UUID> sorted(Gang g) {
        List<UUID> l = new ArrayList<>(g.members);
        l.sort(Comparator.comparingInt((UUID id) -> -g.role(id).ordinal()).thenComparing(this::name, String.CASE_INSENSITIVE_ORDER));
        return l;
    }

    private UUID member(Gang g, String name) {
        for (UUID id : g.members) if (name(id).equalsIgnoreCase(name)) return id;
        return null;
    }

    private String name(UUID id) {
        Profile p = plugin.profiles.get(id);
        return p == null || p.name.isEmpty() ? id.toString().substring(0, 8) : p.name;
    }

    private static String roleName(Role r) {
        return switch (r) {
            case LEADER -> "Leader";
            case OFFICER -> "Officer";
            case MEMBER -> "Member";
        };
    }

    private Gang mine(Player pl) {
        Gang g = of.get(pl.getUniqueId());
        if (g == null) deny(pl, "You're not in a gang. /gang for help.");
        return g;
    }

    private Gang officer(Player pl) {
        Gang g = mine(pl);
        if (g != null && g.role(pl.getUniqueId()) == Role.MEMBER) {
            deny(pl, "Only the leader and officers can do that.");
            return null;
        }
        return g;
    }

    private Gang leaderOf(Player pl) {
        Gang g = mine(pl);
        if (g != null && !g.leader.equals(pl.getUniqueId())) {
            deny(pl, "Only the leader can do that.");
            return null;
        }
        return g;
    }

    private void tell(Gang g, String text, NamedTextColor color) {
        Component line = Component.text("[" + g.tag + "] ", g.color()).append(Component.text(text, color));
        for (UUID m : g.members) {
            Player online = Bukkit.getPlayer(m);
            if (online != null) online.sendMessage(line);
        }
    }

    private int max() {
        return Math.max(2, plugin.getConfig().getInt("gangs.max-members", 8));
    }

    private double cost() {
        return Math.max(0, plugin.getConfig().getDouble("gangs.create-cost", 10000));
    }

    private static void msg(Player pl, String text, NamedTextColor color) {
        pl.sendMessage(Component.text(text, color));
    }

    private void deny(Player pl, String why) {
        pl.sendMessage(Component.text(why, NamedTextColor.RED));
    }
}
