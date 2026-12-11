# wrench's shitty stuff for liquidbounce

A [LiquidBounce](https://github.com/CCBlueX/LiquidBounce) add-on with modules that have no business
being in the built-in categories. Everything it adds shows up under its own ClickGUI category,
**wrench's bullshit stuff**.

- Add-on id: `wrenchs-shitty-stuff`
- Minecraft: 26.3
- LiquidBounce: 0.43.0+26.3
- Java: 25

## Installation

1. Build the add-on, or take `WSSFL-1.0.0+26.3.jar` from a release.
2. Put the jar in your `mods/` folder, next to the LiquidBounce jar. The jar is about 2 MB because it
   carries JNA for the Spotify features; you do not install anything else.
3. Start the game. `.addon list` shows it, and the ClickGUI gets a **wrench's bullshit stuff** panel.

## Modules

### PacketBurst

Presses a key, the server gets a burst of packets.

Enable the module, set **Trigger** to the key you want, then press that key in game. Every press sends
**Amount** packets with **Delay** milliseconds between them. The burst runs in its own sequence, so it
does not freeze the game, and it stops early when you disable the module. A key press does nothing while
a screen is open (chat, inventory, ClickGUI).

| Setting | Default | Range | Meaning |
|---|---|---|---|
| `Trigger` | `G` | any key | Key that fires the burst. |
| `Payload` | `RandomMovement` | see below | Packet to send. |
| `Amount` | 25 | 1–200 | Packets per press. |
| `Delay` | 25 ms | 0–1000 | Gap between packets. `0` sends the whole burst at once. |
| `Radius` | 1 block | 0–8 | Largest random offset for movement packets. |

`Payload` options:

| Option | Packet |
|---|---|
| `RandomMovement` | A random mix of `Pos`, `Rot`, `PosRot` and `StatusOnly` with random offsets, angles and ground flag. |
| `Position` | `ServerboundMovePlayerPacket.Pos` with a random offset from your position. |
| `Rotation` | `ServerboundMovePlayerPacket.Rot` with random yaw and pitch. |
| `PositionLook` | `ServerboundMovePlayerPacket.PosRot`, position and rotation together. |
| `Ground` | `ServerboundMovePlayerPacket.StatusOnly` with a random ground flag. |
| `Swing` | `ServerboundPunchPacket`, a swing of the arm. |
| `HotbarSlot` | `ServerboundSetCarriedItemPacket` for a random hotbar slot, 0 to 8. |
| `PlayerInput` | `ServerboundPlayerInputPacket` with random movement key flags. |
| `SprintToggle` | `ServerboundPlayerCommandPacket` that starts or stops sprinting. |

The list holds packets the client can build on its own. You cannot type the name of an arbitrary
packet, because the client does not know the field values of packets it does not send itself.

Servers differ in what they tolerate. A big burst of movement or swing packets can get you kicked or
flagged, so test it on a server where that does not matter.

### Spotify Lyrics

Shows the current Spotify lyric line on the HUD, Windows only.

1. Enable the module and play a song in the Spotify desktop app.
2. Add **SpotifyLyrics** to the HUD in the HUD Editor and drag it where you want it.
3. The line follows the song, pauses with it, and jumps when you seek.

It reads the Windows media session, so there is no Spotify account, login or token. Lyrics come from
[LRCLIB](https://lrclib.net), the only host it talks to. Titles, artists and album names are sent there;
nothing else leaves the PC.

How it draws:

- The first and the last line of a song are shown alone, so the box is one line high.
- Between them the previous line stays dimmed above, the current line is bright in the middle, and the
  next line is dimmed below.
- A line wider than **Max width** wraps over up to three rows, and every row counts as a line of the
  box. A single word wider than Max width is split by character.
- The box is always at least as wide as its widest row, so no row is cut at the edge. It grows at once
  and eases when it shrinks, and the text is clipped while the box grows, so nothing draws outside it.
- LRCLIB marks instrumental breaks with musical notes. The client font has no glyph for them, so they
  are drawn as `~` instead of a question mark.

| Setting | Default | Meaning |
|---|---|---|
| `Lines` | 1 | `1` for a single line, `3` for the previous line dimmed above and the next line dimmed below. |
| `TextColor` | white | Colour of the lyric text. |
| `AccentColor` | light blue | Karaoke highlight colour. |
| `BackgroundColor` | black, alpha 120 | Rounded background behind the text. |
| `CornerRadius` | 4 px | Rounding of the background. |
| `TextScale` | 1 | Text size relative to Minecraft text: 1 is the height of chat text, 0.5 half, 2 double. |
| `Padding` | 4 px | Space between text and the background edge. |
| `MaxWidth` | 220 px | Longer lyric lines wrap over several rows at this width, up to three rows. |
| `Karaoke` | on | Fills the line up to the current playback position. |
| `ShowWhenPaused` | on | Keep showing the line, dimmed, while Spotify is paused. |
| `ShowStatus` | on | Show a short status line when nothing plays. |

On other systems the module stays off with a one-line status. The worker runs only while the module is
enabled, and the HUD element reads one immutable snapshot, so the render thread never waits on the
network or on Spotify.

The media reader, the LRCLIB client, the LRC parser, the shared worker and the HUD element sit in
separate files under `spotify/` and `hud/`.

Use `.spotify lrclib link` to see the LRCLIB record the shown lyrics came from.

### Now Playing

Shows the Spotify song that is playing as a vertical card on the HUD, Windows only.

1. Enable the module and play a song in the Spotify desktop app.
2. Add **NowPlaying** to the HUD in the HUD Editor and drag it where you want it.
3. The card follows the song: cover, title, artist, live time and a progress bar with a dot.

It reads the same Windows media session as Spotify Lyrics, so again there is no Spotify account, login
or token. The cover comes from the session thumbnail. Only when Windows has no thumbnail for a song,
the card asks the public [iTunes Search API](https://performance-partners.apple.com/search-api) for that
cover and downloads the image once. Titles and artists are sent there; nothing else leaves the PC.

How it draws:

- A rounded card: the album cover on top, then the title, the artist, the time and the progress bar.
- The time reads `2:11 / 3:48` while the duration is known, and only `2:11` when it is not.
- The scrubber dot sits at the played part of the bar and moves with the song. A seek moves it at once.
- Titles and artists too wide for the card end with `…` instead of running into the edge.
- While there is no cover, a plain square of the same size is drawn, so the card never changes shape.
- While paused the card stays if **ShowWhenPaused** is on. With nothing playing it shows a short status
  line if **ShowStatus** is on.

| Setting | Default | Meaning |
|---|---|---|
| `CardWidth` | 120 px | Width of the card, 60 to 400. The cover is as wide as the card inside its padding. |
| `TextColor` | white | Colour of the title and the played time. |
| `SecondaryColor` | light gray | Colour of the artist, the total time and the empty part of the bar. |
| `AccentColor` | white | Colour of the played part of the bar and the scrubber dot. |
| `BackgroundColor` | black, alpha 140 | Rounded background behind the card. |
| `CornerRadius` | 6 px | Rounding of the card. |
| `Padding` | 5 px | Space between the card edge and its content. |
| `TextScale` | 1 | Text size relative to Minecraft text: 1 is the height of chat text, 0.5 half, 2 double. |
| `ShowAlbumArt` | on | Draw the album cover, or the placeholder square. |
| `ShowProgress` | on | Draw the progress bar and the scrubber dot. |
| `ShowWhenPaused` | on | Keep the card visible while Spotify is paused. |
| `ShowStatus` | on | Show a short status when nothing plays. |

Both Spotify elements read one shared worker. It is reference counted, so it runs while either module is
enabled: the lyrics HUD asks it for lyrics only, the card asks it for covers only. Turning both modules
off stops the worker and its threads. Covers are decoded once per song into a texture and kept in a small
cache; a dropped cover closes its texture.

## Commands

### `.spotify`

Shows the LRCLIB record that the lyrics on the HUD come from. Windows only, because it reads what the
Spotify Lyrics module loaded.

| Command | What it does |
|---|---|
| `.spotify` | Shows the usage line. |
| `.spotify lrclib` | Shows the usage line of its subcommand. |
| `.spotify lrclib link` | Prints the song name and the link of the record the lyrics came from. |

The link opens the record's page on [lrclib.net](https://lrclib.net), which shows the plain lyrics and
the synced lyrics. Click it in chat, or copy it from the chat, to open it in your browser. It reads what
the Spotify Lyrics module already loaded, so it needs that module on and a song playing. With nothing
loaded it says so instead.

## Building

```sh
./gradlew build
```

The jar lands in `build/libs/WSSFL-1.0.0+26.3.jar`. The version is `<mod_version>+<minecraft>`:

- `mod_version` is in `gradle.properties`.
- The Minecraft version and the LiquidBounce version are in `gradle/libs.versions.toml`.

To build against a local LiquidBounce checkout, run `./gradlew publishToMavenLocal` in that checkout
first; `mavenLocal()` is already in this repository's list.

## Project layout

| Path | What it holds |
|---|---|
| `src/main/kotlin/wrench/wssfl/WrenchAddon.kt` | Entry point. Registers the category and the modules. |
| `src/main/kotlin/wrench/wssfl/WrenchCategories.kt` | The `ModuleCategory` for this add-on. |
| `src/main/kotlin/wrench/wssfl/modules/` | The modules. |
| `src/main/kotlin/wrench/wssfl/commands/` | The commands. |
| `src/main/kotlin/wrench/wssfl/spotify/` | Spotify: WinRT media reader and cover reader, LRCLIB client, cover lookup, LRC parser and the shared worker. |
| `src/main/kotlin/wrench/wssfl/hud/` | The Spotify HUD elements: the lyrics line and the Now Playing card. |
| `src/main/resources/fabric.mod.json` | Id, name, version, entry point and dependencies. |
| `src/main/resources/resources/wrenchs-shitty-stuff/` | Files the client reads from the jar: the icon and `lang/en_us.json`. |
| `src/main/resources/wrenchs-shitty-stuff.accesswidener` | Access widener. Empty for now. |

Translation keys are `liquidbounce.module.<module>.value.<setting>.description`, with the module name
and setting name in lower case. The folder under `resources/` must match the add-on id.

## Publishing

A GitHub release pushes the jar to the LiquidBounce Marketplace. Create the add-on and an API token at
[liquidbounce.net/account/resources](https://liquidbounce.net/account/resources), then set both on the
repository under Settings, Secrets and variables, Actions:

| Kind     | Name                  | Value                            |
|----------|-----------------------|----------------------------------|
| Variable | `MARKETPLACE_ITEM_ID` | the ID shown next to your add-on |
| Secret   | `API_TOKEN`           | the token, it is only shown once |

Tag the release with the exact jar version, for example `v1.0.0+26.3`. A release fails when the tag and
the jar version differ.

## License

This project is subject to the [GNU General Public License v3.0](https://www.gnu.org/licenses/gpl-3.0.en.html).
This does only apply for source code located directly in this clean repository. During the development
and compilation process, additional source code may be used to which we have obtained no rights. Such
code is not covered by the GPL license.

*Actions that you are allowed to do:*

- Use
- Share
- Modify

*If you do decide to use ANY code from the source:*

- **You must disclose the source code of your modified work and the source code you took from this
  project. This means you are not allowed to use code from this project (even partially) in a
  closed-source (or even obfuscated) application.**
- **Your modified application must also be licensed under the GPL**
