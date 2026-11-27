# Folia validation

Validation date: 2026-11-27. This fork is based on ExcellentCrates upstream commit `d9ba2393a5dc812368379acc907f61a34aabb7bb`.

## Environment

| Component | Tested version |
| --- | --- |
| Server | Folia 1.21.11 build 14, `529aabc` |
| Java | Azul Zulu 21.0.2+13 |
| Build tool | Maven 3.9.9 |
| NightCore | User-supplied Folia-adapted 2.16.4 build; dependency source was kept unchanged |
| Hologram backend | PacketEvents 2.14.0 |
| Storage | SQLite |
| Client | Local offline protocol client, Minecraft 1.21.11 (`minecraft-protocol` 1.68.0) |

The test server listened on localhost and used a separate world and database. No production server was changed.

Dependency SHA-256 values:

- NightCore: `74851057ac00308914efc1eb5fd0b34824462a314db9269a25e97bbc0c64a275`
- PacketEvents: `060087c58ec268eae7dd0eb1f17ac3bea1eaadda1693414141ff64e506091bd7`

## Build and automated tests

With Java 21 and the dependencies available in the local Maven repository:

```text
mvn -o -B clean package
Tests run: 54, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

For a first build, omit `-o` so Maven can resolve dependencies. The NightCore dependency must provide the Folia scheduler interfaces used by this fork.

The tests cover ordered SQL execution and rollback against SQLite, failed-write reporting, dirty-record acknowledgements, deletion retries and recreation, bounded shutdown retries, user snapshots, locale-independent IDs, payment and refund behavior, opening failure cleanup, disconnect close handling, UI session replacement, native dialog action tokens, and hologram lifecycle interleavings.

## Isolated runtime checks

Tests used real Bukkit players, inventory views, Folia schedulers and the SQLite connector. Temporary probe plugins drove repeatable state assertions. Chat and native-dialog response tests used synthetic Bukkit events and `DialogClickResult` objects on the player's scheduler; the protocol client also recorded the resulting inventory and native-dialog packets.

| Scenario | Observed result |
| --- | --- |
| Plugin startup | ExcellentCrates enabled and loaded 8 opening templates. The legacy Bukkit scheduler exception was eliminated. |
| Editor command | The client received the `ExcellentCrates Editor` inventory after `/crates editor`. |
| Chat and native dialog runtime | 24 assertions passed: page 3 and its linked object restored after `#exit`, completion and timeout restored the menu, a new menu cancelled old input, stale view closure did not remove the replacement, per-display action tokens differed, old tokens were rejected, and duplicate current responses ran once. |
| Immediate item-based opening | One key and the last crate item were consumed; one diamond was already present before the opening call returned. |
| Batch opening | Three openings consumed three keys and awarded three diamonds. No active opening remained. |
| Entity ticker and inventory animation | Both completed. Animation had no precharge. Final key, item and opening counts matched. |
| Selectable opening | Confirmation awarded one reward and charged once. Calling completion again did not change either balance. |
| Disconnect during animation | Reconnection retained 93 keys, 7 diamonds and 7 completed openings, with no active opening. |
| World animation across regions | The player teleported 2048 blocks while `simple_roll` ran at the crate. Completion left 92 keys, 8 diamonds and 8 openings. The temporary display item was removed. |
| Packet holograms | The client recorded entity spawn, metadata and destroy packets during render, hide/show, reconnect and region movement. |
| Shutdown with an unfinished selectable opening | The pending opening did not charge or award. The final user snapshot saved marker `654`. ExcellentCratesPool logged shutdown initiated and completed; no plugin exception appeared. |
| Full restart | Crate configuration, 92 keys, 8 diamonds, 8 openings and marker `654` restored. No active opening remained. SQLite `PRAGMA integrity_check` returned `ok`. |

Selected final log evidence:

```text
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

Runtime validation also found and fixed two issues that compilation alone missed: the deprecated `Consumer<BukkitTask>` scheduling overloads and UI runtime disposal before manager menu cleanup. The immediate reward assertion exposed an extra NightCore item-delivery scheduling hop; built-in item rewards now settle directly on the owning player thread.

## Scope

These results cover the versions and scenarios above. They don't certify arbitrary addons, command rewards from external plugins, external economy transactions, MySQL deployments, the ProtocolLib backend, or every Minecraft client/version. PlaceholderAPI-dependent paths were reviewed but weren't exercised with a live PlaceholderAPI installation. Nested native-dialog token rewriting is covered by an automated test; the runtime probe used top-level confirmation dialogs. Hologram races are tested with deterministic lifecycle interleavings; this was not a sustained multi-player load test.

Addons that supply opening providers must support deferred payment. The fork refuses unsupported providers before starting them. External reward commands and economy providers still own their own failure and transaction semantics.

Use a complete server stop and restart. Plugin hot reload is disabled.

## Artifacts

The tested build produces:

| File | Bytes | SHA-256 |
| --- | ---: | --- |
| `ExcellentCrates-6.6.1-folia.jar` | 714887 | `630e816043a5a88da9fe4eca3a9f72eb593e8389d63fcd3ca29c3c53affc1db6` |
| `ExcellentCrates-6.6.1-folia-sources.jar` | 316200 | `28eb039fd10866386b9672f9c0ca92368434a750d0b205a16a0079f21712f4de` |

The main JAR declares `folia-supported: true`, `api-version: 1.21` and a required `nightcore` dependency. Test probes, databases, worlds and local caches are excluded from the release.
