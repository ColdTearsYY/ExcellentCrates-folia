# Folia validation

Validation date: 2026-11-29. Release `6.6.1-folia.3` repairs legacy message parameters and adds content reload on Folia. It retains the NightCore 2.16.7 item bridge introduced in `folia.2`. Upstream base: `d9ba2393a5dc812368379acc907f61a34aabb7bb`.

## Environment

| Component | Tested version |
| --- | --- |
| ExcellentCrates | `6.6.1-folia.3` |
| Server | Folia 1.21.11 build 14, `529aabc` |
| Java / Maven | Azul Zulu 21.0.2+13 / Maven 3.9.9 |
| NightCore | Official [2.16.7](https://modrinth.com/plugin/nightcore/version/2.16.7), Modrinth ID `HwbIRRCo`; official Maven modules for compilation |
| Hologram backend | PacketEvents 2.14.0 |
| Storage | SQLite |
| Clients | Two local offline Minecraft 1.21.11 protocol clients, `minecraft-protocol` 1.68.0 |

The test server listened on `127.0.0.1:25586` with a separate world and database. The production server and the local NightCore source repository were left unchanged. The tested candidate has the SHA-256 recorded under Artifacts.

The preceding release verified that the standalone NightCore runtime's 849 shared classes matched the resolved Maven modules byte for byte. Its published SHA-1 is `66cc35dcbc6dcb2b8ee56b70a44252bd95e4baad`. This release uses the same dependency.

## Message repair

NightCore's old-tag parser accepts double-quoted tag arguments. Existing Chinese messages also used single-quoted arguments such as `<sound:'block_note_block_bell'>`, which appeared in the message body. Files already named `lang_*.yml` had skipped NightCore's old filename migration.

The repair covers message fields in both `messages_*.yml` and `lang_*.yml`. It converts legacy sound, output, prefix and placeholder parameters to the current first-line options, retains the message body and existing modern options, and preserves the first original file as `.legacy-tags.backup`. Repeated migration leaves an unchanged file untouched. Default sound volume and pitch follow NightCore's `0.8` and `1.0` values. The bundled Chinese, Traditional Chinese and Spanish resources use the current syntax.

Reward broadcasts render their message snapshot on the opening player's thread, then send text and sound on each recipient's entity scheduler.

## Content reload

Use `/crates reload` after installing the release with a full server restart. Reload covers language, common configuration, crates, keys, rewards, menus, animations and holograms.

The gate pauses new operations and allows existing openings and accepted immediate callbacks to drain for up to 30 seconds. Cleanup runs on each player's owner thread. Old UI callbacks carry a generation token and expire when content is replaced. Queued immediate tasks count toward the drain; execution or entity retirement releases each task once. Player/user managers, data managers, ordered SQL queues and database connections remain alive across content reload.

Malformed YAML, unsaved editor changes, installed ExcellentCrates addons and changes to `Database.*`, `UserData.*`, `Data.*` or command aliases reject the request before module replacement. Close editors and wait for `Crate.SaveInterval` before editing YAML. Those startup settings, addons and JAR replacements require a full restart. Use this plugin's reload command rather than Bukkit server reload or plugin unload tools.

A 30-second drain timeout cancels the request and resumes the existing configuration with its active opening. Unexpected errors during cleanup or module replacement pause crate operations; the administrator must fix the logged problem and restart. There is no transaction rollback guarantee after module replacement begins.

## Build and automated tests

```text
mvn -o -B clean package
Tests run: 87, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

The build used Java 21. Omit `-o` on a first build so Maven can resolve dependencies.

The 18 new tests cover reload state and generation transitions, running and queued callbacks, task retirement, atomic command admission, strict YAML/startup-setting checks, and message migration including backups and idempotence. The previous 69 tests remain in the suite and cover item serialization/providers, SQL transactions and rollback, dirty acknowledgements, shutdown handling, user snapshots, payment/refunds, opening cleanup, UI sessions, dialog tokens and hologram lifecycle.

All 203 Java files in the source JAR matched the working sources byte for byte. The main JAR declares `6.6.1-folia.3`, `folia-supported: true` and required `nightcore`. It contains no test probes, databases or bundled NightCore implementation.

## Runtime checks with folia.3

Temporary probe plugins drive real Bukkit players and Folia schedulers. Protocol clients record the resulting inventory, dialog, text, sound and entity packets. The UI regression probe uses synthetic Bukkit chat events and `DialogClickResult` responses on the player's scheduler; these checks are distinct from manual client interaction.

| Scenario | Observed result |
| --- | --- |
| Existing language migration | Restored an original Chinese `lang_cn.yml` with old tags, started the final JAR, and observed conversion to modern sound options with volume `0.8` and pitch `1.0`. |
| Editor and native dialog during reload | Both were visible before reload and closed afterward. Player key balance, reward inventory, opening count and persistent manager identities remained unchanged. |
| Inventory animation during reload | Reload waited for roulette to finish. One key was charged, one diamond awarded and the count increased once. Repeated reload requests and new openings were rejected while draining. |
| Accepted immediate work | Global, player and location tasks queued immediately before reload all executed exactly once. |
| Held keys | Three held keys were delivered after resume; the hold map was empty and the expected balance remained correct. |
| Unsaved editor change | A dirty crate caused reload cancellation. The gate returned to running and the original crate instance remained active. |
| Unfinished selectable opening | After 30 seconds the reload was cancelled. Service resumed and the opening remained present until the probe abandoned it. |
| Malformed nested YAML | An unterminated flow sequence was refused. The bad file remained unchanged, the old configuration stayed active and another opening succeeded. After restoring valid files, reload succeeded. |
| Database setting change | Changing `Database.Type` from SQLite to MySQL was refused with a restart-required message. The existing SQLite connection remained usable for another opening. |
| Language switching | Chinese → English → Chinese applied through `/crates reload`; subsequent broadcasts used the selected language. |
| Cross-region broadcast | Opener at `(-3.5, -60, -9.5)` and receiver at `(2048.5, 80, 2048.5)` both received Chinese text without the old sound tag and bell packets with volume `0.8`, pitch `1.0`. Each recorded 7 bell packets over the run. |
| Hologram replacement | The opener recorded 39 text-display spawns and 36 corresponding destroys across reloads. At most 3 text displays were present at once; the final 3 formed the current hologram until disconnect. The distant viewer's original 3 displays were destroyed. |
| UI regression after repeated reloads | 24/24 assertions passed for menu/link restoration, chat timeout, stale closures, unique dialog tokens, stale-token rejection and one-time response dispatch. |
| Normal shutdown | The final run saved a snapshot of 97 keys, 6 diamonds and 18 openings. The server exited with code 0. |
| Full restart | 97 keys, 6 diamonds and 18 openings restored; held keys remained empty. Another `/crates reload` succeeded, followed by a normal stop with exit code 0. Both ExcellentCrates and NightCore SQLite databases returned `ok` from `PRAGMA integrity_check`. |

The final validation run contained no plugin errors or stack traces. Probe-created cost entries emitted `KeyCostOptionsDialog` language-registration warnings because they constructed an editor dialog after enable. The test harness initially stopped on Windows console encoding; its log reader was corrected and the complete suite then passed. Chinese content was verified from UTF-8 protocol packet logs.

## Previous release coverage and limits

The [folia.2 validation record](https://github.com/ColdTearsYY/ExcellentCrates-folia/blob/v6.6.1-folia.2/docs/folia-validation.md) preserves the preceding release's 22 item bridge checks and full immediate, batch, selectable, disconnect, world-animation, shutdown and restart scenarios. Those observations belong to `folia.2`; the table above identifies what was exercised with `folia.3`.

Live third-party item plugins, external economy transactions, arbitrary addons, MySQL, the ProtocolLib backend, PlaceholderAPI integration and sustained multiplayer load still need environment-specific testing. The isolated suite uses SQLite and PacketEvents. External reward commands and economy providers own their transaction semantics. Addons must support the fork's deferred payment model and current NightCore APIs; installing addons requires full restarts for configuration changes.

Back up configuration and data before upgrading. Fully stop the server, replace the ExcellentCrates JAR, retain official NightCore 2.16.7, and start again. Keep migration backups for downgrades. Subsequent supported content changes can use `/crates reload`.

## Artifacts

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `ExcellentCrates-6.6.1-folia.3.jar` | 747636 | `5c0876a3ec750121158eb472f4e4d73d7fbbdfb8853ca448b1e8f382c0dce637` |
| `ExcellentCrates-6.6.1-folia.3-sources.jar` | 328412 | `cfb9c05ff35eb3ba8d510248d0d7bc900cc29edc70f8edb16bc9a30233d1db59` |
