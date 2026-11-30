# Local Vizio Wi-Fi remote for Android

A native Kotlin/Jetpack Compose remote for a compatible Vizio SmartCast TV on a reachable local network. No cloud account, backend, or IR hardware is intended.

**Status:** implemented, emulator-tested, and confirmed working by the user on a physical Vizio TV. Latest automated evidence: 50 JVM tests and 5 emulator UI tests passed. Physical discovery was also tested on an Android phone. See [verification](docs/VERIFICATION.md) for evidence and limitations.

![Dark sci-fi remote](docs/screenshots/arrows/remote-arrows.png)

## Features

- Automatic local-network discovery using Vizio/Cast mDNS and bounded SSDP, with manual host/port fallback.
- Explicit certificate confirmation, TV PIN pairing, and encrypted saved credentials.
- Nine controls: **Up, Down, Left, Right, Select/OK, Menu, Back, Volume Up, Volume Down**.
- Dark navy/cyan Compose UI with accessible directional arrows and large-font scrolling.
- Responsive buttons with a bounded, serialized command queue; no per-press spinner or automatic retries.

No cloud account, backend, or IR hardware is required. Power, input switching, multiple saved TVs, and long-press repeat are not implemented. Community protocol references cover SmartCast-era devices, typically 2016 onward—not every Vizio model.

The single `app` module uses Kotlin, Compose/Material 3, ViewModel, coroutines, and OkHttp. A timeout does not prove a keypress was not executed; failed commands discard queued presses rather than replaying them.

## Build and install

Configured toolchain:

| Component | Version |
| --- | --- |
| JDK | 17 |
| Gradle wrapper | 8.9 |
| Android Gradle plugin | 8.7.3 |
| Kotlin / Compose compiler plugin | 2.0.21 |
| Compile / target SDK | 35 |
| Minimum SDK | 26 (Android 8.0) |

Install JDK 17 and Android SDK command-line tools, platform 35, compatible build tools, and platform-tools; accept SDK licenses. Set `JAVA_HOME` to JDK 17 and `ANDROID_HOME` to the SDK directory (or set `sdk.dir` in an untracked `local.properties`). Initial builds need network access for Gradle/dependencies. SDK installation alone is not build verification.

From this directory, run:

```sh
./gradlew testDebugUnitTest assembleDebug connectedDebugAndroidTest
```

The connected test task requires an authorized Android device or running emulator (API 26+). To build and install without connected tests:

```sh
./gradlew assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.local.vizioremote/.MainActivity
```

The installable debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Release output is unsigned; use your own signing key for distribution.

## Setup

Physical discovery has been verified, and the user reports the remote works perfectly on their TV. Compatibility with other models and firmware is not guaranteed.

1. Turn the TV on. Connect phone and TV to a mutually reachable LAN; the TV may use Ethernet.
2. Select a discovered TV, or enter its hostname/IP and a **separate port**. Default: **7345**; legacy firmware may use **9000**. Valid ports are 1–65535. Do not enter a URL, scheme, path, query, or credentials in the host field. Discovery candidates do not bypass certificate confirmation.
3. Inspect the certificate fingerprint and explicitly confirm trust only on a network/device you trust. Then start pairing.
4. Enter the PIN displayed on the TV, preserving leading zeros. Successful pairing should open the nine-button remote.
5. Use Forget TV / re-pair to remove saved credentials and trust or recover from rejected authorization. Changing the endpoint must not reuse the old endpoint's token or certificate trust.

### Security and privacy limitations

TV certificates may be self-signed or have a name that does not match a LAN address. The security design uses a dedicated HTTPS client with **explicit trust on first use (TOFU)** and an endpoint-bound certificate fingerprint, not a global TLS bypass. **TOFU cannot authenticate the first connection against an active LAN attacker**; displaying a fingerprint alone does not prove TV identity. Unexpected certificate changes must block access until deliberately reviewed. Do not expose the TV API through port forwarding.

The storage design uses Android Keystore-backed AES-GCM encryption for the authentication token in app-private storage, bound to the endpoint and fingerprint. Backup is disabled in the current manifest. PINs and active pairing challenges must remain memory-only, never in saved state, logs, or disk. Missing/invalidated keys require re-pairing. These are implementation requirements, **not a completed security audit**; tests cover certificate mismatch, no credential leakage, and real Android Keystore round trips.

The target-35 manifest declares `INTERNET`, `ACCESS_WIFI_STATE`, and `CHANGE_WIFI_MULTICAST_STATE` for network access and scoped multicast discovery. Recheck Android's local-network permission requirements when changing target SDK or testing newer OS restrictions; no location or Wi-Fi scanning permission is requested.

## Debug fake versus real TV

A **debug-only fake TV service** is available for deterministic setup, PIN, remote, busy, and error UI exercises without hardware. Launch using `adb shell am start -n dev.local.vizioremote/.MainActivity --ez dev.local.vizioremote.FAKE_TV true`; fake PIN is `0123`. Add `--ez dev.local.vizioremote.FAKE_ERROR true` for command errors. Fake responses do not test real networking, certificate compatibility, or TV key behavior. Release builds must use the real protocol client and must not expose a fake-mode switch or silently fall back to fake success. Release DEX was separately checked to exclude the fake class and activation flag.

## Troubleshooting

- **Build cannot find Java/SDK:** check JDK 17, `JAVA_HOME`, SDK location, platform 35, licenses, and dependency-download access. Record the actual failure; do not assume the SDK installation finished.
- **No connected test device:** check `adb devices`, USB authorization, and emulator boot completion. “No tests” or a skipped task is not a passing test suite.
- **TV unreachable:** verify the address/port, TV power, Wi-Fi, VPN routing, firewall/VLAN rules, and guest-network/client isolation. Try 9000 only if appropriate for that firmware; an open port alone does not establish compatibility.
- **Previously worked, now offline:** DHCP may have changed the TV address. Consider a router reservation; an endpoint change requires fresh trust/pairing. Standby availability depends on Quick Start/Eco mode and firmware; wake is not promised.
- **PIN/token rejected:** use the current TV PIN, retain leading zeros, and restart pairing if the challenge expired. Re-pair for revoked authorization; do not repeatedly retry automatically.
- **Certificate changed/TLS unsupported:** stop and investigate the endpoint and certificate. Do not globally disable certificate checks or weaken TLS to hide the error.
- **Command timed out:** execution is uncertain; avoid blind replay. Check reachability before sending another command.

## Verification and references

**Physical hardware:** Vizio V4K50M-0810 and Samsung SM-N986U phone; firmware and phone OS version were not recorded. Emulator testing used Android 15/API 35. User-reported operation is distinct from the automated discovery test; no exhaustive physical compatibility matrix is claimed.

- [Verification plan and pending results](docs/VERIFICATION.md)
- [Implementation plan](VIZIO_REMOTE_PLAN.md)
- [Protocol research and sources](docs/RESEARCH.md) (historical research snapshot; its research-only repository status predates the scaffold)

Hardware validation needs the TV model/firmware, phone model/Android version, and Quick Start/Eco setting. Keep addresses and credentials out of public evidence. This project is not affiliated with Vizio.

## Automatic TV discovery (required)
The setup screen scans Wi-Fi/local-network advertisements for SmartCast TVs using mDNS (`_viziocast._tcp.` and `_googlecast._tcp.`), with bounded SSDP fallback. Select a discovered TV, then explicitly review its certificate and pair. Manual host/port entry remains a fallback for networks that block multicast. Discovery does not prove TV identity. SSDP reads only bounded public device metadata over HTTP from the advertising LAN sender; pairing and commands always use pinned HTTPS. Physical-TV discovery has been validated on one setup.

### Discovery limits
Vizio mDNS supplies the advertised control port. Google Cast candidates are checked on control port 7345, not Cast port 8009. SSDP metadata candidates default to7345; for legacy TVs change this to9000 before Connect. Automatic candidates currently accept private/link-local IPv4 and local IPv6 ULA literals, not scoped link-local IPv6; manual entry supports additional reachable addresses. Scans stop on Stop/Connect/cancel and otherwise end after roughly6 seconds; Android legacy resolution callbacks cannot be forcibly cancelled. Backgrounding alone leaves the bounded scan running.

### Latest update
Dark sci-fi navy/cyan theme; Volume Up/Down added (nine keys total). Discovery now also listens for Google Cast advertisements and checks for a VIZIO certificate organization on7345 before listing a Cast candidate. This observation is not authenticated identity; explicit certificate trust/pairing is still required. Latest 50 JVM tests and 5 emulator UI tests passed; see the verification ledger and `docs/screenshots/arrows/`.

## License

[The Unlicense](LICENSE): this project's original code is dedicated to the public domain. Third-party dependencies and the Gradle wrapper retain their respective licenses. This project is not affiliated with or endorsed by Vizio.
