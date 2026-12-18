# ModdedrealmsCity

The Realm City server plugin (Paper 1.21.11): building designs that admins fix once for every building, furniture
you can sit on, cars with opening doors, interiors and engine sounds, and NPC traffic on a road network admins draw.
It needs the Realm City resource pack (`../models`, `python3 build_pack.py`); set its URL in `config.yml` to send it
to players.

```bash
JAVA_HOME=<JDK 21+> mvn package     # target/ModdedrealmsCity-1.17.1.jar
```

## Designs (admins)

Every auto-generated or NPC-built building is a copy of a **design**. When one looks wrong, fix the design once and
every building of it follows, the ones already built and the ones still to come.

1. Stand in any building of the design and type `/design edit`. If the owner changed blocks by hand, the building
   shows the pure design while you edit; their blocks come back afterwards.
2. Fix it with normal blocks. `/design furniture` opens the furniture menu (or `/design furniture <model>`); right-click
   a floor and the piece faces you, right-click a wall and its back goes against the wall. The **Furniture tool**
   (`/design tool`) turns a piece 45° (right-click, sneak for the other way) and picks it up (left-click);
   `/design nudge x y z` moves the last piece you touched by fractions of a block.
3. `/design save <what you fixed>` writes the next version and rebuilds every other building of the design: the
   loaded ones straight away (a few thousand blocks a tick), the rest when their chunks next load. `/design cancel`
   puts the building back as it was.

Owners keep their own changes: a block an owner places or breaks in their own building is theirs, and design updates
skip it. Blocks that change by themselves (grass under a floor turning to dirt, leaves, crops, snowy grass) are left
alone too. Every version is kept: `/design history <id>`, `/design rollback <id> <version>` (saved as a new version).

| Command | What it does |
| --- | --- |
| `/design wand`, then left/right-click two corners, `/design create <id> <name>` | A new design from a box of the world. Realm City item displays inside it become its furniture. The box becomes its first building. |
| `/design place <id> [turns 0-3]` | A new building of the design in front of you (what the NPC builders will call) |
| `/design info`, `/design check` | The building you are in: design, version, owner, hand edits; `check` counts blocks that differ from the design |
| `/design owner <player\|npc>`, `/design landmark` | Who owns the building; landmarks are never demolished |
| `/design apply <id>` | Rebuilds every building of a design to its current version |
| `/design remove`, `/design demolish` | Unlinks the building from its design (blocks stay) / clears it |

Data: `plugins/ModdedrealmsCity/designs/<id>/design.json` (name, current version, history) and `v<n>.json` (blocks
as a palette plus furniture), `buildings.json` (every building: design, version, corner, turn, owner, hand edits).

## The streets (`/city`)

The plugin carries the city's street plan (`src/main/resources/city/plan.json`, made by `../../city-map/streets.py`
from the same terrain function as the map). Since 1.4 it is not a grid:

- a **ring road** (a dual carriageway with a crash barrier down the middle and lamps on it) round the west of the city,
  from the north coast to the south coast;
- **13 roundabouts**: six on the ring road, four in the downtown grid, Harbour and Beach Circles on the coast and the
  big Old Town Square, with a planted island (a fountain and four palms on the big ones);
- **boulevards** with a planted median and palms (Market Boulevard, Coral Parade along the beach, two diagonal
  parkways), avenues, and streets that follow the river, the coast and the hills: River Drive on both banks,
  crescents in Palm Heights and Vista Hills, Old Town's spokes and two rings round its square;
- bridges where streets cross the river (none into the sea), embankments over dips;
- seven districts (Downtown, The Docks, Old Town, Neon Beach, Ironworks, Palm Heights, Vista Hills) and 306 building
  lots along the streets, big ones for towers downtown, each with a type that suits its district;
- the open ground in Downtown and The Docks paved at street level, like a city centre.

`/city build confirm` (admins, or the console) lays it out in the world it is run in, a few chunks at a time
(about 20 seconds): grey roads with a dashed centre line (lane lines on the ring road) and zebra crossings,
pavements with a kerb, bridges with railings and pillars, lamp posts, a street-name sign at every junction, and City
Plaza with a fountain and paving down to the river. Then it writes the NPC road network (replacing that world's road
points), the lots and the world spawn. Running it again rebuilds the streets and keeps buildings already on lots.
`/design generate [type] [n]` then fills the empty lots nearest the plaza first; lots whose type has no ready design
yet are passed over (and listed).

`/city rebuild confirm` changes a city built from an older plan to this one: it takes down the generated buildings
on the old lots (not landmarks), grasses over the old streets and where the buildings stood, then builds the new
streets and lots. Buildings staff placed by hand (not on a lot) stay. Then `/design generate` fills the new lots.

Everyone in the city's world sees a bar at the top of the screen: the district, the street, and an arrow with the
distance to the plaza. `/city` (or `/where`) says the same in chat with coordinates; `/city spawn` goes to the plaza;
`/city status` (admins) shows what is built.

Deploy scripts can write console commands into `plugins/ModdedrealmsCity/console.in`; they run within a second.

## What's inside, building types and filling the city (admins)

Staff build something, save it as a design, and set what it is (`/design type restaurant`). The plugin then maps
out what is in it: the **rooms** (spaces closed in by walls, windows, doors and a roof), what each room has (seats,
tables, a cooker, a fridge, a toilet, a bed, shelves, lights...), the doors to the outside and which side the front
door is on. It names each room (kitchen, bathroom, bedroom, dining room, living room, office, shop floor, bar, store
room) and checks the building has what its type needs: a restaurant needs 4 tables, 8 seats, a kitchen with a
cooker, a fridge and a sink, and a toilet, for example. It tells you after every `/design create` and `/design save`,
so you see straight away what is missing.

Only designs that pass are used to fill the city. Mark out empty **lots** with the wand and `/design lot add [type]`
(stand facing the street when you type it), then `/design generate` puts a ready design of the right type on every
empty lot, turned so its front door faces the street and against the pavement. Each is an ordinary building of its
design, so when staff improve a design later, every generated copy follows.

| Command | What it does |
| --- | --- |
| `/design survey [id]` | The rooms, what is in each, and the type check (the building you stand in, or a design by id) |
| `/design type <type>`, `/design type <id> <type\|none>` | Sets what a design is |
| `/design types`, `/design types reload` | The types, what each needs and how many designs are ready; read `types.yml` again |
| `/design lot add [type]`, `/design lot remove`, `/design lots` | Mark, remove or list empty lots |
| `/design generate [type] [how many]` | Fills empty lots with ready designs (a lot's own type, or the one given) |

`types.yml` in the plugin folder says what counts as what (furniture models, and blocks such as `block:*_bed` or
`block:barrel`), how rooms are named and what each type needs. Types so far: restaurant, café, bar, shop, home, block
of flats, office, hotel.

**Starter designs.** The plugin comes with 18 furnished buildings to start from, put into the designs folder the
first time it runs (and new ones when an update brings more). All face north and pass their type:

| Type | Designs |
| --- | --- |
| Office | Azure Tower (20 x 20, 24 floors), Onyx Tower (22 x 22, 30 floors, helipad), Harbour Bank (24 x 24, 20 floors, helipad), Market Offices (18 x 18, 10 floors) |
| Hotel | Grand Hotel (26 x 26, 18 floors, helipad), Seafront Hotel (22 x 20, 14 floors) |
| Block of flats | Tower block (20 x 20, 12 floors), Brick flats (6 floors), Corner flats (4 floors) |
| Shop | Supermarket (aisles, fridges, two tills), Corner shop |
| Home | Beach villa (pool), Family house, Townhouse, Small home |
| Café, restaurant, bar | Corner café, Family restaurant, Neon bar |

The towers have 4-block floors with lights in every ceiling (they glow at night), a staircase from the lobby to a stair
house on the roof, a furnished lobby with a reception and a toilet, and furnished offices or rooms on the first floor;
the floors above use plain blocks (desks of slabs, beds) so a tower doesn't carry hundreds of furniture models.
Hotel and flat rooms open off a corridor, each with a bed; on the first floor some have their own toilet room and
the flats a kitchen. They are made by `../models/designs.py` and `../models/towers.py`; staff place one
(`/design place <id>`), adjust it with `/design edit`, and save. Lots use the design that fills them best (a tower on a
big lot, not a kiosk) and pick at random among those within 60% of the best fit.

Data: `types.yml`, `lots.json`.

## Money, the phone and jobs

City money is the city's own (`money.json`), earned slowly from jobs and never mixed with Box money. New players
start with `money.start` ($100). Everyone in the city carries a **phone** (an echo shard in the last hotbar slot;
`/phone` gives it back): right-click it for Jobs, Bank, GPS (points the bar at the top at the plaza or a district),
My car (brings your car, or your work car, to the nearest kerb), Licences, the Car dealer and Call a taxi.

### Bank accounts and cash (1.15)

Staff mark the bank with `/city service bank here`. Open **Phone → Bank** within 15 blocks of that marker
to open a free account. Click again there to deposit all carried notes. Unspent starting money and staff credits
carry over. Once you have an account, jobs pay into it and purchases use it anywhere. Both players need accounts
for `/pay`. Until staff mark the bank, opening and depositing are unavailable.

Before opening an account, jobs pay in physical notes. Keep a slot free or pick up your wages at your feet.
Bills, fares and purchases use starting money and staff credits first, then notes with exact change. You can
lose notes on death. `/money` shows spendable funds. Offline balances and `/money top` exclude carried notes.

On the first upgrade, existing players with a positive balance, past earnings or licences (including training
progress) keep account access. New players can earn wages and get licences without opening an account.

### Fingerprints (1.15)

Right-clicking a building door, touching a car door or leaving a car leaves a print. Buy **Gloves** on the phone
within 12 blocks of the marked gun dealer (`/city service guns here`). They cost $50 by default
(`fingerprints.gloves-price`). Hold them in the off hand to prevent new prints. Ordinary leather does not work.

On-duty officers can take prints with `/police prints <player>` within four blocks. An arrest automatically
reports the match count and up to three most recent locations or car IDs to the player and officers on duty.
A match alone adds no charge. Prints survive restarts in `fingerprints.json` and expire after two real hours.
Removing, towing or impounding a car clears its prints.

### Jobs

**Jobs** lend you a work car for the shift, parked at the nearest kerb and gone when the shift ends (quit, log out,
leave the city or a restart). The bar at the top becomes the GPS for each stop, with a column of sparks over it once
you are close. Stops are the pavement in front of the city's lots, built lots first, addressed `No. <lot> <street>`.

- **Delivery driver** (white diesel van, needs a car licence): pick up a parcel at a shop, café, restaurant or bar,
  take it to a home, flats, office or hotel and stop there (on foot works too). Pays $25 + $0.12 a block, +$15 if
  it's quick.
- **Courier** (on foot, for players without a car licence; `/job delivery` turns into this): the same parcels over
  30 to 150 blocks. Pays $10 + $0.10 a block, +$6 if it's quick.
- **Taxi driver** (yellow taxi, needs the taxi licence): a passenger waits on the pavement, waving. Stop next to them
  and they get in the back seat, then drive them to their address and stop. Pays $20 + $0.15 a block plus a tip of up
  to $20 for a quick ride, less for every crash on the way. A passenger walks off after 5 minutes.
- **Ride-share driver** (your own car, needs a car licence): the taxi job in a car you bought. The fare is
  $22 + $0.17 a block and the app keeps 25% of it; tips are yours. Your car stays yours when the shift ends.
- **Paramedic** (an ambulance, needs a car licence): someone has collapsed at an address. Drive there with the siren on
  (NPC cars pull over), stop next to them (they lie on the pavement) and they get in the back; take them to the
  hospital. Pays $40 + $0.15 a block, +$20 for a quick ride without crashes.
- **Firefighter** (the fire car and a fire hose, needs a car licence): a building is on fire (flames and smoke at its
  front). Drive there with the siren on, get out and hold right-click with the hose at the flames until the bar says
  0%. Pays $60, +$20 if quick. A fire nobody puts out burns itself out after 4 minutes.

Every rate is in `config.yml` under `jobs:`.

### Public services: the hospital, police and fire stations

Staff build the hospital, police station and fire station by hand and mark each one at its front door with
`/city service <hospital|police|fire|jail|court|prison> here` (`clear` to unmark; `/city service` lists them). Marked
ones appear in the phone's GPS. Once the hospital is marked, a player who dies in the city wakes up there and pays
`hospital.bill` ($50, never more than they have), and paramedics take their patients to the kerb nearest it; until
then patients go to a first-aid post at the plaza. The jail (the cells), the court and the prison are for the police
(below); stand at the spot where prisoners should stand when you mark them.

### The police (1.8, tougher in 1.9)

**Getting wanted.** Speeding past the police (over 1.3x the road's limit, within 32 blocks of a police car or
officer), fighting, knocking someone down with a car, ramming a police car, hitting an officer and running from the
police make a player wanted, level 1 to 5 (a red bar at the top says why). Some offences are serious: those go to
court. The police lose interest if they don't see you for a while; `/police` says where you stand.

**Fighting back (1.17.1).** NPC officers can be shot or punched (not from inside their car: the car stops the
round). A street officer goes down after 15 damage (`police.officer-health`): three pistol rounds, three carbine
rounds or about eight full wind-up punches (a flurry does less). Armed police in body armour take 60% of each hit
(`police.armed-police-armour`): five pistol rounds. A hurt officer flinches and staggers back, and their label shows
five hearts that empty. Shooting at the police is serious (wanted level +1 to +3); punching an officer is
"assaulting a police officer" (+2, serious). Police on duty can't hurt their colleagues.

**NPC police (1.9).** For each wanted player, police vehicles come with the siren on: one per level
(`police.max-units-per-player`, 5 at most). Someone driving away gets them sent to the roads ahead, not only behind. They
plan the way to where you are going (the lane running your way, or the other side of the road if that's quicker to
reach) and re-plan every half second when close. One you get past turns round on the spot when that is the shorter
way to you (a handbrake turn at speed, the tail sliding round; a quick three-point turn if it must) instead of going
round the block. On the straight they drive flat out, but they slow for the bends (a little less than everyone else,
with the handbrake on the sharp ones), so they make the turn instead of missing it. They go round anything stopped in
their way (parked cars too, near junctions too) at once, keep to their side when you come the other way (and turn
round once you're past), and start out facing you. Someone who leaves the roads (a plaza, a park) is driven at across the open ground.

- **Patrol cars**: black, with a push bar and a light bar.
- **Interceptors** (from level 3, `police.interceptor-from-level`): blue, a spoiler, and about a third faster than
  any other car in town.
- **The armed response van** (from level 4, `police.swat-from-level`): a black van with ARMED POLICE on the sides. It
  stops short of you; three officers with carbines get out of the back and spread round you about 7 blocks off,
  while the driver goes for the arrest. They shoot at your tyres if you're in a car. On foot they shoot at you
  (`police.swat-damage`, 3 = 1.5 hearts a hit) until you are down to `police.swat-stop-health` (6 = 3 hearts); then
  they hold fire and the driver cuffs you. Killed by them anyway, you are booked when you come round. The white
  police van is the same body.
- **Shots at your tyres** (from level 3, `police.tyre-shots-from-level`): officers shoot out of their car windows
  when they have a clear line, about one try every two seconds each. Two flat tyres and the car limps.
- **Roadblocks** (from level 3, every `police.roadblock-every` seconds, 35): two cars across the road ahead. From
  level 4 there's also a **spike strip** 14 blocks before them (`police.spikes-from-level`): drive over it and every
  tyre goes.
- **The PIT** is real crash physics. Cars that hit each other get an impulse at the point of contact, from their
  masses (the van is heavier) and where they were hit. A hit on the back corner swings the tail out, and the car
  carries on the way it was going while it turns, sliding until the tyres scrub the speed off. Fast and far enough
  sideways, it keeps spinning. A police car lines up beside your back wheel, matches your speed, then turns in on
  your back corner. The spun car's driver loses control until it stops, and the engine stalls.

When the player stops or gets out, the officer jumps out (in a rush, so the door usually stays open), runs over,
tases them if they run, and cuffs them. A cuffed player sits in the back of the police car, can't get out (the doors
are locked) or use the phone, and is driven to the jail. Standing still when an officer reaches you counts as giving
yourself up. The police lose track of you after 40 s plus 15 s a level unseen (70 blocks). Staff can send one
vehicle of a kind after a wanted player with `/police send <player> patrol|interceptor|swat`.

**The police job** (phone, Police officer, or `/job police`; needs a car licence). A black police car with a light
bar and siren, and four items:

- **Service pistol** (15 rounds) and **patrol carbine** (30 rounds, automatic): right-click fires, hold sneak to aim
  (tighter), Q reloads. Aim low at a car to shoot its tyres: two flat tyres and it limps. Shooting from the driver's
  seat works. The guns only hurt people who are wanted. Shooting a bystander or an officer gets two warnings; the
  third ends the shift and makes you wanted yourself.
- **Taser** (one dart, 11 blocks): stuns a suspect so they stop and give up.
- **Handcuffs**: right-click a stopped suspect. They follow you; get in your police car (they sit in the back) or
  right-click one of its doors to put them in.

Calls come over the radio and the bar at the top leads you there:

- **Shoplifter** ($60): someone runs from a shop. Catch them on foot (taser, cuffs), put them in the car and drive
  them to the police station.
- **Stolen car** ($90): it flees when you get near. Stay on its tail with the siren on, PIT it or shoot its tyres;
  `/police backup` asks NPC units to set a roadblock ahead of it. When it stops the driver bails out and runs (or
  gives up). Then cuff, load and drive them in.
- **Wanted players** ($50): arrest them like anyone else.

A clean arrest (no shots at people) pays $20 more. Every rate is in `config.yml` under `police.pay`.

**Jail, court and prison.** At the station the prisoner is booked. A minor offence means a fine
(`police.fine-per-level`, $40 a level) and a spell in the cells (20 s a level). A serious one: the cells, then court.
The judge reads the charges and asks for a plea: `/plead guilty` for a shorter sentence, `/plead not-guilty` and
you might walk free (15%, more for low levels) or get the full sentence. Then prison (90 s + 45 s a level), and they
walk free from there. Time only counts while online. Only chat, `/police`, `/plead` and a few other commands work
while held. An unmarked jail falls back to the police station, and an unmarked court or prison to the jail; with
none of them marked it's just the fine, and the player is let go at the plaza.

**Now and then a car chase** goes past (every `police.ambient-chase-every` seconds on average, NPC police after an
NPC car thief), ending in a PIT, a roadblock or the driver giving up.

`police.enabled: false` turns the police off; everything else is under `police:` in `config.yml`. The siren uses the
resource pack's sound (`traffic.siren: pack`).

### Licences, the car dealer and taxis

**Driving licences** (phone, Licences; `/licence` lists yours). Without a **car licence (B)** nobody can take a
driver's seat; passenger seats are free. The **taxi licence** (needs B) opens the taxi job. Motorbike (A) and bus
and truck (C) licences are listed and open with those vehicles.

- The price pays for one go at both tests: B $1,000, taxi $1,500 (A $800 and C $3,000 later). A retest is $150.
- **Theory:** three questions from a pool (keep right, roundabouts, zebra crossings, the speed limit, passengers);
  two right to pass. Closing the screen keeps it paid for.
- **Driving test** (B): a red school car parks at the kerb and the bar at the top leads through checkpoints on a
  random route of about 500 blocks; stop after the last one. You start with 10 points: a crash costs 2, speeding
  (10 km/h over the limit for 2 s) costs 1, the wrong side of the road for 3 s costs 1. Below 5 points, leaving the
  car or taking too long to the next checkpoint ends the test. A theory pass carries over to the retest.
- Admins (`realmcity.admin`) may drive without one while `licences.admins-exempt` is true. `licences.required: false`
  turns licences off.

**The car dealer** (phone): saloons by engine, from the 1.0 three-cylinder ($2,500) to the 5.0 V8 ($12,000), in any
of the seven colours, parked at the kerb next to you. A player may own `dealer.max-cars` (3) cars.

**Calling a taxi** (phone, Call a taxi, or `/taxi`): a yellow taxi with an NPC driver sets off from a little way
back up the road and pulls up at the kerb nearest you (`/taxi` again says how far away it is). Get in the back and pick
where to go: the plaza, a district, where your GPS points or your car. It drives you there through the traffic and
you pay at the end: $8 + $0.08 a block driven (get out early and you pay for the way so far). It waits 90 s at the
kerb, and gives up if it hasn't reached you in 2 minutes.

| Command | What it does |
| --- | --- |
| `/phone` | Opens the phone (and gives you one if you lost it) |
| `/job delivery`, `/job courier`, `/job taxi`, `/job ride`, `/job`, `/job quit` | Start a shift, see how it's going, end it |
| `/licence` | Your licences, and the driving school |
| `/job paramedic`, `/job firefighter`, `/job police` | The emergency jobs (car licence) |
| `/police` | Your wanted level, or how long you're held for |
| `/police backup` | On a police shift: NPC units set up a roadblock ahead of the car you're chasing |
| `/plead guilty\|not-guilty` | Your plea in court |
| `/police wanted <player> <1-5> [crime]`, `/police clear <player>` (admins) | Make someone wanted, or let them go |
| `/police gear`, `/police call <theft\|chase>`, `/police chase`, `/police units`, `/police send <player> patrol\|interceptor\|swat` (admins) | Police gear, a call now, an NPC car chase nearby, what the police are doing, one police vehicle after a wanted player |
| `/city service`, `/city service <hospital\|police\|fire\|jail\|court\|prison> here\|clear` (admins) | Mark where the public services are |
| `/taxi`, `/taxi cancel` | Call a taxi (or see where it is), call it off |
| `/licence give\|take <player> <B\|TAXI\|A\|C>` (admins) | Hand out or take away a licence |
| `/licence skip` (admins) | Puts the school car at the next checkpoint (for testing) |
| `/money`, `/money <player>`, `/money top` | Cash, someone else's cash, the five richest |
| `/pay <player> <amount>` | Send money to an online player |
| `/money give\|take\|set <player> <amount>` (admins) | Change someone's cash |
| `/job goto` (admins) | Jumps you, and the car you sit in, to your job's next stop (for testing) |

### City buses (1.18)

Four numbered routes (1 Amber, 2 Mint, 3 Coral, 4 Violet), each a loop of stops. While a player is within
`buses.spawn-range` (140) blocks of one of a route's stops, an NPC-driven city bus (route board above the windscreen)
comes up the road to that stop, opens its door for `buses.dwell-seconds` (12; longer while someone walks up), closes
it and drives on to the next stop. Right-click its door while it waits to get on: `buses.fare` ($3), or free with a
day pass (`buses.day-pass-price` $25, `buses.day-pass-hours` 24) from the phone's City buses screen or `/bus pass`.
Sneak to get off. Riders hear the stop bell, door hiss and next-stop chime from the pack.

Stops are planned once from `buses.routes` (place names: City Plaza, a district, or a marked service like Bank) into
`buses.json`; two routes at the same place get different stretches of kerb. Each stop has a `bus_stop_sign_<route>`
on the pavement with a label (stop, route, next stop). `/bus` points your GPS at the nearest stop, `/bus routes` lists
them. Staff: `/bus stop add <route> <name>` (stand on the pavement by the road; it goes where it fits the loop best),
`/bus stop remove` (nearest), `/bus replan` (from the config again), `/bus reset` (new buses). A bus that is stuck
for `buses.stuck-seconds` (240) or wrecked is taken away (riders are put out) and a new one comes.

### Autopilot, Phone 2, traffic lights and traffic stops (1.19)

- **Autopilot** (the Autopilot car from the dealer): phone, Autopilot. Sitting at the wheel, pick a place, your GPS
  target or the nearest bus stop, and the car drives itself there on the NPC road network (lanes, junctions, traffic
  lights, people in the road) and pulls up at the kerb. W or S takes the wheel back; getting out stops it. Away from the
  car, the same button summons it, empty, to the kerb by you (`autopilot.summon-range` 500). If it goes out of the
  loaded part of the city on the way, it comes up the nearest road out of sight instead. It gives up after
  `autopilot.stuck-seconds` (40) without getting anywhere. The dashboard screen shows off, on and arrive. Commands:
  `/car autopilot [x z|off]`, `/car summon`.
- **Phone 2** (`phone2.price` $1,500; phone or car dealer): the GPS bar gives turn-by-turn directions on the roads
  ("Turn left in 40 m onto Harbour Road", arrows from the `realmcity:gps` font) and pings before each turn.
- **Traffic lights** at every junction where `signals.min-roads` (4) roads meet, not roundabouts (`signals.add-points`,
  `signals.skip-points` by road point id). The two directions take turns: `green-seconds` 14, `amber-seconds` 3,
  `all-red-seconds` 1.5. A post on the pavement at each stop line (an arm over wide roads) and a pedestrian signal
  beside it (walk while that road has red). Display entities only: no blocks change. NPC cars, buses and the autopilot
  stop at red, and at amber when there is room to stop.
- **Traffic stops:** speeding, running a red light (`signals.seen-distance` 40 from the police) or driving without a
  licence no longer make you wanted. A police car pulls in behind with its lights on; stop within
  `police.pull-over-seconds` (15) of it getting close and stay put. The officer walks to your window and writes a
  ticket (a paper receipt with the `ticket` model and the printer sound): a fine (`police.fines.*`: speeding $150, red
  light $200, no licence $500) and licence points (`police.points.*`: 3 each); at `police.licence-points-ban` (12) the
  car licence is suspended. No licence: the fine and the car goes to the impound lot. Driving off is "failing to stop":
  wanted (`police.fail-to-stop-wanted` 2 stars) and the usual chase. `police.traffic-stops: false` turns it off.
  Staff: `/police ticket <player> [speeding|red|licence]`.
- **Jobs:** bus driver (drive your route's bus, its NPC bus is off meanwhile; paid at each stop: `jobs.bus.*`) and tow
  truck driver (stop behind a wreck to hook it on, take it to the impound lot: `jobs.tow.*`). A player's wreck towed
  in is fixed and the owner pays the usual bill. The bus driver wears a cap and the tow driver a hi-vis vest (only into
  an empty slot; taken back at the end of the shift).

### Insurance and overtaking (1.20)

- **Insurance:** phone, Insurance (or `/car insurance`): cover per car for an in-game week (`insurance.week-minutes`,
  140 = 7 Minecraft days), renewed by itself from your money unless you switch that off. **Third party**
  (`third-party.base` $60 + 1% of the car's dealer price) is the legal minimum and pays nothing. **Fully
  comprehensive** ($120 + 4%) pays the tow and repair bill at the impound lot and repairs at a petrol station, all but
  the `excess` ($200), and a car reported stolen that isn't found in `theft-payout-minutes` (30) is paid out at its
  dealer price less the excess and written off. Approved claims play the `insurance.claim` chime. You get an
  insurance certificate per car (the `insurance_card` item; "New certificate" in the phone if you lose it). Every car
  gets its first week of third party free (so nobody is ticketed on update day). Driving an uninsured car where the
  police see it is a traffic stop: `police.fines.no-insurance` $300 and `police.points.no-insurance` 6, at most once
  every `insurance.ticket-every-seconds` per car. E-scooters, job cars and emergency cars need no insurance.
  Staff: `/police ticket <player> insurance`.
- **Overtaking:** NPC cars stuck for 2 s behind something going well under the limit (under 75%: a slow driver, a
  scooter) that isn't itself in a queue pull out and pass it at speed, once the other side of the road is clear for
  the whole pass and the road runs straight long enough with no junction; on roads with two lanes each way they
  change into the inside lane once it's free beside and behind. They also drive round a bus at its stop straight
  away (an NPC bus, or a player's on the bus job). `traffic.overtaking: false` turns it off; `traffic.log-overtakes`
  logs each one. Staff: `/traffic behind` puts an NPC car 25 blocks behind you on your lane (for testing).
- **Going round stopped vehicles (1.20.1):** anything stopped in the road that isn't waiting its turn (at lights,
  in a queue, for someone crossing) gets driven round after `traffic.pass-stopped-after` ticks (80 = 4 s; a player
  sitting still at the wheel gets 2 s more; parked and wrecked cars at once): the car pulls out when the other side is
  clear, steers wide enough for one left at an angle, and pulls back into its lane once past. It also does this close
  to a junction, as long as it can get past and back in before the junction.
- **Insurance fixes (1.20.1):** a theft only pays out if the car was fully comprehensive when it was reported (cover
  bought afterwards doesn't count; cover ending before the payout doesn't lose it). The weekly premium is only taken
  while the owner is online. A theft payout removes and saves the car before paying, so a crash can't pay it twice.

## Furniture and seats

Furniture is an item display showing a `realmcity:<model>` item model. Sofas, armchairs, chairs, stools, the office
chair, benches and the bus shelter have a click box per seat: right-click to sit, sneak to stand up.

Every piece belongs to a building (its number is on it). Furniture whose building no longer exists, or that stands
outside its building, is taken away when its chunk loads (1.7.2). A building taken down while its chunk wasn't
loaded used to leave its furniture behind: the 1.4.0 rebuild left 746 pieces of the old city's furniture standing,
104 of them in the new streets. Each piece taken away is written to `stray-furniture.jsonl` first (where it stood,
its model and its building), and the server log says how many went. To get rid of a generated building by hand, stand
in it and use `/design demolish` (blocks and furniture go) or `/design remove` (only the link to its design and its
furniture go; the blocks stay). Knocking it down with WorldEdit leaves the building on record, and its furniture stays.

## Cars

`/car give <player> [colour] [engine]` or `/car spawn [colour] [engine]` (admins); colours: black, blue, green, red,
silver, white, yellow; engines (`/car engines`): `i4` 1.6 four-cylinder (the default), `i3` 1.0 three-cylinder,
`v8` 5.0 V8, `diesel` 2.0 diesel, `flat6` 3.0 flat-six. Each engine has its own sound and drives differently
(idle, red line, pull and top speed); the speed shows it. A car is a body with a cabin and seats inside, four doors on hinges, four wheels that spin and steer and a
steering wheel that turns, all display entities moved together every tick.

- Right-click a door: it opens, you sit in that seat, it shuts. The driver's door starts the engine.
- W/S drive and brake (S again to reverse), A/D steer, space is the handbrake, Ctrl the horn, sneak to get out.
  The handbrake at speed with the wheel turned hard (1.9) locks the back wheels: the tail steps out and the car
  slides round
  (the door opens and you step out beside it).
- Owners punch a door to lock or unlock (`/car lock` too). Locked cars only open for their owner.
- `/car list`, `/car call` (brings your car to you).
- `/car park <colour> <x> <y> <z> <yaw> [engine] [world]` (admins, works from the console): an unowned, unlocked car anyone
  can drive, for parked cars along streets. Park at the kerb, clear of the NPC lanes (1.7 blocks either side of the
  road line), or NPC cars will queue behind it.

The driving model: an automatic five-speed gearbox (rpm from wheel speed and gear, clutch slip pulling away, up-shifts
near the red line under power and early when cruising), less steering lock at speed, bumps up kerbs and slabs, stops
at walls with a crash, knocks people out of the way (`cars.hit-damage`). Engine sound: nine recorded-in-code rpm bands,
on and off the throttle; the plugin plays the nearest band pitched to the exact rpm and overlaps short pieces so it
never stops. Each piece holds a whole number of engine cycles so pieces join cleanly, and the harmonics' phases
are chosen so the engine hums instead of puffing. NPC cars play their engines quieter. Starting, stopping, doors, horn, tyre squeal, crashes and the lock chirp have their own sounds.

Player cars are saved in `cars.json` and stay parked where they were left; they are drawn only while a player is near.

### Vehicles, fuel and e-scooters (1.16)

The fleet (ChatGPT's models, `furniture.json` → `"vehicles"`): the saloon plus hatchback (`hatch`), `estate`, coupé
(`coupe`), `suv`, `pickup`, sports car (`sports`), old banger (`old`), the electric Autopilot (`electric`), limousine
(`limo`), e-scooter (`scooter`), motorbike (`bike`), city bus (`bus`), tow truck (`tow`), delivery van (`van`) and
police versions (`police_saloon`, `police_suv`, `police_bike`). Each has its own size (collisions, exits, bullets),
seats, doors, wheels, steering wheel (or none: bikes and scooters) and engine. `Catalog.Layout` holds one layout;
a car's `model` picks it (none = the original saloon, so every pre-1.16 car stays as it was).

- `/car spawn [vehicle] [colour] [engine]`, `/car give <player> [vehicle] [colour] [engine]`, `/car vehicles`.
- Top speed and pull per vehicle: defaults in `Cars.SPEED`/`Cars.PULL`, override with `vehicles.<id>.speed` / `.pull`.
- The dealer (phone) sells the saloon (pick an engine) and 11 others (`dealer.vehicles.<id>` prices). Not for sale:
  scooters (hire them), the bus, the tow truck and police vehicles.
- Bikes and scooters have no doors: right-click the vehicle to get on. E-scooters need no licence.
- NPC traffic mixes the fleet (`traffic.mix.<id>` weights); the delivery job gets the delivery van.
- Electric vehicles are silent (a quiet whine), no gears or exhaust smoke.

**Fuel.** Players' own vehicles have a tank or battery (`fuel` in `cars.json`, the HUD shows it). A full one lasts
`fuel.range.car`/`bike`/`electric` blocks. Petrol stations are service spots: `/city service petrol here`
(`petrol2`..`petrol4` for more). Until one is marked nothing runs out. Park within `fuel.station-radius` and use
phone → Fuel or `/car refuel` (pays per percent: `fuel.petrol-price`, `fuel.charge-price`). Stranded under 10%,
the same button is roadside rescue: 20% anywhere for `fuel.rescue-price`. Job, police and NPC cars never need fuel.

**E-scooters.** Scooter stands: `/city service scooters here` (`scooters2`..`scooters4`). At a stand, phone →
E-scooter or `/scooter` hires one (`scooters.unlock`, then `scooters.per-minute` while riding). Get off and walk
away: the hire ends after `scooters.park-seconds`. `/scooter end`, `/scooter find`. Hired scooters aren't saved.

**My cars on the phone (1.17.1).** With one car, the phone's My car button works as before. With more, it opens
My cars: every car you own, nearest first, with where it is, how far, fuel and damage. Click one: a wreck gets a
tow truck, a broken-into car is reported stolen, an impounded one asks for its bill, anything else gets the GPS.
The GPS screen's My car is the nearest of your cars that isn't impounded.

### Crash damage, wrecks and car theft (1.17)

Models by ChatGPT (PR #69): a wrecked body per vehicle (`damaged`), every door as loose debris (`<door>_<colour>_loose`)
and the hacking device (`realmcity:hacking_device`).

**Damage** (`Wrecks`, config `damage`). A crash above `damage.min-speed` (about 16 km/h) costs health (out of 100):
`per-speed` x the extra speed; car on car it's the closing speed, shared by weight. Under 50 the bonnet smokes; a hit
of `door-hit` or more (or a badly hurt car) loses a door, which lies in the road; at 0 it's a wreck (wrecked body, the
engine won't start). The HUD and `/car list` show the damage. NPC traffic bumping into NPC traffic does no harm.
Police, fire and ambulance cars, job cars and hired scooters take no damage.
- `/car repair` at a petrol station fixes damage: `repair-per-point` per point + `door-price` per lost door.
- A wreck: phone → My car or `/car tow`. A tow truck pulls up and takes it to the impound lot (`/city service impound
  here`; none marked: it's fixed where it stands) and it's fixed there. The owner pays the bill + `tow-fee` in the phone
  (My car) to drive it away. Wrecks left alone are towed after `abandoned-wreck-seconds`; NPC wrecks are towed away for
  good after `npc-wreck-seconds`.
- `/car damage <points>` (staff): hurts the car nearest you (100 wrecks it, a negative number fixes it).

**Theft** (`Theft`, config `theft`). Sneak and right-click a door of someone else's locked car. An old banger (`old`)
is forced by hand (`force-seconds`); anything newer needs the hacking device in your hand (`hack-seconds`; sold at the
gun dealer for `device-price`, `device-uses` uses; staff: `/car device`). Stay crouched by the door until it opens.
The owner is told and can report it (phone → My car, or `/car report`): from then on whoever drives it is wanted for
stealing a car. When the thief is arrested, the cars they broke into go back to the impound lot with no fine. The
owner getting back in ends it. Police, job, NPC and hired vehicles can't be broken into. (The police smashing a locked
car's window to pull a suspect out has been in since 1.8: `police.window-seconds`.)

**Prints as evidence** (`Fingerprints`). A break-in or a robbery done bare-handed leaves prints at a crime scene
(`scene|<crime>|<where>` in `fingerprints.json`). Arrested within 2 hours for anything, that crime is charged too
(wanted level +1 each, serious). An officer on duty taking prints that match a scene (`/police prints <player>`)
makes the person wanted for it. Charged prints are used up. Gloves in the off hand still leave none.

## Roads and NPC traffic (admins)

NPC drivers follow a road network: `/roads tool`, then right-click along the middle of each road. Points join as you
go; right-click an existing point to join it or carry on from it, sneak-right-click to pick one without joining,
left-click to delete. Points where three or more roads meet are junctions. While holding the tool you see the network
(green two-way, orange one-way). `/roads oneway` and `/roads speed <km/h>` change the last link; `/roads stop` ends a
road.

**Hand-built roads (road scan).** Build roads with ordinary blocks (WorldEdit or Axiom are fine) and let the scanner
work out where cars drive, instead of clicking points with the road tool:

- The road surface is grey concrete (black and yellow concrete work too), with white concrete for lane dashes and
  zebra crossings. Pavements are smooth stone, kerbs polished andesite. A 7-wide road is a normal two-way street; a
  median (grass, 1 to 3 blocks) or a 1-block barrier down the middle makes a dual carriageway; a small round island
  with road all round it is a roundabout (driven anticlockwise on the map). Slopes: half slabs drive smoothly, a full
  block step makes cars crawl, two blocks stop them.
- `python3 minecraft-city/tools/roadscan.py <world folder> <x0> <z0> <x1> <z1> --world-name <world> --into roads.json`
  reads the region files and writes `roads-scanned.json` (the network for that world, the file's other worlds kept),
  `road-review.png` (the network drawn on the map: green two-way, darker green dual carriageway, blue roundabouts,
  red squares junctions, pink numbered circles problems) and `road-review.txt` (dead ends too narrow to turn round,
  gaps between roads, roads too narrow for two cars, steps, junctions too close together, pieces not joined up).
  Tested on the generated city: it found the same 103 junctions and 13 roundabouts as the street plan, with the
  middle lines on average a third of a block from the plan's, and NPC traffic drove it as well as the plan's network.
- Copy `roads-scanned.json` into `plugins/ModdedrealmsCity/` and type `/roads import` (works from the console; another
  file name as the argument). It replaces the networks of the worlds in the file, clears the NPC cars (they come
  back on the new roads) and keeps the old network as `roads-before-<date-time>.json`.
- After building roads by hand, never run `/city rebuild`: it lays the planned streets again over your work.

NPC cars (driven by mannequins with the default player skins) appear on roads out of sight of players and go when
nobody is near. They keep to the right, slow for bends, keep a gap to the car in front, stop for people in the road
(and honk if they stay; spectators don't count), shoo animals that won't move onto the verge, drive round parked cars
(once nothing is coming the other way, never near a junction), and do a three-point turn at dead ends (early, if a
parked car blocks the end).

**Junctions:** cars wait with their nose outside the junction (each junction's own size from the street plan, or
`traffic.junction-half`, 7.5 blocks from its middle, for hand-drawn ones)
and go in only when nobody already in it is on a crossing path (two cars going straight on from opposite sides may
share it; turning cars go alone) and the road out has room for the whole car, so nobody stops inside a junction and
blocks the cross traffic. Cars look for the car in front along the road they are about to drive, round the turn, not
straight ahead of the bonnet, so cars waiting on the other side of the road don't stop a turning car. A car that has
sat in a junction for 10 s is taken away once nobody is near. Tested with 24 cars round the plaza for 3.5 minutes:
cars stopped inside a junction went from 6.7 on average (11 at worst, gridlocked) to 0.6 (3 at worst, cleared within
seconds). `traffic.log-stuck: true` logs why every car taken away was stuck.

Cars look ahead along the route they have planned (three roads ahead) for the next junction, so a junction at the
end of a curved street is treated the same as one at the end of a straight one: they slow for the turn, stop at the
line and don't start to overtake anything they couldn't get past before it. They never overtake a car that is itself
queueing. **Roundabouts** are one-way rings driven anticlockwise on the map: cars on the ring have priority, and a car
coming in waits with its nose outside until nobody on the 24 blocks of ring before its way in (or just past it) is
coming. Ring road cars go faster (about 61 km/h), boulevards and avenues a little faster than streets.
NPC cars get a mix of engines, mostly everyday ones. `/traffic` says why any car is stopped (a junction, the car in
front, someone in the road, turning round, or what it is touching). Leave room to turn at a dead end (the full road width with no posts or kerbs), or better, join roads into
loops. `/traffic` lists the cars, how many were moved or taken away as stuck; `/traffic on|off`,
`/traffic max <n>`, `/traffic spawn [n]` (ignores the max), `/traffic clear`.

**Stuck cars jump to a quiet road (1.7.2):** an NPC car that hasn't got 3 blocks further on in 20 s (45 s when a
player is within 24 blocks; `traffic.stuck-seconds`, `traffic.stuck-seconds-near-player`), or has spent a minute on
one stretch of road without reaching its end, or has sat in a junction for 10 s, jumps to a quiet stretch of road
30 to 120 blocks away (`traffic.unstick-min`, `traffic.unstick-max`) and drives on from there. The spot is 32 blocks
or more from every player, so nobody sees a car appear, but close enough to one that the car isn't tidied away, with
no car within 14 blocks and as few as possible within 40. Before 1.7.2 a stuck car was taken away (after 30 s once
nobody was near, or 90 s regardless). A car is still taken away if there is nowhere like that, or it got stuck three
times in two minutes. Hired taxis are never moved.

**Turning right and leaving roundabouts (1.7.1):** a car turning right, or leaving a roundabout, turns at the corner
where its lane meets the lane of the road it turns into. Before, it drove to the end of its lane and then back to the
start of the next one, so it swung out wide across the other lane of that road and into the cars waiting there. That
jammed roundabouts and the big junctions. Also:
- A car on a roundabout whose way off is blocked just past the ring (a parked car, a queue) goes round again instead
  of stopping on the ring and blocking it.
- NPC cars drive round a parked player car as soon as they are out of the junction. Before, they had to be well past
  it, so a car parked just off a roundabout blocked it.
- A car lets go of a junction it held as soon as the junction is no longer on its way.

`/traffic` also shows which junction a car holds.

### Living streets: people and emergency cars

**Pedestrians.** Near players, people walk the pavements beside the roads of the traffic network. They turn at
junctions, usually round the corner on their own side and now and then across the road, and they wait for moving cars
before stepping out; NPC cars stop for anyone in the road. The pavement is found from the blocks: from the middle of a
road, past its driving lane, step sideways until the ground stops being road (grey, black, white or yellow concrete),
then one block on. Roads with no pavement found (the highway, bridges, roundabouts) are left alone, so hand-built
streets get people as soon as they have a pavement. Right-click someone and they say hello. Nobody is kept: up to
`pedestrians.per-player` (8) walk near each player, `pedestrians.max` (24) in all, and they go once nobody is within
72 blocks. `/traffic people on|off`.

**Emergency cars.** Now and then (on average every `traffic.emergency-every` seconds, one at a time) a police car
(black), ambulance (white) or fire car (red) joins the traffic on a call. It has a flashing light and a sign on the
roof and a two-tone siren, and it drives a little faster. Cars ahead of it on the same road slow down, pull over to the
kerb and let it pass. `/traffic emergency [police|ambulance|fire]` calls one near you.

Not yet: vans, buses, trucks and motorbikes need models of their own (and a car layout per vehicle), so they come
with their own release.

## Tested

On a local Paper 1.21.11 server with a bot (mineflayer):

- **1.20.1 (live road map, bot):** a bot stopped on a scooter at the wheel: NPC cars went round it after 7–12 s and
  pulled back into their lane (2 of 2 runs). A hatchback left parked in the lane and an old wreck lying at an angle:
  driven round and back in lane every time (one pass gave up once behind traffic, then went round). The 1.20 scooter
  overtaking test again: 4 overtakes in 5 runs, no crashes. The insurance fixes are code-reviewed, not bot-tested.
- **1.20 (live road map, bot):** a new car got its free week of third party, which lapsed (short test week) with a
  message. The phone's Insurance screen bought fully comprehensive and gave the certificate. Wrecked and towed: the
  insurer paid $1,400 of the $1,600 bill and the impound bill was the $200 excess. `/police ticket Owner insurance`:
  police car, officer, $300 ticket with 6 points. Overtaking: a bot crawling on a scooter at 14 km/h with an NPC car
  put 25 blocks behind it, 5 times on a 100-block straight: overtaken 3 times (the other 2 had oncoming traffic or
  no room before the junction), no crashes.
- **1.19 (live road map, bot):** autopilot drove 395 m across the city in 45 s, waiting at red lights, and pulled up
  at the target. Summon brought the car 35 m to the kerb 4 m from the bot. Phone 2 bought from the phone; the GPS bar
  showed "Turn right now onto Market Road" with the glyph. Traffic stop: the police car came, the officer walked to the
  window and wrote a $150 ticket (printer sound). Driving off instead: "failing to stop", wanted 2, chase. Tow job:
  hooked a wreck on and towed it 74 blocks. Bus job: doors opened at the stop and it paid. 26 junctions got lights.

- **Designs:** a 18 x 18 x 18 test building with 49 pieces of furniture became a design. Two copies were placed,
  turned 90° and 180°.
  - An admin edit (a glass window and an armchair) rebuilt both copies: 0 blocks differed and each had 50 of 50
    pieces of furniture.
  - The owner's hand-placed block survived the update and a rollback.
- **Survey and generating:** all four starter designs passed their type with the right rooms (the restaurant: a
  dining room with 4 tables and 8 seats, a kitchen, a toilet). Five lots (four with the street to the north, one to
  the east) were each filled with a design of their type. Every front door was on the street side, the east one
  included, and `/design check` found 0 blocks different and all furniture in every building.
- **Seats:** the bot sat on a seat and stood up again.
- **Cars:** the bot got in by the driver's door and drove about 33 blocks. It steered, braked, got out beside the car,
  and locked and unlocked it by punching a door.
- **Traffic:** three NPC cars drove a cross-shaped road (four dead ends round one junction) for several one-minute runs.
  - They used the junction one at a time and turned onto the other roads.
  - They turned round at all four dead ends (one of about ten turns wedged against something at one dead end, and
    that car was removed). They stopped for the bot standing in the road and queued behind each other.
  - Server memory stayed flat (about 1.2 GB, run with a 2 GB heap).
- **Traffic, 1.7.1 (the Elm Circle jam):** the live road map, a bot over the roundabout, and 20 to 26 NPC cars for
  about 4 minutes a run, old and new version on the same runs.
  - With a car parked at the circle's east exit (where the owner's car was when the jam was seen), cars just past a
    junction were 2.9 blocks off their lane line on average before and 0.9 after.
  - Stopped cars near the circle went from 22% to 12%, and cars touching each other from 3 to 0.
  - Round the plaza with 26 cars, stopped cars went from 21% to 3%, cars taken away as stuck from 3 to 0, and the
    distance off the lane line from 2.5 to 0.7 blocks.
- **1.7.2, stuck cars and leftover furniture:** the live road map and a bot over Elm Circle.
  - Two parked cars blocked the road south of the circle (41 blocks from the bot) with 20 NPC cars for 4 minutes: 8
    cars stuck behind the block jumped 49 to 105 blocks, to spots with no other car within 40 blocks and at least 38
    blocks from the bot, and all 8 drove on about 4 s later. No car stood still longer than 26 s; none was taken away.
    (The first try, with stillness counted only while a car stood fully still, let a car creeping behind the block
    wait 48 s; now 3 blocks of progress in 20 s is what counts.)
  - Normal traffic, 26 cars for 5 minutes: stopped cars 12% (11% on 1.7.1), no jams, nothing taken away. One car was
    moved: two cars at the junction north of the circle were each waiting for the other.
  - The live world's furniture (a copy of its entity files, buildings and designs): 5,935 pieces and 2,417 seats, of
    which 746 pieces and 195 seats belonged to the 60 buildings the 1.4.0 rebuild took down. Loading every chunk with
    furniture took away exactly those 746 (and their seats); all 5,189 pieces and 2,222 seats of today's buildings
    stayed.
- **1.4 streets and buildings** (a copy of the live map, `/city rebuild confirm` then `/design generate 400`):
  - The rebuild laid the new streets, roundabouts, ring road and paving; `/design generate 400` filled all 306 lots in
    about 4 s (towers, hotels, flats, houses, villas, supermarkets, bars). The server stayed at 20 TPS.
  - `design survey` passed every new design, and a walk check reached the roof of every tower and the upstairs of
    every house from the front door.
  - NPC traffic, 24 cars for 150 s at each of five busy spots: on average 15% (ring road) to about 30% (plaza, Old
    Town) of cars stopped at any moment, mostly queueing at junctions and roundabouts. A few cars a minute still get
    stuck and are removed once nobody is near. The numbers vary a lot from run to run (the same spot gave 15% to 45%),
    so treat them as rough. None of 27 cars tracked at the riverside corner by the Elm St bridge left the road.
- **1.5 licences and rides** (a bot on the live map copy, licences required for admins too):
  - Without a licence the driver's door said so and stayed shut; `/job delivery` became a courier shift on foot
    ($24 to $28 a drop); the taxi and ride-share jobs were refused.
  - The theory test passed with three right answers (and failed with one right, charging the retest price next time).
    The driving test laid 6 to 8 checkpoints over about 500 blocks; with the school car moved to each checkpoint the
    bot finished with 10 points and got the car licence. The taxi licence theory test then passed too.
  - The car dealer listed the five engines and seven colours, sold a $2,500 car parked at the kerb, and refused a
    car over the limit.
  - Ride-share in the bot's own car: the car came to the kerb, the rider paid $69 to $89 in the app and the bot kept
    75% plus the tip; the car stayed after the shift.
  - Calling a taxi: it came 48 to 79 m by road and pulled up at the kerb in 6 to 45 s. The bot got in the back, chose
    a district and the taxi drove it 711 m through traffic in 100 s; the fare was $65 against an estimate of $64.
  - Ordinary traffic afterwards: the plaza had about the same share of cars stopped as before (0.34), with no errors.
- **1.6 living streets** (a bot standing in Old Town and at the plaza):
  - Pedestrians: 12 to 18 different people walked past in a minute, all of them moving; about a fifth of the
    samples were on road blocks, mostly crossings.
  - Emergency cars called with `/traffic emergency` drove off with the light flashing; up to a dozen times in 30 s
    `/traffic` showed cars "pulling over for the police/ambulance", and the emergency car passed them.
  - Ordinary traffic at the plaza with people about: 21% of cars stopped on average (as before), no errors.
- **1.7 emergency jobs and the hospital** (a bot with a car licence):
  - Without a car licence the paramedic job was refused. With one, the bot marked the hospital, got in the ambulance,
    picked up the patient (who got in the back) and brought them to the hospital: $93 with the quick bonus.
  - Firefighter: the hose was handed out; aimed at the flames it took the fire from 100% to 0% in about 8 s: $80.
  - Killed in the city, the bot woke up at the marked hospital and paid the $50 bill. The phone showed all six jobs
    and the GPS listed City Hospital. No errors.
- **1.8 the police** (two bots on the live map copy, the police station, jail, court and prison marked round the
  plaza, sentences shortened for the test):
  - Shoplifter: the gear was handed out, the suspect ran, the taser stopped them, the cuffs went on, the police car
    came to the kerb, the suspect got in the back and the bot drove them to the station: $80 ($60 + $20 for no
    shots at people). 11 of 11 checks.
  - Stolen car: it fled, the bot shot two tyres flat from the driver's seat, `/police backup` put a roadblock about
    50 blocks ahead of it, it stopped there and the driver ran; tased, cuffed, put in the car and booked: $110. 14 of
    14 checks.
  - A wanted player (`/police wanted Robber 3`): NPC police drove over and arrested the bot. In the back of the car
    it couldn't get out ("The doors are locked") or use the phone. It was booked (serious, so court), the judge asked
    for a plea, `/plead guilty` got the shorter sentence, and it was let out after prison. 9 of 9 checks.
  - Driving 60 to 62 km/h where the limit is 43 past an officer made the bot wanted. `/police chase` started NPC
    chases; with the 1.7.2 traffic merged in, two runs in a row ended in a PIT, the driver was taken in and the stolen
    car towed. NPC police also got past the bot's parked cars to make the arrest.
  - Traffic with the 1.7.1 fix, two or three runs each: 14% and 23% of cars stopped at the plaza, 16% to 29% in Old
    Town, 17% and 30% at the foundry (the higher runs had an NPC chase going on nearby; these numbers vary a lot).
    A stolen car left in the road is towed away once nobody is by it. No errors in the server log.
- **1.9 tougher police** (bots on the live map copy, services marked round the plaza):
  - A police log of each chasing car every second (`police.debug-chase`) found why they hung back: within 26 blocks
    the PIT line-up slowed them down the further behind they were. Fixed, an NPC car thief on empty roads was caught
    and spun by a PIT 5 s into the chase; in normal traffic too (5 of 5 checks, the car towed, the driver taken in).
  - A bot driving off at wanted level 1 (one patrol car, no roadblocks): caught and spun by a PIT on its own car,
    arrested after 50 s; other runs ended in 26 to 32 s when the bot stopped or crashed.
  - Level 5: the armed response van, interceptors, and a roadblock with a spike strip that shredded the bot's tyres;
    arrested after 32 s. Another run ended in 6 s when the bot drove into the armed team (no time for tyre shots).
  - Level 4 on foot with only the van sent: the team got out of the back, the driver made the arrest and the
    prisoner sat in the van (4 of 4).
  - The 1.8 checks again: shoplifter 11 of 11, stolen car with a player officer 14 of 14, wanted player through
    court and prison 9 of 9, speeding 2 of 2. No errors in the server log.

Not checked in a real client yet: how the doors, wheels and steering wheel look while moving, and what the sounds
sound like.

## Removing furniture (1.10.0)

- `/design remover` gives the **Furniture remover** (shears). Right-click any piece of furniture you look at to remove it, on any building, anywhere.
- `/design removefurniture` removes the piece you look at; `/design removefurniture <radius>` removes every piece within that many blocks (up to 32).
- Furniture of NPC buildings comes back if that building's design is saved again with `/design save`.

## Road editor (top-down map)

Open `minecraft-city/tools/road-editor.html` in a browser (no install). Open the server's `plugins/ModdedrealmsCity/roads.json`, then draw, move, delete and one-way roads from above. The page shows a top-down picture of the city behind the roads. To refresh that picture after building, copy the world's `region` files from the server and run `python3 minecraft-city/tools/citymap.py <folder with region/> <x0> <z0> <x1> <z1>` (the city is about `-1150 350 -80 1550`): it writes the picture into road-editor.html. Any other picture can be put behind instead (set its left X, top Z and blocks per pixel). Save gives `roads-edited.json`: put it in `plugins/ModdedrealmsCity/` and run `/roads import roads-edited.json` (the old roads are kept in a `roads-before-…json` copy).
