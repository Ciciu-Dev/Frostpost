# Workshop — Santa's Workshop Tycoon

A small Christmas-themed Minecraft Java plugin. Players gather wood and candy
(from their elves), place toy orders, wait for timed production, and collect
coins. A simple "tycoon" loop with a Christmas skin.

This is original, independent portfolio work — not official Mineheart software.

## What it does

| Command | What it does |
|---|---|
| `/workshop` | Show coins, wood, candy, elf level, and pending orders |
| `/workshop order <wreath\|ornament\|gift>` | Place a toy order (pays wood + candy) |
| `/workshop claim` | Collect finished orders (pays coins) |
| `/workshop upgrade` | Upgrade elf level (pays coins, raises resource yield) |
| `/workshop help` | Show this help |

The elves produce wood and candy every tick. The higher the elf level, the
faster they produce. Toy production is timed in ticks; finished orders are
collected with `/workshop claim`.

## Design tradeoffs

- **Rules are pure Java.** `PlayerWorkshop` has no Bukkit imports. All
  gameplay logic (orders, costs, limits, yield, upgrades) is unit-tested
  without a server. Bukkit only appears at the edges (commands, particles,
  persistence).
- **Lazy yield, no per-tick timer.** Resource yield is computed from the
  elapsed tick count when a player issues a command, not in a repeating
  task. This avoids a global timer touching every player every tick.
- **Deterministic clock.** The game clock is the server tick (50 ms/tick),
  read from the world's full time (`World.getFullTime()`). No wall-clock
  `System.currentTimeMillis` is used for gameplay, so the clock is
  consistent with the server.
- **Persistence is per-player and atomic.** One YAML file per UUID; saves
  write a temp file and rename over the old one so a crash never leaves a
  half-written file. Corrupt files are preserved and reported, never
  silently destroyed.
- **Bounded everywhere.** Orders are capped per player, the elf level is
  capped, and resource counts are clamped to non-negative so overflow or
  negative input can't corrupt state.
- **Clock-exploit resistant.** A player cannot bank a huge yield by
  letting the clock run while offline (yield is baseline-locked on load and
  only counts elapsed online ticks).

## Build

Requires Java 17 and Maven. From the repository root:

```
mvn -pl workshop -am clean package
```

The jar is produced at `workshop/target/workshop-1.0.0-SNAPSHOT.jar`.

## Install

1. Build the jar (above).
2. Copy `workshop-1.0.0-SNAPSHOT.jar` into your server's `plugins/` folder.
3. Restart the server.
4. (Optional) edit `plugins/Workshop/config.yml` to tune starting resources,
   the order limit, and the upgrade cost multiplier.

## First playable example

A two-player (or solo) first run, console or in-game:

1. Join the server as `PlayerA`.
2. Run `/workshop` — you should see:
   `Workshop: 10 coins, 10 wood, 10 candy, elf level 1`
3. Run `/workshop order wreath` — the wreath costs 5 wood + 3 candy.
   Resources are deducted; the order is now pending.
4. Run `/workshop` — it now lists `1 order(s) pending: Yule Wreath`.
5. Wait for the wreath to finish producing (10 seconds = 600 ticks), or
   run `/workshop` again to check the elapsed yield.
6. Run `/workshop claim` — the finished wreath is collected for +10 coins.
   A small puff of snowflakes plays at your location.
7. Run `/workshop upgrade` — spends 10 coins to raise the elf to level 2,
   doubling the wood/candy yield.

Repeat: order more toys, upgrade, and watch your coins climb.

## Commands (exact)

| Command | Usage |
|---|---|
| `/workshop` | (no args) show status |
| `/workshop order` | `/workshop order <wreath\|ornament\|gift>` |
| `/workshop claim` | (no args) collect finished orders |
| `/workshop upgrade` | (no args) upgrade elf level |
| `/workshop help` | (no args) show help |

Unknown subcommands and unknown toys are rejected with a message.

## Permissions

| Permission | Description | Default |
|---|---|---|
| `workshop.use` | Allow using the workshop commands | `true` |

All workshop commands require `workshop.use`. Console (non-player) senders
are told the command is for players.

## Configuration (`config.yml`)

| Key | Default | Meaning |
|---|---|---|
| `startingCoins` | `10` | Coins a new player starts with |
| `startingWood` | `10` | Wood a new player starts with |
| `startingCandy` | `10` | Candy a new player starts with |
| `orderLimit` | `3` | Max concurrent toy orders per player |
| `upgradeCostMultiplier` | `10` | Cost to go from level N to N+1 is N × this |

## Honest limitations

- **No live-server testing done here.** The code compiles against the
  Spigot 1.20.4 API and the unit tests pass, but the plugin has not been
  run on a real server in this work. A real-server smoke test is required
  before trusting it (see the two-player manual test plan below).
- **No NMS, Paper APIs, or external dependencies.** The plugin is
  Spigot-compatible and uses only the standard Bukkit API.
- **Yield is only applied on command.** Resources accumulate based on the
  tick clock, but are credited when the player next issues a command. If a
  player never types a command, their yield is pending until they do. This
  is intentional (no per-tick timer) but means the displayed balance can
  lag behind the "true" elapsed yield by the time since their last command.
- **No offline yield credit.** Yield does not accumulate while the player is
  offline or the server is stopped; the baseline is reset on (re)load.
- **Single-world / no inventory integration.** Resources are an abstract
  balance, not items in the player's inventory. There is no crafting,
  no item drops, and no world interaction.
- **No anti-cheat beyond the model.** The game runs on the server; a
  malicious client cannot change the server's tick clock or bypass the
  command permission check.

## Two-player manual test plan

Run on a real Spigot 1.20.4 server. Two players, `Alice` and `Bob`.

### Setup
1. Restart the server with the plugin installed.
2. Both players join.

### Round 1 — ordering and production
1. Alice: `/workshop` → note starting balance (10 coins, 10 wood, 10 candy, elf 1).
2. Alice: `/workshop order wreath` → confirm "Order placed for Yule Wreath."
3. Bob: `/workshop order wreath` → confirm his own order (players are independent).
4. Alice: `/workshop order wreath` again → should be **rejected** (duplicate).
5. Wait 10 seconds (wreath = 600 ticks).
6. Alice: `/workshop claim` → "+10 coins" and a snowflake puff.
7. Bob: `/workshop claim` → "+10 coins".

### Round 2 — limits and upgrade
1. Alice: `/workshop order ornament`, then `/workshop order gift` (now 3 pending? no — only these two since wreath was claimed).
   Actually: after claim, Alice has 2 pending (ornament, gift).
2. Alice: `/workshop order wreath` → 3rd pending, OK.
3. Alice: `/workshop order ornament` → **rejected** (duplicate, already pending).
4. Alice: `/workshop order wreath` → **rejected** (order limit = 3).
5. Alice: `/workshop upgrade` → spends 10 coins, elf level 2, yield doubles.
6. Alice: `/workshop` → verify new elf level and balances.

### Round 3 — persistence
1. Alice and Bob quit the server.
2. Restart the server.
3. Both rejoin. Alice: `/workshop` → her coins, wood, candy, elf level, and
   any still-pending orders should be **restored** from the save file.
4. Alice: `/workshop claim` → collects any orders that finished while offline
   were **not** credited (no offline yield), but finished production orders
   are collected.

### Round 4 — permission denial
1. Remove `workshop.use` from a player (e.g., via a permission plugin, or
   by temporarily setting the permission default to `false` in `plugin.yml`
   and restarting).
2. That player: `/workshop` → should be denied: "You need permission: workshop.use".

### Edge checks
- `/workshop order nonsense` → "Unknown toy: nonsense".
- `/workshop` from the console → "This command is for players."
- `/workshop claim` with nothing finished → "No finished orders to claim."

## Test suite

JUnit 5 tests under `workshop/src/test/java/dev/ciciu/workshop`:

- `ToyOrderTest` — order placement, resource deduction, duplicate/limit/
  affordability rejections, boundary tick collection, double-collection
  prevention, unknown toy, negative duration.
- `GiftAndElfTest` — gift payout, duplicate-collection zero payout, elf
  upgrade cap, unaffordable upgrade, yield scaling with level, yield
  idempotency, non-positive delta, overflow guard.
- `WorkshopPersistenceTest` — YAML save/load round-trip, missing file,
  corrupt-file replacement (including that the replacement is readable),
  delete, corrupt-value handling in `fromMap`, order rebuild, null-map
  defaults.

Coverage notes: the failure case is `placeOrderRejectedWhenUnaffordable`
(no deduction on rejection) plus the corrupt-file save failure; the
boundary case is `collectFinishedAtBoundaryTick` (an order finishing at
exactly the finish tick is collected, one tick before it is not).

Run with: `mvn -pl workshop test`.
