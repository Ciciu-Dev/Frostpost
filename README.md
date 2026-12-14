# Frostpost

Christmas-themed Minecraft Java plugins by Ciciu-Dev. Independent portfolio work, built with AI assistance from a local Bonsai model. Not an official Mineheart project.

Each plugin is a separate Maven module. The goal is to pair a playable server mechanic with readable Java, tests for its rules and a short guide for server owners.

**Target:** Spigot 1.20.4 · Java 17 · Maven 3.9

## Plugin directory

- [Project Aurora](aurora/README.md)
- [Santa's Workshop Tycoon](workshop/README.md)
- [The Clockwork Nutcracker](nutcracker/README.md)
- [Frosthaven](frosthaven/README.md)
- [North Pole Airspace](airspace/README.md)

## Build and review

Run `mvn clean verify` from the repository root, or `mvn -pl aurora clean verify`
with the desired module directory. Use `mvn -Pquality clean verify` for JaCoCo
and SpotBugs. Each module produces a JAR under `target/`. Use a separate test
server and follow the module's manual checks before deploying.

The submission checks include compilation, unit tests, coverage, static analysis
and plugin descriptor/entry-point checks. These are not live multiplayer tests.
