<div align="center">

  <img src="src/main/resources/assets/mediacraft/icon.png" width="128" alt="MediaCraft Logo" />

  # MediaCraft

  **Portable audio players, unlimited playlists, custom multi-track disks, looping jukeboxes, post-shader photo & video cameras, AVI PC export, noise-canceling headphones, and real 3D live security cameras with attachable multi-block monitors for Minecraft 26.3 Fabric.**

  ![Minecraft](https://img.shields.io/badge/Minecraft-26.3-62B47A?style=for-the-badge)
  ![Fabric Loader](https://img.shields.io/badge/Fabric%20Loader-0.20.1-DBD0B4?style=for-the-badge)
  ![Java](https://img.shields.io/badge/Java-25-ED8B00?style=for-the-badge)
  ![Modpack](https://img.shields.io/badge/Modpack-.mrpack-1BD96A?style=for-the-badge)
  ![Iris Shaders](https://img.shields.io/badge/Iris%20Shaders-Compatible-7E57C2?style=for-the-badge)
  ![Simple Voice Chat](https://img.shields.io/badge/Voice%20Chat-Supported-2196F3?style=for-the-badge)
  ![License](https://img.shields.io/badge/License-CC0--1.0-blue?style=for-the-badge)

</div>

---

## Key Highlights

<table>
  <tr>
    <td width="50%">
      <h3>Portable Music Player &amp; Unlimited Playlists</h3>
      Carry vanilla music discs and <b>Custom Audio Disks</b> anywhere with 3D player-synced spatial audio. Toggle <b>Loop ON/OFF</b> seamlessly without restarting playback, and collect tracks into an <b>unlimited Music Player Playlist</b> with automatic track advancing.
    </td>
    <td width="50%">
      <h3>Multi-Track Disks &amp; Looping Jukeboxes</h3>
      Save multiple audio tracks onto a single Custom Audio Disk (up to <code>20:00</code> total duration), rename both the <b>Disk</b> and individual <b>Tracks</b>, and <code>Shift+Right-Click</code> any Jukebox for <b>Loop</b>, track switching, recording, and eject controls.
    </td>
  </tr>
  <tr>
    <td width="50%">
      <h3>Post-Shader Photo Camera &amp; Wall Prints</h3>
      Capture true post-shader rendered frames onto physical <b>Printed Photos</b> using <b>Photo Paper</b> and display them on walls. Devices start empty—install a <b>Video Upgrade Module</b> to unlock photo resolution from <code>144p</code> up to <code>4K</code>.
    </td>
    <td width="50%">
      <h3>Video Camera, Filters &amp; AVI PC Export</h3>
      Record smooth <code>144p@10fps</code> to <code>4K@200fps</code> video clips (plus full-resolution still photos) onto <b>Flash Drives</b> with <code>20:00</code> total multi-clip storage, drag-to-scrub playback, fullscreen mode, Diamond/Netherite visual &amp; audio filters, and direct <b>.avi export to PC</b>.
    </td>
  </tr>
  <tr>
    <td width="50%">
      <h3>Noise-Canceling Headphones</h3>
      Equip <b>Headphones</b> in the helmet slot to mute world ambient noise and outside voice chat for your ears while still letting recorders/microphones capture nearby world audio cleanly, and keeping UI, music players, jukeboxes, and monitors audible.
    </td>
    <td width="50%">
      <h3>Hands-Free Bodycam Smithing Trim</h3>
      Video cameras normally require holding them in your mainhand or offhand (otherwise the lens goes dark while audio keeps recording). Fuse a <b>Bodycam Attachment</b> onto any <b>Helmet or Chestplate</b> at a <b>Smithing Table</b> (no mineral required) to record hands-free.
    </td>
  </tr>
  <tr>
    <td width="50%">
      <h3>Real 3D Live Security Cameras</h3>
      Mount directional <b>Security Cameras</b> on walls, ceilings, or floors with auto-pan, manual tilt/yaw, optical zoom (<code>1x–4x</code>), and live <code>144p</code> Flash Drive CCTV recording (plus optional <code>16kbps</code> audio). Renders real 3D world &amp; entity feeds even with <b>Iris Shaders</b> active.
    </td>
    <td width="50%">
      <h3>Multi-Block Monitors &amp; Wireless Links</h3>
      Connect <b>Monitor</b> blocks into seamless multi-block displays up to <code>8×6</code> while preserving installed Flash Drives and camera links on resize. Link cameras via wired Redstone or tiered <b>Internet Upgrade Modules</b> (up to <code>2000</code> blocks), switch/alternate clips, and benefit from view-culling optimization.
    </td>
  </tr>
</table>

---

## Upgrade Module Tiers

All recording devices and monitors **start without modules installed**—slot in the tier you need (`Shift+Right-Click` for handheld cameras/players or configure inside device menus):

| Tier | Audio Upgrade Module | Video Upgrade Module | Internet Upgrade Module |
|:---|:---|:---|:---|
| **None Installed** | Playback only (cannot record/write audio) | Cannot capture video or photos | Wired Redstone link required |
| **Copper** | `16 kbps` Mono | `144p` (`256×144`) @ `10 fps` | `40` blocks wireless range |
| **Iron** | `32 kbps` Mono | `480p` (`854×480`) @ `20 fps` | `100` blocks wireless range |
| **Gold** | `96 kbps` Stereo | `720p` (`1280×720`) @ `60 fps` | `250` blocks wireless range |
| **Diamond** | `128 kbps` Stereo + Tier 1 Filters | `1440p` (`2560×1440`) @ `120 fps` | `500` blocks wireless range |
| **Netherite** | `256 kbps` Stereo + Tier 2 Filters &amp; Color Sliders | `4K` (`3840×2160`) @ `200 fps` | `2000` blocks wireless range |

---

## Core Mechanics & Quick Reference

| System | Details |
|:---|:---|
| **Storage Caps & Renaming** | Custom Audio Disks and Flash Drives each hold multiple tracks/clips up to **`20:00` combined**. Disks, drives, tracks, and individual clips can all be renamed in-game. |
| **Audio Sources** | Import `.wav`, `.ogg`, or `.mp3` files from your computer, or record live Minecraft world sound, Music Discs, and nearby players over **Simple Voice Chat**. |
| **PC Video Export** | Click **Save to PC (.avi)** on any Flash Drive clip to write a standalone uncompressed `.avi` (with PCM audio when present) to `<minecraft>/mediacraft_exports/`. |
| **Playback & Optimization** | Video & camera screens support free resolution/FPS/audio **optimization downscale caps**, a **drag-to-scrub timeline**, **fullscreen playback**, and view-culled Monitor decoding when out of sight. |
| **Monitor Audio & Clips** | Monitors only play audio when a Flash Drive is installed. Pick any saved clip manually or toggle **Alternate Clips** to cycle through all clips automatically. |
| **Smithing Bodycam** | Smithing Table recipe: **Bodycam Attachment** + **Helmet or Chestplate** (no armor trim mineral ingot needed). |

---

## Advancements Tree

MediaCraft includes **15 custom advancements** under the **MediaCraft** root tab:

- **Audio Branch**: *Portable Jams* → *Mixtape Master* → *Unlimited DJ*, plus *Studio Engineer* and *Total Silence*
- **Photo & Video Branch**: *Say Cheese!* → *Lights, Camera, Action!* → *Hands-Free Ops* and *4K Cinema*
- **Surveillance Branch**: *Always Watching* → *Big Brother* → *Wall-Sized Screen*, plus *Cutting the Cord* → *Global Surveillance*

---

## Installation

### Option 1: Modrinth Modpack (`.mrpack`) — Recommended
Download `mediacraft-1.0.0.mrpack` from the [Releases](https://github.com/Flopper1-1/mediacraft/releases) page and open/import it directly in the **Modrinth App** or **Prism Launcher**. It bundles MediaCraft alongside the compatible versions of Fabric API, Simple Voice Chat, Sodium, and Iris Shaders.

### Option 2: Manual Fabric Installation (`.jar`)
1. Install **Minecraft `26.3`** with **Fabric Loader `>=0.20.1`** and **Java `25`**.
2. Drop **Fabric API** (`0.169.0+26.3` or newer for `26.3`) and `mediacraft-1.0.0.jar` into your `mods/` folder.
3. *(Optional)* Install **Simple Voice Chat** for live player voice capture and **Iris Shaders** + **Sodium** for full shader compatibility.

---

## Building from Source

Requires **JDK 25**.

```bash
git clone https://github.com/Flopper1-1/mediacraft.git
cd mediacraft
./gradlew test build
```

Generated artifacts in `build/libs/`:
- **Mod JAR**: `build/libs/mediacraft-1.0.0.jar`
- **Modrinth Modpack**: `build/libs/mediacraft-1.0.0.mrpack`

---

## License

Released into the public domain under [CC0 1.0 Universal](LICENSE).
