package net.moddedrealms.network;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.slf4j.Logger;

/**
 * Every few minutes tells every player on the network, whichever server they are on, where the Discord and
 * the website are. Both links can be clicked. Settings live in announcements.properties.
 */
final class Announcer {

    static final String DEFAULT_DISCORD = "https://discord.gg/PKFUSnXHxA";
    static final String DEFAULT_WEBSITE = "https://moddedrealms.net";

    private final ProxyServer proxy;
    private final Logger logger;
    private final Path file;
    private final Object plugin;
    private ScheduledTask task;
    int minutes = 10;
    boolean enabled = true;
    String discord = DEFAULT_DISCORD;
    String website = DEFAULT_WEBSITE;

    Announcer(Object plugin, ProxyServer proxy, Logger logger, Path dir) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.logger = logger;
        this.file = dir.resolve("announcements.properties");
    }

    /** Reads the settings and (re)starts the timer. */
    void start() {
        load();
        if (task != null) task.cancel();
        task = null;
        if (!enabled) {
            logger.info("Discord/website broadcast is off");
            return;
        }
        task = proxy.getScheduler().buildTask(plugin, this::broadcast)
                .delay(minutes, TimeUnit.MINUTES).repeat(minutes, TimeUnit.MINUTES).schedule();
        logger.info("Discord/website broadcast every {} min", minutes);
    }

    void broadcast() {
        if (proxy.getAllPlayers().isEmpty()) return;
        proxy.sendMessage(message());
    }

    Component message() {
        return Component.text()
                .append(Component.text("★ ", NamedTextColor.GOLD))
                .append(Component.text("Join our Discord: ", NamedTextColor.YELLOW))
                .append(link(discord, NamedTextColor.AQUA, "Click to open our Discord"))
                .append(Component.text("  •  ", NamedTextColor.DARK_GRAY))
                .append(Component.text("Website: ", NamedTextColor.YELLOW))
                .append(link(website, NamedTextColor.GREEN, "Click to open our website"))
                .build();
    }

    private static Component link(String url, NamedTextColor colour, String hover) {
        String shown = url.replaceFirst("^https?://", "");
        return Component.text(shown, colour, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(url))
                .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY)));
    }

    private void load() {
        Properties p = new Properties();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Properties d = new Properties();
                d.setProperty("enabled", "true");
                d.setProperty("minutes", "10");
                d.setProperty("discord", DEFAULT_DISCORD);
                d.setProperty("website", DEFAULT_WEBSITE);
                try (OutputStream out = Files.newOutputStream(file)) {
                    d.store(out, "Network-wide Discord/website broadcast. /announce reload after editing, /announce now to test.");
                }
            }
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            }
        } catch (IOException ex) {
            logger.warn("Couldn't read {}: {}", file, ex.getMessage());
        }
        enabled = !"false".equalsIgnoreCase(p.getProperty("enabled", "true").trim());
        try {
            minutes = Math.max(1, Integer.parseInt(p.getProperty("minutes", "10").trim()));
        } catch (NumberFormatException ex) {
            minutes = 10;
        }
        discord = p.getProperty("discord", DEFAULT_DISCORD).trim();
        website = p.getProperty("website", DEFAULT_WEBSITE).trim();
    }

    /** /announce [now|reload]: staff only. */
    final class Command implements SimpleCommand {
        @Override
        public void execute(Invocation inv) {
            String[] a = inv.arguments();
            if (a.length > 0 && a[0].equalsIgnoreCase("reload")) {
                start();
                inv.source().sendMessage(Component.text("Broadcast settings reloaded: "
                        + (enabled ? "every " + minutes + " min" : "off"), NamedTextColor.GREEN));
            } else if (a.length > 0 && a[0].equalsIgnoreCase("now")) {
                proxy.sendMessage(message());
            } else {
                inv.source().sendMessage(Component.text("/announce now | reload  (" + (enabled ? "every " + minutes + " min" : "off") + ")", NamedTextColor.GRAY));
            }
        }

        @Override
        public boolean hasPermission(Invocation inv) {
            return inv.source().hasPermission("moddedrealms.announce");
        }
    }
}
