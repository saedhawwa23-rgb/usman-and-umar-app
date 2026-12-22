# Remote desktop providers — verified baseline

This page distinguishes repository features from upstream projects that are merely available for evaluation. A server deployment template or editable host field is not a desktop client. Provider operations remain unavailable unless an end-to-end implementation is built and tested.

| Provider | Repository evidence | Current status | Capability claims allowed |
|---|---|---|---|
| Existing desktop agent / LAN agent | `RemoteControlCoordinator`, `RemoteSessionManager`, `RemoteControlService`, `LanRemoteClient`, `LanRemoteControlServer`, `RemoteApprovalGate`, `KeystorePairedDesktopStore`, and related tests | PARTIAL — code exists; current tests/live device and LAN paths were not run in this sandbox | Existing code path only; don't infer WAN discovery, file transfer, or live online state |
| FreeRDP/aRDP/bVNC | Vendored bVNC/aRDP and FreeRDP source/dependency setup; current app Gradle depends on `:bVNC` | PARTIAL — integration sources exist; Gradle test/build currently blocked by sandbox toolchain | RDP client only where the existing screen path demonstrably launches it; not RustDesk protocol compatibility |
| RustDesk self-hosted | Separate upstream `hbbs`/`hbbr`; templates at `infra/rustdesk-server/` | PARTIAL — server template only; no RustDesk client integration in this app | Server installation and settings can be documented; this app must not claim it can connect/control through RustDesk |
| QuickDesk | Separate upstream MIT-licensed project with `quickdesk-android` Flutter client; ARM32/ARM64 build instructions and minSdk 24 are documented upstream | BLOCKED as an app provider pending build/test in this repository and a supported app-to-app integration contract | Do not show live provider presence or expose connection actions yet |

## RustDesk evaluation

The official [RustDesk Android/mobile project](https://github.com/rustdesk/rustdesk) is a multi-component Flutter/Rust application, not a drop-in Android AAR demonstrated by its general desktop build guide. The project is AGPL-3.0. No reusable client AAR or stable app-to-app API was verified for this repository. A JNI library alone would not supply UI, authentication, rendezvous/relay negotiation, screen stream decoding, input, pairing, lifecycle, provider status, and revocation. Consequently, this branch supplies only the independently useful OSS server deployment template and does not describe an operational Android RustDesk provider.

The upstream [RustDesk server](https://github.com/rustdesk/rustdesk-server) provides `hbbs` and `hbbr`; see [`infra/rustdesk-server/README.md`](../infra/rustdesk-server/README.md). This application does not yet configure those servers or connect a RustDesk client. Server license and client license obligations are separate; any modified client redistribution needs license review, required notices, and corresponding-source compliance before release.

## QuickDesk evaluation

The upstream [QuickDesk project](https://github.com/barry-ran/QuickDesk) is MIT-licensed and includes a real Flutter Android subproject with Kotlin services. Its current documentation describes controller and host roles, WebRTC signaling/streaming, permissions, and ARM32/ARM64 APK targets. The Android guide lists minSdk 24 and the upstream build instructions use Flutter 3.44.0/JDK 17/Android SDK 36. The upstream technical plan identifies real-device integration as still pending, and its Gradle release build uses the debug signing key; neither upstream status nor an upstream APK is production integration evidence for this app.

The QuickDesk source has not been cloned, built, tested, packaged or launched by this task. The current application targets Java 21 and API 28; any bundled or external-client path still needs a supported, secure interoperability contract, verified installation/launch handling, intent safety, identity exchange, approval semantics, status reporting, artifact provenance, and physical-device tests. Until those gates pass, the optional `QUICKDESK` provider must report unavailable rather than fabricate online state or forward unsupported input.

## Existing app architecture to extend

The repository already contains the session lifecycle, LAN agent, remote RDP client, approval boundary, device pairing keys, reconnect code, remote UI, and an existing gateway/VPN service. Extend those boundaries; do not add a second session manager. Remote desktop sessions and VPN gateway sessions must remain distinct lifecycles. Provider adapters should report explicit booleans/capabilities derived from a real connected transport, and revocation must call the relevant provider rather than only deleting a local card.

The future MCP surface (`remote_desktop.list_devices`, `.get_status`, `.capture_screenshot`, `.send_input`, `.start_session`, `.end_session`) is not a claim of current registration. Screenshots, control input and session starts must flow through the repository's existing human approval and audit systems once the tools are implemented. Passwords/keys/tokens must never appear in logs or audit records.

## Verification state

- Upstream source/license and documented API/minimum/ABI claims reviewed: VERIFIED (source-doc claim only).
- QuickDesk Android build in this repository/workspace: NOT TESTED.
- QuickDesk interoperability and physical M10 run: NOT TESTED.
- RustDesk Android AAR/library integration: BLOCKED / not established by reviewed sources.
- RustDesk server Compose deployment and client connection: NOT TESTED.
- Existing desktop agent live connectivity: NOT TESTED.
- Local tests/lint/APK: BLOCKED by the missing Java compiler and Android SDK in this sandbox. Final-commit PR CI passed unit tests, debug build, lint, and unsigned release build; the API 28 test report says no compatible device was connected. See [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md) for exact runs and artifact checksum.

## Upstream sources

- https://github.com/rustdesk/rustdesk
- https://github.com/rustdesk/rustdesk-server
- https://github.com/barry-ran/QuickDesk
- https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/README.md
- https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/android/app/build.gradle.kts
- https://github.com/barry-ran/QuickDesk/blob/master/docs/dev/Android%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%8A%80%E6%9C%AF%E6%96%B9%E6%A1%88.md
