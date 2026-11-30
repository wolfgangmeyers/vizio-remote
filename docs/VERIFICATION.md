# Verification plan and evidence ledger

## Latest status (supersedes historical entries below)

- 50 JVM tests passed; debug/release assembly and lint passed.
- Latest responsive-queue/arrow emulator UI suite: 5/5 passed on API 35.
- Physical opt-in discovery test passed on a Samsung SM-N986U, finding a Vizio V4K50M-0810.
- User subsequently reported that the installed remote “works perfectly.” This is user-reported physical operation, not an exhaustive per-key/firmware test matrix.
- Earlier pending notices and counts below describe historical checkpoints.
- Hardware discovery reproduction: opt in with instrumentation arguments `physicalDiscovery=true`, `expectedTvHost=<your TV LAN IP>`, and optionally `expectedTvName=<friendly name>`; do not publish private LAN details.

## Historical status

**Implementation and emulator validation completed; physical-TV validation pending.**

| Area | Actual result |
| --- | --- |
| Tooling | Temurin JDK17.0.21.1+2, Gradle8.9, AGP8.7.3, Kotlin2.0.21, SDK/build-tools35 |
| JVM behavior tests | 40 passed: protocol11, storage10, discovery10, ViewModel7, production gateway2; no skips/failures |
| APK assembly | Debug installable APK and unsigned release APK succeeded |
| Emulator | VizioRemoteApi35, Pixel2 profile, Android15/API35 x86_64 Google APIs, KVM, SwiftShader, headless |
| Instrumentation | 6/6 pass: real Keystore2 + UI4; final `/tmp/vizio-qa-instrument.log` |
| Compact/large text | UI4/4 pass at720×1280, font_scale1.5; `/tmp/vizio-qa-largefont.log` |
| Screenshots | `docs/screenshots/`: picker, PIN, portrait/landscape remote, error; compact screenshots subdirectory |
| Release fake isolation | Release DEX contains neither FakeTvGateway nor FAKE_TV activation string |
| Lint | No errors; warnings include pinned custom TLS manager, available dependency updates, missing app icon |
| Physical TV | Not tested; no supplied model/firmware/phone or LAN TV access |

Initial emulator runs exposed a PIN test cursor-restoration assumption and stage-scroll carryover. The test now verifies masked PIN survives recreation and restores cursor explicitly; UI resets scroll/focus/keyboard on stage changes. Screenshot inspection fixed white status-bar icons, a wrapped Select label (now visible OK with accessible Select), and added a compact landscape remote layout. Large-font portrait intentionally scrolls to reach secondary buttons, verified by test scroll/clicks. Screenshots are debug fake state, not hardware evidence.

## Reproduction commands

Run from the repository root using JDK 17, Gradle wrapper 8.9, AGP 8.7.3, Kotlin 2.0.21, and Android platform 35. Minimum runtime is API 26. Configure `ANDROID_HOME` or untracked `local.properties`; install platform-tools/build tools and accept licenses. Before emulator installation, check free disk space and virtualization/KVM support; document any software-rendering fallback.

```sh
java -version
./gradlew --version
adb devices -l
./gradlew testDebugUnitTest assembleDebug connectedDebugAndroidTest
```

The connected task needs a booted emulator or authorized device. For separate failure diagnosis, run:

```sh
./gradlew testDebugUnitTest
./gradlew assembleDebug
./gradlew connectedDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n dev.local.vizioremote/.MainActivity
```

Planned report locations (after execution):

- Unit tests: `app/build/reports/tests/testDebugUnitTest/index.html`
- Instrumentation: `app/build/reports/androidTests/connected/`
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

Capture exact commands, exit codes, tool versions, device/emulator model and API, test counts, skips, failures, and report/artifact locations. A successful Gradle invocation with no discovered tests is not coverage evidence. Install/launch success alone is not functional validation. Do not publish PINs, tokens, raw pairing bodies, or identifying network details in logs/screenshots.

## Automated and security checks to verify

- [ ] Endpoint validation: hostname, IPv4/IPv6, nonstandard ports and boundaries 1/65535; reject invalid ports, URLs, userinfo, paths, queries, and fragments.
- [ ] Pairing payloads: stable UUID, returned challenge values/types, string PIN with leading zeros, cancellation, token extraction only on API success.
- [ ] Require HTTP success and `STATUS.RESULT == SUCCESS`; cover API failures inside HTTP 200, malformed/missing fields, auth rejection, and timeouts.
- [ ] Verify all seven key mappings and `AUTH` header; serialize/bound work, disable controls while busy, and prevent automatic request replay after failure.
- [ ] Explicit certificate-confirmation gate; no PIN/token before trust; trust bound to normalized host/port; reject certificate replacement and handshake inconsistencies.
- [ ] No redirect/proxy credential leakage, cleartext transport, global trust-all TLS, or silent weakening for legacy algorithms.
- [ ] Keystore-backed encrypted token round trip; ciphertext not plaintext; endpoint/fingerprint binding, tampering, missing/invalidated key recovery, and backup/transfer exclusion.
- [ ] Forget and endpoint change clear credentials/trust/challenges. Ordinary network failure must not unnecessarily discard a valid saved token.
- [ ] PIN/challenge remain memory-only across rotation; absent from saved state, disk, and logs. Process death requires a new pairing challenge.

These are coverage targets: parent must inspect reports/tests to record what was actually exercised, especially Android Keystore behavior versus JVM key-provider mocks.

## Emulator / debug-fake checklist

The fake service is a debug UI test aid, not a real-TV compatibility result. Activation details remain pending integration; do not invent a launch flag or assume a debug build automatically uses the fake.

- [x] Debug launch extra `dev.local.vizioremote.FAKE_TV=true`, PIN0123; `FAKE_ERROR=true` injects command timeout. Release has no fake switch.
- [ ] Exercise setup validation, explicit fingerprint trust, PIN entry, cancel, successful pairing, remote, busy/disabled controls, and recoverable errors.
- [ ] Capture screenshots and inspect D-pad alignment, hierarchy, contrast, readable labels, spacing, and controls unobstructed by keyboard/system bars.
- [ ] Check portrait/landscape, compact screen, large font, TalkBack labels/focus order, and minimum 48dp touch targets.
- [ ] Rotate during pairing/requests; recreate activity and separately test process death/relaunch.
- [ ] Verify release wiring uses the real client, excludes debug fake implementation/activation, and never falls back to fake success. Record code/artifact inspection separately from debug tests; debug tasks alone do not prove this.

## Physical hardware checklist — not executed

Record TV model, firmware, phone model/Android version, app build identifier, LAN topology (without public addresses), and Quick Start/Eco setting. Begin with the TV already on. Mock HTTP success does not prove a physical button worked.

- [ ] Reach the manually entered host and actual HTTPS port (7345 or firmware-appropriate alternative).
- [ ] Review first-use fingerprint and trust warning; complete pairing with the displayed PIN.
- [ ] Reject an incorrect PIN, recover cleanly, and preserve leading zeros where available; cancel/restart a challenge.
- [ ] Observe each button's actual TV effect, not only app feedback:

  | Button | CODESET / CODE | Actual result |
  | --- | --- | --- |
  | Up | 3 / 8 | Pending |
  | Down | 3 / 0 | Pending |
  | Left | 3 / 1 | Pending |
  | Right | 3 / 7 | Pending |
  | Select / OK | 3 / 2 | Pending |
  | Menu | 4 / 8 | Pending |
  | Back | 4 / 0 | Pending |

- [ ] Rapid taps stay bounded/ordered; no duplicates or automatic replay after a timeout.
- [ ] Relaunch app, restart process/phone, and verify saved authorization; rotate during pairing and command use.
- [ ] Disconnect/reconnect Wi-Fi, try an isolated guest network/VPN, and recover from wrong host/port and TV restart without misleading connected status.
- [ ] Verify expired/revoked token recovery, Forget TV, endpoint change, and deliberate re-pairing.
- [ ] Verify certificate mismatch blocks credentials and requires explicit review/reset (use a controlled test endpoint if hardware cannot safely reproduce it; label that result separately).
- [ ] Characterize Quick Start versus Eco standby reachability without promising power-on/wake support.
- [ ] Record newer-OS LAN restriction behavior if applicable; distinguish permission denial from unreachable TV.

## Parent evidence entry template

- Date / source revision or build identifier:
- Environment (JDK, SDK, OS, device/API; TV model/firmware if physical):
- Command or manual scenario:
- Exit code / actual observed result / test counts:
- Reports, screenshots, APK, or sanitized logs:
- Failures, skipped checks, blockers, and remaining risks:

**Current actual results: pending.** Do not mark the app complete, claim tests pass, or infer real-TV compatibility until corresponding evidence is supplied.

## Interim actual evidence
- JDK Temurin 17.0.21.1+2 installed. Gradle wrapper 8.9 project configuration (`:app:tasks --console=plain`) succeeded; log `/tmp/vizio-gradle-setup.log`. This is not APK assembly.
- Protocol JUnit suite: 10 tests passed in three standalone JVM runs (5.809s, 5.790s, 5.913s), using Gradle bundled Kotlin 1.9.23 compiler and JVM17, OkHttp/MockWebServer 4.12.0. Logs `/tmp/vizio-protocol-junit-{1,2,3}.log`. Full production Kotlin2 Android Gradle run subsequently passed; see status table.
- Discovery tests must cover bounded NSD lifecycle, deduplication, safe SSDP/XML and scan/picker UI. Physical LAN multicast remains untested.

## QA follow-up
Independent reviewers identified and verified fixes for repair-state reset, failed Forget ordering, persisted endpoint invalidation, bounded scan cancellation/restart, and stale global resolver bookkeeping. Added production gateway failure tests, raw metadata HTTP tests, and socket-probe deadline/cancellation tests. Remaining validation limits: no API26 device run, no physical LAN multicast/TV test, no full process-kill instrumentation; Android legacy resolve cannot forcibly cancel an in-flight platform resolver.

Final QA commands `testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease lintDebug` succeeded (`/tmp/vizio-final-qa-build.log`); final `connectedDebugAndroidTest`6/6 passed (`/tmp/vizio-final-connected.log`). Release DEX fake exclusion rechecked after final build.40 JVM tests,0 failures/skips.

## Cast discovery / dark sci-fi / volume update
Physical LAN diagnosis found VIZIO certificate at [TV LAN address]:7345. Phone NSD cache identifies `[TV friendly name]`, model V4K50M-0810, advertising `_googlecast._tcp` port8009, not the original `_viziocast._tcp` path. SSDP probes received no TV replies. Added Google Cast browsing with bounded certificate-organization observation to filter candidates; control port is7345, not8009. This heuristic does not authenticate identity or enroll trust.

46 JVM tests passed; debug/release builds and lint passed (`/tmp/vizio-update-final-build.log`). Final emulator instrumentation reported7 tests with physical discovery opt-in not executed; six non-hardware tests passed. Separate compact720x1280 150%font UI4/4 passed (`/tmp/vizio-update-largefont.log`). Updated screenshot capture waits for settled compositor frame. Inspected actual portrait and landscape remote captures in `docs/screenshots/scifi`, refined spacing to fit all nine keys and Forget at default font. Added volume protocol mappings5/1 and5/0, tested exact payloads and UI clicks. Dark navy/cyan design and matching dark system bars.

Update installation and physical discovery proof pending: user's phone disconnected from ADB during development. Request USB reconnection. Hardware test: `adb -s <serial> shell am instrument -w -e physicalDiscovery true -e class dev.local.vizioremote.discovery.PhysicalDiscoveryTest dev.local.vizioremote.test/androidx.test.runner.AndroidJUnitRunner`. Do not count the opt-in test on emulator as physical validation.

### Physical phone update verified
Phone reconnected. Initial on-phone discovery test failed and exposed an Android NSD quirk: found type `_googlecast._tcp.` resolves as `._googlecast._tcp`. Added failing regression then normalized boundary dots.47 JVM tests pass; debug build/lint pass (`/tmp/vizio-phone-final-build.log`). Installed final APK on SM_N986U and physical opt-in discovery test passed in4.037s, finding the TV at[TV LAN address]:7345. Launched normal app without fake flags. Pairing/actual keys still require user validation.

## Responsive command queue and arrow update
Replaced command busy/spinner cycle with bounded32-pending FIFO owned by the ViewModel. Remote keys stay enabled while one request at a time executes. No automatic retries; any command failure discards pending presses (a timed-out press may already have executed). Forget cancels/joins in-flight worker before clearing credentials; ViewModel teardown cancels work. Setup/pairing retains its progress state. Removed per-key “Command sent” feedback. Added drawn arrow vectors retaining accessible Up/Down/Left/Right labels.
Tests first: queue order/no busy, bounded backlog, failure drops backlog, Forget cancellation.50 JVM tests pass; debug/release builds and lint pass. Inspected new portrait screenshot in `docs/screenshots/arrows/`. Emulator rapid-press test asserts enabled keys and absence of Working indicator. Initial test attempt hit existing startup readiness race; test setup now explicitly awaits initial restore before Connect.
Final arrow/queue emulator UI tests5/5 passed (`/tmp/vizio-arrows-ui-final.log`). Installed updated debug APK successfully and relaunched normal app on SM_N986U. Did not send unsolicited physical-TV commands.
