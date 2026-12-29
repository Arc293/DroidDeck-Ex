# Port scope and validation

DroidDeck-Ex is based on [DroidDeck 26ae2591](https://gitlab.com/droiddeck/DroidDeck/-/commit/26ae2591218b014c0e00c2bafdc3c2278477ab93). The Hubcap client, parsers, token storage, catalog filtering, metadata cache, file journal, backup service, file providers and associated tests are adapted from [Arc293/GameNative-Ex 51fb0a8](https://github.com/Arc293/GameNative-Ex/tree/51fb0a838a1f38f603e9cd8f8c5109da454202eb/app/src/main/java/app/gamenative/ex) under GPLv3. See [LICENSE](../LICENSE).

## Integration

GameNative supplies its own automatic setup. GameNative-Ex adds controls for switching between that setup and manual fixes, including restoration of tracked originals. DroidDeck uses Steam and Proton for Steam games. Its AutoComponents feature handles Windows dependencies. GameIdentifier recognizes names such as Goldberg when identifying a game. Neither feature installs Goldberg or runs Steamless. This port leaves the normal DroidDeck launch path in place and offers manual fixes separately.

DroidDeck remains responsible for authentication, entitlement checks, platform and language selection, download scheduling, Steam registration and launching. Imported manifests are validated by the native Steam parser and stored in private app data. Imports parse a restricted metadata grammar without evaluating Lua. Only depot and build IDs are copied into queued install selections. Refreshing a registration cannot change those queued IDs. Verification uses the currently registered version, which may differ from the installed version after a refresh.

The catalog and per-game tools use the existing Compose dialogs, tabs, action rows and theme. The Downloads queue serializes exports and installs for the same app. Other games can run in parallel. The file journal guards manual changes and restores against simultaneous installs. Backups and downloaded files are local. Preserve important saves independently before uninstall.

## Differences from GameNative-Ex

- Only Steam-authorized depots and versions are available. There is no separate provider-only install or GameNative container setup. No Steam account or cloud entitlement is synthesized.
- Clean downloads currently use app-private or app-specific external storage and the public Steam branch. Other local folder selection and branch picking remain open. The native exporter materializes supported symlinks as copies.
- Archive previews support ZIP up to 64 MiB compressed, 32 MiB per entry and 128 MiB total output. Encrypted, RAR and 7z imports and recent archive reuse remain open. Goldberg and the API configuration tools require user-provided files. The fork does not include ColdClient, ColdLoader, Steamless, automatic Wine overrides or GameNative setup reconciliation.
- The separate package requires its own signing and release channel. Upstream APKs cannot update this package. New strings are in English.

## Checks

Use JDK 17, Android platform 34 and the NDK from `tools/ci/toolchains.env`. Follow upstream build instructions and initialize submodules. Rebuild the native stores library and Kotlin together because the JNI methods changed. A build using stale native libraries is incompatible.

Run `cargo test --locked steam::` in `app/src/main/rust/stores` (on Linux where fseeko is hidden, set `CFLAGS=-D_GNU_SOURCE`). Run `./gradlew -PskipRust=true :app:testDebugUnitTest --tests 'com.droiddeck.launcher.ex.*'` with the Android build tools available. Mock HTTP tests use loopback only.

On a device, check the catalog in portrait, landscape and narrow panes, including controller focus and Back. Test a licensed game with matching depots, a paused download across restart, refreshing a registration, a changed file, an untrusted ZIP path and rollback of a disposable save folder. Verify that the upstream install remains separate.
