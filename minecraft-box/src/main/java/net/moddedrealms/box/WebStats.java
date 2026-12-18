package net.moddedrealms.box;

import java.io.File;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

/**
 * Sends every player's Box stats to the website's leaderboard (moddedrealms.net/leaderboard) once a minute.
 * The website keeps the latest snapshot; the request carries the same key as the Moddedrealms Link plugin, and
 * when website.url / website.api-key are empty they are read from that plugin's config.
 */
final class WebStats {

    private final BoxPlugin plugin;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private BukkitTask task;
    private volatile boolean sending;
    private volatile String lastResult = "not sent yet";
    private volatile boolean lastOk = true;

    WebStats(BoxPlugin plugin) {
        this.plugin = plugin;
    }

    void start() {
        if (task != null) task.cancel();
        task = null;
        if (!plugin.getConfig().getBoolean("website.enabled", true)) return;
        long period = Math.max(30, plugin.getConfig().getLong("website.push-seconds", 60)) * 20L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> push(null), 200, period);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    /** Where to send and with what key: this plugin's config first, then the Link plugin's. */
    private String[] target() {
        FileConfiguration c = plugin.getConfig();
        String url = c.getString("website.url", "").trim();
        String key = c.getString("website.api-key", "").trim();
        if (url.isEmpty() || key.isEmpty()) {
            File link = new File(plugin.getDataFolder().getParentFile(), "ModdedrealmsLink/config.yml");
            if (link.isFile()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(link);
                if (url.isEmpty()) url = y.getString("website-url", "").trim();
                if (key.isEmpty()) key = y.getString("api-key", "").trim();
            }
        }
        if (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (url.isEmpty() || key.isEmpty() || key.startsWith("paste-")) return null;
        return new String[]{url, key};
    }

    /** Builds the snapshot on the main thread, then sends it off the main thread. */
    void push(CommandSender report) {
        String[] t = target();
        if (t == null) {
            lastResult = "no website url / api key (set website.url and website.api-key, or install Moddedrealms Link)";
            if (report != null) report.sendMessage("Leaderboard: " + lastResult);
            return;
        }
        if (sending) {
            if (report != null) report.sendMessage("Leaderboard: still sending the last update.");
            return;
        }
        String body = snapshot();
        sending = true;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            String result;
            boolean ok;
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(t[0] + "/api/plugin/box-stats"))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer " + t[1])
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                        .build();
                HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                ok = res.statusCode() == 200;
                result = ok ? "sent (" + res.body().replaceAll("[\\r\\n]+", " ") + ")" : "website said " + res.statusCode() + ": " + cut(res.body());
            } catch (Exception e) {
                ok = false;
                result = "couldn't reach the website: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + cut(e.getMessage()));
            } finally {
                sending = false;
            }
            // Only log when it starts or stops working, so a website outage doesn't fill the console.
            if (ok != lastOk) plugin.getLogger().info("Website leaderboard: " + result);
            else if (!ok && "not sent yet".equals(lastResult)) plugin.getLogger().warning("Website leaderboard: " + result);
            lastOk = ok;
            lastResult = result;
            if (report != null) {
                String msg = "Leaderboard: " + result;
                Bukkit.getScheduler().runTask(plugin, () -> report.sendMessage(msg));
            }
        });
    }

    String status() {
        return "Leaderboard: " + (task == null ? "off" : "on") + ", last: " + lastResult;
    }

    private String snapshot() {
        Set<String> hide = new HashSet<>();
        for (String n : plugin.getConfig().getStringList("website.hide")) hide.add(n.toLowerCase(Locale.ROOT));
        long now = System.currentTimeMillis();
        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append("{\"server\":\"box\",\"online\":").append(Bukkit.getOnlinePlayers().size()).append(",\"players\":[");
        boolean first = true;
        for (Profile p : plugin.profiles.all()) {
            if (p.name == null || p.name.isEmpty() || hide.contains(p.name.toLowerCase(Locale.ROOT))) continue;
            boolean online = Bukkit.getPlayer(p.id) != null;
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"uuid\":\"").append(p.id).append("\",\"name\":\"").append(json(p.name)).append('"');
            num(sb, "money", p.balance + p.bank);
            num(sb, "earned", p.earned);
            num(sb, "rank", p.rank);
            num(sb, "rebirths", p.rebirths);
            num(sb, "gens", p.gens.size());
            num(sb, "kills", p.kills);
            num(sb, "bossKills", p.boxBossKills);
            num(sb, "stormKills", p.stormKills);
            num(sb, "mobKills", p.mobKills + p.botKills);
            num(sb, "playMinutes", p.playMinutes);
            num(sb, "blocks", p.blocks);
            num(sb, "tokensEarned", p.tokensEarned);
            num(sb, "lastSeen", online ? now : p.lastSeen);
            sb.append(",\"online\":").append(online).append('}');
        }
        // 1.13.0: gangs, for the Top gangs board
        sb.append("],\"gangs\":[");
        first = true;
        for (Gangs.Gang g : plugin.gangs.all()) {
            // players in website.hide stay off this board too: their kills, skin and online status aren't sent
            List<UUID> shown = new ArrayList<>();
            long kills = 0;
            for (UUID m : g.members) {
                Profile p = plugin.profiles.get(m);
                if (p != null && p.name != null && hide.contains(p.name.toLowerCase(Locale.ROOT))) continue;
                shown.add(m);
                if (p != null) kills += p.kills;
            }
            if (shown.isEmpty()) continue;
            UUID face = shown.contains(g.leader) ? g.leader : shown.get(0);
            if (!first) sb.append(',');
            first = false;
            sb.append("{\"name\":\"").append(json(g.name)).append("\",\"tag\":\"").append(json(g.tag)).append("\",\"leader\":\"").append(face).append('"');
            num(sb, "members", g.members.size());
            num(sb, "kills", kills);
            num(sb, "bank", g.bank);
            sb.append(",\"online\":").append(shown.stream().anyMatch(id -> Bukkit.getPlayer(id) != null)).append('}');
        }
        return sb.append("]}").toString();
    }

    private static void num(StringBuilder sb, String key, double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) v = 0;
        sb.append(",\"").append(key).append("\":");
        if (v == Math.rint(v) && Math.abs(v) < 1e15) sb.append((long) v);
        else sb.append(Double.toString(v)); // e.g. 1.835E14, valid JSON
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
            else b.append(c);
        }
        return b.toString();
    }

    private static String cut(String s) {
        s = s.replaceAll("[\\r\\n]+", " ");
        return s.length() > 160 ? s.substring(0, 160) + "..." : s;
    }
}
