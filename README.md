# Epic Fight: Awake Edition

An unofficial performance addon for [Epic Fight](https://github.com/Antikythera-Studios/epicfight). Awake reduces repeated animation and mesh calculations when many characters share the screen. It also includes local tools for diagnosing frame stalls.

## Install

| Requirement | Version |
| --- | --- |
| Minecraft | 1.20.1 |
| Forge | 47.4.x (tested with 47.4.28) |
| Java | 17 |
| [Epic Fight](https://modrinth.com/mod/epic-fight/version/KEBfkBat) | 20.14.17 |

1. Download the mod JAR from [Releases](https://github.com/awakenginexe/Epic-Fight-Awake-Edition/releases). Alpha builds are marked as pre-releases.
2. Put the Awake and Epic Fight JARs in the same Forge instance’s `mods` folder. Remove older copies of Awake.
3. Launch Minecraft. Awake starts in **Auto** mode.

## Choose a profile

Edit `config/epicfight_awake.properties` after the first launch and restart Minecraft. For full animation cadence, set `profile=High`.

| Profile | Behavior |
| --- | --- |
| Auto | Adapts distant idle animation updates to the workload. |
| High | Updates poses at full cadence. |
| Balanced | Reuses some distant idle poses within a tick. |
| Low-end | Updates distant idle poses less frequently. |
| Maximum Performance | Reduces distant idle updates further. Motion may look less smooth. |
| Original Quality | Uses Epic Fight’s original client rendering. |

## Troubleshooting

Run `/efawake status` to check the active renderer and profile. After a slowdown, use `/efawake diagnostics` to save a report in `logs/epicfight-awake/`. Reports stay on your device. [Read the diagnostics guide](docs/DIAGNOSTICS.md).

The Oculus 1.8.0 compatibility fix restores armor trim draw order. Some Travel Optics armor models can still render incorrectly with Epic Fight. When reporting a visual issue, include the item, shader pack and a screenshot.

## Build and release

Use Java 17 and run `./gradlew clean build` on Linux or macOS, or `gradlew.bat clean build` on Windows. The mod JAR is in `build/libs/`.

To release a version, update `version` in `build.gradle`, commit the change and push a matching tag such as `v0.21.1-alpha`. GitHub Actions builds and tests the mod, then attaches the JAR and SHA-256 checksum to a GitHub release. A version with a hyphen is marked as a pre-release.

## License

[GPL-3.0-or-later](LICENSE). Epic Fight is a separate dependency by Yesman and the Epic Fight Team at Antikythera Studios. See [NOTICE](NOTICE) for credits.
