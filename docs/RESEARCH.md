> Historical research snapshot: implementation now exists. Automatic Wi-Fi discovery is required by the latest user scope; see VIZIO_REMOTE_PLAN.md and VERIFICATION.md for current scope/evidence. Earlier deferred-discovery/no-code language below records the initial research, not current status.

# Native Android Vizio remote: research and implementation plan

## Evidence and scope

This is source-based research, not a hardware compatibility report. Existing fetched copies of the community API documentation, pyvizio README/constants, and Home Assistant integration documentation were reviewed. The current vizaio discovery/keycode sources and official Android local-network permission page were fetched directly with curl. No general search results are relied upon. Sources on moving branches/pages may change; recheck them when implementation starts.

“Verified” below means verified in those documents or source code, **not** verified against a physical TV. This repository contains planning documents only.

## 1. Compatibility and transport

- The community API describes **SmartCast 2016+ models**, not universal Vizio support. Older non-SmartCast TVs may require an entirely different mechanism; infrared is out of scope.
- HTTPS API port: **7345** on newer firmware; **9000** on legacy firmware. The historical API notes associate the switch with firmware 4.0. Both pyvizio and vizaio list these ports in that order. Do not infer API availability merely from an open TCP port.
- Phone and TV must have local reachability. Ethernet-connected TVs can work with Wi-Fi phones on the same reachable LAN. Guest networks, client isolation, VLAN rules, and VPN routing can interfere.
- No port forwarding or Internet exposure. This is a local-control plan, not a MyVizio account API client.
- Parse both HTTP status and JSON **`STATUS.RESULT`** (plus `STATUS.DETAIL`). HTTP 200 alone does not establish success. Handle absent/malformed JSON explicitly.

## 2. Pairing and authenticated commands

Base URL: `https://<tv-ip>:<port>`. Send JSON with `Content-Type: application/json`.

1. Generate a persistent, installation-specific UUID for `DEVICE_ID` (a design choice; the protocol requires a stable string, not specifically a UUID).
2. `PUT /pairing/start`:

   ```json
   {"DEVICE_ID":"<persistent UUID>","DEVICE_NAME":"My Android Remote"}
   ```

   Read `ITEM.PAIRING_REQ_TOKEN` and `ITEM.CHALLENGE_TYPE`. Preserve their returned values; do not assume a fixed challenge type.
3. Prompt for the PIN displayed on the TV. Keep it a **string**, including any leading zeroes. `PUT /pairing/pair`:

   ```json
   {"DEVICE_ID":"<same UUID>","PAIRING_REQ_TOKEN":123456,"CHALLENGE_TYPE":1,"RESPONSE_VALUE":"0123"}
   ```

   The numeric token and challenge above are illustrative, not constants. On successful API status, read `ITEM.AUTH_TOKEN`.
4. Persist the token securely and send `AUTH: <token>` on subsequent authenticated requests. Never log tokens or PINs. Handle invalid/revoked tokens by requesting re-pairing rather than looping.

Documented pairing results include `SUCCESS`, `PAIRING_DENIED`, `CHALLENGE_INCORRECT`, `MAX_CHALLENGES_EXCEEDED`, `VALUE_OUT_OF_RANGE`, and `BLOCKED`. Surface actionable errors; do not repeatedly submit a bad PIN automatically.

Remote press: **`PUT /key_command/`**, preserving the trailing slash:

```json
{"KEYLIST":[{"CODESET":3,"CODE":8,"ACTION":"KEYPRESS"}]}
```

Start with one key per request. `GET /state/device/power_mode` is a documented authenticated read; it is useful for diagnostics but cannot establish wake support while the API is unreachable.

### Candidate key table

Values below are `(CODESET, CODE)`. Most basic entries agree between pyvizio and vizaio.

| Control | Value | Evidence / caveat |
| --- | --- | --- |
| Up / Down | `(3,8)` / `(3,0)` | Both libraries |
| Left / Right | `(3,1)` / `(3,7)` | Both libraries |
| OK | `(3,2)` | Both libraries |
| Back | `(4,0)` | Both libraries |
| Menu | `(4,8)` | Both libraries |
| Volume down / up | `(5,0)` / `(5,1)` | Both libraries |
| Mute toggle | `(5,4)` | Both libraries |
| Power toggle | `(11,2)` | Both libraries; reachability required |
| Explicit power off / on | `(11,0)` / `(11,1)` | Both libraries; not a guarantee of wake |
| Input cycle | `(7,1)` | Both libraries |
| SmartCast | `(4,3)` | Both libraries; behavior model-dependent |
| Home | `(4,15)` | pyvizio; absent from current vizaio table |
| Exit | `(9,0)` in pyvizio; `(4,3)` in vizaio | **Source disagreement: test before choosing** |

Do not silently treat Home, Exit, and SmartCast as interchangeable. Defer unsupported buttons or expose a tested per-device mapping rather than claiming universal support.

## 3. Discovery: legacy documentation versus successor

**MVP decision: manual IP and port first.** Keep manual entry even after discovery is added.

- Historical API documentation uses SSDP M-SEARCH to `239.255.255.250:1900`, with `ST: urn:schemas-kinoma-com:device:shell:1`.
- Current **vizaio** uses mDNS/zeroconf service **`_viziocast._tcp.local.`**. Its comments attribute this to analysis of the official app; that attribution was read in source, not independently reproduced here. It reads the advertised port/address and TXT `name`/`id` properties.
- Current vizaio's SSDP fallback instead uses **`urn:dial-multiscreen-org:device:dial:1`**, then filters device-description XML by VIZIO manufacturer. Generic DIAL responses are not enough to identify a Vizio TV.
- Its discovery implementation can combine results and deduplicate by IP. Do not confuse DIAL/Chromecast ports such as 8008/8009 with the SmartCast control port.

For Android, investigate `NsdManager` for `_viziocast._tcp.` service discovery (Android service-type notation differs from the full DNS name). Resolve and validate discovered endpoints; discovery traffic is untrusted and is not proof of identity. Add bounded scan timeouts, lifecycle cleanup, and manual fallback. Treat SSDP description URLs as untrusted: constrain schemes/local destinations, redirects, response sizes, and XML parsing.

## 4. Android network permissions

The official local-network page fetched for this research explicitly distinguishes OS/target-SDK behavior:

- Declare **`android.permission.INTERNET`** for network sockets.
- **Android 17 / API 37:** LAN protections are enforced for apps targeting API 37 or higher. Broad/direct LAN access requires declaring and requesting **`android.permission.ACCESS_LOCAL_NETWORK`** at runtime. Manual IP access is still LAN access; skipping discovery does not avoid this requirement.
- The page says apps targeting SDK 36 or lower retain implicit LAN access through `INTERNET` under its compatibility rules; it instructs those apps not to add/request `ACCESS_LOCAL_NETWORK` merely for that path. Revisit official guidance when choosing compile/target SDK.
- **Android 16:** the earlier opt-in protection test uses `NEARBY_WIFI_DEVICES`; the page now labels this guidance deprecated in favor of Android 17 enforcement. Do not present that opt-in setup as the universal production permission requirement.
- Denial/revocation must be distinguished from an offline TV. Explain the need for local access and provide a recovery path without repeated prompts.
- If implementing raw SSDP over Wi-Fi, plan for **`CHANGE_WIFI_MULTICAST_STATE`** and a scoped `WifiManager.MulticastLock` while receiving multicast, released reliably afterward. These do not replace LAN permission. Check the relevant Android multicast APIs during implementation; managed NSD does not necessarily need the same raw-socket setup.
- No location or Wi-Fi scanning permission should be requested speculatively. Add permissions only for APIs actually used. The official page also discusses system-mediated discovery alternatives; these are not yet selected for this MVP.

## 5. TLS and credential security

Historical API documentation reports a certificate CN of `BG2.prod.vizio.com`, which does not match a local IP. Devices may also present untrusted or legacy certificates. Actual certificate chain, algorithms, renewal behavior, and compatibility with current Android TLS remain unknown until checked on the target TV.

Proposed policy:

- Use a dedicated TV-only OkHttp client; never install a process-wide trust-all manager or hostname verifier.
- Prefer per-device certificate/public-key pinning with **trust on first use (TOFU)**. Show an explicit warning and require confirmation before trusting an unfamiliar local certificate. Persist the fingerprint and reject unexpected changes until deliberate re-verification/re-pairing.
- Standard OkHttp pinning alone does not make a self-signed certificate trusted or solve hostname mismatch. Any custom trust/hostname handling must be constrained to the selected device and enrolled certificate, with tests and security review.
- TOFU cannot authenticate the initial connection by itself: local man-in-the-middle risk remains, and a displayed fingerprint without an independent comparison is not proof of TV identity. Do not describe this as fully secure pairing.
- If obsolete TLS algorithms are unsupported, report incompatibility rather than silently weakening the app's global TLS policy.
- Encrypt stored `AUTH_TOKEN` with an Android Keystore-backed key (for example, authenticated encryption in app-private storage). Keep UUID, endpoint, and trusted fingerprint as device metadata. Exclude credentials/encrypted token files from cloud backup and device transfer; handle missing/invalidated keys by clearing credentials and re-pairing. Never persist the PIN.
- No telemetry containing addresses, tokens, or pairing payloads. Provide “Forget TV” to remove credentials and trust enrollment.

## 6. Power and standby limitations

Home Assistant documents Quick Start versus Eco settings as relevant to availability; the historical API notes describe the HTTP server going away during sleep and Wake-on-LAN as unavailable in Eco mode. Do not promise that an HTTPS power-on key can wake an unreachable server.

First test while the TV is already on. Then characterize Quick Start and Eco behavior on the exact firmware. Wake-on-LAN, if supported and needed, is a later feature requiring verified MAC/address and network behavior. Display “unreachable” separately from a confirmed powered-off state.

## 7. Proposed architecture and milestones

No application code exists yet. Proposed native stack:

- Kotlin + Jetpack Compose UI, ViewModel and observable UI state.
- Coroutines for lifecycle-aware requests; OkHttp with explicit bounded timeouts and JSON parsing.
- Typed protocol layer for pairing/status/key requests; repository for device and token storage.
- A serialized, bounded command queue to preserve tap order. Cancel stale queued input on disconnect/background transitions. Start without long-press repeat; later repeat must be bounded and tested.
- **No unsafe retries:** power/mute toggles, volume increments, input cycle, and navigation have side effects. After a timeout the TV may already have executed a request. Disable automatic connection retries for the command client and avoid replay/interceptor retry logic. Report uncertain outcomes; retry safe reads only under a bounded policy.
- UI states: unconfigured, connecting, certificate confirmation, pairing/PIN, ready, permission denied, and error. Keep secrets out of saved UI state/logs.

Milestones:

1. Obtain model, firmware, IP, Android version, and power mode; install Java/Android SDK/build tooling (earlier check found none).
2. Confirm local HTTPS/certificate behavior, pairing, and a benign command on hardware.
3. Scaffold Compose project; implement manual endpoint, permission flow, pairing, secure storage, and minimal remote.
4. Validate failure handling and accessibility before expanding controls.
5. Add mDNS discovery, then consider legacy SSDP and standby wake only if useful for the actual device.

Out of scope initially: cloud accounts, casting/media streaming, app catalog launching, arbitrary settings, multiple TVs, IR, and universal Vizio compatibility.

## 8. Validation plan (not executed)

- Pair with correct PIN, leading-zero PIN, bad PIN, expired challenge, denied/blocked pairing, and malformed responses.
- Persist UUID/token through app/process restart and phone reboot; check TV reboot, token revocation, and “Forget TV.” Ensure backup/restore cannot leak or silently restore unusable credentials.
- Test HTTP 200 with non-success `STATUS.RESULT`, HTTP errors, missing fields, invalid JSON, socket/TLS errors, and bounded timeouts.
- Verify certificate enrollment, mismatch rejection, deliberate certificate replacement, and no credentials in logs or unrelated HTTP requests.
- Rapidly alternate navigation/volume inputs; verify queue ordering, bounded backpressure, no accidental duplicates, and no replay after timeout/reconnect.
- Verify each key on the target model, especially Home/SmartCast/Exit; do not infer success solely from a transport response.
- Exercise LAN permission grant, denial, revocation, and applicable target/OS combinations; airplane mode, Wi-Fi changes, isolated guest LAN, wrong IP/port, and offline TV.
- Compare TV on, Quick Start standby, Eco standby, and reboot behavior; document actual wake limits.
- Rotate portrait/landscape during pairing and commands; check TalkBack labels, focus order, contrast, large text, and at least **48dp** touch targets.
- For later discovery: no results, duplicate announcements, spoofed/non-Vizio DIAL devices, invalid description URLs, and multicast lock cleanup.

## 9. Sources

- [Community SmartCast API](https://github.com/exiva/Vizio_SmartCast_API) — protocol, pairing, ports, status envelope, historical SSDP and standby notes.
- [pyvizio](https://github.com/raman325/pyvizio) and [constants](https://github.com/raman325/pyvizio/blob/main/pyvizio/const.py) — maintenance-mode notice, successor link, endpoint/key tables. Previously fetched constants were reviewed locally; repository layout/branch may change.
- [vizaio successor](https://github.com/raman325/vizaio) — current implementation reference, not an Android dependency.
- [vizaio discovery source](https://github.com/raman325/vizaio/blob/main/src/vizaio/discovery.py) — mDNS type, DIAL fallback, manufacturer filtering, API ports.
- [vizaio key source](https://github.com/raman325/vizaio/blob/main/src/vizaio/_keys.py) — current mappings and source disagreements.
- [Home Assistant Vizio integration](https://www.home-assistant.io/integrations/vizio/) — practical compatibility, pairing and power-setting guidance.
- [Android local-network permission](https://developer.android.com/privacy-and-security/local-network-permission) — current OS/target-SDK LAN enforcement and Android 16 opt-in distinction.

## 10. Open questions for the owner

What is the TV's exact model/firmware and local IP? Which Android version is the phone running? Is Quick Start enabled? Until those are known and hardware tests pass, model compatibility, TLS feasibility, Home/Exit semantics, discovery visibility, and wake support remain unresolved.
