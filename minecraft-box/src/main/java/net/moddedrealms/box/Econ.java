package net.moddedrealms.box;

import java.util.Locale;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * All the numbers of the game in one place, so balancing is one file (and config.yml). Money grows fast on purpose:
 * players see thousands in minutes and millions in an evening, which is what Box players expect.
 */
final class Econ {

    int maxRank = Realms.MAX_RANK;
    double rankBase = 600, rankGrowth = 1.85;
    int rankKnee = 40; // ranks after this grow by rankGrowthHigh instead (the new boxes go to Rank 600)
    double rankGrowthHigh = 1.07;
    double blocksPerRank = 800; // a new box mine pays so a rank costs about this many of its blocks when it opens
    double genHoursPerRank = 48; // a new box gen makes a rank's cost in about this long
    double rankSellBonus = 0.10; // +10% money per rank above 1
    double blockBase = 5, blockGrowth = 3; // mine n's blocks are worth base * growth^(n-1)
    double fortuneStep = 0.2; // each fortune level +20%
    double effCostBase = 150, effCostGrowth = 2.2;
    double fortuneCostBase = 300, fortuneCostGrowth = 2.0;
    int maxEff = 10, maxFortune = 25;
    int genTiers = 27; // 12 + one per new box
    double genRateBase = 4, genRateGrowth = 3.2; // money per gen cycle (5 s)
    double genPayMinutes = 15; // a gen pays for itself in about this long
    int genRankStep = 3; // gen tier t needs rank 1 + (t-1)*step
    int gensBase = 4; // gen slots = base + rank
    double minerHireBase = 1000, minerHireGrowth = 4;
    double workerUpgradeBase = 0.5, workerUpgradeGrowth = 1.6;
    int workerMaxLevel = 10;
    double collectorHire = 5000;
    double offlineShare = 0.5;
    int offlineCapMinutes = 120;
    double killShare = 0.02; // of the victim's money, to the killer

    void load(FileConfiguration c) {
        maxRank = Math.max(Realms.MAX_RANK, c.getInt("ranks.max", maxRank)); // the boxes need ranks up to 600
        rankGrowthHigh = c.getDouble("ranks.growth-after-40", rankGrowthHigh);
        blocksPerRank = c.getDouble("mines.blocks-per-rank", blocksPerRank);
        genHoursPerRank = c.getDouble("gens.hours-per-rank", genHoursPerRank);
        rankBase = c.getDouble("ranks.base-cost", rankBase);
        rankGrowth = c.getDouble("ranks.growth", rankGrowth);
        rankSellBonus = c.getDouble("ranks.money-bonus-per-rank", rankSellBonus);
        blockBase = c.getDouble("mines.block-value", blockBase);
        blockGrowth = c.getDouble("mines.value-growth", blockGrowth);
        genRateBase = c.getDouble("gens.base-rate", genRateBase);
        genRateGrowth = c.getDouble("gens.rate-growth", genRateGrowth);
        genPayMinutes = c.getDouble("gens.pays-back-minutes", genPayMinutes);
        genRankStep = c.getInt("gens.rank-step", genRankStep);
        gensBase = c.getInt("gens.base-slots", gensBase);
        minerHireBase = c.getDouble("workers.miner-cost", minerHireBase);
        minerHireGrowth = c.getDouble("workers.miner-cost-growth", minerHireGrowth);
        collectorHire = c.getDouble("workers.collector-cost", collectorHire);
        offlineShare = c.getDouble("offline.share", offlineShare);
        offlineCapMinutes = c.getInt("offline.cap-minutes", offlineCapMinutes);
        killShare = c.getDouble("pvp.kill-share", killShare);
    }

    double rankCost(int toRank) {
        if (toRank <= rankKnee) return rankBase * Math.pow(rankGrowth, toRank - 2);
        return rankBase * Math.pow(rankGrowth, rankKnee - 2) * Math.pow(rankGrowthHigh, toRank - rankKnee);
    }

    /** Rank bonus times the rebirth bonus (x1.5, x2, x2.5... forever). */
    double sellMult(Profile p) {
        return (1 + rankSellBonus * (p.rank - 1)) * (1 + 0.5 * p.rebirths);
    }

    double blockValue(int mine) {
        if (mine < Realms.FIRST_MINE) return blockBase * Math.pow(blockGrowth, mine - 1);
        // the new boxes' mines keep up with the rank costs: at the rank a mine opens, a rank is about blocksPerRank of its blocks
        int r = Mines.rankFor(mine);
        double v = rankCost(r + 1) / (blocksPerRank * (1 + rankSellBonus * (r - 1)) * 1.5);
        return Math.max(v, blockValue(Realms.FIRST_MINE - 1) * (1 + 0.1 * (mine - Realms.FIRST_MINE + 1)));
    }

    double fortuneMult(Profile p) {
        return 1 + fortuneStep * p.fortune;
    }

    double effCost(int level) {
        return effCostBase * Math.pow(effCostGrowth, level);
    }

    double fortuneCost(int level) {
        return fortuneCostBase * Math.pow(fortuneCostGrowth, level);
    }

    double genRate(int tier) {
        if (tier <= 12) return genRateBase * Math.pow(genRateGrowth, tier - 1);
        return Math.max(genRate(12) * (tier - 11), rankCost(genRank(tier) + 1) / (genHoursPerRank * 720));
    }

    double genCost(int tier) {
        return genRate(tier) * 12 * genPayMinutes;
    }

    int genRank(int tier) {
        if (tier > 12) return Realms.tierRank(tier - 10);
        return 1 + (tier - 1) * genRankStep;
    }

    int maxGens(Profile p) {
        return gensBase + p.rank;
    }

    int maxMiners(Profile p) {
        return maxMinersAt(p.rank);
    }

    int maxMinersAt(int rank) {
        return Math.min(8, 1 + rank / 3);
    }

    double minerHireCost(int alreadyHired) {
        return minerHireBase * Math.pow(minerHireGrowth, Math.max(0, alreadyHired - 1));
    }

    double workerUpgradeCost(int hiredIndex, int level) {
        return Math.max(250, minerHireCost(hiredIndex + 1) * workerUpgradeBase * Math.pow(workerUpgradeGrowth, level));
    }

    /** Seconds between a miner's swings. */
    double minerSeconds(int level) {
        return Math.max(1.0, 5.0 - 0.4 * (level - 1));
    }

    double collectorSeconds(int level) {
        return Math.max(4, 20 - 1.6 * (level - 1));
    }

    /** The two balances after moving amount from one to the other, and what really left the first one. */
    record Move(double from, double to, double amount) {}

    /**
     * Moves amount between two double balances without creating money. Above ~$9 quadrillion a double can't hold every
     * whole dollar, so a small amount can vanish (or round up) on either side. Returns null when what leaves one side
     * isn't within a millionth of amount, or when the other side would gain more than really left.
     */
    static Move move(double from, double to, double amount) {
        if (!(amount > 0) || !Double.isFinite(amount) || !Double.isFinite(from) || !Double.isFinite(to)) return null;
        double newFrom = from - amount, taken = from - newFrom;
        double newTo = to + taken, given = newTo - to;
        double slack = amount * 1e-6;
        if (Math.abs(taken - amount) > slack || Math.abs(given - amount) > slack || given > taken || !(taken > 0)) return null;
        return new Move(newFrom, newTo, taken);
    }

    /**
     * The balance after adding amount to it, or NaN when the balance can't hold it: what it really gains must be within
     * a millionth of amount and never more (at $1e27 a $70B payout can round up by $67B, a $100k one to nothing).
     */
    static double credit(double balance, double amount) {
        if (!(amount > 0) || !Double.isFinite(amount) || !Double.isFinite(balance)) return Double.NaN;
        double after = balance + amount, gained = after - balance;
        if (gained > amount || Math.abs(gained - amount) > amount * 1e-6 || !(gained > 0)) return Double.NaN;
        // Check the other direction too: a $1e22 payment can swallow an existing $100k balance.
        if (amount > balance && Math.abs((after - amount) - balance) > Math.abs(balance) * 1e-6) return Double.NaN;
        return after;
    }

    static String money(double v) {
        return "$" + num(v);
    }

    static String num(double v) {
        if (v < 0) return "-" + num(-v);
        if (v < 1000) return v < 10 && v != Math.floor(v) ? String.format(Locale.ROOT, "%.1f", v) : String.valueOf((long) Math.floor(v));
        String[] units = {"K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc", "UDc", "DDc", "TDc", "QaDc", "QiDc", "SxDc", "SpDc", "OcDc", "NoDc", "Vg"};
        int u = -1;
        while (v >= 1000 && u < units.length - 1) {
            v /= 1000;
            u++;
        }
        String s = v >= 100 ? String.format(Locale.ROOT, "%.0f", v) : v >= 10 ? String.format(Locale.ROOT, "%.1f", v)
                : String.format(Locale.ROOT, "%.2f", v);
        if (s.contains(".")) s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
        return s + units[u];
    }
}
