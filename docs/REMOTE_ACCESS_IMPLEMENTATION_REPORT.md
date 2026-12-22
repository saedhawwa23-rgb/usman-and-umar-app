# Remote access implementation report

**Updated:** 2026-12-22
**Repository:** `https://github.com/saedhawwa23-rgb/usman-and-umar-app`
**Active origin:** `https://github.com/saedhawwa23-rgb/usman-and-umar-app`
**Branch:** `feature/hybrid-task-orchestrator`
**Starting commit:** `a4e03c48d2e4dd6c123ce31b65d4a0873bea8cc1`
**Starting worktree:** clean
**Package:** `com.usmanandumar.app`

## Current result

The existing application remains intact. The branch contains baseline and architecture documentation plus operator templates for RustDesk Server OSS and Headscale. It does not contain an operational RustDesk/QuickDesk Android provider, an app-managed Headscale client, or new MCP/Automation remote-access tools.

The app configuration retains `minSdk 28`, Java 21, NDK `27.0.12077973`, CMake `3.22.1`, and ABI filters `armeabi-v7a` and `arm64-v8a`. Android CI built a debug APK and an unsigned R8 release APK with this toolchain. The retrieved debug APK contains native library directories for both target ABIs.

## Repository and device baseline

The configured fetch and push remote is `origin` at `saedhawwa23-rgb/usman-and-umar-app`. The requested starting commit is an ancestor of the current branch. At the time of this update, the branch was clean at `a4e03c48d2e4dd6c123ce31b65d4a0873bea8cc1`.

**Physical Android verification: BLOCKED — No accessible physical Galaxy M10 device.** ADB is not installed in this execution environment, and no attached-device interface is available. The target Galaxy M10 model, Android version, API level, ABI, storage, installation, runtime permissions, navigation, native loading, and crash logs were not inspected on hardware.

The API 28 Android CI job ran, but its uploaded report states `No compatible devices connected`. The workflow marks that matrix leg `continue-on-error`, so its green job summary is not API 28 emulator verification. The API 36 instrumented-test job passed in CI. Neither result is physical-device evidence.

## Existing components to preserve and extend

The repository has an existing remote session stack: `RemoteSessionManager`, `RemoteControlCoordinator`, transport and reconnect classes, `RemoteApprovalGate`, LAN client/server components, paired-device key storage, and remote-control UI. It also includes the vendored bVNC/aRDP/FreeRDP stack. The app's existing gateway uses `InternetGatewayController`, `GatewayTunnelService`, `GatewayKeyStore`, and a custom protocol. These are not Headscale/Tailscale integrations.

Security and action paths already include Keystore-backed secret storage, MCP registration infrastructure, agent risk/approval policy, action dispatch, and kill-switch patterns. Room is at schema version 16. No new manager, Room entity, MCP tool, automation action, provider registration, VPN service, or approval system was added by this work.

The existing `TailscaleDetector` can observe whether the Tailscale package appears installed, whether Android reports a VPN transport, and whether a local address falls in the tailnet CGNAT range. Android's VPN transport signal does not identify which VPN app owns the active tunnel. The detector therefore cannot authoritatively report Tailscale connection ownership, active routes, DNS, exit node, or ACL state.

## Verification matrix

| Area | Status | Evidence |
|---|---|---|
| Repository, origin, branch, starting commit | VERIFIED | `origin` and branch history inspected; starting SHA is present in history |
| Package, API floor, Java, ABI configuration | VERIFIED | App Gradle configuration inspected |
| NDK/CMake configuration | VERIFIED | App and workflows align on NDK `27.0.12077973` / CMake `3.22.1` |
| Unit tests and debug build | VERIFIED | Final-code PR Android CI run 51057781164 passed the unit-test/debug-build job |
| Android lint | VERIFIED | Final-code PR Android CI run 51057781164 passed the lint job |
| Unsigned R8/ProGuard release build | VERIFIED | Final-code PR Android CI run 51057781164 passed the unsigned release-build job |
| API 36 instrumented test job | VERIFIED | Run 51057781164 passed; CI job report uploaded |
| API 28 emulator test | BLOCKED | API 28 report states `No compatible devices connected`; matrix leg is allowed to continue on error |
| Debug APK native ABI packaging | VERIFIED | Retrieved APK contains `lib/armeabi-v7a/` and `lib/arm64-v8a/` |
| Debug APK install and runtime | NOT TESTED | No ADB or physical phone available |
| Galaxy M10 regression matrix | BLOCKED | No accessible target phone; feature-by-feature physical regression not run |
| Existing MCP, LLM providers, OpenSwarm, Colab, Notebook Library, Automation, Human Approval, Universal Remote, settings/navigation | PARTIAL | Project tests/build pass in CI; no end-to-end physical or live-account regression pass was performed |
| Existing LAN/remote desktop live session | NOT TESTED | No paired desktop/server session tested |
| RustDesk client integration/session | BLOCKED | App lacks an integrated RustDesk Android client; existing assets configure server deployment only |
| QuickDesk integration | BLOCKED | Separate upstream app has not been built or integrated into this project; no supported secure app-to-app contract was established |
| Headscale live deployment and node registration | NOT TESTED | Versioned example files exist; no server was deployed |
| App-managed or embedded Headscale VPN | BLOCKED | No complete maintainable API-28/ARM32 TUN, DNS, route, exit-node and lifecycle implementation is established |
| External Tailscale fallback in this app | PARTIAL | Manual documented client workflow and an existing observation helper exist; the app does not complete setup, authenticate, manage the external client, or reliably identify its VPN ownership |
| Approval-gated remote MCP/Automation actions | NOT IMPLEMENTED | Unsupported provider operations were not registered |
| Kill Switch for new providers | NOT TESTED | No new provider exists to exercise; existing kill-switch paths were not physically/live tested |
| RustDesk/Headscale server deployment templates | PARTIAL | Files are authored and YAML syntax parsed; Compose services were not started or validated against live servers |

## CI and build reliability

The final-code pull-request [Android CI run 51057781164](https://github.com/saedhawwa23-rgb/usman-and-umar-app/actions/runs/51057781164) passed the unit-test/debug-build, lint, API 36 instrumented-test, and unsigned R8 release-build jobs. The API 28 report is the exception described above.

The feature-branch [push run 51057760831](https://github.com/saedhawwa23-rgb/usman-and-umar-app/actions/runs/51057760831) failed while Maven Central returned HTTP 429 for Android/Kotlin Gradle plugin dependencies. A manual debug QA dispatch [run 51057771789](https://github.com/saedhawwa23-rgb/usman-and-umar-app/actions/runs/51057771789) failed resolving `com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.10` from Maven Central before tests or APK creation. These runs show intermittent repository throttling, not a source compilation failure.

The Android workflow already uses `gradle/actions/setup-gradle@v4` in every build, lint, instrumentation, and release job. Its cache is read-only outside `main`, and the workflow comments say this makes pull requests reuse a warm cache. A successful PR run confirms that the normal dependency-cache path can complete. No test or lint check was disabled to work around the 429s. A wider retry or untrusted-branch cache-write policy was not added because it could hide persistent repository failures or weaken cache isolation. Re-run the workflow on transient 429; use an approved dependency mirror or narrowly scoped retry policy only if failures recur with evidence.

## Debug APK artifact

The successful CI run uploaded `usman-and-umar-debug-apk`. The APK was downloaded and passed ZIP integrity validation. It is a debug build for QA, not a production release.

- [Download the debug APK](/home/ubuntu/Downloads/usman-and-umar-debug-qa/app-debug.apk)
- [SHA-256 checksum file](/home/ubuntu/Downloads/usman-and-umar-debug-qa/SHA256SUMS)
- SHA-256: `0a739cce9712e68176a4a054dfd2abb091513e7cd453f25358cafff1486a214a`
- Size: 260,800,456 bytes
- Included ABIs: `armeabi-v7a`, `arm64-v8a`

## Remote desktop decision and blocker

RustDesk Android is a full Flutter/Rust application, not a verified drop-in AAR for this Kotlin app. The separate `rustdesk-server` project provides self-hosted `hbbs` and `hbbr`, and a versioned server deployment template exists under `infra/rustdesk-server/`. No RustDesk client integration, server registration, streaming, input, authentication rejection, reconnect, or kill-switch session was tested.

QuickDesk is a separate MIT-licensed Flutter Android project with documented API/ABI targets. It has not been cloned, built, security-reviewed, or integrated here. Its separate-app presence is not an operational provider inside USMAN AND UMAR. Keep it unavailable until an actual build, supported handoff/auth contract, and device tests exist.

Alternative path: choose and verify a supported Android integration architecture before adding a provider. Otherwise keep the external application separate and label any launch/configuration helper as external-only, with no fabricated connection state.

## Headscale gateway decision and blocker

Headscale is a coordination/control plane. The documented supported client path uses the official Tailscale Android app's alternate-server configuration. That external application owns Android VPN permission, tunnel, DNS, routes, exit-node selection, reconnect, and teardown. USMAN AND UMAR does not own that external VPN session.

The app currently does not configure Headscale in Tailscale, complete enrollment, select exits/routes, or reliably observe Tailscale-specific connection state. A VPN transport signal is generic and can represent another VPN. No embedded `VpnService` implementation meeting all required control-plane, WireGuard/TUN, DNS, routes, exit nodes, teardown, reconnect, API 28, and ARM32 requirements was proven. The Headscale Compose/config/ACL examples were not deployed. Do not claim registration, connectivity, route access, or ACL state from configuration alone.

## Security and implementation gates

Keep remote actions behind the existing approval, authorization, audit, and kill-switch paths. Do not register MCP or Automation operations for unsupported providers. Do not place passwords, private keys, auth keys, or session credentials in logs, audit records, ordinary database fields, URLs, or checked-in config. Do not stop a competing VPN without explicit user action. Review AGPL obligations before bundling or distributing modified RustDesk client code. Keep production signing separate from debug QA artifacts.

## Exact next steps

1. Attach an authorized Galaxy M10 over USB with developer options and USB debugging enabled. Install ADB on the workstation and confirm the serial with `adb devices -l`. Verify model, Android release/API, ABI, and storage before installing the debug APK.
2. Install the QA APK with `adb install -r app-debug.apk`. Launch it, capture `adb logcat` around startup, and exercise navigation, permissions, MCP setup, existing remote screens, automation/approval flows, settings, and existing device management. Record each test separately with screenshots/logs; do not include secrets.
3. To verify API 28 automation, repair the CI emulator connection for the API 28 job or run an API 28 emulator locally. Require actual connected-test results rather than relying on the `continue-on-error` wrapper.
4. For remote desktop validation, provide a reachable authorized RustDesk server and a test host/device. First select a maintained Android client integration path and verify its license, API 28/ARM32 build, identity handoff, approval boundary, and lifecycle. Then test connection, stream, input, rejection, teardown, reconnect, and kill switch.
5. For Headscale validation, provide a TLS-reachable test control server and authorized account. Enroll through the official Tailscale Android app, then verify VPN owner, registration, routes, DNS and exit-node behavior on-device. Keep external ownership explicit and require user confirmation for VPN conflicts.
6. For signing, have a repository administrator verify required Actions signing-secret configuration through GitHub's authorized UI/API, then run the hybrid workflow only after confirming it targets the expected non-production artifact. This execution could not list repository secrets due GitHub API HTTP 403 and did not run the signing workflow.
7. Re-run push Android CI after transient Maven Central 429 failures. Preserve checks; do not disable tests/lint or accept unsigned/debug-signed output as a production release.

## Related documentation

- [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md)
- [`REMOTE_DESKTOP_PROVIDERS.md`](REMOTE_DESKTOP_PROVIDERS.md)
- [`HEADSCALE_GATEWAY.md`](HEADSCALE_GATEWAY.md)
- [`REMOTE_ACCESS_ARCHITECTURE.md`](REMOTE_ACCESS_ARCHITECTURE.md)
- [`ARCHITECTURE.md`](ARCHITECTURE.md)
- [`NETWORK_SETUP.md`](../NETWORK_SETUP.md)
- [`ROUTER_SETUP.md`](../ROUTER_SETUP.md)
- [`RustDesk server template`](../infra/rustdesk-server/README.md)
- [`Headscale template`](../infra/headscale/README.md)
