# Remote Access Baseline Audit

- **Audit date:** 2026-12-22
- **Repository:** `https://github.com/saedhawwa23-rgb/usman-and-umar-app`
- **Active origin:** `https://github.com/saedhawwa23-rgb/usman-and-umar-app` (fetch and push)
- **Branch:** `feature/hybrid-task-orchestrator` tracking `origin/feature/hybrid-task-orchestrator`
- **Baseline commit:** `589dd3fcf62f084ceffb34518bec4b311d2b01e0`
**Initial working tree:** clean

## Executive summary

The requested feature branch already contains a considerable remote-access foundation. It has a shared `remote-protocol` module, a LAN remote-control implementation with pairing/key storage and approval checks, a vendored Android bVNC/aRDP/FreeRDP client stack, and an experimental WireGuard-style gateway tunnel. It also has Tailscale presence detection, MCP and agent approval components, and an existing action kill-switch pattern. These components must be extended rather than replaced.

The baseline is not currently build-verified in this checkout. `./gradlew --no-daemon testDebugUnitTest` fails during Gradle project configuration because the configured `:freerdpcore` project directory is absent at `third_party/remote-desktop-clients/remoteClientLib/jni/libs/deps/FreeRDP/client/Android/Studio/freeRDPCore`. The vendored client instructions refer to a prebuilt-dependency restoration script; no `.gitmodules` entries or initialized submodules are present. Do not describe the build as passing until dependencies are reproducibly restored and the tests rerun.

No RustDesk, QuickDesk, or Headscale implementation or deployment assets were present during the file inventory. The existing gateway is not evidence of Tailscale/Headscale compatibility: it uses the project's own gateway protocol and `VpnService` path. A compatibility decision requires upstream research and a complete integration proof; no embedded Tailscale client is established by this audit.

## Repository and Git baseline

- `git remote -v` shows the original `saedhawwa23-rgb/usman-and-umar-app` URL as the sole `origin`; the migration candidate `umaracheri-del/usman-and-umar-app` was not in use or confirmed as active, so it was not substituted.
- The requested branch exists on origin and was checked out with tracking configured.
- Initial branch status was clean at the baseline SHA above.
- No files were changed before establishing this baseline.

## Build, manifest, CI, and native configuration

- Android application module: `:app`; namespace `com.opendroid.ai`; application ID `com.usmanandumar.app`.
- `app/build.gradle`: `minSdk 28`, `targetSdk 36`, Java source/target 21, Kotlin JVM target 21, `compileSdk 36`, and ABI filters `armeabi-v7a` and `arm64-v8a`.
- **NDK requirement:** the original baseline had split NDK pins. The implementation aligns `app/build.gradle` and Android workflows to NDK `27.0.12077973` and CMake `3.22.1`. The final-commit GitHub Android CI built debug and unsigned release APKs with these settings; the debug APK contains native libraries for both `armeabi-v7a` and `arm64-v8a`. Physical-device loading remains untested.
- The package ID and API-28 minimum agree with the supplied requirements. ABI support currently includes the required 32-bit ARM and 64-bit ARM.
- CI includes Android tests/lint/build and artifact workflows. The QA/debug workflow explicitly checks package/version/signing metadata; it is not a production release. The release build refuses to proceed without configured release signing.
- Root Gradle settings include `:app`, `:remote-protocol`, vendored `:common`, `:pubkeyGenerator`, `:remoteClientLib`, `:bVNC`, and `:freerdpcore`; the last path points into dependencies that were not present in the checkout.
- No `.gitmodules` entries or submodule status entries were reported. The vendored desktop-client README describes `download-prebuilt-dependencies.sh` as one build preparation path. CI completed native packaging for the existing client stack; runtime loading on a physical device has not been verified.
- Existing NDK/CMake settings do not demonstrate that RustDesk or Tailscale native artifacts are available. No fake native bindings or binaries should be added to bridge the gap.

## Existing implementation inventory and reuse points

### Remote desktop and device access

- `app/src/main/java/com/opendroid/ai/core/remote/` contains `RemoteSessionManager`, `RemoteControlCoordinator`, `RemoteControlService`, `RemoteRequestHandler`, `RemoteTransport`, `RemoteTransportController`, `RemoteReconnectSupervisor`, `ReconnectionCoordinator`, `RemoteApprovalGate`, `LanRemoteClient`, `LanRemoteControlServer`, `DeviceKeyStore`, and `KeystorePairedDesktopStore`.
- Existing UI includes `RemoteControlScreen`, `RemoteControlViewModel`, and `RemoteDesktopView`; tests cover remote session management, transport, coordinator sessions, approval, request handling, service behavior, LAN server, and view mapping.
- Existing FreeRDP/RDP entry points include `FreeRdpConnection.kt`, `third_party/remote-desktop-clients`, `bVNC`, `remoteClientLib`, and the referenced `freerdpcore` Gradle module. The vendored upstream README identifies the stack as Android VNC/RDP/SPICE clients and states that the client source has license terms documented in its repository; review the exact included license and distribution obligations before expanding distribution.
- The existing LAN desktop agent and shared lifecycle should be preserved. A single provider registry/adapter layer may be added only after checking whether current manager contracts can be extended without breaking the established flow.
- No RustDesk or QuickDesk sources, modules, provider identifiers, or configuration were found by the initial repository-wide search. Device Wall inventory and live provider status are not established by the available filenames; inspect the existing screen/view-model state before adding UI.

### Gateway, VPN, and session management

- The application has `InternetGatewayController.kt`, `GatewayTunnelService.kt`, `GatewayKeyStore.kt`, `GatewayKeys.kt`, `ExitIpVerifier.kt`, and `TailscaleDetector.kt`.
- The protocol module includes `GatewayConfig`, `DesktopGatewayConfig`, `GatewayPeer`, and `X25519`, plus SOCKS5/HTTP bridge code. Existing tests include `GatewayConfigTest` and `TailscaleDetectorTest`.
- `GatewayTunnelService` is an existing VPN service path and therefore must be treated as the existing VPN manager, not duplicated. The key store persists a framed credential blob through the shared secret storage API and clears the temporary plaintext buffer on the write path.
- `TailscaleDetector` detects an external client; detection alone does not establish control-server configuration, node registration, exit-node/route control, ACL state, or VPN ownership. The existing custom gateway must not be presented as Headscale/Tailscale compatible without protocol evidence.
- No Headscale deployment configuration, Tailscale Android SDK integration, or verified external-client setup path was found in the initial inventory.

### Security, approvals, MCP, automation, and persistence

- Secret handling includes `KeystoreSecretStorage.kt` and the `SecretBytesStore` interface, plus `DeviceKeyStore`, `KeystorePairedDesktopStore`, and gateway-specific key storage. These should be reused; credentials must not flow into logs or ordinary database fields.
- Existing remote access uses `RemoteApprovalGate`; agent/automation has `ActionRisk`, `AutoApprovalPolicy`, `AgentToolRegistry`, `AgentLoop`, connector-level approval coordination, and an existing action-dispatcher kill-switch test. Reuse these approval and execution paths; do not introduce a second approval framework.
- MCP infrastructure includes `McpServer`, `McpConfigStore`, tool discovery and platform adapters, and MCP/connector tests. The baseline inventory did not identify the requested `remote_desktop.*` and `gateway.*` tool contracts; additions must be registered through this existing mechanism and gated via existing approval.
- Room is `OpenDroidDatabase` schema version 16, with committed schemas and migrations through `MIGRATION_15_16`. No dedicated remote-device/session tables were identified in the initial entity inventory. Prefer existing persistence unless requirements prove that a schema change is necessary; any change needs a new migration and schema test.
- Existing automation/task architecture includes the workspace workflow engine and execution engine. Their lifecycle should remain distinct from desktop session and VPN lifecycle managers.

## Baseline verification results

| Check | Result | Evidence |
|---|---|---|
| Repository identity and active origin | VERIFIED | Sole `origin` is `saedhawwa23-rgb/usman-and-umar-app`; migration candidate not confirmed |
| Requested branch and initial cleanliness | VERIFIED | `feature/hybrid-task-orchestrator`, clean at `589dd3fcf62f084ceffb34518bec4b311d2b01e0` |
| Package ID and min API | VERIFIED | Gradle sets `com.usmanandumar.app`, `minSdk 28` |
| Java 21 / ABI filters | VERIFIED | Java/Kotlin target 21; `armeabi-v7a`, `arm64-v8a` |
| Required NDK 27 / CMake 3.22.1 and CI builds | VERIFIED | Final-commit PR CI built debug and unsigned release APKs; debug artifact includes native `.so` files for both target ABIs |
| Local baseline `testDebugUnitTest` | BLOCKED | After dependency restore, local Gradle stopped before tests because `javac` and Android SDK are absent |
| Final-commit PR CI unit tests, debug build, lint, unsigned release build | VERIFIED | [Android CI run 51057781164](https://github.com/saedhawwa23-rgb/usman-and-umar-app/actions/runs/51057781164) completed successfully |
| API 28 emulator/instrumented device path | NOT TESTED | Uploaded API 28 report says `No compatible devices connected`; a green job wrapper is not proof of an emulator/device test |
| Native ABI packaging | VERIFIED | Downloaded debug APK lists `lib/armeabi-v7a/` and `lib/arm64-v8a/`; actual physical-device library loading remains untested |
| Debug APK artifact and integrity | VERIFIED | `usman-and-umar-debug-apk` from run 51057781164; SHA-256 `0a739cce9712e68176a4a054dfd2abb091513e7cd453f25358cafff1486a214a` |
| Physical Samsung Galaxy M10 | NOT TESTED | No physical device/evidence available in this environment |
| Remote desktop live provider and network connectivity | NOT TESTED | No server/client pairing or live integration verification performed |
| Headscale/Tailscale gateway registration/routing | NOT TESTED | Template files exist but are not deployed; no live server available |

## Build limitations, security risks, and compatibility risks

1. **Dependency restoration:** the repository's documented script restored the ignored FreeRDP dependency directory; its archive checksum is not pinned by the script. Restore from the documented upstream release and inspect outputs; do not commit the large generated dependency tree or native libraries without provenance and licensing review.
2. **Toolchain change:** NDK 27.0.12077973/CMake 3.22.1 are pinned consistently and final-commit CI successfully packaged the existing native libraries for both ABIs. Physical-device loading/runtime behavior is still unverified.
3. **Remote capability overclaim:** detecting a peer, configuring a server address, or compiling a library is not proof of screen streaming, control, pairing, relay behavior, VPN routing, or ACL enforcement. Represent unimplemented operations as unavailable.
4. **VPN lifecycle conflict:** Android permits one active `VpnService` per profile. The existing custom `GatewayTunnelService` and external VPN apps can conflict. Do not start/stop another provider implicitly; report ownership and conflict accurately.
5. **Credential exposure:** remote access involves reusable session passwords, device keys, gateway private keys, and pre-authentication credentials. Continue using Keystore-backed storage and strict redaction; never serialize secrets in audit events.
6. **Approval and audit:** control input, screenshot capture, session start, and gateway route/connection changes require the existing approval checks. Existing audit coverage for the requested action set must be proven before exposing MCP/automation tools.
7. **Distribution/licensing:** third-party remote desktop code is vendored and native. Verify every included component's actual license, notice and corresponding-source requirements before redistribution; RustDesk is stated in the project brief as AGPL-3.0, requiring a separate legal/compliance assessment before integrating or distributing modified client code.
8. **API 28 / ARM32:** maintain API 28 and `armeabi-v7a` support through all new Android and native dependencies; no verification is yet available for candidate RustDesk or Tailscale libraries.

## Components to reuse and extend

- Extend `RemoteSessionManager` / `RemoteControlCoordinator` and related `RemoteTransport` abstractions for desktop providers; do not create a parallel session manager.
- Extend `InternetGatewayController` and `GatewayTunnelService` only for the currently supported custom gateway, or add a clearly separate adapter for an independently verified external Tailscale client. Do not blend VPN and desktop lifecycle state.
- Reuse `RemoteApprovalGate`, agent `ActionRisk`/approval policy, MCP registration, existing audit/action logging, and Keystore-backed `SecretBytesStore`.
- Preserve `OpenDroidDatabase` schema/migrations unless actual device inventory needs cannot be served by current storage; introduce schema changes only with a migration and migration tests.
- Preserve the existing remote screens, application navigation, automation/workflow engine, providers, OpenSwarm/Colab nodes, and release signing protections.

## Missing capabilities at audit time

- Verified RustDesk Android integration path and provider implementation.
- QuickDesk integration into this app, app-side build reproducibility, security review, and physical-device verification. Upstream source/docs indicate a real Android client, MIT license, API 24 minimum and ARM32 target, but the upstream guide says real-device integration is pending.
- Headscale deployment assets are now authored at `infra/headscale/` and the separate server architecture is documented; Compose/config/ACL validation and a live deployment remain untested.
- App-managed official Tailscale client integration and status reporting; upstream Headscale supports an external-client manual path, but this app has not implemented it. Embedded VPN remains unverified.
- Real provider-backed device inventory/Device Wall actions for new providers.
- Approval-gated MCP/automation tools for the requested action set and evidence of secret-safe audit logging.
- Working Kill Switch coverage for remote desktop sessions and gateway teardown, including reconnect cancellation and credential cleanup.
- Physical Galaxy M10 test evidence; API 28 emulator coverage is not established by the CI report, although unit tests/debug build/lint/unsigned release build passed in the PR CI run.

## Implementation plan and gates

1. FreeRDP dependencies have been restored using the repository script; run a passing baseline in a JDK-with-compiler/Android-SDK environment or document the remaining toolchain blocker.
2. NDK/CMake pins are aligned to NDK 27.0.12077973 / CMake 3.22.1 while preserving API 28, Java 21 and both ABIs; CI packaging passed, with runtime loading still requiring device validation.
3. Inspect existing remote/gateway UI, provider abstractions, approval/audit dispatch, and persistence in depth; add architecture only by extension.
4. Verify current official RustDesk Android/client/server sources, build targets, integration surface and license obligations. Add only server deployment assets or a provider adapter supported by verifiable upstream behavior; do not call configuration-only support an operational client.
5. Verify QuickDesk repository authenticity, maintenance, license, Android implementation, API/ABI support, signaling, security, and reproducible build before treating it as a provider; otherwise document the blocker.
6. Create Headscale assets only against a documented supported release/configuration. Verify ACL examples, keys, routes and control plane semantics; never include private keys or reusable auth keys.
7. Gate embedded Android VPN integration on proof of all required control-plane, WireGuard, `VpnService`/TUN, DNS, route, exit-node, teardown and lifecycle pieces for API 28/ARM32. If that cannot be maintained, implement a truthful external-client fallback only after verifying custom-control-server support and VPN status behavior.
8. Add only real provider capabilities to the existing dashboard; integrate remote MCP/automation actions through the current Human Approval and audit mechanisms, then cover all state transitions and Kill Switch behavior with tests.
9. Run unit tests, lint, debug build, ABI verification, available integration tests and CI. Mark physical-device/live network tests separately and never claim success without evidence. Keep unsigned/debug APKs separate from signed production releases.

## Immediate next checks

- The documented FreeRDP dependency restore is complete and remains ignored; obtain a JDK with `javac` and Android SDK, then rerun the baseline tests and inspect native outputs.
- Review current remote desktop and gateway UI/model/controller contracts, kill-switch behavior, tool registration and audit coverage.
- Verify upstream project state and build/legal facts before making provider claims or adding infrastructure files.


## Follow-up: upstream feasibility and baseline recovery

**Follow-up date:** 2026-12-22. The repository-supplied dependency script successfully downloaded/extracted the ignored FreeRDP dependency archive (release dependency set 17), applied its documented compatibility patch, and populated the missing project directory. These generated files remain ignored. The command `./gradlew --no-daemon testDebugUnitTest :remote-protocol:test` advanced past missing-project configuration but failed before test execution because Gradle's discovered `/usr/lib/jvm/java-21-openjdk-arm64` installation has no Java compiler (`javac` absent; only a Java 21 runtime is installed). There is also no Android SDK configured (`ANDROID_HOME` empty and no common SDK path found). Therefore tests, lint, and APK/native build remain BLOCKED by this sandbox toolchain. No JDK or Android SDK was installed as part of the audit.

### Verified upstream facts (reviewed 2026-12-22)

- **RustDesk:** The official `rustdesk/rustdesk` repository identifies itself as AGPL-3.0, and its tree contains desktop and mobile Flutter sources plus Rust/Cargo and native dependencies. Its general build guide explicitly covers desktop platforms only; the available source did not identify a reusable AAR/library suitable for embedding in this Java/Kotlin app. Therefore a working RustDesk provider cannot be asserted from a shared library or config fields. The separate upstream `rustdesk/rustdesk-server` repository is also AGPL-3.0 and documents `hbbs`/`hbbr`, flags/environment configuration, and server ID/key handling. It has an upstream Docker Compose example with the common rendezvous/relay ports. A RustDesk self-hosting template is feasible, but not a RustDesk Android integration proof.
- **QuickDesk:** The specified `barry-ran/QuickDesk` repository is authentic and MIT-licensed, has a dedicated `quickdesk-android` Flutter client (with native Kotlin Android host services), and documents ARM32/ARM64 APK release targets. The subproject documents `minSdk 24`, so API 28 is within its claimed minimum; its Android source guide says M1–M4 are code-complete while real-device integration remains pending. The Android build instructions call for Flutter 3.44.0, JDK 17, Android SDK 36+, `flutter pub get`, `flutter test`, and `flutter build apk --release --split-per-abi --target-platform android-arm,android-arm64`. Its app build currently signs release builds with the public debug key, per its own build Gradle file, so upstream APKs are not suitable as production distribution. This is evidence of a buildable upstream Android implementation, but it has not been built or tested in this workspace, and no maintainable cross-app integration/launch/auth contract has been verified; QuickDesk must remain non-operational/unavailable here until those gates pass.
- **Headscale:** Official stable docs say Headscale supports the official Tailscale Android client. Its Android setup instructs users to install the official Tailscale app, choose Accounts → Use an alternate server, enter the Headscale server URL, and complete web login or enter a Headscale pre-authentication key. Official docs also describe route/exit-node registration and double opt-in: the node advertises the capability and an administrator approves routes at the control server; policy controls who may use routes. Headscale's exact `v0.29.9` example documents the configuration schema, including `server_url`, `listen_addr`, `noise.private_key_path`, `prefixes`, DERP, sqlite path, DNS, and policy mode/path. Its upstream README says it does not support or encourage container and reverse-proxy deployments; any provided Compose file must be labelled an operator-managed example, not a vendor-supported production architecture.
- **Tailscale Android architecture:** The official `tailscale/tailscale-android` repository describes itself as the open-source Android client and includes a dedicated Android app plus Go-based `libtailscale` package files such as backend, network, `multitun`, and `vpnfacade`. Its own build docs require Go and Android SDK and build/sign the full Android client. This confirms Android VPN behavior belongs to the full client application/service lifecycle; it does **not** establish `tsnet` or an arbitrary Go AAR as a drop-in VPN service. The API-28/ARM32 compatibility of a fork/embedded integration has not been independently verified. The external official app path is the preferred feasible route; this app must truthfully report that external VPN owns connectivity and must not claim that a launch/deep link has connected it.

### Authoritative sources reviewed

- RustDesk Android/upstream project and license: https://github.com/rustdesk/rustdesk
- RustDesk server settings and supported ports: https://github.com/rustdesk/rustdesk-server and https://github.com/rustdesk/rustdesk-server/blob/master/docker-compose.yml
- QuickDesk license/platforms/build and Android docs: https://github.com/barry-ran/QuickDesk, https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/README.md, https://github.com/barry-ran/QuickDesk/blob/master/quickdesk-android/android/app/build.gradle.kts, https://github.com/barry-ran/QuickDesk/blob/master/docs/dev/Android%E5%AE%A2%E6%88%B7%E7%AB%AF%E6%8A%80%E6%9C%AF%E6%96%B9%E6%A1%88.md
- Headscale stable Android client setup and client matrix: https://headscale.net/stable/usage/connect/android/ and https://headscale.net/stable/about/clients/
- Headscale versioned config example: https://raw.githubusercontent.com/juanfont/headscale/v0.29.9/config-example.yaml
- Headscale routes/exit-node approvals and policy: https://headscale.net/stable/ref/routes/
- Headscale container/reverse-proxy support note: https://github.com/juanfont/headscale
- Official Tailscale Android client source/build: https://github.com/tailscale/tailscale-android
- Tailscale `login-server` CLI setting: https://tailscale.com/kb/1241/tailscale-android

### Updated feasibility decisions

- **RustDesk Android:** BLOCKED as a native in-app provider pending a tested integration architecture and compatibility/license review. Provider configuration-only support or an explicitly external client integration can be documented as unavailable/limited, not presented as connected.
- **QuickDesk:** PARTIAL upstream feasibility only; actual project build, signed artifact, device/API/ABI validation and integration path are not tested. Do not enable an operational provider until these are evidenced.
- **Headscale gateway:** A maintained embedded VPN implementation is not established. Use the official external Tailscale Android app as the fallback path, with clear VPN ownership/conflict reporting, manual alternate-server setup, and no claim that an app link completes auth/registration. Even this integration has not yet been implemented or live-tested in the app.
- **Infrastructure:** RustDesk server assets and Headscale config/ACL templates can be added with documentation, but successful deployment/connectivity remains NOT TESTED. Pin images/versions intentionally, preserve private state/keys and never commit generated secrets.

### Final-commit CI follow-up

**Commit tested:** `82549b93384f613f6420aadbc279f23d2e05ddba` on `feature/hybrid-task-orchestrator`.

- The pull-request [Android CI run 51057781164](https://github.com/saedhawwa23-rgb/usman-and-umar-app/actions/runs/51057781164) completed successfully. Unit tests/debug build, Android lint, unsigned R8/ProGuard release build, and the API 36 instrumented-test job all reported success.
- The uploaded API 28 instrumented-test report records `No compatible devices connected`; do not count that as an API 28 emulator or Galaxy M10 verification.
- The separate push CI run 51057760831 failed during Maven Central resolution after HTTP 429 responses. The manual debug-QA dispatch 51057771789 failed resolving KSP from Maven Central before build/test and did not upload its own artifact.
- The successful PR run did upload debug artifact `usman-and-umar-debug-apk`. The retrieved APK passed ZIP integrity validation, contains `armeabi-v7a` and `arm64-v8a` native-library directories, is 260,800,456 bytes, and has SHA-256 `0a739cce9712e68176a4a054dfd2abb091513e7cd453f25358cafff1486a214a`. This verifies packaging, not installation or runtime on a physical device.

## Implementation continuation (Phases 1–4)

This continuation records code added after the accepted Phase Zero audit above; it does not revise or repeat the baseline audit.

| Area | Status | Repository evidence | Validation boundary |
|---|---|---|---|
| Provider abstraction/config (Phase 1) | IMPLEMENTED | `core/remote/provider/RemoteAccessProvider.kt`, secure provider config stores, RustDesk/Headscale validation and credential redactor; commits `1c64117` and descendants | JVM serialization, validation, and redaction tests pass; Android Keystore-backed path is compiled but not exercised on a physical device |
| Device Wall, gateway state/UI, Kill Switch (Phase 2) | IMPLEMENTED / PARTIAL | Provider-reported wall and capability-driven actions; VPN-slot conflict seam; local-only gateway teardown; hybrid Kill Switch coordination | Unit tests cover routing, conflict, validation, reconnect cancellation, ephemeral secret clearing and audit. Android VPN ownership and device lifecycle remain NOT TESTED |
| Remote desktop/gateway MCP tools (Phase 3) | IMPLEMENTED / PARTIAL | Built-in `RemoteDesktopMcpConnector` is registered in `UniversalToolRegistry`; sensitive tools use existing risk/approval gate and re-check approval; audit events include event ID, device, action, time, approval, result and provider | 18 connector tests pass. Existing desktop-agent transport operations use the existing client; RustDesk live sessions are BLOCKED with upstream-gap evidence; QuickDesk operations are NOT_IMPLEMENTED; Headscale connection/exit-node application remains external/manual |
| CI reliability (Phase 4) | IMPLEMENTED; CI run pending | `android-ci.yml` and `hybrid-task-apk.yml` use Gradle dependency cache plus exponential retry/backoff; debug APK inspection verifies API/package/ARM32 and records SHA-256; unsigned R8 release verification remains enabled without signing secrets | Workflow YAML parses. Local provider tests pass. Full suite on this ARM64 sandbox has Robolectric native-runtime failures; current CI run is required for authoritative green CI. |
| Docs/status (Phase 5) | IN PROGRESS at this commit | `HEADSCALE_GATEWAY.md`, `REMOTE_ACCESS_ARCHITECTURE.md`, `REMOTE_ACCESS_IMPLEMENTATION_REPORT.md`, and `REMOTE_DESKTOP_PROVIDERS.md` are being aligned with actual implementation | Use the current feature-branch CI run and artifact—not historical run 51057781164—as final evidence after push. |

### Current verification constraints

- Local `:app:testDebugUnitTest` collected 1,139 tests; 168 failed with the pre-existing Robolectric native-runtime error `Robolectric native runtime is not supported on Linux (aarch64)`. One unrelated retirement test exposed a forbidden implementation-name token in a source comment; the comment was corrected and that test now passes. The provider suite, including all 18 MCP connector tests, and `:remote-protocol:test` pass.
- Physical Samsung Galaxy M10, live RustDesk, and live Headscale/Tailscale enrollment/routing remain **NOT TESTED**. RustDesk client session remains **BLOCKED**; no native binary/JNI integration was fabricated. Headscale remains **HEADSCALE_VIA_TAILSCALE_CLIENT**, with the external Tailscale app owning VPN connectivity.
- This implementation continuation must not inherit the old baseline artifact checksum or CI result as evidence for new commits; report the actual Phase 4 workflow run, artifact URL and SHA-256 after it completes.
