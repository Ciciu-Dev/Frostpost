# Airspace — The North Pole Airspace

A timed sleigh courier course for Spigot 1.20.4. A player who opts in gets
**gentle flight**, then flies through a staff-defined sequence of airborne
**rings** in order. Passing through ring *i* delivers gift *i*; delivering the
last ring finishes the run and records the player's **personal best** time.

The Christmas theme is part of the mechanic: the course is a string of delivery
stops, the "next ring" is always the next gift to drop, and the route is shown
as a trail of snowflakes.

This is original work for a portfolio; it is not official Mineheart software.

## Build & install

1. Build from the repo root (Maven, Java 17):

   ```bash
   mvn -pl airspace -am install
   ```

   The plugin JAR lands at `airspace/target/airspace-1.0.0-SNAPSHOT.jar`.

2. Copy the JAR into your server's `plugins/` folder and restart. On first
   enable the plugin writes `plugins/airspace/config.yml`.

No NMS, no resource packs, no external dependencies, no world edits. Works with
vanilla clients and the standard Spigot 1.20.4 API.

## First playable example

The bundled `config.yml` ships a 3-ring course. To play:

1. In the world, note the ring coordinates (they default to `(0,120,0)`,
   `(40,115,30)`, `(80,110,60)` — adjust them to your layout).
2. Fly (or stand) near `Ring 1`.
3. Run `/airspace start`. You enter gentle flight and see a title plus a
   snowflake trail marking the route.
4. Fly through `Ring 1`, then `Ring 2`, then `Ring 3`, **in order**. Each
   delivery confirms with a bell; the final delivery ends the run.
5. Check your personal best with `/airspace`.

The default course is intentionally small so it is playable out of the box.
Replace the ring coordinates with your own for a real layout.

## Commands

| Command            | What it does                                              | Permission     |
|--------------------|-----------------------------------------------------------|----------------|
| `/airspace`        | Show your course status (or best when not in a run)       | `airspace.use` |
| `/airspace start`  | Opt in and begin a run (enters gentle flight)             | `airspace.use` |
| `/airspace end`    | Quit the run early (flight restored)                      | `airspace.use` |
| `/airspace preview`| Re-show the route preview (snowflake trail + title)       | `airspace.use` |
| `/airspace help`   | Show the help text                                        | `airspace.use` |

`/airspace` and `/airspace help` work from the console only as "not a player"
notifications; the subcommands are player-only. Tab completion is registered.

## Permissions

| Permission     | Default | Description                              |
|----------------|---------|------------------------------------------|
| `airspace.use` | `true`  | Use the Airspace course commands.        |

There is a single player permission. There is no admin permission in this
slice — the course is defined in `config.yml` by staff, not at runtime.

## Configuration

`plugins/airspace/config.yml`:

```yaml
course:
  ringRadius: 5.0        # blocks; how close to a ring's center counts
  flySpeed: 1.0          # gentle steering: fly speed multiplier (1.0 = normal)
  walkSpeed: 1.0         # walk speed multiplier (1.0 = normal)
  maxRunTicks: 300       # hard run cap (ticks; 60 = 1s)
  rings:
    "Ring 1": { name: "Ring 1", x: 0.0,  y: 120.0, z: 0.0 }
    "Ring 2": { name: "Ring 2", x: 40.0, y: 115.0, z: 30.0 }
    "Ring 3": { name: "Ring 3", x: 80.0, y: 110.0, z: 60.0 }
```

Order of the `rings` list defines delivery order. `ringRadius` is the
forgiveness of each stop. `flySpeed`/`walkSpeed` are *multipliers* passed to
`Player#setFlySpeed`/`Player#setWalkSpeed` (1.0 = normal creative/ground speed,
0.1 = very slow); the values are clamped to the 0.1–1.0 range because Bukkit
only accepts −1 to 1. `maxRunTicks` is a safety cap so no one is stuck flying
forever.

## Design tradeoffs

- **Rules in plain Java.** The engine (`AirspaceEngine`) has no Bukkit types;
  it takes a `nowTicks` argument and returns data. This makes it unit-testable
  without a server and keeps game logic separate from presentation.
- **Flight restored on every exit.** On opt-in we capture the player's original
  `allowFlight`/`flySpeed`/`walkSpeed` and restore them on every
  exit — `/airspace end`, quit, world change, timeout, and plugin disable.
  Gravity is never touched: the course relies on normal gravity for gentle
  flight, so a player's existing gravity setting is preserved as-is. A player
  is never left flying, and the world is never permanently altered.
  `flySpeed`/`walkSpeed` are passed as `Player#setFlySpeed`/`setWalkSpeed`
  multipliers (0.1–1.0), because the Bukkit API only accepts −1 to 1 and the
  plugin clamps any out-of-range config value instead of throwing.
- **Route preview, not a persistent trail.** The route is shown once as a
  snowflake particle trail + title on `start`/`preview`. We do not spawn a
  persistent ghost trail entity (which would need cleanup and risks leaking
  entities); the preview is cheap, presentation-only, and never affects timing.
- **Distance check on move, not a timer.** Ring detection runs on
  `PlayerMoveEvent`/`PlayerTeleportEvent`, so delivery is driven by actual
  position, not a clock. The only scheduled task is the run-time cap, which
  runs once per tick and only touches the in-memory map.

## Honest limitations

- **Not live-tested against a server.** The engine and persistence are
  unit-tested in plain Java; the plugin/interaction layer (flight restore,
  particles, commands, events) is written against the Spigot 1.20.4 API but has
  not been smoke-tested on a running server.
- **No in-game ring rendering.** Rings are invisible points in the world; the
  only visual is the snowflake route preview. There is no physical ring/portal
  block — "passing through" is a distance check.
- **Single course, no team/leaderboard UI.** Personal bests are per-player and
  stored in `records.yml`; there is no cross-player leaderboard screen.
- **No world-building helpers.** Ring coordinates are set by hand in
  `config.yml`; there is no `/airspace setring` command in this slice.
- **Bests persist across restarts, not in-flight runs.** A run that is
  interrupted (quit/timeout) does not record a best; only completed runs do.
- **Completion messaging.** The best time is recorded only when the final ring
  is delivered (a completed run). Ending a run early via `/airspace end`,
  quitting, or timing out does not record a best. The "New personal best!"
  banner is shown on completion when the run set a new record; otherwise the
  "Run complete. Best: X" line shows the time.

## Two-player manual test plan

Run on a fresh server with the default config. Two players (P1, P2) both have
`airspace.use` (default).

1. **Join & status.** Both join. `/airspace` shows "Rings on course: 3" and
   "Your personal best: —".
2. **P1 starts.** P1 runs `/airspace start`. Confirm: gentle flight active
   (can fly), title shown, snowflake trail visible, "Next ring: Ring 1".
3. **P1 flies ring 1.** P1 flies to `(0,120,0)`. Expect "Delivered ring 1.
   Next: Ring 2".
4. **P1 flies out of order (failure).** P1 flies to ring 3's location
   `(80,110,60)` while ring 2 is next. Expect **no** delivery (ring 2 is still
   required). Confirm progress did not advance.
5. **P1 completes.** P1 flies ring 2 then ring 3. Expect "Run complete" +
   "New personal best!" and flight restored (P1 can no longer fly).
6. **P2 starts & compares.** P2 runs `/airspace start` and completes a slower
   run. Confirm P2's best is longer than P1's; P1's best unchanged.
7. **Early end records no best.** P1 runs `/airspace start`, then immediately
   `/airspace end`. Expect "Run ended early" and flight restored; `/airspace`
   still shows P1's previous best (not the aborted run's time).
8. **Quit restores flight.** P2 runs `/airspace start` (now flying), then
   quits. On rejoin P2 is not flying. Confirm no flight was left behind.
9. **World change restores flight.** P1 starts a run, then changes world
   (e.g. with a portal). Expect flight restored and the run closed (best
   preserved). Confirm P1 cannot fly in the new world.
10. **Timeout.** P2 runs `/airspace start` and waits >15s (maxRunTicks 300 =
    15s). Confirm the run is force-finished, flight restored, and **no** best
    recorded.
11. **Disable restores flight.** With P1 still in a run (re-start it), run
    `/reload` or disable the plugin. Confirm P1's flight is restored and
    `records.yml` is written.

Expected results: every "no" above (out-of-order, early end, quit, world
change, timeout, disable) correctly prevents a false delivery or a false best,
and leaves the player grounded.
