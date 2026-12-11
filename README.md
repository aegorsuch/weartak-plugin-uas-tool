# UAS Tool

## Purpose and Capabilities

WearTAK hosted operator-mode prototype for UAS Tool.

## Status

On a compatible WearTAK host, the map overlay shows five UAS Tool controls.
Tap **Quick fly to**, then tap the map to select a point; selection stays local
and sends no command. Other aircraft controls remain unavailable. Observer
mode is intended to show CoT aircraft on the watch map without a phone.
Operator mode is intended to use WearTAK Companion to connect the watch to an
ATAK phone running UAS Tool. A UAS-specific Companion bridge and both
integrations are not implemented. Aircraft connection, telemetry, commands,
altitude control, map destination execution, and follow-me behavior are not
implemented. No flight commands are sent.

### Changelog

- 5.9.0: Align UAS versions with WearTAK 5.9.0.

## Point of Contacts

Not documented.

## Ports Required

None in this prototype.

## Equipment Required

A Wear OS watch with a compatible WearTAK host.

## Equipment Supported

Aircraft and controller compatibility are not established.

## Compilation

Requires JDK 17, Android SDK API 34, and Android Build Tools 35.0.0.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\build-dev.ps1
```

TAK.gov GitLab CI runs unit tests and lint for debug and release variants on
merge requests, branches, and tags. Protected `main` pushes and protected
version tags (`vX.Y.Z` or `vX.Y.Z.N`) also build a production-signed APK and
publish it as a pipeline artifact. Protect `main` and matching release tags in
TAK.gov GitLab. Configure `TAK_REGISTRY_HOST` and protected CI variables
`WEARTAK_RELEASE_KEYSTORE_B64`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
and `RELEASE_KEY_PASSWORD`; the signing certificate is checked before artifact
publication.

Protected `main` builds publish the verified APK to the
[GitHub rolling release](https://github.com/aegorsuch/weartak-plugin-uas-tool/releases/tag/TAK.gov-Forge-CI-CD-Pipeline-Release).
Configure `UASTOOL_GITHUB_TOKEN` in
[TAK.gov CI/CD variables](https://git.tak.gov/weartak-plugins/weartak-plugin-uas-tool/-/settings/ci_cd)
as protected, masked, and hidden, with variable expansion disabled. Use a
repository-scoped GitHub token with Contents read/write. Publishing verifies
the APK checksum and uploaded bytes, and refuses older pipelines.

Rebuild and verify the source-pinned SDK AARs before changing the SDK pin:

```powershell
python .\ci\build_plugin_sdk.py
```

The script loads WearTAK Dev's protected signing metadata from
`%LOCALAPPDATA%\WearTAK\DevSigning\signing.clixml`, signs a separate APK, and
verifies its certificate, manifest, and ZIP alignment. It writes the
Dev-signed APK to `app\build\outputs\apk\debug\app-debug-dev.apk`; credentials
are passed to `apksigner` through process-only environment variables and are
not stored in the repository. Debug services require
`com.weartak.wearos.dev.permission.BIND_PLUGIN`, owned by WearTAK Dev. Release
services retain the production signature permission and signing policy. The
debug APK uses package `com.weartak.plugin.uastool.dev`, displays **UAS Tool
Dev** as its app name, and shows **UAS Tool dev** in the WearTAK plugins menu;
release retains package `com.weartak.plugin.uastool` and label **UAS Tool**.

## Developer Notes

Copied from the WearTAK plugin template. SDK AARs are built from the pinned
GPL-3.0 source and transport overlay; source pins, hashes, notices, and rebuild
instructions are in [third-party notices](THIRD_PARTY_NOTICES.md) and `ci/`.
The app icon matches the ATAK UAS Tool listing. The user confirmed
redistribution rights and GPL-3.0 for the SDK and UAS Tool icon assets.

## License

Original project code is licensed under [GPL-3.0-only](LICENSE). The bundled
SDK and UAS Tool icon assets are identified as GPL-3.0 in
[third-party notices](THIRD_PARTY_NOTICES.md). SDK license and additional
permission notices are bundled in the app assets.
