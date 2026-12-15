# Moddedrealms Website

The official website for **Moddedrealms** (Modrealms for short), the Minecraft server built around teamwork and strategy.

- **Homepage**: hero with copy-IP button and live server status, Battles gamemodes (WW1, WW2, Modern and more), the Ultimate Vehicle Experience gallery, latest YouTube videos, how to join, and community links.
- **Feedback & Reports page**: a feedback form and a report-a-player form. Submissions go to a Discord channel through a webhook, and a copy is saved on the server.
- **Optional accounts**: players and staff can sign in. Players link their Minecraft account by typing `/link CODE` in-game (proof they own it), follow their reports and feedback, read staff replies, and see reports made about them once staff have reviewed them. Staff ranks sync from the server and unlock the **staff dashboard** for handling reports and feedback. Optional email notifications and password resets.
- **Minecraft plugin**: `minecraft-plugin/ModdedrealmsLink-1.0.0.jar` for Paper 1.21.4+ handles `/link` and syncs ranks from LuckPerms or Vault.
- **Test players plugin**: `minecraft-test-players/ModdedrealmsTestPlayers-1.3.0.jar` for Paper 1.21.11 spawns simulated players for performance testing, controllable from the Bots page (see `minecraft-test-players/README.md`).
- **Box leaderboard** (`/leaderboard`): live boards from the Box server (richest, top earners, highest rank, most gens, boss slayers, PvP, mobs, playtime, blocks, tokens) with player heads. The Box plugin sends every player's stats once a minute to `POST /api/plugin/box-stats` (same `PLUGIN_API_KEY` as the Link plugin); the page reads `GET /api/leaderboard` and refreshes itself.
- **Live data**: online players (as shown in the Minecraft server list), Discord member and online counts, and your latest YouTube uploads. These update automatically.
- **Short links**: `yourdomain.com/discord`, `/youtube`, `/modrinth`, `/feedback`, `/report`.
- **AI bots (staff)**: the **Bots** page lets staff chat with AI-driven Minecraft bots, give them orders and
  Litematica schematics to build, and run teams of bots with a leader AI. The bots run on a VPS or a gaming PC
  (`ai-bot/`). See [ai-bot/README.md](ai-bot/README.md).
- No build step and no npm packages. It's plain HTML, CSS and JS plus a small Node.js server with a built-in SQLite database.

```
website/            The site itself (HTML, CSS, JS, fonts, images)
  index.html        Homepage
  support.html      Feedback & Reports page
  leaderboard.html  Box leaderboard
  signin.html       Sign in / create account
  account.html      Player account page
  admin.html        Staff dashboard
  bots.html         AI bots (staff)
  image/            Your original images
  image/web/        Web-optimized copies used by the site (WebP)
server/             The Node.js server (needs Node.js 22.13+)
  manage.js         Command-line tools: make admins, reset passwords
minecraft-plugin/   The ModdedrealmsLink plugin (ready-made .jar + source)
minecraft-test-players/  The test players plugin (ready-made .jar + source)
ai-bot/             AI bots: bot manager, Minecraft bridge mod, model connector (see ai-bot/README.md)
deploy/             Caddyfile, systemd service and the one-command installer
docker-compose.yml  Website + Caddy (automatic HTTPS) in Docker
.env.example        Settings template
```

---

## Preview it on your computer

Install [Node.js](https://nodejs.org) 22.13 or newer, then from this folder run:

```bash
node server/server.js
```

Open http://localhost:3000. Forms, accounts and live status work locally too (everything is saved in `data/`).

You can also double-click `website/index.html` to look at the design, but the forms and live status only work through the server.

---

## Put it on your VPS and link your domain

You need:

- A VPS running Linux (Ubuntu 22.04/24.04 or Debian 12 recommended) with ports **80** and **443** open. Some providers have a firewall in their control panel; open both ports there.
- A domain name (from Namecheap, Cloudflare, Porkbun, GoDaddy, etc.).

### Step 1: Point your domain at the VPS

In your domain registrar's DNS settings, add two records (replace `203.0.113.10` with your VPS's IP address):

| Type | Name  | Value          |
|------|-------|----------------|
| A    | `@`   | `203.0.113.10` |
| A    | `www` | `203.0.113.10` |

DNS changes usually take a few minutes but can take up to a few hours.

> **Using Cloudflare?** Set both records to **DNS only** (grey cloud) for the first setup so the HTTPS certificate can be issued. Afterwards you can switch the proxy on (orange cloud) with SSL/TLS mode set to **Full (strict)**.

### Step 2: Get the code onto the VPS

SSH into your VPS and clone the repository:

```bash
git clone https://github.com/leebeargangman/moddedrealms.git
cd moddedrealms
```

If the repository is private, GitHub asks you to sign in. Use your GitHub username and a [personal access token](https://github.com/settings/tokens) as the password. You can also upload the folder with an SFTP app like FileZilla or WinSCP.

### Step 3: Start the site (pick ONE option)

#### Option A: Docker (recommended)

```bash
# Install Docker if you don't have it yet
curl -fsSL https://get.docker.com | sudo sh

# Settings: set DOMAIN to your domain, and add your Discord webhook (see below)
cp .env.example .env
nano .env

# Start everything
sudo docker compose up -d --build
```

That's it. Visit `https://yourdomain.com`. [Caddy](https://caddyserver.com) fetches and renews the HTTPS certificate automatically, and `www.yourdomain.com` redirects to `yourdomain.com`.

#### Option B: One-command install (Ubuntu/Debian, no Docker)

```bash
sudo bash deploy/install.sh yourdomain.com
```

Got more than one domain? List them all, main one first. The others (and every `www.` version) redirect to it:

```bash
sudo bash deploy/install.sh moddedrealms.net modrealms.org
```

This installs Node.js and Caddy, runs the site as a background service that starts on boot, and sets up HTTPS. It asks for your Discord webhook (you can skip it and add it later). Settings live in `/opt/moddedrealms/.env`.

#### Option C: You already run nginx or Apache

Run the Node server as a service (see `deploy/moddedrealms.service`, with `HOST=127.0.0.1`, `TRUST_PROXY=true` and `SITE_URL=https://yourdomain.com` in `.env`) and proxy your domain to it. For nginx:

```nginx
server {
    server_name yourdomain.com www.yourdomain.com;
    location / {
        proxy_pass http://127.0.0.1:3000;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

Then get a certificate with `sudo certbot --nginx -d yourdomain.com -d www.yourdomain.com`.

---

## Get feedback and reports in Discord

1. In Discord, open your server's **Server Settings → Integrations → Webhooks → New Webhook**.
2. Pick the channel (for example a private `#staff-reports` channel), then click **Copy Webhook URL**.
3. Put it in `.env`:
   ```
   DISCORD_WEBHOOK_URL=https://discord.com/api/webhooks/...
   ```
4. Restart the site:
   - Docker: `sudo docker compose up -d`
   - Install script: `sudo systemctl restart moddedrealms`

Optional settings:

- `DISCORD_FEEDBACK_WEBHOOK_URL` and `DISCORD_REPORT_WEBHOOK_URL` send feedback and reports to different channels.
- `DISCORD_REPORT_PING_ROLE_ID` @mentions a staff role on every new report. Turn on Developer Mode in Discord, then right-click the role and choose **Copy Role ID**.

Keep the webhook URL private, since anyone who has it can post in that channel. It lives only in `.env`, which is never committed to git.

### Where submissions are saved

Every submission is stored in the website's database (`data/moddedrealms.db`) and shows up in the **staff dashboard** at `yourdomain.com/admin`. A backup copy is also appended to `data/reports.jsonl` and `data/feedback.jsonl`, even if Discord is down or no webhook is set:

- Docker: `sudo docker compose exec web cat data/reports.jsonl`
- Install script: `/opt/moddedrealms/data/`

Each submission gets a reference code (like `R-7K3F2A`) that the player sees, so staff can match a player's message to their report.

### Spam protection

- Each visitor can send at most 5 submissions every 15 minutes (`SUBMIT_RATE_LIMIT`).
- A hidden "honeypot" field catches simple bots.
- Submissions sent faster than a person could type are saved with a `flagged` note but not posted to Discord.
- User text can never ping `@everyone`, `@here`, users or roles.
- IP addresses are not stored. Only a salted hash is kept to spot repeat spammers.

---

## Accounts, Minecraft linking and the staff dashboard

Signing in is optional. Anyone can still send feedback and reports without an account.

**For players** (`yourdomain.com/signin`):

1. Create an account (username + password, email optional).
2. On the account page, click **Get link code**, join the Minecraft server and type `/link CODE` (or `/weblink CODE`). This proves they own that Minecraft account. Only someone logged in as that player in-game can run it.
3. From then on their reports are marked **verified**, their name is filled in automatically, and their account page shows:
   - **My reports**, with the status and staff replies
   - **Reports about me**, once staff have resolved or closed them. They never see who reported them, and open reports stay hidden so cheaters aren't tipped off mid-investigation
   - **My feedback**, with staff replies

**For staff** (`yourdomain.com/admin`): anyone whose synced in-game rank is listed in `STAFF_RANKS` (owner, admin, moderator, helper and so on by default) gets the staff dashboard. There they see every report and feedback item, filter and search them, set a status, reply to the player and keep internal notes. Reports show whether the reporter is verified and how many other reports exist about the same player.

### Step 1: Install the plugin on your Minecraft server

1. Download `minecraft-plugin/ModdedrealmsLink-1.0.0.jar` and put it in your server's `plugins` folder. It works on Paper (and Paper forks) 1.21.4 and newer. On Minehut, upload it with the file manager.
2. Restart the server once. This creates `plugins/ModdedrealmsLink/config.yml`.
3. Edit that file:
   ```yaml
   website-url: "https://moddedrealms.net"
   api-key: "the PLUGIN_API_KEY from the website's .env"
   ```
4. Run `/mrlink reload`, then `/mrlink test`. You should see **OK: Connected to the Moddedrealms website.**

Ranks are read from **LuckPerms** (the primary group) or **Vault** automatically. Without either, the plugin checks the `ranks` list in its config. They're sent when a player links, every time they join, and every 5 minutes for online players.

The install script creates `PLUGIN_API_KEY` for you and prints it at the end. With Docker, generate one with `openssl rand -hex 24`, put it in `.env` as `PLUGIN_API_KEY=...` and run `sudo docker compose up -d`.

### Step 2: Give yourself staff access

Link your own Minecraft account. If your in-game rank is in `STAFF_RANKS` you're staff automatically. To make a website account an admin straight away (before the plugin is set up), sign up on the website and run this on the VPS:

```bash
# Install script
runuser -u moddedrealms -- node /opt/moddedrealms/server/manage.js admin add YOUR_USERNAME
# Docker
sudo docker compose exec web node server/manage.js admin add YOUR_USERNAME
```

`manage.js` can also reset a password (`manage.js password USERNAME`) and list accounts (`manage.js users`).

### Optional: email

Fill in `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASS` and `SMTP_FROM` in `.env` (and make sure `SITE_URL` is set) with details from any email provider (for example a Gmail address with an [app password](https://myaccount.google.com/apppasswords): host `smtp.gmail.com`, port `587`). Then restart the site. Players can then add an email on their account page. After they confirm it, they get emails when staff update their reports, reply to their feedback, or close a report about them, and they can reset a forgotten password. Without email, players who forget their password can ask staff, who run `manage.js password USERNAME`.

---

## Updating the site

After you change files (or pull new changes):

```bash
cd moddedrealms
git pull
sudo docker compose up -d --build     # Docker
# or
sudo bash deploy/install.sh yourdomain.com   # install script
```

Your `.env` settings and saved submissions are kept.

## Editing content

- **Text**: edit `website/index.html` and `website/support.html`. Each homepage section is marked with a comment like `<!-- ============ BATTLES ============ -->`.
- **Server IP, Discord, YouTube and Modrinth links**: search for `play.moddedrealms.net`, `discord.gg/AA3a3H3ECk`, `@Moddedrealms` and `modrinth.com` in the HTML files. If you change the IP, also update `MC_SERVER_ADDRESS` in `.env` so the live player count keeps working.
- **Colors and fonts**: the variables at the top of `website/css/style.css` (`--green`, `--yellow`, and so on).
- **Images**: add new images to `website/image/` and reference them from the HTML. For fast loading, convert large screenshots to WebP around 1600px wide (the site's versions are in `website/image/web/`).
- **Videos**: the "Latest videos" section updates itself from your YouTube channel. The featured "Trench warfare" video is set in `index.html`.

## Settings reference (`.env`)

| Setting | What it does |
|---|---|
| `DOMAIN` | Your domain, e.g. `moddedrealms.net` (Docker uses it for HTTPS). |
| `SITE_URL` | Full site URL, used for Discord/Twitter link previews and links in emails (email stays off without it). Docker sets it from `DOMAIN`. |
| `DISCORD_WEBHOOK_URL` | Where feedback and reports are posted. |
| `DISCORD_FEEDBACK_WEBHOOK_URL` / `DISCORD_REPORT_WEBHOOK_URL` | Optional separate channels. |
| `DISCORD_REPORT_PING_ROLE_ID` | Optional role to @mention on new reports. |
| `PORT` | Port the Node server listens on (default `3000`). |
| `HOST` | Address to listen on. Use `127.0.0.1` when a proxy runs on the same machine. |
| `TRUST_PROXY` | `true` when running behind Caddy or nginx, so visitor IPs are read correctly. |
| `SUBMIT_RATE_LIMIT` | Max submissions per visitor per 15 minutes (default `5`). |
| `PLUGIN_API_KEY` | Secret shared with the ModdedrealmsLink plugin. Empty turns linking off. |
| `STAFF_RANKS` | In-game ranks that get the staff dashboard, comma separated. |
| `SMTP_HOST`, `SMTP_PORT`, `SMTP_USER`, `SMTP_PASS`, `SMTP_FROM` | Optional email for notifications and password resets. Port 465 uses TLS directly; 587 uses STARTTLS. |
| `MC_SERVER_ADDRESS` | Minecraft server used for the live player count. |
| `MC_MAX_PLAYERS` | Optional override for the max players shown (normally read from the server). |
| `DISCORD_INVITE_CODE` | Invite used for the live member count. |
| `YOUTUBE_CHANNEL_ID` | Channel used for the latest videos. |
| `DATA_DIR` | Where the database and submission backups are saved (default `data/`). Back this folder up. |

## Troubleshooting

- **The site doesn't load or HTTPS fails**: check that DNS points at your VPS (`ping yourdomain.com` should show your VPS IP) and that ports 80 and 443 are open in your provider's firewall. Then check the logs:
  - Docker: `sudo docker compose logs -f`
  - Install script: `journalctl -u moddedrealms -f` and `journalctl -u caddy -f`
- **Forms say "Couldn't reach the server"**: the site is being served without the Node server (for example as plain files). Run it with one of the options above.
- **`/mrlink test` fails**: check `website-url` (must start with `https://`) and that `api-key` matches `PLUGIN_API_KEY` exactly, then `/mrlink reload`. If it says it can't connect, your Minecraft host may block outgoing connections.
- **Players say `/link` does nothing or opens another plugin**: another plugin also uses `/link`. Tell them to use `/weblink CODE`.
- **Discord messages don't arrive**: check the webhook URL in `.env`, restart, and look for `[discord]` lines in the logs. Submissions are still saved in `data/`.

---

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.
