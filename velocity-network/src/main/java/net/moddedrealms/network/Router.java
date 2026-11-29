package net.moddedrealms.network;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;

/**
 * Sends each NEW player to the game mode players like most, and returning players back to where they played last.
 *
 * <p>"Like most" is measured, not guessed: for every new player the router times their first visit to the mode it
 * sent them to (capped, so one AFK player can't win it), and adds a bonus when they come back on another day. A
 * mode's score is the average of that over the last week, smoothed with a few made-up "average" visits so a mode
 * with one lucky player doesn't take over. Most newcomers go to the top mode; a small share (explore) is spread over
 * the others, so a mode that's improving still gets players and can overtake.
 */
final class Router {

    record Arrival(long at, UUID player, String mode, double minutes, boolean returned) {
    }

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dir;

    // settings (routing.properties)
    boolean enabled = true;
    List<String> modes = List.of("SMP", "box", "minigames");
    String hub = "hub";
    String returning = "last"; // last | hub | off
    double explore = 0.2;
    int windowDays = 7;
    double priorVisits = 3;
    double priorMinutes = 5;
    double capMinutes = 90;
    double returnBonus = 30;
    Map<String, String> labels = new HashMap<>();

    // data
    private final Map<UUID, String> last = new ConcurrentHashMap<>();
    private final Map<UUID, Long> firstSeen = new ConcurrentHashMap<>();
    private final List<Arrival> arrivals = Collections.synchronizedList(new ArrayList<>());
    /** New players whose first visit is being timed: player -> {mode, start}. */
    private final Map<UUID, Object[]> timing = new ConcurrentHashMap<>();
    private final Set<String> up = ConcurrentHashMap.newKeySet();
    private volatile boolean dirty;

    Router(ProxyServer proxy, Logger logger, Path dir) {
        this.proxy = proxy;
        this.logger = logger;
        this.dir = dir;
    }

    void start(Object plugin) {
        loadSettings();
        loadData();
        proxy.getScheduler().buildTask(plugin, this::pingAll).repeat(20, TimeUnit.SECONDS).schedule();
        proxy.getScheduler().buildTask(plugin, () -> {
            if (dirty) save();
        }).delay(60, TimeUnit.SECONDS).repeat(60, TimeUnit.SECONDS).schedule();
        pingAll();
        logger.info("Routing {}: modes {}, hub '{}', returning players -> {}, explore {}%", enabled ? "ON" : "off",
                modes, hub, returning, Math.round(explore * 100));
    }

    // ---------------------------------------------------------------- choosing

    /** The server a player should start on, or empty to leave Velocity's own choice. */
    Optional<RegisteredServer> initialServer(Player p) {
        if (!enabled || p.hasPermission("moddedrealms.routing.bypass")) return Optional.empty();
        UUID id = p.getUniqueId();
        String prev = last.get(id);
        if (prev != null) {
            markReturned(id);
            if (returning.equals("off")) return Optional.empty();
            if (returning.equals("last") && isUp(prev)) return proxy.getServer(prev);
            return isUp(hub) ? proxy.getServer(hub) : Optional.empty();
        }
        String pick = pickForNewPlayer();
        if (pick == null) return isUp(hub) ? proxy.getServer(hub) : Optional.empty();
        firstSeen.put(id, System.currentTimeMillis());
        logger.info("New player {} -> {}", p.getUsername(), pick);
        return proxy.getServer(pick);
    }

    String pickForNewPlayer() {
        List<String> live = new ArrayList<>();
        for (String m : modes) if (isUp(m)) live.add(m);
        if (live.isEmpty()) return null;
        String best = best(live);
        if (live.size() > 1 && ThreadLocalRandom.current().nextDouble() < explore) {
            List<String> others = new ArrayList<>(live);
            others.remove(best);
            return others.get(ThreadLocalRandom.current().nextInt(others.size()));
        }
        return best;
    }

    String best(List<String> among) {
        Map<String, double[]> s = scores();
        String best = null;
        double top = -1;
        for (String m : among) {
            double v = s.getOrDefault(m, new double[]{priorMinutes, 0})[0];
            if (v > top) {
                top = v;
                best = m;
            }
        }
        return best;
    }

    /** mode -> {score in minutes, newcomers counted}. */
    Map<String, double[]> scores() {
        long since = System.currentTimeMillis() - Duration.ofDays(windowDays).toMillis();
        Map<String, double[]> sum = new LinkedHashMap<>();
        for (String m : modes) sum.put(m, new double[]{0, 0});
        synchronized (arrivals) {
            for (Arrival a : arrivals) {
                if (a.at < since) continue;
                double[] v = sum.get(a.mode);
                if (v == null) continue;
                v[0] += Math.min(a.minutes, capMinutes) + (a.returned ? returnBonus : 0);
                v[1]++;
            }
        }
        Map<String, double[]> out = new LinkedHashMap<>();
        for (Map.Entry<String, double[]> e : sum.entrySet()) {
            double n = e.getValue()[1];
            out.put(e.getKey(), new double[]{(e.getValue()[0] + priorVisits * priorMinutes) / (n + priorVisits), n});
        }
        return out;
    }

    boolean isUp(String server) {
        return server != null && up.contains(server.toLowerCase(Locale.ROOT)) && proxy.getServer(server).isPresent();
    }

    String label(String mode) {
        return labels.getOrDefault(mode.toLowerCase(Locale.ROOT), mode);
    }

    private void pingAll() {
        List<String> all = new ArrayList<>(modes);
        all.add(hub);
        for (String name : all) {
            Optional<RegisteredServer> s = proxy.getServer(name);
            if (s.isEmpty()) {
                up.remove(name.toLowerCase(Locale.ROOT));
                continue;
            }
            s.get().ping().orTimeout(4, TimeUnit.SECONDS).whenComplete((ping, err) -> {
                if (err == null) up.add(name.toLowerCase(Locale.ROOT));
                else up.remove(name.toLowerCase(Locale.ROOT));
            });
        }
    }

    // ---------------------------------------------------------------- tracking

    /** A player arrived on a server (first join or a switch). */
    void connected(Player p, String server, String previous) {
        UUID id = p.getUniqueId();
        if (previous != null) finishTiming(id);
        String mode = modeOf(server);
        if (mode == null) return;
        boolean firstEver = !last.containsKey(id);
        last.put(id, mode);
        dirty = true;
        if (firstEver && firstSeen.containsKey(id)) timing.put(id, new Object[]{mode, System.currentTimeMillis()});
    }

    void disconnected(Player p) {
        finishTiming(p.getUniqueId());
    }

    private void finishTiming(UUID id) {
        Object[] t = timing.remove(id);
        if (t == null) return;
        double minutes = (System.currentTimeMillis() - (long) t[1]) / 60000.0;
        arrivals.add(new Arrival((long) t[1], id, (String) t[0], minutes, false));
        dirty = true;
    }

    /** A player who arrived as a newcomer is back on another day: that counts for the mode they were sent to. */
    private void markReturned(UUID id) {
        synchronized (arrivals) {
            for (int i = arrivals.size() - 1; i >= 0; i--) {
                Arrival a = arrivals.get(i);
                if (!a.player.equals(id)) continue;
                if (!a.returned && System.currentTimeMillis() - a.at > Duration.ofHours(12).toMillis()) {
                    arrivals.set(i, new Arrival(a.at, a.player, a.mode, a.minutes, true));
                    dirty = true;
                }
                return;
            }
        }
    }

    private String modeOf(String server) {
        for (String m : modes) if (m.equalsIgnoreCase(server)) return m;
        return null;
    }

    // ---------------------------------------------------------------- report

    List<String> report() {
        List<String> lines = new ArrayList<>();
        Map<String, double[]> s = scores();
        List<String> live = new ArrayList<>();
        for (String m : modes) if (isUp(m)) live.add(m);
        String best = live.isEmpty() ? null : best(live);
        lines.add("Routing " + (enabled ? "ON" : "OFF") + " - last " + windowDays + " days, returning players -> " + returning
                + ", " + Math.round(explore * 100) + "% of newcomers try another mode");
        for (Map.Entry<String, double[]> e : s.entrySet()) {
            String m = e.getKey();
            int online = proxy.getServer(m).map(r -> r.getPlayersConnected().size()).orElse(0);
            lines.add(String.format(Locale.ROOT, "%s %s: score %.1f min from %d newcomers, %d online%s%s",
                    m.equals(best) ? "*" : "-", m, e.getValue()[0], (int) e.getValue()[1], online,
                    isUp(m) ? "" : " (DOWN)", m.equals(best) ? " <- new players go here" : ""));
        }
        lines.add("Known players: " + last.size() + ", being timed now: " + timing.size());
        return lines;
    }

    Map<String, Integer> online() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String m : modes) out.put(m, proxy.getServer(m).map(r -> r.getPlayersConnected().size()).orElse(0));
        return out;
    }

    // ---------------------------------------------------------------- files

    void loadSettings() {
        Path f = dir.resolve("routing.properties");
        Properties p = new Properties();
        try {
            Files.createDirectories(dir);
            if (!Files.exists(f)) {
                try (InputStream in = getClass().getResourceAsStream("/routing.properties")) {
                    if (in != null) Files.copy(in, f);
                }
            }
            if (Files.exists(f)) try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            }
        } catch (IOException ex) {
            logger.warn("Couldn't read {}: {}", f, ex.getMessage());
        }
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "true").trim());
        List<String> m = new ArrayList<>();
        for (String s : p.getProperty("modes", "SMP,box,minigames").split(",")) if (!s.isBlank()) m.add(s.trim());
        modes = List.copyOf(m);
        hub = p.getProperty("hub", "hub").trim();
        returning = p.getProperty("returning", "last").trim().toLowerCase(Locale.ROOT);
        explore = num(p, "explore", 0.2);
        windowDays = (int) num(p, "window-days", 7);
        priorVisits = num(p, "prior-visits", 3);
        priorMinutes = num(p, "prior-minutes", 5);
        capMinutes = num(p, "cap-minutes", 90);
        returnBonus = num(p, "return-bonus-minutes", 30);
        labels.clear();
        for (String k : p.stringPropertyNames())
            if (k.startsWith("label.")) labels.put(k.substring(6).toLowerCase(Locale.ROOT), p.getProperty(k).trim());
    }

    private static double num(Properties p, String k, double def) {
        try {
            return Double.parseDouble(p.getProperty(k, String.valueOf(def)).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private void loadData() {
        Path f = dir.resolve("routing-data.tsv");
        if (!Files.exists(f)) return;
        long keep = System.currentTimeMillis() - Duration.ofDays(Math.max(30, windowDays * 2L)).toMillis();
        try {
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String[] c = line.split("\t");
                try {
                    if (c[0].equals("P") && c.length >= 3) last.put(UUID.fromString(c[1]), c[2]);
                    else if (c[0].equals("A") && c.length >= 6) {
                        Arrival a = new Arrival(Long.parseLong(c[1]), UUID.fromString(c[2]), c[3], Double.parseDouble(c[4]),
                                c[5].equals("1"));
                        if (a.at >= keep) arrivals.add(a);
                    }
                } catch (RuntimeException ignored) {
                    // a damaged line: skip it
                }
            }
        } catch (IOException ex) {
            logger.warn("Couldn't read {}: {}", f, ex.getMessage());
        }
    }

    synchronized void save() {
        // the timing of players still online is saved as if they left now, so a restart doesn't lose it
        Path f = dir.resolve("routing-data.tsv");
        Path tmp = dir.resolve("routing-data.tsv.tmp");
        try (BufferedWriter w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            for (Map.Entry<UUID, String> e : last.entrySet()) w.write("P\t" + e.getKey() + "\t" + e.getValue() + "\n");
            List<Arrival> copy;
            synchronized (arrivals) {
                copy = new ArrayList<>(arrivals);
            }
            for (Arrival a : copy)
                w.write(String.format(Locale.ROOT, "A\t%d\t%s\t%s\t%.2f\t%s%n", a.at, a.player, a.mode, a.minutes, a.returned ? "1" : "0"));
            dirty = false;
        } catch (IOException ex) {
            logger.warn("Couldn't save routing data: {}", ex.getMessage());
            return;
        }
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            logger.warn("Couldn't save routing data: {}", ex.getMessage());
        }
    }

    void shutdown() {
        for (UUID id : new ArrayList<>(timing.keySet())) finishTiming(id);
        save();
    }
}
