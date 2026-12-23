# Remote desktop providers — verified baseline

This page distinguishes repository features from upstream projects that are merely available for evaluation. A server deployment template or editable host field is not a desktop client. Provider operations remain unavailable unless an end-to-end implementation is built and tested.

| Provider | Repository evidence | Current status | Capability claims allowed |
|---|---|---|---|
| Existing desktop agent / LAN agent | Existing remote client/session stack plus `ExistingDesktopAgentProvider` registered in `RemoteAccessProviderRegistry`; MCP routes per device | IMPLEMENTED / PARTIAL — adapter and provider-reported status/actions exist; the production connected-device probe currently fails closed to no connected ID, and live LAN/device path is not tested | Paired devices may be listed; status is AVAILABLE unless a real connected ID is wired; screenshots/input require a real connected session and existing owner input permission |
| FreeRDP/aRDP/bVNC | Vendored bVNC/aRDP and FreeRDP source/dependency setup; current app Gradle depends on `:bVNC` | PARTIAL — integration sources exist; Gradle test/build currently blocked by sandbox toolchain | RDP client only where the existing screen path demonstrably launches it; not RustDesk protocol compatibility |
| RustDesk self-hosted | `RustDeskConfig`, Keystore-backed `ProviderConfigStore`, `RustDeskProvider`, validated fields, UI, and MCP per-provider routing | CONFIG IMPLEMENTED; live session **BLOCKED** with upstream-gap evidence | Configured ID may be shown as BLOCKED; no session, screenshot, input or status is claimed to work |
| QuickDesk | Registered `QuickDeskProvider` with zero capabilities, evaluation-only ID, structured `NOT_IMPLEMENTED` results | EVALUATION ONLY / NOT_IMPLEMENTED | Do not show live presence or offer operational session actions |
| Headscale via external Tailscale | `HeadscaleGatewayConfig`, gateway UI/conflict observer, local-only teardown, gateway MCP status/guidance tools | CONFIG/GUIDANCE IMPLEMENTED; live VPN management NOT_IMPLEMENTED / NOT TESTED | Tailscale app owns VPN; this app cannot report live routes/exit-node/ACL state or disconnect it |

## RustDesk evaluation

The official [RustDesk Android/mobile project](https://github.com/rustdesk/rustdesk) is a multi-component Flutter/Rust application, not a drop-in Android AAR demonstrated by its general desktop build guide. The project is AGPL-3.0. No reusable client AAR or stable app-to-app API was verified for this repository. A JNI library alone would not supply UI, authentication, rendezvous/relay negotiation, screen stream decoding, input, pairing, lifecycle, provider status, and revocation. Consequently, this branch supplies only the independently useful OSS server deployment template and does not describe an operational Android RustDesk provider.

The upstream [RustDesk server](https://github.com/rustdesk/rustdesk-server) provides `hbbs` and `hbbr`; see [`infra/rustdesk-server/README.md`](../infra/rustdesk-server/README.md). This application does not yet configure those servers or connect a RustDesk client. Server license and client license obligations are separate; any modified client redistribution needs license review, required notices, and corresponding-source compliance before release.

## QuickDesk evaluation

The upstream [QuickDesk project](https://github.com/barry-ran/QuickDesk) is MIT-licensed and includes a real Flutter Android subproject with Kotlin services. Its current documentation describes controller and host roles, WebRTC signaling/streaming, permissions, and ARM32/ARM64 APK targets. The Android guide lists minSdk 24 and the upstream build instructions use Flutter 3.44.0/JDK 17/Android SDK 36. The upstream technical plan identifies real-device integration as still pending, and its Gradle release build uses the debug signing key; neither upstream status nor an upstream APK is production integration evidence for this app.

The QuickDesk source has not been cloned, built, tested, packaged or launched by this task. The current application targets Java 21 and API 28; any bundled or external-client path still needs a supported, secure interoperability contract, verified installation/launch handling, intent safety, identity exchange, approval semantics, status reporting, artifact provenance, and physical-device tests. Until those gates pass, the optional `QUICKDESK` provider must report unavailable rather than fabricate online state or forward unsupported input.

## Existing app architecture to extend

The repository already contains the session lifecycle, LAN agent, remote RDP client, approval boundary, device pairing keys, reconnect code, remote UI, and an existing gateway/VPN service. Extend those boundaries; do not add a second session manager. Remote desktop sessions and VPN gateway sessions must remain distinct lifecycles. Provider adapters should report explicit booleans/capabilities derived from a real connected transport, and revocation must call the relevant provider rather than only deleting a local card.

The built-in `RemoteDesktopMcpConnector` is registered with the existing `UniversalToolRegistry`. It exposes `remote_desktop.list_devices`, `get_status`, `capture_screenshot`, `send_input`, `start_session`, `end_session` and `gateway.status`, `connect`, `disconnect`, `list_exit_nodes`, `select_exit_node`, `list_routes` using the registry's canonical connector tool names. Sensitive/mutating operations use the existing Human Approval risk gate and the connector rechecks the approval marker. Audit events are redacted and contain event ID, device ID, action, timestamp, approval state, result and provider; audit storage is in-memory only. Unsupported live operations return structured `BLOCKED`/`NOT_IMPLEMENTED`. No passwords/keys/tokens, typed input, or screenshot bytes enter hybrid audit events.

## Verification state

- Upstream source/license and documented API/minimum/ABI claims reviewed: VERIFIED (source-doc claim only).
- QuickDesk Android build in this repository/workspace: NOT TESTED.
- QuickDesk interoperability and physical M10 run: NOT TESTED.
- RustDesk Android AAR/library integration: BLOCKED / not established by reviewed sources.
- RustDesk server Compose deployment and client connection: NOT TESTED.
- Existing desktop agent live connectivity: NOT TESTED.
- Provider unit tests (including 18 MCP connector tests): VERIFIED locally; `:remote-protocol:test` also passes. The full app unit suite is PARTIAL on this ARM64 sandbox: 168 unrelated failures are Robolectric native-runtime incompatibility on Linux/aarch64, and one security-source test was corrected and then passed.
- Local lint/debug/unsigned-release verification: run is pending at the time of this documentation update; only its completed result and new CI run may be cited as evidence.
- Physical Galaxy M10, live LAN desktop, RustDesk session, and live Headscale/Tailscale enrollment/routing: NOT TESTED. RustDesk live session remains BLOCKED. API 28 emulator evidence remains dependent on an actual connected API 28 test device, not a successful wrapper job.

## Upstream sources

- https://github.com/rustdesk/rustdesk
- https://github.com/rustdesk/rustdesk-server
- https://github.com/barry-ran/QuickDesk
- https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/README.md
- https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/android/app/build.gradle.kts
- https://github.com/barry-ran/QuickDesk/blob/master/docs/dev/Android%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%8A%80%E6%9C%AF%E6%96%B9%E6%A1%88.md
