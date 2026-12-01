package net.moddedrealms.box;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;

/** One player's Box progress. */
final class Profile {

    static final class Gen {
        int x, y, z, tier;
        double stored;

        Gen(int x, int y, int z, int tier, double stored) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.tier = tier;
            this.stored = stored;
        }
    }

    static final class Machine {
        int x, y, z, level;
        String type;
        double stored;
        float yaw;

        Machine(int x, int y, int z, String type, int level, double stored, float yaw) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.type = type;
            this.level = level;
            this.stored = stored;
            this.yaw = yaw;
        }
    }

    static final class Worker {
        final String type; // miner | collector
        int level;
        double timer;

        Worker(String type, int level) {
            this.type = type;
            this.level = level;
        }
    }

    final UUID id;
    String name = "";
    double balance;
    double earned; // all time, for the leaderboard
    int rank = 1;
    int eff = 1;
    int fortune;
    int plot = -1;
    long lastSeen;
    long blocks;
    int kills;
    boolean welcomed;
    boolean fed; // got the starter bread when hunger came in
    String power; // active power id, null = none yet
    final Map<String, Integer> powers = new LinkedHashMap<>(); // owned power -> level
    int orbs; // unopened Power Orbs
    int clones;
    final Set<String> cosmetics = new LinkedHashSet<>();
    String trail, aura, killfx, title;
    final List<Machine> machines = new ArrayList<>();
    final Set<String> vehicles = new LinkedHashSet<>();
    double bank; // money in the Gen Bank
    boolean autoBank; // gen income goes straight to the bank
    double robbedLoss; // lost in heists while away (told on next join)
    boolean pvp; // opted into PvP (/pvp), or got put in it for attacking someone
    long pvpCombat; // last PvP hit, given or taken (ms)
    int stormKills; // Wither Storms helped defeat (5%+ of the damage, or the top fighter)
    double stormDamage; // all-time damage to Wither Storms
    final List<Gen> gens = new ArrayList<>();
    final List<Worker> workers = new ArrayList<>();

    Profile(UUID id) {
        this.id = id;
    }

    void add(double v) {
        balance += v;
        if (v > 0) earned += v;
    }

    boolean take(double v) {
        if (balance + 1e-6 < v) return false;
        balance -= v;
        return true;
    }

    int powerLevel() {
        return power == null ? 0 : powers.getOrDefault(power, 1);
    }

    int count(String type) {
        int n = 0;
        for (Worker w : workers) if (w.type.equals(type)) n++;
        return n;
    }

    Machine machineAt(int x, int y, int z) {
        for (Machine m : machines) if (m.x == x && m.y == y && m.z == z) return m;
        return null;
    }

    Gen genAt(int x, int y, int z) {
        for (Gen g : gens) if (g.x == x && g.y == y && g.z == z) return g;
        return null;
    }

    void save(ConfigurationSection s) {
        s.set("name", name);
        s.set("balance", balance);
        s.set("earned", earned);
        s.set("rank", rank);
        s.set("eff", eff);
        s.set("fortune", fortune);
        s.set("plot", plot);
        s.set("last-seen", lastSeen);
        s.set("blocks", blocks);
        s.set("kills", kills);
        s.set("welcomed", welcomed);
        s.set("fed", fed);
        s.set("power", power);
        s.set("orbs", orbs);
        s.set("clones", clones);
        List<String> pw = new ArrayList<>();
        for (Map.Entry<String, Integer> e : powers.entrySet()) pw.add(e.getKey() + "," + e.getValue());
        s.set("powers", pw);
        s.set("cosmetics", new ArrayList<>(cosmetics));
        s.set("trail", trail);
        s.set("aura", aura);
        s.set("killfx", killfx);
        s.set("title", title);
        List<String> mc = new ArrayList<>();
        for (Machine x : machines) mc.add(x.x + "," + x.y + "," + x.z + "," + x.type + "," + x.level + "," + x.stored + "," + x.yaw);
        s.set("machines", mc);
        s.set("vehicles", new ArrayList<>(vehicles));
        s.set("bank", bank);
        s.set("auto-bank", autoBank);
        s.set("robbed-loss", robbedLoss);
        s.set("pvp", pvp);
        s.set("storm-kills", stormKills);
        s.set("storm-damage", stormDamage);
        List<String> g = new ArrayList<>();
        for (Gen x : gens) g.add(x.x + "," + x.y + "," + x.z + "," + x.tier + "," + x.stored);
        s.set("gens", g);
        List<String> w = new ArrayList<>();
        for (Worker x : workers) w.add(x.type + "," + x.level);
        s.set("workers", w);
    }

    static Profile load(UUID id, ConfigurationSection s) {
        Profile p = new Profile(id);
        p.name = s.getString("name", "");
        p.balance = s.getDouble("balance");
        p.earned = s.getDouble("earned");
        p.rank = Math.max(1, s.getInt("rank", 1));
        p.eff = Math.max(1, s.getInt("eff", 1));
        p.fortune = s.getInt("fortune");
        p.plot = s.getInt("plot", -1);
        p.lastSeen = s.getLong("last-seen");
        p.blocks = s.getLong("blocks");
        p.kills = s.getInt("kills");
        p.welcomed = s.getBoolean("welcomed");
        p.fed = s.getBoolean("fed");
        p.power = s.getString("power");
        p.orbs = s.getInt("orbs");
        p.clones = s.getInt("clones");
        for (String line : s.getStringList("powers")) {
            String[] c = line.split(",");
            try {
                p.powers.put(c[0], Integer.parseInt(c[1]));
            } catch (RuntimeException ignored) {
            }
        }
        p.cosmetics.addAll(s.getStringList("cosmetics"));
        p.trail = s.getString("trail");
        p.aura = s.getString("aura");
        p.killfx = s.getString("killfx");
        p.title = s.getString("title");
        for (String line : s.getStringList("machines")) {
            String[] c = line.split(",");
            try {
                p.machines.add(new Machine(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]), c[3], Integer.parseInt(c[4]),
                        Double.parseDouble(c[5]), c.length > 6 ? Float.parseFloat(c[6]) : 0));
            } catch (RuntimeException ignored) {
            }
        }
        p.vehicles.addAll(s.getStringList("vehicles"));
        p.bank = s.getDouble("bank");
        p.autoBank = s.getBoolean("auto-bank");
        p.robbedLoss = s.getDouble("robbed-loss");
        p.pvp = s.getBoolean("pvp");
        p.stormKills = s.getInt("storm-kills");
        p.stormDamage = s.getDouble("storm-damage");
        for (String line : s.getStringList("gens")) {
            String[] c = line.split(",");
            try {
                p.gens.add(new Gen(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]),
                        Double.parseDouble(c[4])));
            } catch (RuntimeException ignored) {
            }
        }
        for (String line : s.getStringList("workers")) {
            String[] c = line.split(",");
            try {
                p.workers.add(new Worker(c[0], Integer.parseInt(c[1])));
            } catch (RuntimeException ignored) {
            }
        }
        return p;
    }
}
