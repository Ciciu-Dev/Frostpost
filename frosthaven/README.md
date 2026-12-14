# Frosthaven — A Living Christmas Village

A small Christmas-themed Minecraft Java plugin. The village has a shared
progress ("the Great Star"), scheduled elf jobs that run on a timer, a daily
supply request that must be fulfilled before midnight, per-player
reputation, and a daily help quota. A cooperative, low-pressure loop with a
Christmas skin.

This is original, independent portfolio work — not official Mineheart software.

## What it does

| Command | What it does |
|---|---|
| `/frosthaven` | Show village status (star, active job, supply request, your reputation and quota, and a line of time-dependent dialogue) |
| `/frosthaven work` | Do one unit of village help (spends 1 daily quota, adds 1 star point, contributes 1 to the supply request) |
| `/frosthaven help` | Show this help |
| `/frosthaven reset` | Admin: reset the village to a fresh start (no world edits) |

The elves work a rotating schedule of jobs (bake cookies, wrap gifts, chop
fuel, hang lights, fill the grotto). Each finished job adds points to the
shared Great Star. At each server-midnight the village rolls a fresh daily
supply request; players fill it by working. When it is fulfilled, the village
earns reward points and every player who contributed earns reputation. When
the star reaches the target, the Great Star is lit: a floating nether star
marker appears at the world spawn point (the visible unlock), plus a title,
sound, and snowflakes. Once the daily supply request is fulfilled, further work
that day is rejected — the quota simply carries over to midnight.

## Design tradeoffs

- **Rules are pure Java.** `FrosthavenEngine` has no Bukkit imports. All
  gameplay logic (jobs, schedule, supply request, quota, reputation, star
  unlock, dialogue, persistence mapping) is unit-tested without a server.
  Bukkit only appears at the edges (commands, particles, sounds, persistence).
- **Injected clock.** The game clock is the server tick (50 ms/tick), read
  from the world's full time. It is injected into the engine as a parameter,
  so the rules are deterministic and testable. A "day" is 24000 ticks;
  midnight rollover is detected when the day index changes. No wall-clock
  `System.currentTimeMillis` is used for gameplay.
- **No per-tick timer for player logic.** The single tick task drives the
  village schedule; player help is computed on command. The schedule runs
  once per server tick, which is cheap (no scans, no file I/O per tick).
- **Persistence is atomic.** The village state is written to a single YAML
  file (`village.yml`); saves write a temp file and rename over the old one,
  so a crash never leaves a half-written file. Corrupt files are preserved
  and reported, never silently destroyed.
- **Bounded everywhere.** The star is capped at the target, the daily quota
  and reputation are capped, and the supply request clamps to its size so it
  can never be over-fulfilled.
- **The visible unlock is one entity.** The Great Star unlock spawns a
  single floating nether-star marker (an `ItemDisplay`) at the world spawn
  point. It is not a block or a structure — no world edits, and it is
  removed on reset and on disable. A display entity cannot be broken or
  picked up by players, so the marker persists for the village's life; the
  engine still records the unlock as lit even if the entity is removed.
- **Day-rollover safe.** On load, the engine baselines the day to the current
  world time so the first tick does not trigger a spurious rollover. If the
  server was offline across midnight, the old supply request is rolled over
  and quotas refill.

## Build

Requires Java 17 and Maven. From the repository root:

```
mvn -pl frosthaven -am clean package
```

The jar is produced at `frosthaven/target/frosthaven-1.0.0-SNAPSHOT.jar`.

## Install

1. Build the jar (above).
2. Copy `frosthaven-1.0.0-SNAPSHOT.jar` into your server's `plugins/` folder.
3. Restart the server.
4. (Optional) edit `plugins/Frosthaven/config.yml` to tune the star target,
   job schedule, supply request, quota, and reputation cap.

## First playable example

A two-player (or solo) first run:

1. Join the server as `Alice`.
2. Run `/frosthaven` — you should see the village status: star progress, the
   elves' current job, the supply request, your reputation (0) and help
   remaining (30), and a line of dialogue.
3. Run `/frosthaven work` — you help the village: +1 star, +1 supply. A small
   puff of snowflakes plays at your location.
4. Run `/frosthaven` again — star is now 1, help remaining is 29, and the
   supply request shows one less needed.
5. Wait ~10 seconds for the first elf job to finish — you'll see "The elves
   finished their job! +10 star points."
6. Repeat `work` until the supply request is fulfilled — the village gains
   reward points and you (and any other contributors) earn reputation.
7. Repeat over several days (the server day is 24000 ticks = 24 in-game
   hours) to watch the star climb toward the target. When it reaches the
   target, the Great Star is lit: a title, sound, and snowflakes, and a
   floating nether star appears at the world spawn point.

## Commands (exact)

| Command | Usage |
|---|---|
| `/frosthaven` | (no args) show village status |
| `/frosthaven work` | (no args) do one unit of help |
| `/frosthaven help` | (no args) show help |
| `/frosthaven reset` | (no args) admin: reset the village |

Unknown subcommands are rejected with a message.

## Permissions

| Permission | Description | Default |
|---|---|---|
| `frosthaven.use` | Allow using the Frosthaven village commands | `true` |
| `frosthaven.admin` | Reset the village state | `op` |

All village commands require `frosthaven.use`. `reset` additionally requires
`frosthaven.admin`. Console (non-player) senders are told the command is for
players.

## Configuration (`config.yml`)

| Key | Default | Meaning |
|---|---|---|
| `village.starTarget` | `100` | Points needed to light the Great Star |
| `jobs.jobInterval` | `1200` | Ticks between job starts (20s) |
| `jobs.jobDuration` | `600` | Ticks for a job to finish (10s) |
| `jobs.jobPoints` | `10` | Village points per finished job |
| `supply.requestSize` | `12` | Items the village asks for per day |
| `supply.rewardPoints` | `25` | Village points when the request is fulfilled |
| `supply.reputationReward` | `5` | Reputation per contributor |
| `contribute.dailyQuota` | `30` | Help points a player can spend per day |
| `contribute.pointsPerHelp` | `1` | Village points per help point |
| `reputation.maxReputation` | `100` | Max reputation a player can hold |

## Honest limitations

- **No live-server testing done here.** The code compiles against the
  Spigot 1.20.4 API and the unit tests pass, but the plugin has not been run
  on a real server in this work. A real-server smoke test is required before
  trusting it (see the two-player manual test plan below).
- **No NMS, Paper APIs, or external dependencies.** The plugin is
  Spigot-compatible and uses only the standard Bukkit API.
- **The "Great Star" marker is a single entity, not a structure.** The
  unlock is shown as a chat message, title, sound, and particles, plus one
  floating nether-star marker (an `ItemDisplay`) at the world spawn point.
  It places no blocks; the display entity cannot be broken or picked up by
  players, so it persists for the village's life. If it is ever removed, it
  is not respawned until the next server restart (the engine still records
  the unlock as lit).
- **Help is an abstract balance, not an item.** Working does not consume or
  give any item in the player's inventory. There is no crafting or inventory
  integration.
- **Daily rollover uses server time, not real time.** A "day" is 24000 server
  ticks. If the world's time is set to a different speed, the in-game day
  (and thus the midnight rollover) will not match wall-clock midnight.
- **No anti-cheat beyond the model.** The game runs on the server; a
  malicious client cannot change the server's tick clock or bypass the
  command permission check.

## Two-player manual test plan

Run on a real Spigot 1.20.4 server. Two players, `Alice` and `Bob`.

### Setup
1. Restart the server with the plugin installed.
2. Both players join.

### Round 1 — working and the supply request
1. Alice: `/frosthaven` → note the starting state (star 0, help remaining 30).
2. Alice: `/frosthaven work` → confirm "You helped the village! +1 star, +1 supply." and a snowflake puff.
3. Bob: `/frosthaven work` → confirm his own help (players are independent).
4. Alice: `/frosthaven` → star is 1, help remaining 29, supply shows 11 of 12.
5. Bob: `/frosthaven work` → supply now 10 of 12.
6. Repeat `work` from both players until the supply request shows "fulfilled! 🎁".
   When it is fulfilled, confirm the village gained the reward points and both
   players gained reputation.
7. After fulfillment: Alice: `/frosthaven work` → rejected with
   "The supply request is already fulfilled today. Come back at midnight."
   (the quota is not spent).

### Round 2 — quota boundary (needs a fresh day)
1. Wait for the server-midnight rollover (or restart the server at a later
   server time), so a new supply request is active.
2. Alice: run `/frosthaven work` 30 times in a row (or until the quota is
   gone). Note that once the request is fulfilled, work is rejected instead
   and the quota is not spent.
3. Alice: `/frosthaven` → help remaining should be 0 (if the quota was fully
   spent) or the remaining quota (if the request finished first).
4. Alice: `/frosthaven work` → should be rejected ("quota is used up" or
   "already fulfilled").
5. Bob: `/frosthaven work` → works if he has quota and the request is open.

### Round 3 — scheduled jobs
1. Note the "Elves working: ..." line.
2. Wait ~10 seconds for the current job to finish (each job takes 10 seconds).
3. Confirm the chat message "The elves finished their job! +10 star points." and that the star advanced.
4. The next job should start ~20 seconds after the previous one started (check `/frosthaven` in the 10-second gap between jobs).

### Round 4 — persistence
1. Alice and Bob quit the server.
2. Restart the server.
3. Both rejoin. Alice: `/frosthaven` → her reputation, star, and supply request
   should be **restored** from the save file.
4. Bob: `/frosthaven` → same.

### Round 5 — star unlock and the marker
1. Keep working and letting the elf jobs finish until the star reaches the
   target (100 by default).
2. Confirm the chat message "The Great Star has been lit!", the title, the
   sound, and the snowflakes.
3. Confirm a **floating nether star** now appears at the world spawn point.
4. Restart the server → the marker should be **restored** (the unlock is
   persistent).

### Round 6 — permission denial
1. Remove `frosthaven.use` from a player (via a permission plugin, or by
   temporarily setting the default to `false` in `plugin.yml` and restarting).
2. That player: `/frosthaven` → should be denied: "You need permission: frosthaven.use".
3. That player: `/frosthaven reset` → should be denied (also lacks `frosthaven.admin`).

### Edge checks
- `/frosthaven` from the console → "This command is for players."
- `/frosthaven nonsense` → "Unknown subcommand: nonsense."
- `/frosthaven` right after enabling → shows a fresh village (star 0).
- `/frosthaven reset` (with `frosthaven.admin`) → "The village has been
  reset to a fresh start."; the star, supply, and reputation are cleared,
  and the marker (if any) is removed.

## Test suite

JUnit 5 tests under `frosthaven/src/test/java/dev/ciciu/frosthaven`:

- `FrosthavenEngineTest` — scheduled job start/finish, job rotation, help
  adding star points and contributing to supply, quota exhaustion rejection,
  help rejection once the supply request is fulfilled, unregistered-player
  rejection, non-positive help rejection, supply fulfillment granting points
  and reputation, over-fulfill clamping, no duplicate reward on a fulfilled
  request, daily rollover refilling quota and rolling a new request,
  load-time rollover after the server was offline across midnight, reset
  clearing all state, star unlock at target, time-dependent dialogue,
  persistence round-trip, and corrupt/null-map handling.
- `FrosthavenPersistenceTest` — YAML save/load round-trip, missing file,
  corrupt-file replacement, corrupt-file load, and delete.

Run with: `mvn -pl frosthaven test`.
