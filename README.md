# About
<div align="center">
  <img src="https://nightexpressdev.com/excellentcrates/header.png">

<a href="https://discord.gg/EwNFGsnGaW"><img src="https://img.shields.io/discord/903053383475277844?style=for-the-badge&label=Discord&color=%2333a8ff"></a>
<a href="https://ko-fi.com/nightexpress"><img src="https://img.shields.io/badge/donate-%E2%9D%A4%EF%B8%8F_to_support-dff33?style=for-the-badge"></a>
<a href="https://nightexpressdev.com/excellentcrates/"><img src="https://img.shields.io/badge/wiki-documentation-ff9c33?style=for-the-badge"></a>

  ![](https://repo.nightexpressdev.com/api/badge/latest/releases/su/nightexpress/excellentcrates/ExcellentCrates?color=40c14a&name=ExcellentCrates&prefix=v)

**ExcellentCrates** is a lightweight, feature rich and highly customizable crates plugin.

<img src="https://nightexpressdev.com/img/excellentcrates/crate_editor.gif"><img src="https://nightexpressdev.com/img/excellentcrates/gui_opening.gif">
<img src="https://nightexpressdev.com/img/excellentcrates/block_opening.gif"><img src="https://nightexpressdev.com/img/excellentcrates/promo_crate_preview.gif">
<img src="https://nightexpressdev.com/img/excellentcrates/selective_opening.gif">
</div>

## Features
- [**GUI Editor**](https://nightexpressdev.com/excellentcrates/editor-gui/). Manage your crates, rewards and keys right in game!
- [**Custom Item Support**](https://nightexpressdev.com/excellentcrates/hooks/custom-items/). Supports custom item plugins, such as Nexo, ItemsAdder, Oraxen, ExecutableItems, MMOItems, etc.
- [**Built-in Holograms**](https://nightexpressdev.com/excellentcrates/hooks/holograms/). Display custom holograms above crate blocks!
- [**Particle Effects**](https://nightexpressdev.com/excellentcrates/crates/placement#particle-effects). Display amazing particles around crate blocks!
- [**Crate Items**](https://nightexpressdev.com/excellentcrates/crates/appearance/). Give crates directly to player's inventories!
- [**Crate Blocks**](https://nightexpressdev.com/excellentcrates/crates/placement). Create crate zones by linking crates with any blocks!
- [**Physical Keys**](https://nightexpressdev.com/excellentcrates/keys/setup/). Give crate keys directly to player's inventories!
- [**Virtual Keys**](https://nightexpressdev.com/excellentcrates/keys/virtual-keys/). Keep crate keys as virtual to prevent sharing, trading or selling them!
- [**Custom Previews**](https://nightexpressdev.com/excellentcrates/crates/previews/). Create custom and unique preview GUI for every crate!
- [**Custom Openings**](https://nightexpressdev.com/excellentcrates/crates/openings/). Crate custom and unique opening GUI for every crate!
- [**Milestones**](https://nightexpressdev.com/excellentcrates/crates/milestones/). Reward players for opening certain amount of a crate in a row!
- Mass Open. Open all your crate keys in a single click!
- [**Open Cooldown**](https://nightexpressdev.com/excellentcrates/crates/open-cooldown/). Set per player open cooldown for a crate!
- [**Open Cost**](https://nightexpressdev.com/excellentcrates/crates/open-cost/). Set per player currency cost to open a crate!
- [**Permission Requirements**](https://nightexpressdev.com/excellentcrates/crates/open-permission/). Assign permission requirement to a crate!
- [**Key Requirements**](https://nightexpressdev.com/excellentcrates/crates/key-requirements/). Assign multiple key requirements to the same crate!
- Pushback. Push players away from a crate block if they don't met the requirements!
- [**Rarities**](https://nightexpressdev.com/excellentcrates/rewards/rarity-weights/). Split your rewards by rarity affecting their roll chance!
- [**Weights**](https://nightexpressdev.com/excellentcrates/rewards/rarity-weights/). Balance your reward's and rarity's chances with auto-scalable weight system!
- Selectable Rewards. Select rewards from a crate with no gambling!
- [**Reward Types**](https://nightexpressdev.com/excellentcrates/rewards/setup/). Create Item or Command rewards!
- [**Reward Items**](https://nightexpressdev.com/excellentcrates/rewards/setup#setup-item-reward). Bundle up to 27 custom items per Item Reward!
- [**Reward Commands**](https://nightexpressdev.com/excellentcrates/rewards/setup#setup-command-reward). Bundle unlimited amount of commands per Command Reward!
- [**Reward Permissions**](https://nightexpressdev.com/excellentcrates/rewards/permissions/). Prevent players from receiving a reward if they do/don't have certain permissions!
- Reward Broadcast. Broadcast a custom message when player received certain reward(s)!
- [**Reward Limits**](https://nightexpressdev.com/excellentcrates/rewards/roll-limits/). Limit how many times a reward can be rolled out on global and/or per-player basis!
- Reward Logs. Log all reward rolls in a dedicated log file!
- [**PlaceholderAPI**](https://nightexpressdev.com/excellentcrates/hooks/placeholder_api/) Support!

## System Requirements
- Server software: Folia 1.21.11 (Java 21 or above). The isolated runtime checks used Folia build 14.
- Required dependency: NightCore 2.16.7. Release `6.6.1-folia.3` uses its new ItemBridge API. Download [NightCore 2.16.7](https://modrinth.com/plugin/nightcore/version/2.16.7) and see [validation details](docs/folia-validation.md).
- Optional dependencies: PacketEvents or ProtocolLib for crate holograms. Runtime checks used PacketEvents 2.14.0.
- Built-in menus, chat input and native dialogs use this fork's player-owned session runtime. Native dialog actions receive a unique token on each display, so late responses cannot act on a replacement dialog.
- Openings charge at completion. Built-in item rewards are delivered on the same player thread. Unfinished openings are abandoned on disconnect and shutdown.
- SQL writes use an ordered queue with checked transactions, revision-aware acknowledgements and a bounded shutdown drain.
- Use `/crates reload` for supported configuration and content changes. Active openings may finish for up to 30 seconds; the reload then closes old plugin interfaces and rebuilds content while retaining player data and database connections. See the reload rules below.
- Validation: Java 21 clean packaging and 87 automated tests. Runtime scenarios and their release versions are listed in [tested scenarios and limits](docs/folia-validation.md).
- Upgrade: back up the plugin configuration, fully stop the server, replace the old ExcellentCrates and NightCore JARs, then start it again. Existing item data is read automatically; legacy crate/key references and old message tags are migrated on load. Changed language files retain a `.legacy-tags.backup` copy. Keep backups for a downgrade.

- Forge Supported: No

## Configuration reload

After installing this release with a full restart, `/crates reload` applies language, common configuration, crate/key definitions, rewards, menus, animations and holograms. Reward broadcasts send text and sound on each recipient's Folia thread. Existing `messages_*.yml` and `lang_*.yml` files are repaired automatically when they contain legacy message parameters such as `<sound:'block_note_block_bell'>`.

Close editors and let pending edits save before changing YAML files. A reload rejects malformed YAML, unsaved editor changes and changes to `Database.*`, `UserData.*`, `Data.*` or command aliases. Those startup settings and installed ExcellentCrates addons require a full restart. Replacing plugin JARs also requires a full restart; use the plugin's `/crates reload` command for supported content changes.

During a reload, new crate operations pause and existing openings can settle. If an opening or callback is still active after 30 seconds, the request is cancelled and the old configuration continues running. Once the switch starts, an unexpected failure leaves crate operations paused; fix the logged problem and restart the server. This release does not promise rollback after a partial module replacement.

## Links
- [SpigotMC](https://spigotmc.org/resources/48732/)
- [Hangar](https://hangar.papermc.io/NightExpress/ExcellentCrates)
- [Modrinth](https://modrinth.com/plugin/excellentcrates)
- [Documentation](https://nightexpressdev.com/excellentcrates/)
- [Developer API](https://nightexpressdev.com/excellentcrates/developer-api/)

## Donate
If you like my work or enjoy using my plugins, feel free to [Buy me a coffee](https://ko-fi.com/nightexpress) :) Thank you! 🧡