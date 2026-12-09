# UAS Tool

## Purpose and Capabilities

WearTAK hosted operator-mode prototype for UAS Tool.

## Status

UI scaffold only. On a compatible WearTAK host, opening the plugin shows a
map preview with five UAS Tool icons. Quick fly to can select a preview point;
it sends no command. Other controls remain unavailable. Observer mode is
intended to show CoT aircraft on the watch map without a phone. Operator mode
is intended to use WearTAK Companion to
connect the watch to an ATAK phone running UAS Tool. A UAS-specific Companion
bridge and both integrations are not implemented. Aircraft connection,
telemetry, commands, altitude control, map destination selection, and follow-me
behavior are not implemented. All operator controls are disabled; no flight
commands are sent.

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

The script loads WearTAK Dev's protected signing metadata from
`%LOCALAPPDATA%\WearTAK\DevSigning\signing.clixml`, signs a separate APK, and
verifies its certificate, manifest, and ZIP alignment. It writes the
Dev-signed APK to `app\build\outputs\apk\debug\app-debug-dev.apk`; credentials
are passed to `apksigner` through process-only environment variables and are
not stored in the repository. Debug services require
`com.weartak.wearos.dev.permission.BIND_PLUGIN`, owned by WearTAK Dev. Release
services retain the production signature permission and signing policy.

## Developer Notes

Copied from the WearTAK plugin template with bundled SDK AARs. Public
redistribution permission for the SDK AARs and UAS Tool icons was confirmed.
See [third-party notices](THIRD_PARTY_NOTICES.md) for hashes and known
attribution/license metadata.

## License

Original project code is licensed under [GPL-3.0-only](LICENSE). Third-party
SDK artifacts and icons retain separate terms documented in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
