# Native Android Vizio Remote — Implementation Plan

## Goal
Build a small native Kotlin Android app that pairs with one SmartCast-compatible Vizio TV over the local network and sends directional, select, menu, and back commands. No cloud account, backend, ads, or IR hardware.

## Scope and assumptions
- Target SmartCast-compatible TVs (typically 2016+); older/non-SmartCast Vizio sets are not assumed supported.
- Phone and TV must be on a mutually reachable LAN; TV may use Ethernet.
- First version must automatically discover TVs over Wi-Fi using mDNS `_viziocast._tcp.` and bounded SSDP fallback, present a candidate picker, and retain manual hostname/IP address and port entry, defaulting to HTTPS port 7345, with legacy 9000 suggested; accept any valid port from 1 through 65535. Multi-TV storage, keyboard entry, macros, and press-and-hold are deferred. Discovery results are untrusted and never bypass explicit certificate acceptance.
- The seven core buttons are up, down, left, right, select, menu, and back. Exit is optional and requires a validated device mapping. Volume, mute, input, and power are also small optional additions after core navigation works; do not delay the MVP for them.
- Obtain the user's TV model, phone Android version, and TV address for compatibility/hardware testing. Lack of hardware does not block scaffolding or mock tests; it does block claiming real-TV validation.

## Implementation

### 1. Create a minimal Android project
- Single app module, Kotlin, Jetpack Compose/Material, one activity, one ViewModel, coroutines, and OkHttp. Use Android's JSON facilities rather than adding a serialization framework for these few messages.
- Choose mutually compatible stable Android Gradle plugin/Kotlin/Compose versions and commit a Gradle wrapper. Use JDK 17 and document the SDK requirements. Default minimum SDK 26; verify against the user's phone before release. Target the stable SDK supported by the chosen toolchain and implement any applicable local-network runtime permission requirements.
- Declare INTERNET, ACCESS_WIFI_STATE and CHANGE_WIFI_MULTICAST_STATE for scoped discovery multicast handling. No location or Wi-Fi scanning permission. Target SDK 35 uses implicit LAN access; revisit runtime LAN permissions before raising target.
- Build configuration and UI must not imply affiliation with Vizio.
- Install a JDK, Android SDK command-line tools, platform/build tools, and emulator/system image as needed (user explicitly authorized Android SDK installation). Check disk space and hardware virtualization/KVM availability first; use software rendering if necessary. Record any environmental obstacle rather than claiming emulator testing that did not occur.

### 2. Isolate the local protocol client
- Validate a hostname or literal IP address (IPv4/IPv6) and an integer port from 1 through 65535; do not restrict addresses to private IPv4 ranges or ports to an allowlist. Accept host and port as separate fields, never arbitrary URLs, schemes, userinfo/embedded credentials, paths, queries, or fragments. Construct the HTTPS base URL internally with a URL builder and fixed protocol paths. Bind certificate trust and credentials to the normalized host and port, not merely to a resolved IP or certificate shared by other endpoints.
- Expose suspend operations for pairing start, pairing completion, cancellation, and keypress. Execute networking off the main thread with finite connect/read/call timeouts.
- Start pairing: PUT `/pairing/start` with persistent app-generated UUID `DEVICE_ID` and a readable `DEVICE_NAME`. Retain `ITEM.PAIRING_REQ_TOKEN` and `ITEM.CHALLENGE_TYPE` for the active attempt, preserving returned values/types rather than assuming constants.
- Finish pairing: PUT `/pairing/pair` with the same device ID, request token, challenge type, and string `RESPONSE_VALUE` containing the displayed PIN. Preserve leading zeros. Store `ITEM.AUTH_TOKEN` only after verified success.
- Cancel: PUT `/pairing/cancel` with the active challenge fields and documented `RESPONSE_VALUE` of `1111`; cancellation failures must not prevent leaving setup.
- Send JSON with `Content-Type: application/json`. Authenticated commands use the `AUTH` header and PUT `/key_command/` with `KEYLIST: [{CODESET, CODE, ACTION: "KEYPRESS"}]`.
- Require a successful HTTP response and `STATUS.RESULT == SUCCESS`; inspect `STATUS.DETAIL` for actionable API errors and handle missing/malformed status and response fields as protocol errors. Do not log tokens, PINs, or raw pairing bodies.
- Serialize sends and bound outstanding work; disable command controls during each short request so rapid taps cannot build an unbounded backlog. Disable OkHttp automatic connection retries and any replay/interceptor retries for keypresses and pairing calls: a timeout does not establish that the TV did not execute them.
- Report invalid PIN, invalid/expired authorization, unavailable TV, timeout, permission denial, and protocol errors distinctly where the API provides enough information. Offer explicit re-pairing for rejected tokens.

### 3. Handle TV certificates without global TLS bypass
- TVs may use a certificate whose name/trust chain does not validate for a LAN IP. Keep compatibility handling inside a dedicated TV-only OkHttp client; do not disable TLS validation globally or use cleartext HTTP.
- On first connection, obtain the TV leaf certificate without sending a PIN/token, show the SHA-256 fingerprint and a clear local-network trust warning, and require explicit trust confirmation before pairing. Pin that certificate for the selected normalized host/port endpoint and enforce it on later requests, including certificate retrieval/handshake consistency. Standard OkHttp pinning alone does not resolve self-signed trust or hostname mismatch; constrain any custom trust/hostname handling to that endpoint and its enrolled certificate. Report unsupported legacy TLS algorithms rather than silently weakening TLS policy. Reject silent certificate changes and provide an explicit reset/retrust flow.
- This trust-on-first-use approach does not authenticate the first connection against an active LAN attacker; document that limitation. Test certificate enforcement rather than relying solely on the existence of a displayed fingerprint.
- Do not follow redirects, use HTTP proxies, or send authentication to any other endpoint. No port forwarding.

### 4. Persist one TV safely
- Store hostname/IP address, port, device UUID, and accepted endpoint-bound certificate fingerprint in app-private settings.
- Encrypt the authentication token with an Android Keystore-backed AES-GCM key and store only ciphertext/IV in app-private preferences. Exclude these settings from cloud backup and device transfer; handle invalidated/missing keys by asking to pair again.
- Forget TV clears token, certificate trust, endpoint, and active challenge. Changing endpoint invalidates token/trust rather than carrying credentials to a new address. Never include real TV credentials in source control.

### 5. Build the two simple screens
- Setup: local address and port, concise same-network/TV-on guidance, certificate confirmation, start pairing, PIN entry, submit, cancel, and progress/error feedback.
- Remote: a simple, visually pleasing Material layout with a restrained palette, consistent spacing and typography, a prominent D-pad with centered Select, and clearly separated Menu/Back controls. Show Exit only if implemented with a validated mapping; keep it and setup actions visually subordinate; avoid clutter, decorative controls, and unnecessary status panels. Show the current TV endpoint unobtrusively, with concise connection/error feedback and a Forget/Re-pair action. Provide accessible labels, adequate contrast, clear pressed/disabled feedback, and at least 48dp touch targets.
- Model setup/pairing/ready/busy/error states in the ViewModel; keep networking and credentials out of composables. Keep the PIN and active challenge (request token and challenge type) only in ViewModel memory across rotation/activity recreation: never put them in SavedStateHandle, rememberSaveable, saved instance state, or disk storage. Nonsecret endpoint inputs may use saved state. Clear PIN/challenge on completion, cancellation, forget, or endpoint change. If the process dies mid-pairing, restart pairing cleanly with a new challenge rather than restoring secrets or assuming an active challenge.
- A successful pairing or command is evidence of reachability, not a permanent connected state. Show errors without discarding a saved token for ordinary timeouts.

### 6. Key mapping
| Button | CODESET | CODE |
|---|---:|---:|
| Up | 3 | 8 |
| Down | 3 | 0 |
| Left | 3 | 1 |
| Right | 3 | 7 |
| Select / OK | 3 | 2 |
| Menu | 4 | 8 |
| Back | 4 | 0 |

Use a small enum/data mapping for the seven core buttons. Exit is optional: pyvizio maps it to `(9,0)`, while current vizaio maps it to `(4,3)` (also SmartCast). Validate a per-device mapping before implementing/exposing Exit; do not claim universal support. Do not substitute Home for Menu; SmartCast/Home variants are firmware-dependent and outside the core requirement.

## Verification
- Unit/mock-server tests: exact pairing payloads, UUID consistency, leading-zero PIN, token extraction, AUTH header, each key mapping, HTTP-200 API failures, malformed/missing response fields, auth rejection, timeouts, and absence of automatic retries.
- Endpoint/TLS tests: valid hostnames, IPv4/IPv6, ports 1 and 65535 and nonstandard ports; reject malformed hosts, ports outside 1..65535, URLs/userinfo/paths/queries/fragments. Verify first-use confirmation gate, endpoint-bound accepted fingerprint, changed certificate rejection, no token before trust, and no redirects/credential leakage. Provide a test-only injectable endpoint/client; never relax production endpoint checks for tests.
- State/storage tests: credential encryption round trip, invalidated key recovery, forget/reset, endpoint-change invalidation, serialized commands and bounded busy behavior, cancellation and configuration changes. Verify PIN/challenge survive rotation only in ViewModel memory, are absent from saved state/disk, and process death requires fresh pairing; nonsecret endpoint inputs may be restored.
- Build debug APK and run automated tests using a configured JDK/Android SDK. Install required tooling as authorized; document any unresolved build limitation instead of claiming success.
- Launch an Android emulator and install/run the app. Exercise setup, PIN entry, ready remote, busy/disabled controls, and error/recovery states using an injected debug-only fake TV service; production must still use the real protocol client. Inspect screenshots for a clean hierarchy, D-pad alignment, readable labels, spacing, contrast, and unobstructed controls. Check portrait/landscape, a compact screen, increased font size, keyboard visibility, and activity recreation. Fix visible/layout issues and record screenshots plus emulator/device/API details. Emulator results validate UI, not physical-TV compatibility.
- Real TV: pair, reject incorrect PIN then recover, verify every core button, relaunch app with saved token, rotate phone, disconnect/reconnect Wi-Fi, TV restart, expired token/re-pair, and certificate change handling. Note that Power On, if added, may require TV Quick Start mode instead of Eco mode.
- Update README with install/build instructions, supported/tested TV and Android versions, manual address setup, privacy/TLS limitations, and troubleshooting (guest-network isolation, VPN, wrong port, TV asleep, DHCP address changes).

## Completion criteria
A buildable/installable Kotlin app can pair with the user's compatible TV, retain credentials securely across relaunches, and reliably send all seven core buttons without cloud dependencies. Automated checks pass and real-device results are recorded separately from mock results. Automatic discovery is required; optional remote buttons remain follow-up work.

## Protocol references
- https://github.com/exiva/Vizio_SmartCast_API
- https://github.com/vkorn/pyvizio (key mappings; maintenance mode)
- https://github.com/raman325/vizaio (current successor; cross-check before implementation)
- https://www.home-assistant.io/integrations/vizio/
- https://developer.android.com/privacy-and-security/local-network-permission

Research notes, source verification, and remaining compatibility questions are recorded separately in `docs/RESEARCH.md` (reviewed for this plan). In particular, its conflicting Exit mappings make Exit optional pending device validation; the seven core mappings agree. Automatic discovery is now required by the user, with manual fallback and explicit trust gating.

## User scope update: automatic discovery
Automatic Wi-Fi TV discovery is required. Use Android NSD for `_viziocast._tcp.` plus bounded SSDP fallback, deduplicate results, release listeners/multicast locks on completion/cancellation, and validate untrusted advertisements. Discovery alone never authenticates a TV. SSDP description XML is public HTTP metadata only, must use same-sender literal addresses, no proxy/redirect, bounded reads and safe XML parsing; pairing/commands remain pinned HTTPS. Test scan lifecycle, malformed/spoofed replies, XML safety, deduplication, candidate selection and empty/error recovery. Physical LAN multicast behavior remains hardware validation, not emulator proof.
