# Application Architecture Index

This index points to the current high-level application design and the detailed remote-access subsystem design. The existing [lowercase architecture document](architecture.md) predates the current release/build configuration and includes historical version/target-SDK facts; do not use those snapshots as current build metadata. Current package/build/API/ABI facts are recorded in [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md) and the Android module's `app/build.gradle`.

## Current system map

- [`architecture.md`](architecture.md): broader cloud-first Android application layers, agent/tool dispatch and existing security boundaries. Treat its dated build snapshot as historical until it is refreshed.
- [`REMOTE_ACCESS_ARCHITECTURE.md`](REMOTE_ACCESS_ARCHITECTURE.md): separation between remote desktop sessions and internet gateway/VPN sessions; existing components and extension contracts.
- [`REMOTE_DESKTOP_PROVIDERS.md`](REMOTE_DESKTOP_PROVIDERS.md): existing LAN/RDP code and factual RustDesk/QuickDesk integration status.
- [`HEADSCALE_GATEWAY.md`](HEADSCALE_GATEWAY.md): existing custom WireGuard gateway versus external Tailscale/Headscale ownership and limitations.
- [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md): repository identity, build constraints, baseline test blockers, inventory, feasibility evidence and implementation gates.

## Existing Android boundary

The app is a single Android application (`com.usmanandumar.app`) with namespace `com.opendroid.ai`. The repository retains existing Compose navigation, ViewModels, agent/provider architecture, MCP/approval logic, Room persistence and remote-access screens. Remote work must extend those modules, not replace them or create a second application. The requested minimum platform is API 28; the existing configured ABIs include `armeabi-v7a` and `arm64-v8a`; Java/Kotlin target 21.

## Status discipline

No provider or network feature should be reported as operational unless its transport and status are real and its tests/live evidence exist. Refer to the audit for current NOT TESTED/BLOCKED findings. Self-hosting templates describe operator configuration and do not assert a deployed server or physical-device connection.
