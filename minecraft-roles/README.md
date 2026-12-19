# R0les (ModdedrealmsRoles)

Kit PvP for Paper 1.21.11. Everyone drops in as **Mafia**; kills move you up the roles, dying drops you back to Mafia.
Kill someone with a higher role than yours and you take it straight away.

| Role | Kill streak | Kit | Ability (right-click last hotbar slot) |
|---|---|---|---|
| Mafia | start | stone sword, black leather | Getaway: Speed II 5 s |
| Thug | 1 | iron sword, chainmail | Brass Knuckles: next hit +4 and big knockback |
| Smuggler | 2 | iron sword, infinity bow, Speed I | Smoke Bomb: blinds nearby, you go invisible 3 s |
| Hitman | 4 | diamond sword, quick crossbow, iron | Mark: target glows, +35% damage from you |
| Enforcer | 6 | diamond axe + shield | Shakedown: slam, 4 damage + knockback + slow |
| Underboss | 9 | diamond, Sharpness I, Power I bow | Goons: two wolves for 15 s |
| Godfather | 12 | netherite sword, Protection diamond, glows | The Offer: pulls everyone within 10 to you |

**Limited kits** (Santa, Bootlegger, Phantom, Kingpin) are unlocked by playing, never bought, and copied from their barrel
in the **Kit Room** (behind spawn). Die with one and it rests for 2 hours (`limited-kits.cooldown-minutes`).
Santa can only be unlocked in December (25 kills that month). The other barrels show each role's kit.

**Unstable look** (1.1.0): glitchy hearts under every fighter's name and on bots (they break up more the lower the
health), red-to-black sparks and a heartbeat on low health, and a distorted crackle everyone hears when anyone dies.
All vanilla particles and sounds, no resource pack.

`[BOT]` fighters (Mannequins) fill the arena up to `bots.fill-to` while real players are online and climb the same ladder.

- Map: built in code in an empty world `roles` (walled mafia-town square, floating spawn platform, Kit Room). Bump `Arena.VERSION` to rebuild on start, or `/rolesadmin rebuild confirm`.
- Commands: `/roles`, `/stats [player]`, `/spawn` (gives up your role), `/hub` (only when `network.hub-server` is set).
- Admin: `/rolesadmin setrole|kit|unlock|lock|cooldown|bots on/off/fill/list|fight|rebuild confirm|reload`.
- Stats in `plugins/ModdedrealmsRoles/stats.yml`; console commands can be written to `plugins/ModdedrealmsRoles/console.in`.

Build: `JAVA_HOME=~/.local/share/jdk25 ~/.local/share/apache-maven-3.9.9/bin/mvn -q -o package` (Java 21 works too).

Live: AMP instance **R0les01** on the VPS (MC 25583, panel 127.0.0.1:8098, SFTP 2241, 1 GB, online-mode, not behind Velocity).
