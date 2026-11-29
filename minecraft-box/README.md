# Moddedrealms Box

A Box server in the style that does well on Minehut: one shared grass spawn where you start making money in
seconds, and your own plot with gens and workers that keep earning.

- **Numbered mines**: 10 big ore cubes (Mine #1 Stone & Coal ... Mine #10 Netherite) in a ring with huge floating
  labels. Every block you break goes straight into your balance (ores pay double); nothing to sell. A mine refills
  when it's 60% mined or 10 minutes after it was first touched; players inside are lifted onto the top.
- **Ranks 1-30**: each costs 1.85x the last (Rank 2 = $600), gives +10% money and unlocks a mine every 2 ranks
  (Mine n needs Rank 1 + 2(n-1)), a gen tier every 3 ranks, a gen slot every rank and a miner slot every 3.
- **King of the Hill** in the middle: stand on the purple top alone for 10 s to take it, then earn 2% of your next
  rank's cost every 5 s until you're off it for 5 s. PvP only inside the red ring around it. A knockout takes 2%
  of the victim's money (at most the killer's next rank cost). Everyone keeps their items.
- **Plots** (`/plot`): a fenced 16x16 chunk per player. **Gens** (8 tiers, Coal to Netherite) are bought in the shop
  and placed on the grass; they fill every 5 s (up to an hour's worth), right-click collects, shift-right-click
  upgrades, breaking picks it up.
- **Workers**: **Miners** stand round your ore patch and break a block every 5 s (faster with levels); each pays
  like a block of your best mine. A **Collector** empties your gens into your balance. New players get a free
  miner and a Coal Gen. While you're offline, workers and gens make half as much, for up to 2 hours.
- Spawn NPCs with a **CLICK** label: Shop (Efficiency, Fortune, gens, fighter kit), Rank Up (shift-click = as
  many as you can afford), Workers, My Plot. The nether star (slot 9) opens the same menu; `/box` too.
- Sidebar with money, rank, next rank cost, gens, miners and the King. Money shows as 2.47M, 165.8B ...

Commands: `/box /shop /rankup /workers /plot /spawn /bal /pay /baltop`, `/hub` (proxy) for other games.
Admin (`box.admin`): `/boxadmin give|setrank|resetmines|rebuild|reload|save`. All prices are in `config.yml`.

Data: `players.yml` (saved every minute and on stop), `world.yml`. The world `box` is made by the plugin.

Not checked yet: how mannequins and the big text signs look on Bedrock through Geyser (chest menus and the
pads/commands work the same there).

Setup: Paper 1.21.11 behind Velocity with modern forwarding, `box = "127.0.0.1:<port>"` in velocity.toml,
ModdedrealmsNetwork 1.1.0 on the proxy. About 1.5-2 GB RAM is plenty. Build: `mvn package` (JDK 25).
