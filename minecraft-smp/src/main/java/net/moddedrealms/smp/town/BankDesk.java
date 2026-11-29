package net.moddedrealms.smp.town;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.moddedrealms.smp.SmpPlugin;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

/**
 * /bank: your account. There is no physical cash; the account (the Vault balance) is all your money. It pays your
 * rent and loans, takes your auction and stall takings, buys your shares, and can be sent to another player.
 */
final class BankDesk implements TabExecutor, Listener {
    private final TownManager t;

    BankDesk(TownManager t) {
        this.t = t;
    }

    private static boolean say(CommandSender s, String m) {
        s.sendMessage(SmpPlugin.mm(m));
        return true;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (!(sender instanceof Player p)) return say(sender, "Players only.");
        Money m = t.money;
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "", "balance", "info" -> {
                say(p, "<gold><bold>Bank account</bold></gold> <white>" + Money.fmt2(m.bankBalance(p)));
                say(p, "<white>/bank send <player> <amount></white> <gray>to pay someone.");
            }
            case "send", "transfer", "pay" -> {
                if (a.length < 3) return say(p, "<red>/bank send <player> <amount>");
                OfflinePlayer o = Bukkit.getOfflinePlayer(a[1]);
                if (o.getName() == null || !o.hasPlayedBefore() && !o.isOnline()) return say(p, "<red>No account for " + SmpPlugin.MM.escapeTags(a[1]) + ".");
                if (o.getUniqueId().equals(p.getUniqueId())) return true;
                double amt;
                try {
                    amt = Math.floor(Double.parseDouble(a[2].replace("$", "").replace(",", "")) * 100) / 100.0;
                } catch (NumberFormatException e) {
                    return say(p, "<red>/bank send <player> <amount>");
                }
                if (amt < 1) return say(p, "<red>Transfers start at $1.");
                if (!m.bankPay(p, amt)) return say(p, "<red>Your account doesn't hold " + Money.fmt2(amt) + ".");
                m.bankGive(o, amt);
                say(p, "<green>Sent " + Money.fmt2(amt) + " to " + o.getName() + "'s account.");
                if (o.getPlayer() != null) say(o.getPlayer(), "<gold>[Bank] <white>" + p.getName() + "</white> <gray>sent <green>" + Money.fmt2(amt) + "</green> to your account.");
            }
            default -> say(p, "<gray>/bank <white>[send <player> <amount>]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        List<String> out = new ArrayList<>();
        if (c.getName().equalsIgnoreCase("bank") && a.length == 1 && "send".startsWith(a[0].toLowerCase(Locale.ROOT))) out.add("send");
        return out;
    }
}
