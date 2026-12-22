# JSlimServer Setup Guide

This guide covers trying JSlimServer locally and deploying it on a **Raspberry Pi** as a permanent `systemd` service, including all plugins (Radio Browser, Last.fm, Server Monitor, and **Spotify Connect** via Soloist + PipeWire).

---

## 1. Prerequisites

- **Java 25** (e.g. Eclipse Temurin 25)
- **ffmpeg** for transcoding and internet radio — not bundled in this repository.
  - On Linux / Raspberry Pi: `sudo apt install ffmpeg`
  - On Windows / macOS: see [bin/README.md](bin/README.md). JSlimServer searches for `ffmpeg` in this order:
    1. Server setting `ffmpegPath`
    2. `bin/<OS>_<arch>/` relative to the working directory
    3. System `PATH`
- **Operating System on Raspberry Pi:**
  - For JSlimServer itself (library, radio, Last.fm, server monitor): any 64-bit Raspberry Pi OS / Debian with Java 25 and `ffmpeg`.
  - **For the Spotify Connect plugin (Soloist): Raspberry Pi OS / Debian 13 (Trixie, 64-bit `aarch64`) is required.** Spotify Soloist needs `glibc >= 2.38` — Debian 12 (Bookworm) only ships `glibc 2.36` and will fail to launch `soloist`, whereas Debian 13 (Trixie) ships `glibc 2.41`.

### Network Ports

| Port | Protocol | Purpose |
|---|---|---|
| `8080` (configurable via `--server.port=9000`) | TCP | WebUI, JSON-RPC (`/jsonrpc.js`), Cometd (`/cometd`), audio streaming (`/stream`) |
| `3483` | TCP + UDP | SlimProto player connections and UDP discovery (same as LMS — only one server can use it per host) |
| `9090` | TCP | LMS-compatible text CLI (configurable in server settings) |

---

## 2. Building the JAR

You can build on your desktop PC (faster) or directly on the Raspberry Pi. The Maven Wrapper builds both the Java backend and the Angular WebUI into a single executable JAR (the first run downloads Node.js automatically):

```bash
# Linux / macOS
./mvnw package

# Windows (PowerShell / cmd)
.\mvnw.cmd package
```

Output: `target/java-slim-server-0.0.1-SNAPSHOT.jar`

- Run tests only (without rebuilding the WebUI): `./mvnw test`
- Repackage using an already built `webui/dist`: `./mvnw package -Dskip.installnodenpm -Dskip.npm`

---

## 3. Quick Local Trial (Desktop / Laptop)

```bash
java -jar target/java-slim-server-0.0.1-SNAPSHOT.jar \
  --server.port=9000 \
  --jslimserver.data-dir=./jslim-data
```

Open **http://localhost:9000** (or **http://localhost:8080** if `--server.port` is omitted), go to **Settings → Library**, add your music folder, and trigger a scan.

By default JSlimServer stores its data in:
- **Windows:** `C:\ProgramData\JSlimServer`
- **Linux / macOS:** `/var/lib/jslimserver`

| Subdirectory | Contents |
|---|---|
| `prefs/` | Settings in YAML (`server.yaml`, `library.yaml`, `players/*.yaml`, `plugins/*.yaml`), favorites, plugin state |
| `db/` | H2 database (`jslimserver.mv.db`): the library; back it up, a new scan does not bring back when tracks were added |
| `logs/` | `server.log` |

---

## 4. Full Raspberry Pi Setup (Raspberry Pi OS / Debian 13 Trixie)

Tested on **Raspberry Pi 5** with **Raspberry Pi OS Lite (64-bit, Debian 13 Trixie)**.

### 4.1 Verify OS & glibc Version

```bash
cat /etc/os-release
ldd --version | head -n1
```

Make sure you are on **Debian 13 (trixie)** (`aarch64`, `glibc >= 2.38`, e.g. `2.41`) if you want to use Spotify Connect.

### 4.2 Install Java 25 and ffmpeg

Debian's default repositories may not yet include Java 25, so install **Eclipse Temurin 25** from Adoptium together with `ffmpeg` and `curl`:

```bash
sudo apt update
sudo apt install -y wget apt-transport-https gpg curl ffmpeg

# Add Adoptium (Eclipse Temurin) apt repository
wget -qO - https://packages.adoptium.net/artifactory/api/gpg/key/public \
  | gpg --dearmor | sudo tee /etc/apt/trusted.gpg.d/adoptium.gpg > /dev/null
echo "deb https://packages.adoptium.net/artifactory/deb $(awk -F= '/^VERSION_CODENAME/{print $2}' /etc/os-release) main" \
  | sudo tee /etc/apt/sources.list.d/adoptium.list

sudo apt update
sudo apt install -y temurin-25-jre
java -version
```

### 4.3 Create Service User and Directories

```bash
sudo useradd --system --home-dir /var/lib/jslimserver --shell /usr/sbin/nologin --groups audio jslimserver
sudo mkdir -p /opt/jslimserver /var/lib/jslimserver
sudo chown -R jslimserver:jslimserver /var/lib/jslimserver
```

Note the numeric UID of `jslimserver` (you need it for PipeWire / Spotify Connect):

```bash
id -u jslimserver
# Example: 995
```

### 4.4 Deploy the JAR

Copy the JAR built in Section 2 to the Pi (for example from your PC via `scp`):

```bash
scp target/java-slim-server-0.0.1-SNAPSHOT.jar pi@<pi-ip>:/tmp/jslimserver.jar
```

On the Pi:

```bash
sudo mv /tmp/jslimserver.jar /opt/jslimserver/jslimserver.jar
```

### 4.5 Create the `systemd` Service

Create `/etc/systemd/system/jslimserver.service` (replace `995` with the UID from `id -u jslimserver`):

```ini
[Unit]
Description=JSlimServer Music Server
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
User=jslimserver
Group=jslimserver
WorkingDirectory=/opt/jslimserver
# Enables the "Restart server" button in Settings -> Plugins
Environment=JSLIMSERVER_CANRESTART=true
# Required for PipeWire / Spotify Connect (replace 995 with `id -u jslimserver`)
Environment=XDG_RUNTIME_DIR=/run/user/995
ExecStart=/usr/bin/java -jar /opt/jslimserver/jslimserver.jar --server.port=9000
Restart=on-failure
RestartSec=3

[Install]
WantedBy=multi-user.target
```

Enable and start JSlimServer:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now jslimserver
sudo journalctl -u jslimserver -f
```

Open **http://\<pi-ip\>:9000** in your browser:
1. Go to **Settings → Library**, add the path(s) to your music directory (make sure user `jslimserver` has read access), and start a scan.
2. Turn on your Squeezebox / Squeezelite / WiiM players — they discover the server automatically on port `3483`.

> **Note:** JSlimServer has no built-in login or access control. Keep it inside your home network.

---

## 5. Plugins

All plugins are configured in the WebUI under **Settings → Plugins**. Toggling a plugin requires a server restart (click **Restart server** directly in the WebUI when `JSLIMSERVER_CANRESTART=true` is configured in `systemd`).

### Radio Browser *(enabled by default)*
Browse and play internet radio stations via [radio-browser.info](https://www.radio-browser.info). Works immediately with no extra setup.

### Server Monitor *(enabled by default)*
Adds **System → Utilization** (*System → Auslastung*) with live CPU, Raspberry Pi CPU temperature, RAM/Heap, disk I/O, network I/O charts, and a live table of JSlimServer and its child/audio processes (`ffmpeg`, `soloist`, `pw-record`, `pipewire`).
- On Linux / Raspberry Pi, all metrics are read directly from `/proc` and `/sys` in pure Java — no extra packages or permissions needed.
- On Windows / macOS, a portable JVM fallback is used.
- Sampling interval (1–10 s, default 2 s) and history window (5–240 min, default 60 min) can be changed in **Settings → Plugins → Server Monitor**.

### Last.fm Audioscrobbler *(enabled by default)*
Scrobbles played tracks to Last.fm (or compatible services such as Libre.fm / ListenBrainz).
1. Open **Settings → Plugins → Last.fm Audioscrobbler**.
2. Click **Add account** and enter your credentials (the password is verified and stored only as a hash).
3. Optionally choose the account per player.

---

### Spotify Connect on Raspberry Pi *(optional, disabled by default)*

The Spotify Connect plugin uses **Spotify Soloist** (Spotify's official headless Connect binary) routed through **PipeWire** virtual null-sinks (`pactl` + `pw-record`) — zero C/JNI code, supporting up to **24-bit / 44.1 kHz Lossless**.

#### Additional Requirements
- **Raspberry Pi OS / Debian 13 (Trixie, 64-bit `aarch64`)** — required for `glibc >= 2.38`
- **Spotify Premium** account
- Personal **Spotify Soloist API key** from the [Spotify Developer Portal](https://developer.spotify.com/documentation/soloist)

#### Step 1 — Install PipeWire and enable headless user services

PipeWire must run for the exact user running JSlimServer (`jslimserver`, UID `995` in this example — replace `995` with `id -u jslimserver`):

```bash
# Install PipeWire, PulseAudio bridge, WirePlumber, pactl, and pw-record
sudo apt update
sudo apt install -y pipewire pipewire-pulse wireplumber pipewire-bin pulseaudio-utils

# Enable linger so user@<UID>.service starts automatically on boot (headless, no login needed)
sudo loginctl enable-linger jslimserver
sleep 2

# Verify all three services are active under user@<UID>.service
sudo -u jslimserver XDG_RUNTIME_DIR=/run/user/995 \
  systemctl --user status pipewire pipewire-pulse wireplumber --no-pager
```

Confirm `/etc/systemd/system/jslimserver.service` has `Environment=XDG_RUNTIME_DIR=/run/user/<UID>` (Section 4.5).

#### Step 2 — Install Soloist and the Auto-Update Script

Spotify Soloist binaries expire **90 days** after build. Placing `scripts/update-soloist.sh` in the same folder as the `soloist` binary allows JSlimServer to renew it automatically before expiry (or on demand via the WebUI):

```bash
sudo mkdir -p /opt/jslimserver/soloist
sudo cp scripts/update-soloist.sh /opt/jslimserver/soloist/update-soloist.sh
sudo chmod 755 /opt/jslimserver/soloist/update-soloist.sh
sudo chown -R jslimserver:jslimserver /opt/jslimserver/soloist

# Download and verify the current Soloist binary for aarch64
sudo -u jslimserver /opt/jslimserver/soloist/update-soloist.sh
```

Verify the binary runs on your system (if you see a `GLIBC_2.38 not found` error here, the OS is still Debian 12 Bookworm and needs an upgrade to Debian 13 Trixie):

```bash
/opt/jslimserver/soloist/soloist --version
```

#### Step 3 — Enable and Configure in the WebUI

1. Open **Settings → Plugins**, enable **Spotify Connect**, and restart JSlimServer.
2. Open **Settings → Plugins → Spotify Connect**:
   - **Soloist Binary:** `/opt/jslimserver/soloist/soloist`
   - **API Key:** click **Set** and paste your personal Spotify Soloist API key (stored securely, never exposed over JSON-RPC or in `ps`)
   - **Audio Format:** `24-bit / 44.1 kHz` (default, lossless) or `16-bit / 44.1 kHz` for players with smaller buffers or 16-bit-only DACs
3. Under **For the Player**, enable Spotify Connect for each player you want to show up in the Spotify app (the Connect device name defaults to the player's name).
4. Open Spotify on your phone or desktop, select your Squeezebox player from the **Connect** list, and hit Play.

> **Note on volume:** The Spotify app and the player share one volume, the player's: changing it in the app sets the player, and changing it on the player updates the app. When Spotify starts or resumes on a player, the player's current volume wins, so a high volume left in the app cannot suddenly get loud. Use the **Check status**, **Restart sessions**, and **Update Soloist** buttons on the Spotify Connect settings page to inspect or renew sessions anytime.
