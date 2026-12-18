# Moddedrealms Box

A Box server in the style that does well on Minehut: one shared grass spawn where you start making money in
seconds, and your own plot with gens and workers that keep earning.

- **Numbered mines**: 10 big ore cubes (Mine #1 Stone & Coal ... Mine #10 Netherite) in a ring with huge floating
  labels. Every block you break goes straight into your balance (ores pay double); nothing to sell. A mine refills
  when it's 60% mined or 10 minutes after it was first touched; players inside are lifted onto the top.
- **Ranks 1-600** (1-40 as before): each costs 1.85x the last (Rank 2 = $600), gives +10% money and unlocks a mine every 2 ranks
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
  standing by (half pay) and fight with you: anything that goes for you, the Ore Golem, the Wither Storm (once you've
  joined that fight), bank guards when you're the robber, Dungeon and Rift mobs and bosses, and players and clones in
  the Battle Pit. **Clone weapons** (`/clones`, or sneak + right-click your clone): hand each clone a sword, axe, mace,
  trident, spear or gun. It fights with it (vanilla damage plus Sharpness/Smite/Bane, Fire Aspect, the Abyssal
  Blade's dungeon bonus; maces slam everything close; guns shoot from up to 20 blocks without bullets) and keeps it,
  saved in players.yml (`clone-weapons`), until you take it back with an empty hand.
  **Clone orders** (`/clones`, or right-click your clone): a formation for all of them (behind you, side by side,
  ring, spearhead, single file), and per clone a job (fight and mine, fight only, mine only, bodyguard, stay here)
  and whether it pulls back behind you to heal under 25% or 50% health (saved as `clone-orders`/`clone-formation`).
  Clones walk round walls (block collision, step-ups, falls, an A* path round obstacles; stuck for 3 s they give up
  on that target or catch up with you) and can be hurt: mobs and arrows hit them, mobs they hit often turn on them,
  and the bosses', golem's and Wither Storm's area attacks catch them. A knocked-out clone is back in 20 s and costs
  its owner 2 hearts (never below half a heart). In the dungeon they follow TrenchWar medical: hits land on a limb
  and bleed, arm wounds stop two-handed guns (both arms: no fighting), leg wounds slow them, and at 0 health they go
  down for 45 s; anyone can right-click them with a Field Dressing, Tourniquet, Surgical Kit, Morphine or
  Transfusion, the same as a teammate.
- **Guns**: Wooden, Stone, Iron, Golden, Diamond, Netherite (unlocked at Rank 1/4/8/12/16/22), each with its own
  bullets (a gun also takes weaker bullets). Right-click to shoot. Shop: click = gun + 32 bullets, shift = bullets.
- **Cosmetics** (`/cosmetics`): trails, auras, hats (shown to players with the Box pack), kill effects and chat titles in the same five rarities.
- **Gangs** (`/gang`, 1.13.0): up to 8 players under a name and a `[TAG]` (chat and tab list); leader, officers, members;
  a gang bank (`/gang deposit|withdraw`); gang chat `/g`; no friendly fire anywhere; Top gangs on the website leaderboard.
  A rebirth forfeits what you put in the gang bank, like your own money.
- **Bounties** (`/bounty <player> <amount>`, 1.13.0): money on a player's head, paid to whoever knocks them out in the
  Battle Pit or PvP (never to a placer or a gang mate); refunded after 7 days. No rebirth while you have one out.
- **17 boxes** (1.8.0, `/boxes`, the Boxes tile in the main menu, the Gate NPC in every box): Box 1 (spawn, open sky)
  and Frostpeak (now walled in, with a glass roof) are joined by 15 bigger boxes in a row at z=-6000, each an enclosed
  box (walls and roof) that gets bigger (105 to 285 blocks across) and unlocks at a higher rank: Ember Canyon 40,
  Verdant Vault 60, Sandstone Tomb 85, Crystal Caverns 110, Sunken Reef 140, Mushroom Grove 170, Copper Works 200,
  Nether Forge 235, Cherry Sanctum 270, Sculk Depths 310, Sky Citadel 350, Void Rift 390, Dragon's Hoard 430,
  Celestial Halls 465, Omega Core 500 (max rank 600; ranks after 40 cost 1.07x the last). Each has 5 mines (#16-#90,
  bigger cubes in bigger boxes), its own gen (sold in the box shop), a plaza with Shop, Rank Up, Gate and Garage NPCs,
  decorations, and a **box boss** (every 8 min while players are in it; harder each box; pays money, keys, Power
  Orbs and OP orbs). Boxes are built once in the background (`world.yml` `realm-<n>`; `/boxadmin realm <n> rebuild`)
  and only load (chunk tickets, labels, NPCs, bots, boss) while someone is in them. Bigger boxes give Haste (4+),
  Speed (8+) and flight (13+).
- **Strong things stay in strong boxes**: OP powers (Cosmic from Box 5, Godly from Box 10, Omega from Box 15; Black
  Hole, Meteor Lord, Star Forger, Reality Warper, World Eater, Infinity), the big vehicles (Drill Tank Box 4, Mining
  Mech 7, Laser Rover 10, Tunnel Borer 13, Planet Cracker 16, all dig through mines), and clones (6 in Box 1, 8 in
  Frostpeak ... 30 in Omega Core; you can own as many as your highest box allows). Going into a smaller box, they
  simply don't work there (you're told what stays behind). OP orbs come from box shops and box bosses; open them in
  /powers.
- **Bots** (1.8.0): player-like bots in every awake box, clearly named `[BOT] Name` (never in the player list or the
  online count). They mine, wander, rank up, chat, join boss fights, fight back when hit (the ⚔ ones go for PvP
  players), and sell orbs, keys, boosters and pet eggs (right-click; prices vary). Beating one pays a little.
  Admins: `/boxadmin bots on|off|count <n>|list|clear` (saved in `bots.yml`).
- **Train to Frostpeak** at Rank 20 (west side of the spawn plaza): a snowy second box with Mines #11-15 and the Frost
  Shop for 4 better gens (Prismarine, Sculk, Ender, Celestial). Max rank is now 40.
- **The Dungeon** (1.2.0): an elevator just east of the spawn plaza (stand in it 3 s) goes down to the Deep
  Dungeon: an entrance hall, the Crypt, the Spider Den, the Barracks and the Nether Halls with mobs that get
  tougher (levels 1-4), and three bosses with boss bars and their own attacks - the Brood Mother (Spider Den, every
  10 min), the Bone King (every 15) and the Lich (every 20). Mobs pay money and sometimes drop a **Rare Crate Key**
  (or Epic); bosses give everyone who did 5%+ of the damage keys: Brood Mother Rare (+Epic sometimes), Bone King
  Epic (+Legendary sometimes), Lich Legendary + Epic; the top fighter gets a second roll. No PvP down there.
  Elevators in the entrance hall and the Lich's room go back up.
  Since 1.4.2 the 10 blocks round the entrance are a **safe area**: dungeon mobs that walk in are sent back to their
  spawner, mobs can't target or hurt players there (or for 8 s after arriving or respawning), and players can't hit
  mobs from inside it. Spawners wait while 5 or more dungeon mobs are already within 12 blocks of the player.
  Admins can switch the TrenchWar medical system off down there with `/dungeon medical off` (and back with `on`;
  `/dungeon medical` shows it). It's saved in dungeon.yml; switching off gets everyone downed back up and stops bleeding.
  Dungeon mobs (1.4.4) are easier: health x(1 + 0.25 x level), damage x(1 + 0.1 x level), Normal difficulty, and
  players' hits on them (not bosses) do 1.5x; all three numbers are in config.yml under `dungeon:`.
- **Hunger** (1.4.4): food drains while you play (`hunger.food-per-minute`, plus sprinting/jumping/fighting), you heal
  only when fed (18+), starving takes you down to one heart but never kills. Box is Peaceful, so the plugin runs
  this itself (natural regeneration is off in the Box world); the Dungeon uses vanilla hunger. Food: 16 bread to
  start, Bread / Steak / Golden Carrots in /shop, snacks while mining, cooked meat from dungeon mobs.
  `hunger.enabled: false` brings back the always-full food bar.
- **Crates** at Box spawn: Rare, Epic and Legendary. Right-click with the key to spin, left-click to see the odds.
  Money, Power Orbs, TrenchWar guns (Rare: sidearms/SMGs, Epic: rifles/shotguns, Legendary: machine guns/snipers),
  bullets, medical supplies, cosmetics.
- **Editing the dungeon**: it's a real world (`dungeon`) the plugin builds once and then never touches, so admins
  can rebuild it freely (creative, WorldEdit). `/dungeon edit` (creative + markers), `/dungeon addspawner <mob>
  <max> <level>`, `/dungeon addboss <BROOD_MOTHER|BONE_KING|LICH> [respawn-min]`, `/dungeon addexit`,
  `/dungeon setentrance`, `/dungeon remove` (nearest point within 4), `/dungeon list` (with boss status),
  `/dungeon tp`, `/dungeon reload`. Points are saved in `dungeon.yml`. `/dungeon rebuildmap confirm` rebuilds the
  original rooms. Spawn points only wake for players in survival, so building doesn't set them off.
- **TrenchWar guns** (from github.com/Leebeargangman/trenchwar, `tw-guns.yml` is its guns.yml): every gun fires
  real simulated bullets (muzzle velocity, drag, gravity; through glass/leaves/fences/doors/wool; ricochets;
  softer hits when slowed; head/torso/arm/leg hits with TrenchWar's multipliers). Right-click fires (hold for
  automatics), sneak aims (zoom, tighter cone), Q reloads (magazine, clip by clip, or round by round), F clears a
  jam; spread grows when moving, jumping and firing; recoil kicks the view; guns wear and jam more as they wear.
  The six Box guns fire like TrenchWar's M1911, MP 40, Kar98k, M1 Garand, StG 44 and MG 42, and each takes its own
  tier of bullets. PvP in the Battle Pit does half TrenchWar damage (`guns.pvp-damage-scale`).
- **TrenchWar medical** (in the dungeon only, so the Golem never leaves anyone downed): wounds by body part bleed;
  an arm wound stops two-handed guns (both arms: none), a leg wound limps (both legs or the spine: crawl); torso
  rounds can hit the heart, a lung or the spine. Blood drains while bleeding (boss bar). A hit that would kill
  puts you down instead: 45 s for a teammate to revive you with a Field Dressing or Surgical Kit (right-click
  you), or hold sneak 3 s to give up; mobs leave downed players alone. Field Dressing, Tourniquet, Surgical Kit,
  Morphine Syrette and Blood Transfusion Kit are in the shop (row 3) and drop from mobs and bosses.
- **Rifts** (1.3.0, procedural dungeons): stand on the Rift in the dungeon's entrance hall (3 s; your party, up to 4,
  comes with you). Each floor is built fresh: a start room, then fights, a trap (arrow walls, spike floors with red
  warnings, a sweeping fire beam - cross to the gold line), a puzzle (lights-out levers: each lever flips itself and
  its neighbours, light all four; or a colour pattern on four pads to repeat), sometimes a treasure vault, and a boss.
  The way on is barred until a room is cleared. After the boss: the green pad goes a floor deeper (mob level 1 +
  floor, more mobs, a tougher boss, more rooms), the red one leaves. Rewards per floor: money, keys (Rare, Epic from
  floor 3, Legendary from 6) and **Depthforged gear**, found only in Rifts: Abyssal Blade, Depthforged armour (full
  set sees in the dark), Runic Pickaxe (Box mines pay more), Grappling Hook, Relic of Return (gets you up when
  downed), Lantern of the Deep (off hand). Rare/Epic/Legendary by depth. `/dungeon setrift` moves the Rift.
- **Elytra** (1.12.0, `/elytra`, the Elytra tile in `/shop`): nine elytra, Wood (Rank 2, cheapest, weakest) ->
  Stone 8 -> Wool 15 -> Gold 25 -> Iron 40 -> Copper 70 -> Diamond 120 -> Netherite 220 -> Obsidian 350 (dearest,
  strongest). Each has a weight (gravity while gliding: Wool x0.55 glides furthest, Obsidian x1.65 drops and dives
  fastest), a rocket speed (Wool 1.3 ... Obsidian 3.1 blocks/tick, vanilla is about 1.7) and how long a rocket lasts
  (Wool x2.2 needs few, Obsidian x0.5 burns through them), plus durability (160 -> 3200) and armour (1 -> 8 + toughness).
  One perk each: Wood mends on the ground; Stone: sneak mid-glide to slam down (shockwave hurts/knocks back mobs);
  Wool: no crash or fall damage; Gold: 40% of rockets aren't used up; Iron: half crash/fall damage; Copper: sneak +
  jump to spring into the sky (6 s cooldown); Diamond: digs mine blocks ahead of you in mines you've unlocked (paid
  like a blast); Netherite: fireproof, rams mobs; Obsidian: a fast dive into the ground goes off like an RPG (digs
  mines, never hurts you). The shop also sells Flight Rockets and repairs the elytra you wear or hold. Admins:
  `/elytra give <tier> [player]`. Debug: `-Dbox.debugelytra=true`. With the Box pack the wings and icon take the
  tier's colour (dyed_color + a dyeable elytra in the pack; the plugin writes a `box_elytra` datapack into the
  main world that puts elytra in `#minecraft:dyeable`, which the client needs: it loads at the next restart);
  without the pack they look like normal elytra.
- **Mining machines** (`/garage`, Rank 6/14/24): Drill Rig, Excavator, Quarry. Place on your plot's grass; they dig
  (animated) and fill up every 10 s (paid like your best mine), right-click collect, sneak + right-click upgrade,
  sneak + left-click pick up. Your Collector empties them; they run at half speed offline (2 h max). Up to 4.
- **Vehicles** (`/garage`, Rank 5/12/22): Mine Kart, Quad Bike (jumps), Hover Drill (hovers, climbs with space and
  drills through mines you're allowed in). Buy once, spawn any time. Look to steer, W/S, sprint boosts, sneak exits.
- **Models**: machines and vehicles are defined once in `box-models.json`. With the Box resource pack (offered on
  join, optional; `resourcepack/build_pack.py` builds it) Java players see smooth item models; without it they see
  the same cuboids as block displays; Bedrock players (no display entities there) see machines as client-side
  blocks and vehicles as armor stands wearing blocks.
- **Gen Bank** (admins build the building, then `/genbank setvault`, `setteller`, `setradius <n>`, `addguard`):
  deposit at the Bank Teller (1% an hour, safe from Battle Pit knockouts), optionally send gen/machine income
  straight in. Rank 8+ can buy a Vault Drill and rob it: 90 s drilling inside the bank while Bank Guards come and
  anyone inside can fight; success takes 5% of the vault (max 4x the robber's next rank cost) from depositors,
  failure costs the drill and a 2% fine. One heist per 30 min. Guards (1.6.1) walk along the floor (never onto the
  roof), go round walls, surround the robber instead of stacking, and only hit from the same floor with a clear view.
  `/genbank testheist [player]` lets staff start a heist without a drill to watch the guards.
- **The Wither Storm** (1.4.0): every 40 min a giant three-headed wither of blocks with a command block heart rises
  over spawn and grows through 3 stages (bigger, tougher, more attacks). Tractor beams drag players up into it and
  tear blocks out of the mines to heal it (the mines refill); its heads spit wither skulls; at 2/3 and 1/3 health it
  staggers low with its core exposed (double damage). It escapes after 8 minutes. Rewards by damage share: money,
  Power Orbs, Epic keys, and for the top fighter a Legendary key and the Mythical title [Storm Slayer] (can't be
  bought). Admins: `/boxadmin storm`, target it with `@e[tag=box_storm]`. Drawn with the model system; the part you
  hit is an invisible giant mannequin (Box runs on Peaceful, which removes real withers).
  Fair to fight (1.4.1): it rises over the north side and keeps 32 blocks from the spawn plaza, where it can't
  target or hurt anyone; you have 15 s of grace after joining or respawning (until you attack it); beams warn for
  1.5 s and hitting the storm breaks you free; skulls are slow enough to dodge and do 2 + stage damage.
  **Wither Storm Slayers** board at spawn and `/stormtop`: storms helped defeat (5%+ of the damage) and damage.
  Opt-in (1.4.5): the storm only targets, beams, skulls or hurts players who joined the fight - by hitting it (you
  or your clones) or `/storm fight`. `/storm leave` steps out (hitting it again rejoins); `/storm` shows which you are.
  Everyone is out again when a storm ends.
- **/pvp** (1.4.0): `/pvp` (or `/pvp on|off`) lets you fight other PvP players anywhere in Box; players without it
  can't be hurt by anyone. A player not in PvP who attacks another player, or another player's clone or pet, is put
  in PvP. You can't turn it off within 30 s of a fight. A PvP knockout takes 2% of the victim's money, like the
  Battle Pit. The Battle Pit and bank heists stay open to everyone; the dungeon stays co-op. ⚔ in the tab list
  and the sidebar show who's in PvP.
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
- **One main menu** (1.5.0): the nether star (slot 9, tap it), `/box` or `/menu`. Big tiles: Daily Reward (glows
  when ready), Quests, Pets, Boosters & Events, Shop, Rank Up / Rebirth, Enchants, Powers, Workers, Travel (spawn,
  plot, best mine, Dungeon, Frostpeak, Battle Pit), Garage, Cosmetics, Settings, **Minigames** (straight to the
  Minigames server) and Other games (hub). Only four NPCs stay at spawn: Shop, Rank Up, Daily & Quests, Pets.
- **Daily reward** (1.5.0, `/daily`): a 7-day streak (miss a day and it starts again): money + 50 tokens, a Power
  Orb, a 2x Money Booster, 2 Rare keys, a Pet Egg, an Epic key + 2x Token Booster, then a Legendary key, a Global
  Booster and lots of money. Money rewards scale with your rank.
- **Quests** (`/quests`): 3 daily (always one mining quest) and 3 weekly (new every Monday) from mining, earning,
  ranking up, powers, gens, playtime, dungeon mobs, the Golem, the Wither Storm, crates and tokens. All three dailies
  done = a bonus Rare key. Weekly rewards add a Pet Egg, an Epic key or a booster.
- **New-player guide**: a boss bar with sparkles showing the way through 7 steps (mine 20 blocks in Mine #1, rank up,
  claim the daily, use a power, buy an enchant, hatch a pet, collect a gen), each with a small reward. Off/on in
  Settings. Players who were here before 1.5.0 don't get it.
- **Tokens and pickaxe enchants** (`/enchants`): mining finds tokens (Token Finder finds more). Explosive (blows a
  sphere), Laser (a line where you look), Jackhammer (a whole layer), Token Finder, Key Finder (Rare/Epic keys),
  Greed (+5% money a level), Haste, Speed. Token Shop (Shop menu): Pet Eggs, boosters, Power Orbs, keys.
- **Rebirth** (`/rebirth`, from Rank 15, +5 per rebirth): resets rank, money, bank, pickaxe upgrades and gens for a
  permanent +50% money and +25% tokens per rebirth, 500 x rebirths tokens, an Epic key and a better pickaxe (diamond
  from 1, netherite from 3). Enchants, pets, powers and cosmetics stay. ✪ badge in chat and tab.
- **Pets** (`/pets`): eggs from the daily reward, quests, the Token Shop and Wither Storm top fighters. 11 pets in 5
  rarities (Chick ... Ghastling) boost money, tokens and/or gens; they level up (max 10) as you mine. One equipped,
  following you as a real small mob (so Bedrock sees it too); it can't be hurt or hit.
- **Boosters & events** (`/boosters`): 2x Money / 2x Tokens boosters (30 min, your own) and Global boosters (1.5x
  money for everyone, 20 min; `/thanks` gives the thanker 10 and the owner 25 tokens). Every 20 min
  (`events.every-minutes`) a server event: Money Rush (2x money, 5 min), Token Storm (3x tokens), Key Party (a key
  for everyone) or Lucky Mine (one mine pays 2x with key drops). Shown on a boss bar and the sidebar.
- **Simple controls** for phones (Settings, default for new players): tap or hold the power item to use the next
  ready ability, going round all four. Classic = the four click/sneak combos.
- The spawn leaderboard rotates: Richest, Most Rebirths, Most Tokens.
- **Website leaderboard** (1.10.1): every minute the plugin sends every player's stats (money + Gen Bank, earned,
  rank, rebirths, gens, PvP kills, box boss and Wither Storm kills, mob and bot kills, playtime, blocks, tokens
  earned, online) to the website (`POST /api/plugin/box-stats`), shown on moddedrealms.net/leaderboard. Config
  `website.*`: `url` / `api-key` empty = taken from the Moddedrealms Link plugin's config; `hide` keeps names off
  the website; `/boxadmin webstats` shows the last result and sends now.
- Sidebar with money, tokens, rank, next rank, events, the Golem and Storm timers, your boosters. Money shows as
  2.47M, 165.8B ...

Commands: `/box /daily /quests /enchants /rebirth /pets /boosters /thanks /travel /settings /tokens /shop /rankup /workers /powers /cosmetics /gang /g /bounty /garage /genbank /pvp /stormtop /dungeon /plot /spawn /bal /pay /baltop`, `/hub` (proxy) for other games.
Admin (`box.admin`): `/boxadmin give|setrank|orbs|power|tokens|eggs|rebirths|guide|booster|event|golem|storm|resetmines|rebuild|reload|save|webstats`. Console
commands can be appended to `plugins/ModdedrealmsBox/console.in` (run once a second). All prices are in `config.yml`.

Data: `players.yml` (saved every minute and on stop), `world.yml`. The world `box` is made by the plugin.

Not checked yet: how mannequins and the big text signs look on Bedrock through Geyser (chest menus and the
pads/commands work the same there).

Setup: Paper 1.21.11 behind Velocity with modern forwarding, `box = "127.0.0.1:<port>"` in velocity.toml,
ModdedrealmsNetwork 1.1.0 on the proxy. About 1.5-2 GB RAM is plenty. Build: `mvn package` (JDK 25).
