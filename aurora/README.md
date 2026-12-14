# Aurora — a Christmas cinematic engine

A small Minecraft Java plugin that plays ordered **tick cues** (snow, sound,
title, dialogue) to specific viewers, telling the story of a lost star. Built
for Ciciu-Dev's Mineheart portfolio as original, independent work.

## What it does

A *scene* is a list of cues, each with a tick offset and a kind:

| Kind       | Payload                              | Effect                                             |
|------------|--------------------------------------|----------------------------------------------------|
| `TITLE`    | `The star fell...`                   | Action-bar title shown to the viewer                |
| `DIALOGUE` | `I can't remember how to get home.`  | Chat message prefixed with `Star:`                 |
| `SNOW`     | `<x> <y> <z> <count>`                | `SNOWFLAKE` particles at the coordinates (count 1–128) |
| `SOUND`    | `block.note_block.harp`              | Sound played for the viewer (dotted name)          |

The bundled **lost-star** scene (50 ticks, ~2.5 s) opens with the title
*"A star has fallen..."*, has the star explain it can't find its way home,
drops snow and a harp note, then ends with *"The star is home."*

## Build

Requires Java 17 and Maven. From the repository root:

```bash
mvn -pl aurora -am package
```

The plugin jar lands at `aurora/target/aurora-1.0.0-SNAPSHOT.jar` and contains
`plugin.yml` at its root.

## Install

1. Copy `aurora-1.0.0-SNAPSHOT.jar` into your server's `plugins/` folder.
2. Restart the server. The plugin creates `plugins/aurora/config.yml` with the
   default `lost-star` scene.

## Commands

| Command            | Permission        | Description                                  |
|--------------------|-------------------|----------------------------------------------|
| `/aurora play`     | `aurora.command`  | Play the default scene (`lost-star`) for you  |
| `/aurora play <s>` | `aurora.command`  | Play a named scene for you                   |
| `/aurora play` (console) | `aurora.command` | Play the scene for every online player |
| `/aurora stop`     | `aurora.command`  | Stop your own scene (console: every in-flight scene) |
| `/aurora list`     | `aurora.command`  | List configured scenes                       |

`/aurora play` supports tab completion of scene names.

### Permissions

| Permission       | Default | Meaning                                  |
|------------------|---------|------------------------------------------|
| `aurora.command` | `op`    | Required to use `/aurora` at all         |

## First playable example

1. Start a server with the plugin installed.
2. As an operator: `/aurora play`.
3. Watch the action-bar title, listen for the harp, see snow at `0 120 0`,
   and read the star's dialogue in chat.
4. `/aurora stop` at any time to cut it short.

## Config

`plugins/aurora/config.yml` — each scene is a list of cues. Cues may be in any
order; the engine sorts them by tick. Invalid cues (negative tick, blank
payload, unknown kind, more than 512 cues) are rejected at load time and the
scene is skipped with a warning.

```yaml
scenes:
  lost-star:
    - tick: 0
      kind: TITLE
      payload: "A star has fallen..."
    - tick: 5
      kind: DIALOGUE
      payload: "I can't remember how to get back to the sky."
    - tick: 10
      kind: SNOW
      payload: "0 120 0 24"
    ...
```

`SNOW` payloads are `x y z count` (count must be 1–128, out-of-range cues are
skipped with a warning). `SOUND` payloads are dotted Bukkit sound names
(`block.note_block.harp` → `Sound.BLOCK_NOTE_BLOCK_HARP`).

## Design tradeoffs

- **One shared scheduler task, not one per viewer.** All viewers of a scene
  share a single `runTaskTimer` (1 tick period). `advance()` walks the session
  map once per tick, so the cost is O(viewers × cues) per tick — bounded by the
  512-cue cap. This avoids timer-leak risk from many short scenes.
- **Immutable timelines.** `Cue`/`Timeline` are plain-data final classes with
  no Bukkit types. Parsing and validation happen once at config load; playback
  only reads. This keeps the rules testable without a server.
- **Bukkit at the edges.** The engine depends on a `TickScheduler` and a
  `CueRunner` interface, and sees viewers only through the minimal
  `PlayerView` interface (id, name). The full gameplay logic (ordering,
  boundaries, stop, quit cleanup) is unit-testable with fakes, and the tests
  never load the Bukkit `Player` type — which matters, because loading it
  drags in heavy enums (e.g. `Material`) that coverage tooling struggles to
  instrument.
- **Tick-based, not time-based.** Cues use integer tick offsets rather than
  milliseconds, matching the server's tick cadence and avoiding drift.
- **Fire-on-reach, not fire-on-match.** A cue fires when the counter reaches
  its tick (`<=`), so a cue can never be silently skipped if the counter
  jumps; and a session ends exactly when the counter reaches its last cue.
- **`play` always starts from the beginning.** Running `/aurora play` while a
  scene is in flight restarts it (the old session is ended first, which clears
  the title). `/aurora stop` only stops the caller's own scene for players;
  from the console it stops every in-flight scene, mirroring how console
  `play` starts for every online player.

## Limitations (honest)

- **No actual server testing performed.** The unit tests exercise the engine
  logic with faked players/scheduler, but the real Bukkit calls (`spawnParticle`,
  `sendTitle`, `playSound`) have not been run against a live server.
- **One shared tick task per scene run.** If a server tick is lost (lag spike),
  cues whose ticks were skipped still fire on the next tick (`<=` semantics) —
  they are never dropped, but their spacing may compress.
- **No per-cue volume or pitch.** Sounds always play at the engine default
  volume (0.7, music category); the config payload does not extend it.
- **No resource-pack sounds.** Sound names must be valid vanilla `Sound`
  enum values. Custom resource-pack sounds are not supported.
- **No persistence of playback state.** Scenes are in-memory; restarting the
  server stops any in-flight scene (by design, to avoid stale state).
- **Snow uses one particle type** (`SNOWFLAKE`). No other particle effects.
- **No Folia support** (single-thread scheduler model).
- **Coordinates are world-relative.** Snow particles appear at the given
  coordinates regardless of the viewer's position; the scene author chooses.

## Two-player manual test plan

1. **Two operators join** the server with the plugin enabled.
2. Player A runs `/aurora play` (default `lost-star`). Player B does nothing.
3. A sees title/dialogue/snow/sound. B sees nothing. (Independent viewers.)
4. B runs `/aurora play` — B now sees the scene. Both continue in parallel.
5. A runs `/aurora stop` — A's scene ends; B's is unaffected until B stops or
   finishes.
6. A runs `/aurora play` again — the scene replays from the start.
7. B logs out — B's session is cleaned up (no leftover timer).
8. `/aurora list` shows the scene count and cue count.
9. Test an invalid config: add a cue with `tick: -5` to a new scene, restart,
   and confirm the warning in the log and the scene's absence from `/aurora list`.
