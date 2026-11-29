package net.moddedrealms.smp.town;

import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

/**
 * The server economy. The Vault balance (Essentials provides it, looked up by reflection so Vault stays optional) is
 * the player's money: there is no physical cash, so balance/pay/take/give and the bank* methods are the same account.
 */
public final class Money {
    private Object eco;
    private Method balance, withdraw, deposit;
    public boolean ready() {
        if (eco != null) return true;
        try {
            Class<?> c = Class.forName("net.milkbowl.vault.economy.Economy");
            var reg = Bukkit.getServicesManager().getRegistration(c);
            if (reg == null) return false;
            eco = reg.getProvider();
            balance = c.getMethod("getBalance", OfflinePlayer.class);
            withdraw = c.getMethod("withdrawPlayer", OfflinePlayer.class, double.class);
            deposit = c.getMethod("depositPlayer", OfflinePlayer.class, double.class);
            return true;
        } catch (ReflectiveOperationException | LinkageError e) {
            eco = null;
            return false;
        }
    }

    // ------------------------------------------------------------------ the bank account (Vault)

    public double bankBalance(OfflinePlayer p) {
        if (!ready()) return 0;
        try {
            return (double) balance.invoke(eco, p);
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    /** Takes up to the amount from the bank account (never below zero). Returns what was actually taken. */
    public double bankTake(OfflinePlayer p, double amount) {
        double have = bankBalance(p);
        double t = Math.floor(Math.min(have, amount) * 100) / 100.0;
        if (t <= 0) return 0;
        try {
            Object r = withdraw.invoke(eco, p, t);
            return success(r) ? t : 0;
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    /** Takes exactly this amount from the bank account, or nothing if it can't. */
    public boolean bankPay(OfflinePlayer p, double amount) {
        if (amount <= 0) return true;
        if (bankBalance(p) + 1e-6 < amount) return false;
        return bankTake(p, amount) + 0.005 >= Math.floor(amount * 100) / 100.0;
    }

    public void bankGive(OfflinePlayer p, double amount) {
        if (amount <= 0 || !ready()) return;
        try {
            deposit.invoke(eco, p, Math.floor(amount * 100) / 100.0);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    // ------------------------------------------------------------------ the same account, by its everyday names

    public double balance(OfflinePlayer p) {
        return bankBalance(p);
    }

    /** Takes up to the amount (fines, robberies). Returns what was actually taken. */
    public double take(OfflinePlayer p, double amount) {
        return bankTake(p, amount);
    }

    /** Takes exactly this amount, or nothing if they can't. */
    public boolean pay(OfflinePlayer p, double amount) {
        return bankPay(p, amount);
    }

    public void give(OfflinePlayer p, double amount) {
        bankGive(p, amount);
    }

    private static boolean success(Object response) {
        try {
            return (boolean) response.getClass().getMethod("transactionSuccess").invoke(response);
        } catch (ReflectiveOperationException e) {
            return true;
        }
    }

    public static String fmt(double v) {
        return "$" + String.format("%,d", (long) Math.floor(v));
    }

    /** With cents when there are any: $12.50, $3, $1,204.10. */
    public static String fmt2(double v) {
        double r = Math.round(v * 100) / 100.0;
        if (Math.abs(r - Math.rint(r)) < 0.005) return "$" + String.format("%,d", Math.round(r));
        return "$" + String.format(java.util.Locale.ROOT, "%,.2f", r);
    }
}
