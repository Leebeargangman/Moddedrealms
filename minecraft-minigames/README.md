# Moddedrealms Minigames

A Paper 1.21.11 plugin for the network's minigames server: a hub with **TNT Run**, **Murder Mystery**, **Hide and Seek** and
**Sky Islands** (1.2.0). When
there aren't enough real players for a match, **bots fill the empty spots** and play like people do.

Players get there with `/minigames` from any server (the `velocity-network` plugin on the proxy) or the NPC at
the SMP spawn, and go back with the red bed in the hotbar.

## The games

**TNT Run** (2 to 10 players): four floors of sand on TNT, one above the other. Every block vanishes a moment after
someone steps on it, so you have to keep moving; fall through all four floors and you're out. Everyone has two
double jumps (press jump twice in the air). Last one standing wins.

**Murder Mystery** (4 to 10 players), in a mansion of eight rooms (library, ballroom, kitchen, dining room, great
hall, bedroom, garden, study): one murderer, one detective, everyone else innocent.

- The murderer gets a knife 10 seconds in: hit someone to kill them, or right-click to throw it (6 s cooldown).
- The detective has a bow; the arrow comes back 5 seconds after each shot. If the detective dies the bow drops
  (glowing) and any innocent can pick it up.
- Gold spawns around the mansion: 10 gold buys a bow and an arrow.
- Shoot an innocent and you die too.
- Murderer wins by killing everyone; the others win by shooting the murderer or surviving 4.5 minutes.
- Name tags are hidden, dead players spectate and only talk to the dead, and bodies stay where they fell.

**Hide and Seek** (3 to 10 players, 1.2.0), in a market village (four houses with two doors each, market stalls,
hay, pumpkins, melons, barrels, trees and a well): about one player in five starts as a seeker, the rest are hiders.

- Hiders become a block (barrel, hay bale, pumpkin, melon, crafting table, bookshelf, log, composter, furnace, leaves,
  moss, smoker, loom). The block follows them while they move; standing still for 1.5 s locks it into a real block
  (they can't see it themselves, so it doesn't push them out). Moving again unlocks it.
- Long-press (right-click) any whole block to look like it, or use the armour stand in the hotbar to pick one.
- Seekers wait 30 s blindfolded in a box above the village, then tap: anything in front of them within reach gets
  hit (a block, a moving block, an invisible player). Three hits catch a hider, who joins the seekers.
- In the last minute the hiders make a noise every 20 seconds.
- Seekers win by catching everyone within 2.5 minutes, otherwise every hider still free wins. Name tags are hidden.

**Sky Islands** (2 to 8 players, 1.2.0): everyone starts on their own island with a chest (a sword, armour, blocks,
sometimes snowballs, a bow or a golden apple) and 16 wool; the middle island has four better chests (iron or diamond
swords, iron armour, ender pearls, golden apples). Bridge over, fight, knock people into the void. Real PvP (bows,
snowballs, armour), no fall damage, no hitting for the first 5 s. Your items drop where you die. Everyone glows
after 4 minutes (sudden death); at 6 minutes whoever is still up shares the win. Tap the bed twice to leave mid-fight.

## Bots

A real player who joins waits 12 seconds for other real players; then bots join one by one, like people trickling
in, until the lobby has a believable number of players (a few short of full up to full). A real player who joins
a lobby full of bots takes a bot's spot. Bots never play without a real player: when the last one leaves, the
match ends.

Bots are mannequins (the player-shaped entity from 1.21.9) with made-up player names (Ash427, xMossx, pebble_digs)
and Minecraft's built-in skins (Steve, Alex, Ari, Efe, Kai, Makena, Noor, Sunny, Zuri; slim or wide), so no real
account's name or skin is borrowed. They're **marked**: a grey `[BOT]` tag after their name in the scoreboard,
in join/leave messages, in results and before their chat lines. They don't take a player slot and aren't in the
tab list.

They move like players (walk 4.3 and sprint 5.6 blocks a second, jump 1.25 blocks, keep momentum in the air,
turn head and body separately) and each has its own skill, so some are good and some are clumsy:

- **In the lobby** they wander a few steps, look at people, jump now and then, and sometimes say hi or gl.
- **TNT Run:** they sprint toward the biggest patch of floor ahead, curve rather than zig-zag, jump gaps, some
  bunny-hop, and when they drop through a hole they sometimes save themselves with a double jump. Weaker bots
  look less far ahead, react later and now and then head the wrong way.
- **Murder Mystery:** they only know what they could have seen or heard. Innocents wander the rooms, collect
  gold, stick together, back off from someone running straight at them and flee from a murderer they've
  spotted. A bot that sees the knife or a kill may shout it in chat ("its ash!!"), and others take that as a
  hint. Bow holders hunt a murderer they know about, lead their shots and can miss; careful ones wait for a
  clear shot so they don't hit an innocent. A murderer bot blends in, picks someone alone, closes in with the
  knife hidden until the last moment, strikes, walks off and lies low before the next one; it gets bolder as
  time runs out and sometimes throws the knife at someone running away.
- **Hide and Seek:** hiders pick a spot away from the plaza, usually next to something they can blend in with (hay
  next to hay), run there and keep still; when hit they run off somewhere far from the seeker, and nervous ones
  sometimes bolt when a seeker walks right up. Seekers roam the village (paths read from the blocks, so map edits
  just work), spot moving blocks easily, sometimes notice a block that doesn't belong, and tap props now and then.
- **Sky Islands:** they loot their chest (and often the middle's), then head for the nearest enemy, laying blocks
  over the gaps like a player bridging (and stopping at the edge when they run out). They fight with the best sword
  they found, wear the armour, shoot a bow from a distance, eat golden apples when hurt and fight back when hit.
- After a game they say gg, ggs, close one, rematch?

## Commands

| Command | What it does |
|---|---|
| `/mg` | The game menu (also the compass in the hub) |
| `/mg tntrun`, `/mg murder`, `/mg hide`, `/mg sky` | Join a game |
| `/mg again` | Join the last game again (also the paper when you're out) |
| `/hub` (or `/lobby`) | To the network hub (`network.hub-server`) |
| `/leave` (or `/spawn`, `/mg leave`) | Back to the minigames lobby |
| `/mg stats [player]`, `/mg top [game]` | Wins and points; the hub shows the top 10 |

Staff (`minigames.admin`, op by default): `/mg list` (matches running), `/mg start [game]` (start the waiting match
now), `/mg fill [game]` (bots join now), `/mg end [game]`, `/mg debug` (what each Murder Mystery bot is doing),
`/mg bots on|off`, `/mg map ...` (fix up the maps, below), `/mg rebuild` (every free arena back to its map; `/mg rebuild
hub confirm` also puts the built-in hub back), `/mg reload`.

## Fixing up the maps

Operators can change both game maps and the hub in game, in creative.

Each game has a **spare copy of its map** where no match ever runs (TNT Run at x 800, Murder Mystery at z 800), so
staff can take their time without breaking a game in progress:

| Command | What it does |
|---|---|
| `/mg map` | Which map each game uses (built-in, or saved by whom and when) |
| `/mg map edit tntrun` / `murder` | Creative mode in the game's spare copy, with tips on what the game needs |
| `/mg map save` | Saves the copy you're in and puts it in every arena. An arena in use gets it when its match ends |
| `/mg map discard` | Throws your changes away: the copy goes back to the map the arenas use |
| `/mg map default` | The built-in map in the copy (then `/mg map save` to use it) |
| `/mg map previous` | The map from before the last save in the copy (then save) |
| `/mg map done` | Back to the hub |

`save`, `discard`, `default` and `previous` work on the copy you're standing in, or name the game (`/mg map save murder`,
also from the console). Blocks, signs, chests and decorations (item frames, armour stands, paintings) are all saved.
Saved maps live in `plugins/ModdedrealmsMinigames/maps/` (`tntrun.nbt`, `murder.nbt`, `hide.nbt`, `sky.nbt`), and the last 10 saves of each
are kept in `maps/old/`.

What the games need, so a save doesn't break them (a save that would is refused with the reason):

- **TNT Run:** the floors are sand, red sand, gravel or white concrete powder with TNT under it, at y 100, 92, 84 and 76.
  Those blocks vanish when someone steps on them and are put back as saved after every match; anything else is
  decoration and stays. Everyone starts in the middle of the top floor, and below y 70 you're out.
- **Murder Mystery:** bots walk on the floor at y 64 and need two blocks of room above it. Whatever staff put at y 65 or
  66 (walls, furniture, closed doors) is something bots walk around; carpet, flowers and open doors are fine. The bots
  read the saved blocks, so new walls and doorways just work. Keep the mansion inside its outer walls (45 by 35).
- **Hide and Seek:** the village floor is at y 64 (40 by 40, west of the hub); bots walk where there's a solid block
  with two free blocks above, read from the arena at the start of every match. Keep the outer wall closed. Hiders
  can copy any whole block, so props are hiding spots. A save needs at least 200 floor blocks.
- **Sky Islands:** islands at y 80 (north of the hub); players start at 8 spots on a ring 24 blocks from the middle,
  so keep an island at each. Every chest in the map is filled each match (within 10 blocks of the middle: the better
  loot). Below y 66 you're out. A save needs at least one chest. Each match starts from the saved map.

**The hub** is edited live: `/mg map edit hub` gives creative at the hub spawn, and `/mg map set <spawn|tntrun|murder|hide|sky|back|title|top>`
moves the spawn, an NPC, the title sign or the leaderboard to where you stand (`/mg map set tntrun default` puts it
back). Those spots are kept in `hub.yml`.

## Stats

Only real players have stats (`plugins/ModdedrealmsMinigames/stats.yml`). A win in a match with at least one other
real player is worth 10 points, a win against only bots 4, and each Murder Mystery kill 1.

## Setup

1. Paper 1.21.11 behind Velocity with modern forwarding (`config/paper-global.yml` `proxies.velocity`, the same
   secret as the proxy). `allow-flight=true` in server.properties (double jumps).
2. Put `ModdedrealmsMinigames-1.2.0.jar` in `plugins`. On first start it builds a void world `minigames` with the hub
   at 0 65 0, three TNT Run arenas from x 1000, three Murder Mystery mansions from z 1000, three Hide and Seek
   villages from x -1000 and three Sky Islands arenas from z -1000, plus the spare copy of each map that staff edit.
   A game added in an update builds only its own arenas (`built.yml` lists the games built), so the hub and staff's
   edits stay; its NPC stands on the plaza floor and can be moved with `/mg map set <game>`.
3. On Velocity: add the server (`minigames = "127.0.0.1:<port>"` under `[servers]`) and put
   `velocity-network/ModdedrealmsNetwork-1.0.0.jar` in the proxy's plugins for `/minigames`.
4. Optional: an NPC on another server that sends players here. With FancyNpcs (from the console):
   `npc create Minigames --location <x> <y> <z> --world <world>`, then
   `npc action Minigames any_click add send_to_server minigames`.

Config (`config.yml`): the server and label the red bed goes back to, how long a real player waits before bots
join, bot skill range and chattiness, the tag text, and per game the player counts, arenas, timings, gold and the
chance real players get the murderer or detective role (`human-role-weight`, 2 = twice as likely as a bot), Hide and
Seek's `hide-seconds`/`seek-seconds`, Sky Islands' `sudden-death-seconds`/`round-seconds`.

## Building

```
mvn package
```

Needs JDK 21+ and the Paper API from repo.papermc.io. The jar is `target/ModdedrealmsMinigames-1.2.0.jar`.
