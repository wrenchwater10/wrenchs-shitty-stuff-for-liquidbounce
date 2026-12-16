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

### Chat

Replaces the vanilla chat with the add-on's own chat, a rounded box in the top left corner.

1. Enable the module. The vanilla chat box disappears and the chat history moves to the top left.
2. Press the chat key (`T`), the slash key, or click a chat link. The same box opens, with one input
   line at its bottom.
3. Type and press `Enter`. A line that starts with `/` goes to the server, a line that starts with the
   LiquidBounce prefix runs as a client command.
4. A line that starts with `#` runs as a Baritone command, the same as in the vanilla chat. Baritone
   is not needed to build or load the add-on: if it is not installed, the `#` line goes to the server
   as chat.

While you type, a list of suggestions opens under the box: server commands for a line that starts with
`/`, LiquidBounce commands for the client prefix. A long list shows one window of rows with a grey bar
on its right edge; the mouse wheel reads the rest of it in the same smooth, eased move as the chat. The
bar can be held and dragged, and the rows stay inside the box while they move. `Tab` fills in the first suggestion, `Up` and
`Down` step through the lines you sent before, `Escape` closes the chat.

The history is read from the client's own chat component, so server chat, `/` command output and client
command output all show in the box. The add-on does not change the chat visibility setting: a mixin only
stops the vanilla box from drawing while the module is on, so the chat log keeps everything.

While you sleep, the chat has the vanilla `Leave Bed` button at the bottom center. Clicking it sends
the same wake up as the vanilla bed screen, and the screen closes when the server wakes you. If the
server refuses to wake you, the screen and the button stay.

The closed box and the open box are one single box: same place, same colour, same text position.
Opening eases one input row out of the bottom edge, and closing eases it back in. A new line adds its
row at once and slides down into place while it fades in, so nothing jumps; the input line fades while
the edge closes over it, and the history is anchored at the top and never moves. The fade moves every
frame instead of once per tick. Chat text is drawn with the add-on's own Inter Medium, the face the
lyrics already use, so both look alike.

The box goes away by itself when the chat is empty, and when no message arrived for 30 seconds. It
fades out where it is instead of shrinking, so no text is ever cut at an edge, and a new message fades
it back in. Every colour of a line fades with the box, so coloured server text does not stay bright
over the game. While the box is open, the mouse wheel reads back through the chat with a smooth, eased
move, and a grey rounded bar on the right edge shows how far back you are. That bar can be held and
dragged too: the history follows the mouse.

Right click a chat line and a small menu opens next to the mouse, with the same ease as the box. A
right click anywhere on a row counts. A rounded white box marks the line the menu points at. It has **Copy message** for that line, and
**Spectate <player>**, **Whisper <player>** and **Friend <player>** when the line is from a player.
Spectate watches that player the same way `.spec <player>` does and closes the chat, so the view is
seen at once; when the player is not in your render distance, the chat says so instead. Whisper puts
`/msg <player> ` in the input line, ready for you to type the rest. Friend runs the client's own
`.friend add <player>`, so the player goes into the same friend list that command fills.

The box turns small when you stop chatting: 20 seconds after you last opened or shut the chat, it
eases down to **CompactLines** rows. `CompactLines` can only make the box shorter, so `MaxLines` is
always the most rows it shows. While the HUD editor is open the box shows the full count and stays
on screen, so a change to `MaxLines` is seen at once. The change is smooth, not a jump, and it
slides back to the full count when you open the chat. New messages keep the small box, so it does not
jump back to the full count while you play; opening the chat again brings the full count back.
`CompactLines` is a Chat module setting in the ClickGUI, 5 by default, 1 to 30.

In the input line, a click puts the caret, a drag or `Shift` with the arrows selects text, and a
double click selects a word. The selected text is drawn with a light blue block.

Links in the history keep working: clicking one does what the vanilla chat does, so a URL opens with
the usual confirm screen and a copy link puts its text on the clipboard. A button a server puts in
the chat, such as a reward or a friend request, works the same way: the click goes to the game's own
chat click handler, which opens the server dialog the button offers.

| Setting | Default | Meaning |
|---|---|---|
| `BoxWidth` | 320 px | Smallest width of the box. It grows to the width the client wraps chat lines at, so no line is cut. |
| `MaxLines` | 18 | Newest chat rows in the box, 1 to 30. The most rows it ever shows. |
| `TextColor` | white | Colour of the chat text. |
| `Background` | black, alpha 255 | Rounded background behind the history. Fully opaque by default, so the world does not show through it. |
| `CornerRadius` | 5 px | Rounding of the background. |
| `Padding` | 4 px | Space between the text and the box edge. |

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
- LRCLIB marks instrumental breaks with musical notes. The client theme font has no glyph for them,
  so the add-on carries its own Inter Medium, which has them, and draws the lyrics with it. The client
  font is never changed. If the bundled font cannot load, the notes are drawn as `~`.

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

### `.copy`

Puts the chat the Chat box shows on your clipboard, one line of the box per line of text, so you
can paste it somewhere else.

| Command | What it does |
|---|---|
| `.copy` | Shows the usage line. |
| `.copy chat` | Copies the chat lines that are in the box to the clipboard. |

It copies the same lines the box draws, up to **MaxLines**, without the colours. While the chat is
scrolled back, it copies the lines you are looking at.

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

### `.spec`

Watches a player from the outside. The view goes to third person and the camera sits 4 blocks behind
the watched player's eyes, looking at them. Move the mouse to look around that player. Your own head
stays still, so other players never see it turn.

| Command | What it does |
|---|---|
| `.spec` | Shows the usage line. |
| `.spec <player>` | Watches that player. The list after `.spec ` holds the players near you, nearest first. |
| `.spec stop` | Stops watching and puts your view back. |
| `.spec settings` | Shows the settings of `.spec`. |
| `.spec settings stopnear` | Turns StopNear on or off. |

Only players in your render distance can be watched. The watch stops by itself when the player leaves
the world, or when StopNear is on and another player comes within 5 blocks of **you**.

Press W, A, S or D while you watch and the watch stops, and the client's **FreeCam** module turns on
where the spectate camera was, so the view stays on the player you watched.

The settings are saved in the add-on config, so they survive a restart.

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
| `src/main/kotlin/wrench/wssfl/chat/` | Chat: the history reader, the box, the menu and the chat screen. |
| `src/main/java/wrench/wssfl/mixin/` | Mixins. `MixinChatComponent` hides the vanilla chat box while Chat is on. |
| `src/main/resources/wrenchs-shitty-stuff.mixins.json` | The mixin config, listed in `fabric.mod.json`. |
| `src/main/kotlin/wrench/wssfl/commands/` | The commands. |
| `src/main/kotlin/wrench/wssfl/spotify/` | Spotify: WinRT media reader and cover reader, LRCLIB client, cover lookup, LRC parser and the shared worker. |
| `src/main/kotlin/wrench/wssfl/hud/` | The Spotify HUD elements: the lyrics line and the Now Playing card. |
| `src/main/resources/fabric.mod.json` | Id, name, version, entry point and dependencies. |
| `src/main/resources/resources/wrenchs-shitty-stuff/` | Files the client reads from the jar: the icon and `lang/en_us.json`. |
| `src/main/resources/wrenchs-shitty-stuff.accesswidener` | Access widener. Empty for now. |

Translation keys are `liquidbounce.module.<module>.description` for a module and
`liquidbounce.module.<module>.<setting>.description` for a setting. Module, setting and command names
are written in lower camel case, so `NowPlaying` becomes `nowPlaying`. The folder under `resources/`
must match the add-on id.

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
