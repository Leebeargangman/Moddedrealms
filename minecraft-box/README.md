# Moddedrealms Box

A Box server in the style that does well on Minehut: one shared grass spawn where you start making money in
seconds, and your own plot with gens and workers that keep earning.

- **Numbered mines**: 10 big ore cubes (Mine #1 Stone & Coal ... Mine #10 Netherite) in a ring with huge floating
  labels. Every block you break goes straight into your balance (ores pay double); nothing to sell. A mine refills
  when it's 60% mined or 10 minutes after it was first touched; players inside are lifted onto the top.
- **Ranks 1-30**: each costs 1.85x the last (Rank 2 = $600), gives +10% money and unlocks a mine every 2 ranks
  (Mine n needs Rank 1 + 2(n-1)), a gen tier every 3 ranks, a gen slot every rank and a miner slot every 3.
- **Superpowers** (1.1.0): 16 powers in 5 rarities - Common (Luck, Berserker, Nature Guardian), Rare (Pyromancer,
  Cryomancer, Engineer, Phantom), Epic (Thunder God, Vampire, Shapeshifter, Gravity Master), Legendary (Void Walker,
  Titan, Phoenix, Mimic), Mythical (Time Lord). Everyone gets a free **initial power** on their first join; **Power
  Orbs** (shop, Ore Golem, Luck's Jackpot) roll more: Common 50%, Rare 28%, Epic 15%, Legendary 5.5%, Mythical 1.5%.
  Rolling one you have levels it up (max 5: +10% damage, -4% cooldowns per level). The power item is in slot 8:
  right-click, sneak + right-click, left-click, sneak + left-click = its four abilities; each power has a passive.
  `/powers` to equip any power you've unlocked.
- **Ore Golem** (replaces King of the Hill): every 15 minutes a giant ore golem wakes in the middle. Everyone fights it
  together (slams nearby players, drops ore on red marks). Rewards by share of damage: money, Power Orbs, cosmetics.
- **Battle Pit**, north of the Golem: the only place with PvP (fists, guns, powers, clones). A knockout takes 2% of
  the victim's money (at most the killer's next rank cost). Everyone keeps their items.
- **Clones** (Workers menu, from Rank 3, up to 6): copies of you with your skin that follow you, mine the cube you're
  standing by (half pay), fight the Ore Golem with you and fight players and clones in the Battle Pit.
- **Guns**: Wooden, Stone, Iron, Golden, Diamond, Netherite (unlocked at Rank 1/4/8/12/16/22), each with its own
  bullets (a gun also takes weaker bullets). Right-click to shoot. Shop: click = gun + 32 bullets, shift = bullets.
- **Cosmetics** (`/cosmetics`): trails, auras, kill effects and chat titles in the same five rarities.
- **Train to Frostpeak** at Rank 20 (west side of the spawn plaza): a snowy second box with Mines #11-15 and the Frost
  Shop for 4 better gens (Prismarine, Sculk, Ender, Celestial). Max rank is now 40.
- **Anticheat**: while a power moves a player (dash, teleport, launch, growing) they're briefly exempt from
  ModdedrealmsGuard and Vulcan's flags; power/gun/clone damage isn't a melee hit, so reach checks don't see it.
  Everything else stays checked.
- **LuckPerms** ranks (prefixes) show in chat and the tab list.
- **Plots** (`/plot`): a fenced 16x16 chunk per player. **Gens** (8 tiers, Coal to Netherite) are bought in the shop
  and placed on the grass; they fill every 5 s (up to an hour's worth), right-click collects, shift-right-click
  upgrades, breaking picks it up.
- **Workers**: **Miners** stand round your ore patch and break a block every 5 s (faster with levels); each pays
  like a block of your best mine. A **Collector** empties your gens into your balance. New players get a free
  miner and a Coal Gen. While you're offline, workers and gens make half as much, for up to 2 hours.
- Spawn NPCs with a **CLICK** label: Shop (Efficiency, Fortune, gens, fighter kit), Rank Up (shift-click = as
  many as you can afford), Workers, My Plot. The nether star (slot 9) opens the same menu; `/box` too.
- Sidebar with money, rank, next rank cost, gens, miners and the King. Money shows as 2.47M, 165.8B ...

Commands: `/box /shop /rankup /workers /powers /cosmetics /plot /spawn /bal /pay /baltop`, `/hub` (proxy) for other games.
Admin (`box.admin`): `/boxadmin give|setrank|orbs|power|golem|resetmines|rebuild|reload|save`. Console
commands can be appended to `plugins/ModdedrealmsBox/console.in` (run once a second). All prices are in `config.yml`.

Data: `players.yml` (saved every minute and on stop), `world.yml`. The world `box` is made by the plugin.

Not checked yet: how mannequins and the big text signs look on Bedrock through Geyser (chest menus and the
pads/commands work the same there).

Setup: Paper 1.21.11 behind Velocity with modern forwarding, `box = "127.0.0.1:<port>"` in velocity.toml,
ModdedrealmsNetwork 1.1.0 on the proxy. About 1.5-2 GB RAM is plenty. Build: `mvn package` (JDK 25).
