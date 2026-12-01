# Moddedrealms Network (Velocity)

A small Velocity plugin for the whole network.

## Routing new players to the mode they like most (1.1.0)

When someone joins the network (from Minehut or play.moddedrealms.net), the plugin picks their first server:

- **New players** go to the game mode newcomers like most. "Like" is measured: the router times each newcomer's
  first visit to the mode it sent them to (at most 90 minutes count) and adds 30 minutes when they come back on
  another day. A mode's score is the average over the last 7 days, smoothed as if every mode had 3 extra newcomers
  who stayed 5 minutes, so one lucky player can't decide it.
- **1 in 5 newcomers** (`explore`) go to one of the other modes instead, so a mode that gets better can overtake.
- **Returning players** go back to the mode they played last (`returning = last`), or to the hub.
- A mode that's down is skipped (the proxy pings them every 20 s); with none up, players go to the hub.

`/routing` (permission `moddedrealms.routing`) shows each mode's score, newcomer count and who's online;
`/routing reload` re-reads `plugins/moddedrealms-network/routing.properties`. Players with
`moddedrealms.routing.bypass` (staff) keep Velocity's normal choice. Data: `routing-data.tsv` (saved every minute).

Every player the proxy has never seen counts as new, including players from before 1.1.0, so the first days
include some old players.

## Hub channel

The hub server (`minecraft-hub`) talks to the proxy on `moddedrealms:hub`: it asks `go <server>` to send a player,
and the proxy sends it the live player count of each mode and the most liked one every 3 s. Only messages from a
backend server are acted on, never from a player's client.

## Shortcut commands

`plugins/moddedrealms-network/shortcuts.properties` (read at proxy start):

```
# command = server,label[,alias...][,!server...]
minigames=minigames,the minigames,minigame
box=box,Box,!box
hub=hub,the hub,lobby,!minigames
```

`!server` leaves the command to that server: `/hub` on the minigames server still runs the minigames plugin's
own `/hub` (back to its lobby), and `/box` on the Box server opens the Box menu.
New installs get these three lines; an existing file is left as it is (add the lines yourself).

Built against velocity-api 4.1.0 (needs JDK 25 to build: `mvn package`); runs on the network's Velocity 4.3.1.
