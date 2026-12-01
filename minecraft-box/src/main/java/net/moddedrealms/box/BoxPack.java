package net.moddedrealms.box;

import io.papermc.paper.event.connection.configuration.AsyncPlayerConnectionConfigureEvent;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.resource.ResourcePackStatus;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Offers the Box resource pack (machine and vehicle models) while a player joins, the way the SMP does it so it
 * gets through Minehut: from an allowed host (raw.githubusercontent.com), during the configuration phase. It's
 * optional: anyone who declines, can't load it, or plays on Bedrock (never sent one) sees the fallback models.
 */
final class BoxPack implements Listener {

    private final BoxPlugin plugin;
    private ResourcePackInfo info;

    BoxPack(BoxPlugin plugin) {
        this.plugin = plugin;
        String url = plugin.getConfig().getString("resource-pack.url", "").trim();
        String sha1 = plugin.getConfig().getString("resource-pack.sha1", "").trim().toLowerCase(Locale.ROOT);
        if (url.isEmpty()) return;
        try {
            info = ResourcePackInfo.resourcePackInfo(UUID.nameUUIDFromBytes(url.getBytes(StandardCharsets.UTF_8)), URI.create(url),
                    sha1.matches("[0-9a-f]{40}") ? sha1 : "");
        } catch (IllegalArgumentException e) {
            plugin.getLogger().warning("resource-pack.url isn't a web address: no pack is offered");
        }
    }

    /** Floodgate players: a "." name prefix, or an id made from the Xbox id (top half all zeros). */
    static boolean bedrock(UUID id, String name) {
        return (id != null && id.getMostSignificantBits() == 0) || (name != null && name.startsWith("."));
    }

    @EventHandler
    public void onConfigure(AsyncPlayerConnectionConfigureEvent e) {
        if (info == null) return;
        var c = e.getConnection();
        var profile = c.getProfile();
        if (bedrock(profile.getId(), profile.getName())) return;
        CompletableFuture<ResourcePackStatus> done = new CompletableFuture<>();
        String prompt = plugin.getConfig().getString("resource-pack.prompt", "<gold>The Box pack shows machines and vehicles as real models.");
        c.getAudience().sendResourcePacks(ResourcePackRequest.resourcePackRequest().packs(info).required(false).replace(false)
                .prompt(MiniMessage.miniMessage().deserialize(prompt)).callback((id, status, who) -> {
                    if (!status.intermediate()) done.complete(status);
                }));
        try {
            ResourcePackStatus st = done.get(60, TimeUnit.SECONDS);
            if (profile.getId() != null) {
                if (st == ResourcePackStatus.SUCCESSFULLY_LOADED) plugin.models.packUsers.add(profile.getId());
                else plugin.models.packUsers.remove(profile.getId());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            // no answer: treat as no pack
        }
    }
}
