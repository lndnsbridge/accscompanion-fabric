# ACCSVirtualCC Project Handoff

> Historical source handoff retained for economy, ATM, permissions, configuration, and persistence details. This checkout is now ACCS Companion 1.2.0 (`accs_companion`, providing the legacy `accsvirtualcc` ID). Its currency action bar has been replaced by a client HUD, and the client receives server-authoritative balance and keep-inventory state. Resource-pack update loading and the Paper/Velocity project consolidation are still pending. The historical release and live-verification claims below do not describe the current Companion changes.

This document is a transfer brief for continuing ACCSVirtualCC in another project. It combines the product intent, decisions made in the conversation, the implementation visible in this checkout, and the remaining verification work. Treat the source as authoritative if this document and the code diverge.

## Project identity and purpose

- Project/release name: **ACCSVirtualCC** / `[ACCS] VirtualCC x.y.z.jar`.
- Fabric mod ID: `accsvirtualcc`.
- Current checked-in project version: `1.1.0`.
- Target: Minecraft Java 1.21.1, Fabric dedicated server, Java 21; developed for the ACCS/Cobblemon environment.
- The mod began as a persistent virtual Crazy Coin economy and ATM system. It is now intended to be a broader ACCS-authored server tools and commands mod while retaining the VirtualCC economy and its public integration API.
- Server-side only. The player-facing HUD relies on the ACCS resource pack; no client mod is intended. Do not change Crazy Coin issuance, crafting, or trading behavior in other mods.

## Feature summary

### Virtual Crazy Coin economy

- Stores authoritative balances by player UUID as nonnegative SQLite signed 64-bit integers. The HUD is only a visual projection and is capped at 9,999,999; the stored balance is not capped by the HUD.
- Uses transactional balance changes with overflow/negative/insufficient-funds checks and transaction audit rows. SQLite uses WAL and `synchronous=FULL`.
- Provides `EconomyApi` for other ACCS mods: balance lookup, affordability, credit, debit, conditional debit, and balance-change listeners. Consumers should use this API rather than modifying the database.
- Adds one-time economy tables and an additive `keep_inventory_preferences` table to the existing SQLite database. Do not replace or reset `config/ACCS/ACCSVirtualCC.sqlite` during upgrades.
- Crazy Coin deposits and withdrawals are 1:1. Deposits require a configured authentic item template. Withdrawals debit the balance before inserting item stacks and check capacity.

### Crazy Coin identity and deposits

- An administrator holds an authentic Crazy Coin and runs `/virtualcc coin save`.
- Saving adds `ACCSItem:CrazyCoin` to the held stack's custom data while preserving its other custom data, then records the one-count item template in `coinTemplates` in the JSON config. Existing `coinTemplate` is still read for backwards compatibility.
- Multiple distinct templates are supported. Duplicate templates are ignored. Matching requires the same underlying item and matching item components after normalizing the ACCS marker; it does not rely on item names or lore. This was specifically added because a separately spawned copy of the first saved coin was rejected by the earlier exact-template comparison.
- In the deposit view, clicking or shift-clicking a valid coin in the player's inventory deposits it immediately. The player does not drag stacks onto a cursor or into a temporary slot. The deposit view consumes click/drag movement actions and keeps the transaction server authoritative. Invalid items are not consumed; interrupted/closed deposit handling returns remaining contents.
- The current withdrawal helper uses the first decoded saved template (`coinTemplate(...)`) as its output item. Multiple templates are accepted for deposit, but withdrawal does not currently offer a choice of output template.

### ATM blocks and GUI

- Administrators register an existing targeted block; no custom block replaces it. ATM identity is dimension plus exact coordinates and original block ID.
- Right-click and left-click interaction callbacks open the menu for registered ATMs. Unregistered blocks pass through normally. Registered blocks are removed when broken, and periodically checked in loaded chunks for replacement.
- The vanilla-compatible server `ScreenHandler` provides the menu, deposit view, and withdrawal view. It uses locked control slots, server-side authorization checks, and existing item appearance.
- ATM records are persistent and dimension-specific. Permissions and vanilla block/world checks are made when interacting.

### Balance HUD and animation

- Uses Minecraft's native server action bar (`sendMessage(..., true)`) and native `Text.literal` for glyph-only HUD output. This avoids putting Adventure JSON serialization on the tick path.
- The currency display maps digits and comma separators to private-use glyphs, selects a one-to-seven digit spacing glyph, and caps the shown number to `9,999,999`. Balance changes animate smoothly for the configured duration (default 1000 ms), update immediately in storage, retarget from the current visual amount, and end on the capped final value.
- Underwater mode is currently selected when either configured condition is true: the player is submerged in water or has less than maximum air. Both flags default to true. This is the implementation's detection rule; validate it against the live 1.21.1 air-meter behavior if that behavior changes or differs in the ACCS modpack.
- Current mappings in source defaults:
  - Regular digits: U+E003–U+E00B, then U+E119 for 9; regular comma U+E200.
  - Underwater digits: U+E00D for 0 (updated at the user's direction due to the old U+E10F collision), U+E110–U+E118 for 1–9; underwater comma U+E209.
  - Currency spacing: U+E201–U+E207; normal CC icon U+E002; underwater icon U+E208; icon spacing U+E107.
  - Keep-inventory state glyphs found in the supplied ACCS pack: U+E00E on and U+E00F off. The HUD prepends +8 px (`U+E104`), status icon, then -133 px (`U+E108`, `U+E10D`, `U+E10F`) to preserve the currency's original position. The pack's font provider and bitmap were inspected for these assignments.
- HUD refresh is configurable (default 20 ticks), balance changes and underwater transitions trigger refresh, and repeated identical action bar strings are suppressed. A HUD exception is logged and disables the failing HUD updates until `/virtualcc reload`.

### Personal keep inventory

- `/keepinv` toggles a persistent UUID-specific preference; there is no preference until the player toggles, in which case vanilla's `keepInventory` gamerule is followed.
- The action bar includes the on/off resource-pack glyph alongside the existing currency HUD.
- Config `keepInventoryWhitelist` keeps matching namespaced item IDs even when the player's setting is off. `keepInventoryBlacklist` forces matching items to drop and wins over the whitelist and keep-inventory state. The rules cover inventory, armor, and offhand.
- Mixin death handling temporarily removes retained stacks while vanilla curse-of-vanishing and drop logic runs, then restores the retained stacks. Respawn copying preserves retained inventory. An explicit personal toggle also adjusts experience behavior: enabled keeps experience; disabled follows vanilla drop calculation. Whitelist/blacklist rules affect items, not experience.
- This death behavior has unit-level precedence coverage, but it has **not** been verified through a live death/respawn cycle in Minecraft. In particular, test Curse of Vanishing, global gamerule on/off, player toggle on/off, whitelist, blacklist precedence, and XP.

### Commands

| Command | Purpose |
| --- | --- |
| `/keepinv` | Toggle personal keep-inventory preference. |
| `/virtualcc` | Show own balance. |
| `/virtualcc balance [player]` | Show own or target balance; target may be an online name, cached offline name, or UUID. |
| `/virtualcc admin add <player> <amount>` | Add an exact positive integer amount. |
| `/virtualcc admin remove <player> <amount>` | Remove an exact positive amount if affordable. |
| `/virtualcc admin set <player> <amount>` | Set a nonnegative exact integer amount. |
| `/virtualcc atm add` | Register the block the executing player is targeting. |
| `/virtualcc atm remove` | Remove the targeted ATM registration. |
| `/virtualcc atm list` | List dimension and coordinates for registered ATMs. |
| `/virtualcc coin save` | Save the held item as an additional valid Crazy Coin template. |
| `/virtualcc reload` | Reload the JSON config; invalid config is rejected without replacing active settings. |

ATM target commands require an in-game player. Admin balance changes and balance reads support console where a player target can be resolved. Offline name lookup uses the local `usercache.json`; UUID input is the durable unambiguous option.

### Permissions

LuckPerms-compatible Fabric permissions API (`me.lucko:fabric-permissions-api`) is included. Wildcard `accsvirtualcc.*` is checked explicitly.

| Node | Use / default behavior |
| --- | --- |
| `accsvirtualcc.balance` | View own balance; enabled by default. |
| `accsvirtualcc.atm.use` | Open/use ATM; enabled by default. |
| `accsvirtualcc.atm.deposit` | Deposit physical coins; enabled by default. |
| `accsvirtualcc.atm.withdraw` | Withdraw coins; enabled by default. |
| `accsvirtualcc.atm.manage` | Add/remove/list ATMs; operator fallback. |
| `accsvirtualcc.keepinv` | Toggle own preference; enabled by default. |
| `accsvirtualcc.admin` | Modify balances and save coin templates; operator fallback. |
| `accsvirtualcc.reload` | Reload config; operator fallback. |
| `accsvirtualcc.*` | Explicit wildcard for all VirtualCC permissions. |

Recheck permission behavior with the exact LuckPerms-compatible mod installed on the target server, particularly wildcard grants and command-source/operator fallback.

## Configuration and persistence paths

All live files belong under the existing `config/ACCS/` directory:

- `ACCSVirtualCC.json` — generated defaults and runtime settings, including HUD, glyph mappings, coin template strings, GUI text, ATM feedback, and keep-inventory item lists.
- `ACCSVirtualCC.sqlite` — balances, ATM registrations, transaction log, and personal keep-inventory overrides.

The JSON config is created on first run. A malformed config is preserved and startup/reload reports an error rather than silently overwriting it. `keepInventoryWhitelist` and `keepInventoryBlacklist` take namespaced item IDs, for example `minecraft:diamond`.

Do not commit production SQLite/config files, replace them with defaults, or delete them during release staging. Back up the SQLite DB before any schema or migration change.

## Source map

- `src/main/java/dev/accs/virtualcc/VirtualCC.java` — mod initialization, commands, ATM interactions, economy orchestration, HUD/animation, item-template matching, keep-inventory integration.
- `src/main/java/dev/accs/virtualcc/VirtualConfig.java` — defaults, config validation/loading, coin template decoding, currency/status glyph rendering.
- `src/main/java/dev/accs/virtualcc/VirtualScreenHandler.java` — ATM menu, deposit/withdraw flows and locked GUI interactions.
- `src/main/java/dev/accs/virtualcc/VirtualMessages.java` — MiniMessage-to-native-Text conversion and user feedback.
- `src/main/java/dev/accs/virtualcc/EconomyApi.java` — stable static API for other ACCS mods.
- `src/main/java/dev/accs/virtualcc/data/EconomyStore.java` — SQLite schema and transactional persistence.
- `src/main/java/dev/accs/virtualcc/KeepInventoryPolicy.java` — pure keep/drop precedence rule.
- `src/main/java/dev/accs/virtualcc/mixin/PlayerEntityMixin.java` — death drops and experience-drop behavior.
- `src/main/java/dev/accs/virtualcc/mixin/ServerPlayerEntityMixin.java` — retained inventory and XP on respawn.
- `src/main/resources/accsvirtualcc.mixins.json`, `fabric.mod.json` — mixin and Fabric metadata.
- `src/test/java/...` — economy persistence/concurrency tests, HUD glyph tests, keep-inventory policy tests, and Adventure serializer runtime smoke test.

## Runtime crash history

The reported 1.0.0 server crash was `NoClassDefFoundError: net/kyori/adventure/text/serializer/json/JSONComponentSerializer` during HUD tick rendering. `GsonComponentSerializer` references the JSON serializer module, but the module was absent from the runtime JAR because the dependency was only transitive and Loom's include packaging did not bundle it. The build now explicitly includes `adventure-text-serializer-json` and related Adventure runtime modules, runs a serializer smoke test, and inspects the remapped JAR for the required nested JSON serializer class. HUD rendering also uses native Minecraft `Text.literal` for glyph output, and rendering exceptions are logged and disable HUD updates until reload rather than escaping the tick loop.

## Build and release

- Gradle Loom 1.10.5; Fabric Loader 0.17.2; Fabric API `0.116.6+1.21.1`; Yarn `1.21.1+build.3`; Java release/toolchain 21.
- The release task emits the remapped runtime jar, not the dev jar, with `[ACCS] VirtualCC x.y.z.jar` naming.
- Last recorded successful build used:

  ```powershell
  $env:GRADLE_USER_HOME='C:\Users\londo\.gradle'
  .\gradlew.bat check remapJar --offline --no-daemon
  ```

- Last recorded release was `[ACCS] VirtualCC 1.1.0.jar`. `check` reported economy persistence/concurrency, HUD glyph, keep-inventory policy, Adventure serializer smoke, and packaged runtime dependency checks passed. This is build/unit evidence only; it is not live server verification.
- A copy was staged in `C:\Users\londo\iCloudDrive\ChatGPT Sync`. The configured UNC path was inaccessible in that release session. Verify current copy and synchronization before treating it as available on another machine.
- `ChatGPT Sync` is only a JAR collection. The mod has not been installed into the live server's `mods/` directory, and no server restart/live activation was performed.

## Development history and decisions to preserve

1. Initial scope was a persistent virtual Crazy Coin balance, 1:1 physical deposits at admin-designated ATMs, glyph-only action bar with animation and underwater mapping, permissions, commands, API, SQLite persistence, and safe remapped JAR release.
2. Authentic coin handling was changed from a presumed hardcoded item to an administrator-saved held-item template. User asked why spawned duplicates weren't accepted; implementation then allowed multiple templates and component-based duplicate matching with the `ACCSItem:CrazyCoin` marker normalized during comparison.
3. Deposit UX was changed to immediate server-side deposit when a coin stack is clicked in the deposit GUI, with normal cursor/item movement locked.
4. ATM withdrawals were added in a later request. User chose hidden transaction metadata on withdrawn coins while preserving visual appearance. Current withdrawal code inspected here copies the configured coin template; it does not visibly add a distinct per-withdrawal transaction ID. Confirm whether that past requirement is satisfied in the intended item format before extending the feature.
5. Resource-pack investigation found the keep-inventory bitmap and existing signed space provider. The user directed U+E00D for the underwater zero glyph after a U+E10F conflict was identified. Do not restore U+E10F as that zero mapping.
6. A later feature expansion made `/keepinv`, item whitelist/blacklist, and HUD status glyph part of the mod's scope. This is now reflected in version 1.1.0 and the mod metadata description.

## Known gaps / next verification

Before treating this as production-ready, run a dedicated 1.21.1 Fabric server with the ACCS resource pack and relevant claim/protection/permissions mods. Verify:

1. Mixins load at startup and the server stays up; test keep-inventory death/respawn on/off against the vanilla gamerule, item whitelist/blacklist precedence, Curse of Vanishing, and XP.
2. `/keepinv` survives logout/restart, gives correct feedback, and updates the action bar glyph without shifting the currency HUD. Verify the actual air/bubble HUD transition underwater and with Water Breathing/depleted air.
3. Deposits with valid saved items: click, shift-click, invalid item, stack size 64, inventory-full/partial capacity, GUI close, rapid click, and disconnect paths; verify no item/balance duplication or loss.
4. Withdrawals use the intended saved coin template and preserve the agreed hidden metadata while looking identical under the resource pack. Test insufficient balance and full inventory.
5. Left/right ATM access and protection/claim interaction on actual server mods; registration invalidation after block replacement and dimension persistence after restart.
6. Admin/offline commands, wildcard and operator permission fallbacks, API calls/listener behavior, and startup/reload when config/database is missing or malformed.
7. Compare the current JAR byte-for-byte with the copy in ChatGPT Sync and verify UNC/iCloud synchronization when accessible. Do not install or restart the live server unless separately authorized.

No player-to-player transfers, shops, or other unrequested virtual currency systems are part of the current feature set.
