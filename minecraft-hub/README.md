# Moddedrealms Hub

A small hub so a player picks a game in a few seconds: one round platform in an empty world, and per game mode an
NPC with a big sign (name, one line about it, how many are playing, "★ MOST POPULAR" on the mode the proxy
currently sends new players to) and a coloured pad in front of it. Walking onto the pad, clicking or hitting the
NPC, or the compass (slot 5) all send the player there. Nothing else to read, no other items, no damage or hunger.

Modes, colours, pads and skins are in `config.yml` (`spacing`/`offset` place the row of stations; the fourth, BATTLES, goes to `arena`); `/hubadmin rebuild` rebuilds after a change. Ops in
creative can build. Needs ModdedrealmsNetwork 1.1.0 on the proxy (the `moddedrealms:hub` channel).

Setup: Paper 1.21.11 behind Velocity with modern forwarding, add `hub = "127.0.0.1:<port>"` to velocity.toml and
point the forced hosts (`*.minehut.gg`, play.moddedrealms.net...) and `try` at `hub`. Build: `mvn package` (JDK 25).
