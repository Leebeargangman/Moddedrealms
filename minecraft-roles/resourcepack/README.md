# R0les · Unstable hearts

![Hearts at HUD spacing and enlarged animation frames](preview.png)

Run `python3 build_pack.py` with Pillow, NumPy, DejaVu Sans Mono (regular and bold) and FFmpeg with libvorbis. The script draws the sprites and synthesizes both sounds from scratch. It writes this preview and prints the SHA-1 of the zip in `hosted/`. Pin the raw download to the commit containing the zip.

The pack targets [Java 1.21.11, format 75.0](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-21-11). Minecraft supports [animation on GUI atlas sprites](https://www.minecraft.net/en-us/article/minecraft-java-edition-1-20-2). The full and half hearts hold for 20 ticks, then glitch for two single ticks. The empty outline stays still. Damage flashes, hardcore and absorption have their own colours or markings.

Play each event once at pitch 1.0 for clients that accepted the pack. `roles:unstable.death` includes the drop, stutter and static tail (1 s). `roles:unstable.heartbeat` includes both thumps (0.52 s). Keep the existing vanilla sequence for everyone else.

For a client check, take damage down to a half heart, watch a full cycle, then try golden apple absorption. Listen for a single double beat per low-health pulse and one crackle per death. Rejoin with the pack declined to check the fallback.
