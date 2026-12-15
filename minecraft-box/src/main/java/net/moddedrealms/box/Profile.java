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

    /** A daily or weekly quest: progress is a counter on the profile minus where it stood when the quest was given. */
    static final class Quest {
        final String type;
        final boolean weekly;
        final double target, base;
        boolean claimed;

        Quest(String type, boolean weekly, double target, double base, boolean claimed) {
            this.type = type;
            this.weekly = weekly;
            this.target = target;
            this.base = base;
            this.claimed = claimed;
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
    final List<String> cloneWeapons = new ArrayList<>(); // by clone: a weapon (base64 item bytes), "" = none
    final List<String> cloneOrders = new ArrayList<>(); // by clone: "JOB:retreat%", e.g. "FIGHT:25"
    String cloneFormation = "BEHIND";
    final Set<String> cosmetics = new LinkedHashSet<>();
    String trail, aura, killfx, title;
    final List<Machine> machines = new ArrayList<>();
    final Set<String> vehicles = new LinkedHashSet<>();
    // 1.10.0: boxes visited (first visit pays), times through a Box Portal (the guide's last step)
    final Set<Integer> visitedBoxes = new java.util.TreeSet<>();
    int portalUses;
    double bank; // money in the Gen Bank
    boolean autoBank; // gen income goes straight to the bank
    double robbedLoss; // lost in heists while away (told on next join)
    boolean pvp; // opted into PvP (/pvp), or got put in it for attacking someone
    long pvpCombat; // last PvP hit, given or taken (ms)
    int stormKills; // Wither Storms helped defeat (5%+ of the damage, or the top fighter)
    double stormDamage; // all-time damage to Wither Storms
    final List<Gen> gens = new ArrayList<>();
    final List<Worker> workers = new ArrayList<>();
    // 1.5.0: tokens, enchants, rebirth, pets, boosters, daily rewards, quests, the guide, controls
    double tokens, tokensEarned;
    int rebirths;
    final Map<String, Integer> enchants = new LinkedHashMap<>();
    long dailyDay = -1; // the last day (epoch day) the daily reward was claimed
    int dailyStreak;
    long questDay = -1, questWeek = -1;
    boolean questBonus; // today's "all three done" bonus claimed
    final List<Quest> quests = new ArrayList<>();
    long mined; // blocks this player broke in the mines (not workers)
    int rankups, mobKills, cratesOpened, genCollects, powerUses, golemFights;
    long playMinutes;
    final Map<String, int[]> pets = new LinkedHashMap<>(); // pet id -> {level, xp}
    String pet; // the pet out with you
    int petEggs;
    final Map<String, Integer> boosters = new LinkedHashMap<>(); // money | tokens | global -> how many
    long moneyBoostUntil, tokenBoostUntil;
    String controls; // simple | classic
    int guide; // the new-player guide's step, -1 = done
    int guideBase; // a counter's value when the step began
    // 1.8.0: the boxes
    int cosmicOrbs, godlyOrbs, omegaOrbs; // unopened strong orbs
    int botKills, boxBossKills;

    Profile(UUID id) {
        this.id = id;
    }

    int opOrbs(Power.Rarity r) {
        return switch (r) {
            case COSMIC -> cosmicOrbs;
            case GODLY -> godlyOrbs;
            case OMEGA -> omegaOrbs;
            default -> 0;
        };
    }

    void addOpOrb(Power.Rarity r, int n) {
        switch (r) {
            case COSMIC -> cosmicOrbs = Math.max(0, cosmicOrbs + n);
            case GODLY -> godlyOrbs = Math.max(0, godlyOrbs + n);
            case OMEGA -> omegaOrbs = Math.max(0, omegaOrbs + n);
            default -> {
            }
        }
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

    boolean simple() {
        return !"classic".equals(controls);
    }

    int enchant(String id) {
        return enchants.getOrDefault(id, 0);
    }

    int boosters(String kind) {
        return boosters.getOrDefault(kind, 0);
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
        s.set("clone-weapons", new ArrayList<>(cloneWeapons));
        s.set("clone-orders", new ArrayList<>(cloneOrders));
        s.set("clone-formation", cloneFormation);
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
        s.set("visited-boxes", new ArrayList<>(visitedBoxes));
        s.set("portal-uses", portalUses);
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
        s.set("tokens", tokens);
        s.set("tokens-earned", tokensEarned);
        s.set("rebirths", rebirths);
        List<String> en = new ArrayList<>();
        for (Map.Entry<String, Integer> e : enchants.entrySet()) en.add(e.getKey() + "," + e.getValue());
        s.set("enchants", en);
        s.set("daily-day", dailyDay);
        s.set("daily-streak", dailyStreak);
        s.set("quest-day", questDay);
        s.set("quest-week", questWeek);
        s.set("quest-bonus", questBonus);
        List<String> q = new ArrayList<>();
        for (Quest x : quests) q.add(x.type + "," + x.weekly + "," + x.target + "," + x.base + "," + x.claimed);
        s.set("quests", q);
        s.set("mined", mined);
        s.set("rankups", rankups);
        s.set("mob-kills", mobKills);
        s.set("crates-opened", cratesOpened);
        s.set("gen-collects", genCollects);
        s.set("power-uses", powerUses);
        s.set("golem-fights", golemFights);
        s.set("play-minutes", playMinutes);
        List<String> pt = new ArrayList<>();
        for (Map.Entry<String, int[]> e : pets.entrySet()) pt.add(e.getKey() + "," + e.getValue()[0] + "," + e.getValue()[1]);
        s.set("pets", pt);
        s.set("pet", pet);
        s.set("pet-eggs", petEggs);
        List<String> bo = new ArrayList<>();
        for (Map.Entry<String, Integer> e : boosters.entrySet()) bo.add(e.getKey() + "," + e.getValue());
        s.set("boosters", bo);
        s.set("money-boost-until", moneyBoostUntil);
        s.set("token-boost-until", tokenBoostUntil);
        s.set("controls", controls);
        s.set("guide", guide);
        s.set("guide-base", guideBase);
        s.set("cosmic-orbs", cosmicOrbs);
        s.set("godly-orbs", godlyOrbs);
        s.set("omega-orbs", omegaOrbs);
        s.set("bot-kills", botKills);
        s.set("box-boss-kills", boxBossKills);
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
        p.cloneWeapons.addAll(s.getStringList("clone-weapons"));
        p.cloneOrders.addAll(s.getStringList("clone-orders"));
        p.cloneFormation = s.getString("clone-formation", "BEHIND");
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
        p.visitedBoxes.addAll(s.getIntegerList("visited-boxes"));
        p.portalUses = s.getInt("portal-uses");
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
        p.tokens = s.getDouble("tokens");
        p.tokensEarned = s.getDouble("tokens-earned");
        p.rebirths = s.getInt("rebirths");
        for (String line : s.getStringList("enchants")) {
            String[] c = line.split(",");
            try {
                p.enchants.put(c[0], Integer.parseInt(c[1]));
            } catch (RuntimeException ignored) {
            }
        }
        p.dailyDay = s.getLong("daily-day", -1);
        p.dailyStreak = s.getInt("daily-streak");
        p.questDay = s.getLong("quest-day", -1);
        p.questWeek = s.getLong("quest-week", -1);
        p.questBonus = s.getBoolean("quest-bonus");
        for (String line : s.getStringList("quests")) {
            String[] c = line.split(",");
            try {
                p.quests.add(new Quest(c[0], Boolean.parseBoolean(c[1]), Double.parseDouble(c[2]), Double.parseDouble(c[3]), Boolean.parseBoolean(c[4])));
            } catch (RuntimeException ignored) {
            }
        }
        p.mined = s.getLong("mined");
        p.rankups = s.getInt("rankups");
        p.mobKills = s.getInt("mob-kills");
        p.cratesOpened = s.getInt("crates-opened");
        p.genCollects = s.getInt("gen-collects");
        p.powerUses = s.getInt("power-uses");
        p.golemFights = s.getInt("golem-fights");
        p.playMinutes = s.getLong("play-minutes");
        for (String line : s.getStringList("pets")) {
            String[] c = line.split(",");
            try {
                p.pets.put(c[0], new int[]{Integer.parseInt(c[1]), Integer.parseInt(c[2])});
            } catch (RuntimeException ignored) {
            }
        }
        p.pet = s.getString("pet");
        p.petEggs = s.getInt("pet-eggs");
        for (String line : s.getStringList("boosters")) {
            String[] c = line.split(",");
            try {
                p.boosters.put(c[0], Integer.parseInt(c[1]));
            } catch (RuntimeException ignored) {
            }
        }
        p.moneyBoostUntil = s.getLong("money-boost-until");
        p.tokenBoostUntil = s.getLong("token-boost-until");
        // Players from before 1.5.0 learned the old controls and the game without the guide.
        p.controls = s.getString("controls", p.welcomed ? "classic" : null);
        p.guide = s.contains("guide") ? s.getInt("guide") : p.welcomed ? -1 : 0;
        p.guideBase = s.getInt("guide-base");
        p.cosmicOrbs = s.getInt("cosmic-orbs");
        p.godlyOrbs = s.getInt("godly-orbs");
        p.omegaOrbs = s.getInt("omega-orbs");
        p.botKills = s.getInt("bot-kills");
        p.boxBossKills = s.getInt("box-boss-kills");
        return p;
    }
}
