# Folia validation

Validation date: 2026-11-27. Release `6.6.1-folia.2` follows NightCore 2.16.7 and is based on ExcellentCrates upstream commit `d9ba2393a5dc812368379acc907f61a34aabb7bb`.

## Environment

| Component | Tested version |
| --- | --- |
| ExcellentCrates | `6.6.1-folia.2` |
| Server | Folia 1.21.11 build 14, `529aabc` |
| Java | Azul Zulu 21.0.2+13 |
| Build tool | Maven 3.9.9 |
| NightCore runtime | Official [Modrinth 2.16.7](https://modrinth.com/plugin/nightcore/version/2.16.7), version ID `HwbIRRCo` |
| NightCore build dependency | `su.nightexpress.nightcore:main:2.16.7` and its modules from the official NightExpress Maven repository |
| Hologram backend | PacketEvents 2.14.0 |
| Storage | SQLite |
| Client | Local offline protocol client, Minecraft 1.21.11 (`minecraft-protocol` 1.68.0) |

The test server listened on `127.0.0.1:25586` and used a separate world and database. The 2.16.4 test configuration was retained for the upgrade checks. No production server was changed, and the local NightCore source repository was kept unchanged.

Dependency SHA-256 values:

- NightCore runtime JAR: `645c643635ef0add0e38fa82cf6609a2350b5ea28e257ab2fc93a017864bc301`
- NightCore Maven `main` module: `4afa2dbd61f0a099e22f9cc8516dcee6f8dfc6690cd29b1e0105ced4c03e1ea9`
- PacketEvents: `060087c58ec268eae7dd0eb1f17ac3bea1eaadda1693414141ff64e506091bd7`

The standalone NightCore runtime includes several modules. Its 849 shared classes matched the resolved `main`, `bridge`, `utils`, `paper` and `spigot` 2.16.7 Maven modules byte for byte. The runtime JAR also matched the SHA-1 published by Modrinth (`66cc35dcbc6dcb2b8ee56b70a44252bd95e4baad`).

## Changes for NightCore 2.16.7

NightCore 2.16.7 remakes ItemBridge. The fork now uses `ItemBridgeProvider`, `BukkitItem`, provider IDs and `AdaptedItemCodec`. All crate, key, reward and cost-icon saves use the dispatching item codec so the provider ID is written with its data.

The bundled NightCore ExcellentCrates provider calls a newer `ExcellentCratesAPI` that isn't present in this 6.x fork. The isolated test reproduced a `NoClassDefFoundError` when identifying an ordinary item. `CratesItemBridge` now registers a provider backed by the fork's existing crate and key managers. It respects NightCore's disabled-provider setting and unregisters its own provider during shutdown.

Existing `Provider/Data` item records and old `Type/ItemTag` or `Type/Tag` records remain readable. Legacy `excellentcrates_crate`, `excellentcrates_key` and prefixed `excellentcrates` references are migrated to the current `excellent_crates` representation. Missing-provider item records retain their serialized data when an editor save rewrites the reward list. Their previews remain invalid until the provider is available again.

Name and description dialogs use provider IDs to decide whether the item's name or lore can be replaced. The same condition is checked when applying the response.

## Build and automated tests

With Java 21 and the dependencies available in the local Maven repository:

```text
mvn -o -B clean package
Tests run: 69, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

For a first build, omit `-o` so Maven can resolve dependencies.

The suite includes 15 item-bridge cases for NBT/data-version retention, provider and amount round trips, missing-provider recovery, legacy crate/key references, shared-provider serialization, provider disablement and disposal. The other 54 tests cover ordered SQL transactions and rollback, dirty-record acknowledgements, deletion and shutdown retries, user snapshots, payment/refunds, opening cleanup, UI sessions, dialog action tokens and hologram lifecycle interleavings.

The main JAR's version is `6.6.1-folia.2`; it declares `folia-supported: true`, `api-version: 1.21` and a required `nightcore` dependency. All 199 Java files in the source JAR matched the working source files. Neither JAR contains temporary probes, databases, worlds or a bundled NightCore implementation.

## Isolated runtime checks

These checks were rerun with the official NightCore 2.16.7 runtime JAR and the release JAR listed below. They use real Bukkit players, inventory views, Folia schedulers and the SQLite connector. Temporary probe plugins drive repeatable assertions. Chat and native-dialog responses use synthetic Bukkit events and `DialogClickResult` objects on the player's scheduler; the protocol client records the resulting inventory and native-dialog packets.

| Scenario | Observed result |
| --- | --- |
| Startup and upgrade | NightCore 2.16.7 and ExcellentCrates `6.6.1-folia.2` enabled. Existing crates, keys and rewards loaded; 8 opening templates loaded. |
| Item bridge and editor dialogs | 22 assertions passed for ordinary item detection, disk save/read with material and amount preserved, legacy NBT and key references, crate/key provider IDs and amounts, old configuration validity, and name/description/item dialog creation. The name dialog became active and was explicitly closed before the next probe. |
| Editor command | The client received the `ExcellentCrates Editor` inventory after `/crates editor`. |
| Chat and native dialog runtime | 24 assertions passed, including page/link restoration, timeout, replacement menus, stale closures, unique per-display action tokens, stale-token rejection and one-time response dispatch. |
| Immediate item-based opening | One key and the last crate item were consumed; one diamond was present before the opening call returned. |
| Batch opening | Three openings consumed three keys and awarded three diamonds. No active opening remained. |
| Entity ticker and inventory animation | Both completed. The animation had no precharge. Key, item and opening counts matched. |
| Selectable opening | Confirmation awarded one reward and charged once. Repeated completion did not change either balance. |
| Disconnect during animation | The pending animation did not precharge. After reconnect and the next world opening, counts were 92 keys, 8 diamonds and 8 completed openings. |
| World animation across regions | The player teleported 2048 blocks while `simple_roll` ran at the crate. Completion left 92 keys, 8 diamonds and 8 openings. The temporary display item was removed. |
| Packet holograms | The packet backend was active; render, hide/show, reconnect and region movement ran. The client recorded entity spawn, metadata and destroy packets. |
| Shutdown with an unfinished selectable opening | The pending opening did not charge or award. ExcellentCratesPool logged shutdown initiated and completed. The server exited with code 0. |
| Full restart | Configuration, 92 keys, 8 diamonds, 8 openings and shutdown marker `654` restored. No active opening remained. The 22 item assertions passed again. Both databases returned `ok` from `PRAGMA integrity_check`; the server then stopped with exit code 0. |

Selected final log evidence:

```text
[nightcore] Enabling nightcore v2.16.7
[ExcellentCrates] Enabling ExcellentCrates v6.6.1-folia.2
ITEM217_PROBE COMPLETE assertions=22
UI_PROBE RESULT PASS assertions=24 passed=24 failed=0
OPENING_PROBE COMPLETE keys=93 diamonds=7 openings=7
OPENING_PROBE region teleport=true
OPENING_PROBE PASS world animation across regions keys=92
OPENING_PROBE PASS world animation across regions diamonds=8
OPENING_PROBE PASS world animation display entity removed
OPENING_PROBE READY_FOR_STOP keys=92 openings=8
ExcellentCratesPool - Shutdown completed.
OPENING_PROBE PASS restart or reconnect keys=92
OPENING_PROBE PASS restart or reconnect diamonds=8
OPENING_PROBE PASS restart openings=8
OPENING_PROBE PASS shutdown final snapshot marker=654
```

The final validation and restart logs contain no errors or exceptions. The full validation client recorded 10 inventory-open packets and 3 dialog-display packets. Earlier diagnostic runs exposed the bundled provider linkage failure and probe setup issues; the final runs above were made after their correction. Probe-only language-registration warnings came from constructing test cost handlers after plugin enable.

## Scope and upgrade

These results cover the versions and scenarios above. They don't certify arbitrary addons, external command rewards, external economy transactions, live third-party custom-item plugins, MySQL, the ProtocolLib backend, or other Minecraft client/server versions. Custom-item configuration tests use a controlled provider. PlaceholderAPI-dependent paths weren't exercised with a live PlaceholderAPI installation. Nested dialog token rewriting has an automated test; runtime response tests use top-level confirmation dialogs. This was not a sustained multi-player load test.

Addons that supply opening providers must support deferred payment. External reward commands and economy providers own their own failure and transaction semantics. Addons compiled against NightCore's removed item APIs need corresponding updates.

Back up the plugin configuration, fully stop the server, replace the old ExcellentCrates and NightCore JARs, then start it again. Keep the backup for a downgrade because legacy crate/key references are migrated. Plugin hot reload is disabled.

The earlier [v6.6.1-folia.1 release](https://github.com/ColdTearsYY/ExcellentCrates-folia/releases/tag/v6.6.1-folia.1) used a user-supplied NightCore 2.16.4 build; its validation is preserved in that tagged revision.

## Artifacts

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `ExcellentCrates-6.6.1-folia.2.jar` | 722598 | `8bc9a1145a9793fbbaec8f235f3df1ed55e84e8952a7376ab1b2b613e3918b00` |
| `ExcellentCrates-6.6.1-folia.2-sources.jar` | 318344 | `79f08c3563c94e5379ab182859e86347d11e59d3b032c884c2490806e72e07e0` |
