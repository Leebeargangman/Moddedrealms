package net.moddedrealms.network;

import com.google.inject.Inject;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerChooseInitialServerEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.TreeMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.slf4j.Logger;

/**
 * Network-wide shortcut commands on the Velocity proxy: /minigames (and any others in shortcuts.properties)
 * send the player to that backend server from wherever they are.
 */
@Plugin(id = "moddedrealms-network", name = "ModdedrealmsNetwork", version = "1.2.0",
        description = "Network shortcut commands, new-player routing to the most liked mode, hub counts, Discord/website broadcast", authors = {"Moddedrealms"})
public final class NetworkPlugin {

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path dir;
    private Router router;
    /** Hub <-> proxy: the hub asks "go <server>", the proxy sends "counts mode=online,...;best=mode". */
    static final MinecraftChannelIdentifier HUB = MinecraftChannelIdentifier.create("moddedrealms", "hub");

    @Inject
    public NetworkPlugin(ProxyServer proxy, Logger logger, @DataDirectory Path dir) {
        this.proxy = proxy;
        this.logger = logger;
        this.dir = dir;
    }

    @Subscribe
    public void onInit(ProxyInitializeEvent e) {
        router = new Router(proxy, logger, dir);
        router.start(this);
        proxy.getChannelRegistrar().register(HUB);
        proxy.getScheduler().buildTask(this, this::pushCounts).repeat(3, TimeUnit.SECONDS).schedule();
        proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("routing").plugin(this).build(), new RoutingCommand());
        Announcer announcer = new Announcer(this, proxy, logger, dir);
        announcer.start();
        proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder("announce").plugin(this).build(), announcer.new Command());
        Map<String, String> shortcuts = load();
        for (Map.Entry<String, String> en : shortcuts.entrySet()) {
            String[] parts = en.getValue().split(",");
            String server = parts[0].trim();
            String label = parts.length > 1 ? parts[1].trim() : server;
            List<String> aliases = new ArrayList<>();
            java.util.Set<String> leaveTo = new java.util.HashSet<>(); // "!server": on that server the server's own command runs
            for (int i = 2; i < parts.length; i++) {
                String t = parts[i].trim();
                if (t.startsWith("!")) leaveTo.add(t.substring(1).toLowerCase(java.util.Locale.ROOT));
                else if (!t.isBlank()) aliases.add(t);
            }
            CommandMeta meta = proxy.getCommandManager().metaBuilder(en.getKey()).aliases(aliases.toArray(new String[0])).plugin(this).build();
            proxy.getCommandManager().register(meta, new Shortcut(server, label, leaveTo));
            logger.info("/{} sends players to server '{}'", en.getKey(), server);
        }
    }

    @Subscribe
    public void onChoose(PlayerChooseInitialServerEvent e) {
        router.initialServer(e.getPlayer()).ifPresent(e::setInitialServer);
    }

    @Subscribe
    public void onConnected(ServerConnectedEvent e) {
        router.connected(e.getPlayer(), e.getServer().getServerInfo().getName(),
                e.getPreviousServer().map(s -> s.getServerInfo().getName()).orElse(null));
    }

    @Subscribe
    public void onQuit(DisconnectEvent e) {
        router.disconnected(e.getPlayer());
    }

    @Subscribe
    public void onShutdown(ProxyShutdownEvent e) {
        router.shutdown();
    }

    /** Only a backend server may ask; a player sending this channel themselves is ignored. */
    @Subscribe
    public void onMessage(PluginMessageEvent e) {
        if (!e.getIdentifier().equals(HUB)) return;
        e.setResult(PluginMessageEvent.ForwardResult.handled());
        if (!(e.getSource() instanceof ServerConnection conn)) return;
        String msg = new String(e.getData(), StandardCharsets.UTF_8).trim();
        if (!msg.startsWith("go ")) return;
        String target = msg.substring(3).trim();
        Player player = conn.getPlayer();
        proxy.getServer(target).ifPresentOrElse(server -> player.createConnectionRequest(server).connect().thenAccept(r -> {
            if (!r.isSuccessful()) player.sendMessage(Component.text("Couldn't get you there: ", NamedTextColor.RED)
                    .append(r.getReasonComponent().orElse(Component.text("it may be restarting"))));
        }), () -> player.sendMessage(Component.text("That server isn't set up on this network.", NamedTextColor.RED)));
    }

    /** Live player counts and the most liked mode, for the hub's signs. */
    private void pushCounts() {
        proxy.getServer(router.hub).ifPresent(hub -> {
            if (hub.getPlayersConnected().isEmpty()) return;
            StringBuilder b = new StringBuilder("counts ");
            // every server, not only the routing modes, so hub stations like Battles (arena) show their count too
            for (RegisteredServer s : proxy.getAllServers())
                b.append(s.getServerInfo().getName()).append('=').append(s.getPlayersConnected().size()).append(',');
            List<String> live = new ArrayList<>();
            for (String m : router.modes) if (router.isUp(m)) live.add(m);
            b.append(";best=").append(live.isEmpty() ? "" : router.best(live));
            hub.sendPluginMessage(HUB, b.toString().getBytes(StandardCharsets.UTF_8));
        });
    }

    private final class RoutingCommand implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
                router.loadSettings();
                inv.source().sendMessage(Component.text("Routing settings reloaded.", NamedTextColor.GREEN));
            }
            for (String line : router.report()) inv.source().sendMessage(Component.text(line, NamedTextColor.GRAY));
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("moddedrealms.routing");
        }
    }

    /** shortcuts.properties: command = server,label[,alias...] */
    private Map<String, String> load() {
        Path f = dir.resolve("shortcuts.properties");
        Properties p = new Properties();
        try {
            if (!Files.exists(f)) {
                Files.createDirectories(dir);
                try (OutputStream out = Files.newOutputStream(f)) {
                    Properties d = new Properties();
                    d.setProperty("minigames", "minigames,the minigames,minigame");
                    d.setProperty("box", "box,Box,!box");
                    d.setProperty("hub", "hub,the hub,lobby,!minigames");
                    d.store(out, "command = server,label[,alias...][,!server...]  (server = a name from velocity.toml [servers]; !server = leave the command to that server)");
                }
            }
            try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            }
        } catch (IOException ex) {
            logger.warn("Couldn't read {}: {}", f, ex.getMessage());
            p.setProperty("minigames", "minigames,the minigames,minigame");
        }
        Map<String, String> out = new TreeMap<>();
        for (String k : p.stringPropertyNames()) out.put(k.trim(), p.getProperty(k));
        return out;
    }

    private final class Shortcut implements SimpleCommand {
        private final String server;
        private final String label;
        private final java.util.Set<String> leaveTo;

        Shortcut(String server, String label, java.util.Set<String> leaveTo) {
            this.server = server;
            this.label = label;
            this.leaveTo = leaveTo;
        }

        @Override
        public void execute(Invocation inv) {
            if (!(inv.source() instanceof Player player)) {
                inv.source().sendMessage(Component.text("Only players can use this."));
                return;
            }
            Optional<RegisteredServer> target = proxy.getServer(server);
            if (target.isEmpty()) {
                player.sendMessage(Component.text("That server isn't set up on this network.", NamedTextColor.RED));
                return;
            }
            boolean already = player.getCurrentServer().map(s -> s.getServerInfo().getName().equalsIgnoreCase(server)).orElse(false);
            if (already) {
                player.sendMessage(Component.text("You're already in " + label + "!", NamedTextColor.YELLOW));
                return;
            }
            player.sendMessage(Component.text("Sending you to " + label + "...", NamedTextColor.GREEN));
            player.createConnectionRequest(target.get()).connect().thenAccept(r -> {
                if (!r.isSuccessful()) {
                    Component why = r.getReasonComponent().orElse(Component.text("it may be restarting"));
                    player.sendMessage(Component.text("Couldn't get you to " + label + ": ", NamedTextColor.RED).append(why));
                }
            });
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            // Velocity passes a command the player "can't use" on to their server, so that server's own one runs
            if (inv.source() instanceof Player p && !leaveTo.isEmpty())
                return p.getCurrentServer().map(s -> !leaveTo.contains(s.getServerInfo().getName().toLowerCase(java.util.Locale.ROOT))).orElse(true);
            return true;
        }
    }
}
