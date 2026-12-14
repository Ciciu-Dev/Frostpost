# The Clockwork Nutcracker

A cooperative Christmas boss encounter for Spigot 1.20.4 / Java 17.

`/nutcracker start` summons **The Clockwork Nutcracker**: a vanilla Zombie
wearing golden gear, driven by a pure-logic game engine. It has three phases
(WINDUP → UPTICK → OVERDRIVEN) triggered by health thresholds, telegraphed
melee attacks, a shared boss bar, and a hard timeout so the encounter always
ends safely. No terrain is modified, no entities linger, and there are no
external dependencies.

## Build & install

```bash
# From the repo root (Maven multi-module build)
mvn -pl nutcracker -am install
```

The artifact is `nutcracker-1.0.0-SNAPSHOT.jar`. Copy it into your server's
`plugins/` folder and restart the server.

There is no `config.yml` to edit for basic play; the file is auto-generated
on first enable with safe defaults (see `src/main/resources/config.yml`):

| Key | Default | Meaning |
|---|---|---|
| `boss.maxHealth` | `60.0` | Boss max health (in HP; 1.0 = 1 HP) |
| `boss.phaseUptickThreshold` | `0.6` | Phase → UPTICK when health ≤ 60% of max |
| `boss.phaseOverdrivenThreshold` | `0.3` | Phase → OVERDRIVEN when health ≤ 30% of max |
| `boss.windupAttackInterval` | `60` | Ticks the boss waits before winding up in WINDUP |
| `boss.uptickAttackInterval` | `45` | Ticks the boss waits before winding up in UPTICK |
| `boss.overdrivenAttackInterval` | `30` | Ticks the boss waits before winding up in OVERDRIVEN |
| `boss.windupDamage` | `4.0` | Boss damage per hit in WINDUP |
| `boss.uptickDamage` | `6.0` | Boss damage per hit in UPTICK |
| `boss.overdrivenDamage` | `8.0` | Boss damage per hit in OVERDRIVEN |
| `boss.telegraphTicks` | `10` | Warning ticks before each attack lands |
| `boss.attackRange` | `4.0` | Melee range in blocks |
| `encounter.maxTick` | `1800` | Safe timeout (ticks; 30 minutes) |
| `encounter.minFighters` | `1` | Minimum players to start |
| `encounter.maxFighters` | `16` | Maximum players to start |

## First playable example

1. Enable the plugin on your server.
2. As an OP (or with `nutcracker.start`), type:

   ```
   /nutcracker start
   ```

   The boss spawns one block above your feet, wearing golden gear. All players
   in that world join as fighters, and the shared boss bar appears on every
   player's screen, showing the boss's health (100% at start).
3. Your group fights it. As its health drops to 60% it enters UPTICK
   (faster, harder hits); at 30% it enters OVERDRIVEN (the fastest, heaviest
   phase). Each phase change is announced with a title and a sound.
4. Watch for the telegraph: before every swing the boss winds up
   (`telegraphTicks` ticks of warning, marked by a particle cue at the boss),
   then hits every fighter within `attackRange` for the phase damage.
5. Win by killing the boss — everyone in the world gets the victory
   announcement and a celebration sound.

## Commands & permissions

| Command | Permission | Description |
|---|---|---|
| `/nutcracker start` | `nutcracker.start` | Start the encounter (all players in the world join) |
| `/nutcracker abort` | `nutcracker.abort` | Abort the running encounter and clean up |
| `/nutcracker status` | `nutcracker.status` | Show phase, health, fighter count, ticks |
| `/nutcracker` | *(none)* | Print usage |

All permissions default to `op`. Aliases: `nut`.

## Design tradeoffs

- **Vanilla Zombie body, not a custom entity.** Using a real `Zombie` means
  the boss is a standard, fully rendered, damageable entity with zero NMS,
  no new entity classes, and no terrain edits. The "clockwork" identity comes
  from the golden gear, custom name, and the engine-driven attack pattern.
- **Engine is pure Java, no Bukkit types.** `NutcrackerEngine` contains only
  game rules (phases, damage, timeout, fighter count). It is unit-testable
  without a server. `NutcrackerPlugin` and `NutcrackerListener` are thin
  adapters that translate engine output into spawns, sounds, titles, and
  damage.
- **Shared health via a real `BossBar`.** A vanilla Zombie is not a `Boss`
  entity, so it has no native boss bar. Instead the plugin creates one shared
  `BossBar` (`createBossBar` with a red, segmented style) and keeps its
  progress in sync with the engine's health each tick. Players are added on
  join and removed on quit, and the bar is cleared when the encounter ends.
- **Engine-driven damage.** The engine decides when the boss attacks and how
  much damage each phase deals; the plugin applies it to the target players
  via `damage` with a named `DamageSource`. This keeps the rules
  deterministic and unit-testable without a server.
- **Boss entity health is synced to the engine.** The engine is the source of
  truth for boss health; each tick the plugin brings the zombie's actual
  health in line so the entity dies (and fires the death event) exactly when
  the engine declares it dead.
- **Telegraphed, dodgable attacks.** The engine runs a wait → wind-up → swing
  cadence. The wind-up (`telegraphTicks`) is the warning window; the swing
  lands only after it completes, so players can back off in time.

## Honest limitations

- **Boss bar is shared, not per-player.** All fighters in the world see the
  same `BossBar`. There is no per-player health bar; the shared bar is the
  group's view of the boss.
- **No persistence.** There is no saved state; if the server restarts, any
  running encounter is aborted and cleaned up.
- **No NMS / Paper-specific APIs.** The code only uses the confirmed
  `org.bukkit` API.
- **No terrain damage, and the boss does not move.** The boss's AI is
  disabled, so it stays at the spawn point (a bounded arena = one spot). It is
  set to `setRemoveWhenFarAway(false)` so it does not despawn, and it is
  removed on end.
- **Attack targeting is by UUID lookup.** Each attack frame looks up the
  fighter's player by UUID. This is fine for small groups but is O(n) per
  attack.
- **Fighter cap is enforced at join.** Players joining after the encounter
  starts are only added up to `encounter.maxFighters`; extra joins are
  ignored.

## Two-player manual test plan

With two players (A and B), both in the same world:

1. **Start with permission.** A types `/nutcracker start`.
   - Expected: A and B both get "The Clockwork Nutcracker has been summoned!".
   - The boss spawns one block above A's feet, wearing golden gear, with the
     nameplate `The Clockwork Nutcracker`. The shared boss bar shows 100% on
     both players' screens.
2. **Check status.** A types `/nutcracker status`.
   - Expected: `Phase: WINDUP`, `Boss health: 60.0 / 60.0`, `Fighters: 2`,
     `Ticks: 0 / 1800` (or close).
3. **Fight.** A and B attack the boss with swords.
   - Expected: The boss bar drops as health is reduced. At 60% the phase
     becomes `UPTICK` and at 30% it becomes `OVERDRIVEN`; each phase change
     shows a title ("Phase: UPTICK", "X.X damage per hit") plus a sound.
   - The boss telegraphs (a particle cue at the boss during the wind-up) then
     swings at whoever is in range, dealing the phase damage.
4. **Victory.** Kill the boss.
   - Expected: "The Clockwork Nutcracker has been defeated! Merry Christmas!"
     to both players, the boss entity is removed, and the boss bar is cleared.
   - A types `/nutcracker status`.
   - Expected: "The encounter is not running."
5. **Abort path.** A types `/nutcracker start` again, then `/nutcracker abort`.
   - Expected: "The Clockwork Nutcracker has been aborted." and the boss is
     removed.
6. **Timeout path.** (Optional) Start the encounter and leave it for
     `encounter.maxTick` ticks (30 minutes default).
   - Expected: "The encounter timed out. The nutcracker powers down." and the
     boss is removed.
7. **Permissions.** A non-OP player types `/nutcracker start`.
   - Expected: "You need nutcracker.start to start the encounter."
   - `/nutcracker` (no args) prints usage.
   - `/nutcracker bogus` prints "Unknown subcommand: bogus. Use start, abort or status."
8. **Join/leave.** With the encounter running, B leaves the server and
     rejoins.
   - Expected: B is added to the fighter list on join and removed on quit.
     The boss still targets remaining fighters.
