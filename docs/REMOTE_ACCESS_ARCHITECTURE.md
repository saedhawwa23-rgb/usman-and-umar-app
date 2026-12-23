# Remote Access Architecture

## Boundaries

Remote desktop and remote internet gateway are separate subsystems. They share identity, security/approval, event history and UI entry points where useful, but they do not share a session or VPN lifecycle manager.

```mermaid
flowchart LR
  UI[Existing Remote Control UI] --> D[Desktop session boundary]
  UI --> G[Gateway / VPN boundary]
  D --> P[Provider adapters]
  P --> LAN[Existing LAN desktop agent]
  P --> RDP[Existing FreeRDP / bVNC path]
  P --> RD[RustDesk config; live client BLOCKED]
  P --> QD[QuickDesk evaluation only / NOT_IMPLEMENTED]
  G --> V[Existing GatewayTunnelService]
  G -. manual external fallback, not app-owned .-> TS[Official Tailscale Android app]
  TS --> HS[Headscale coordination server]
  D --> A[Existing Human Approval + audit]
  G --> A
  A --> M[Existing MCP / automation execution]
```

The diagram distinguishes existing code from future integration. A dotted edge is documentation, not an installed provider or connection.

## Components to preserve and extend

The existing remote package contains `RemoteSessionManager`, `RemoteControlCoordinator`, `RemoteControlService`, `RemoteRequestHandler`, `RemoteTransport` / `RemoteTransportController`, reconnect coordination/supervision, `RemoteApprovalGate`, LAN client/server, and paired-device key stores. Existing UI is in `RemoteControlScreen`, `RemoteControlViewModel` and `RemoteDesktopView`. FreeRDP/bVNC is vendored and used by the app. Extend these interfaces; do not create another desktop lifecycle manager.

The existing gateway package contains `InternetGatewayController`, `GatewayTunnelService`, `GatewayKeys`, `GatewayKeyStore`, and `ExitIpVerifier`, plus shared gateway protocol/key types in `remote-protocol`. Extend this owner only for its custom WireGuard-compatible path. A future external Tailscale integration must truthfully reflect that the other Android app owns the active VPN. Never combine a remote desktop connection with a VPN state machine.

Security reuses Keystore-backed `SecretBytesStore`, `RemoteApprovalGate`, and the existing agent/tool approval policy. MCP tools and automation capabilities must be registered only through existing tool/approval dispatch; no parallel approval subsystem. Room currently uses schema version 16; do not add device/session persistence without a demonstrated need and a tested Room migration.

## Provider truth model

A provider reports a stable provider ID, actual lifecycle state, timestamp/source of last observation, and explicit capability set. Capability `false` or `unknown` is not inferred as true from configuration. For example, online means the actual provider reported a device online; “configured” is not “online”. A screenshot thumbnail exists only after an authorized provider capture; never use synthetic previews.

The implemented provider registry includes `RUSTDESK_SELF_HOSTED`, `QUICKDESK` (evaluation only), `EXISTING_DESKTOP_AGENT`, and `HEADSCALE_VIA_TAILSCALE_CLIENT`. RustDesk configuration is stored securely, but live sessions return structured **BLOCKED** with upstream-gap evidence; no client library was fabricated. QuickDesk declares no capabilities and returns structured **NOT_IMPLEMENTED**. The existing desktop-agent adapter wraps the existing paired desktop store/client and truthfully reports session state from an injected connection probe (the current production binding reports no connected ID until session wiring supplies one). Headscale stores and displays gateway intent but has no desktop-session capabilities and never owns the external Tailscale VPN. These provider adapters and config/state projections are implemented; live RustDesk, QuickDesk interoperability, and Headscale/Tailscale sessions remain unavailable or untested.

## Approval and audit contract

The registered `RemoteDesktopMcpConnector` exposes the requested `remote_desktop.*` and `gateway.*` names (tool registry names are `connector_remote-desktop__…`). Read-only calls are unattended under the existing policy; screenshot/session/input and gateway mutation tools have SENSITIVE/HIGH risk and pass through `UniversalToolRegistry`'s existing Human Approval gate, with an additional approval-marker check in the connector. The connector routes by provider/device, returns structured BLOCKED/NOT_IMPLEMENTED and error results, and rejects unknown devices rather than fabricating state. Existing desktop-agent operations still rely on its current user-approved session and input permissions; remote actions must not be described as bypassing those boundaries. Headscale `connect` is guidance-only; live mesh changes are not implemented.

The hybrid connector records bounded in-memory, redaction-safe audit events with event ID, provider, device ID, action, timestamp, approval state and result. Arguments, credentials and screenshot bytes are not written to those events. This is in-memory process-lifetime audit, not durable audit persistence; principal identity is not yet recorded. Connector framework execution logs are a separate existing mechanism. Do not claim durable history or complete principal/ACL enforcement from this implementation.

## Lifecycle and Kill Switch

Desktop pairing/session revocation and gateway node/VPN teardown are separate. The hybrid Kill Switch coordinator is wired to end active managed sessions, cancel desired reconnect targets, clear ephemeral credentials, block pending input, disable the global automation gate and record a redacted event. Production Device Wall and MCP input paths consult this state. The existing Remote screen also stops its app-owned services. Gateway local teardown clears only local state; it never stops the external Tailscale app. Unit tests cover these transitions, but Android device/runtime and external-VPN lifecycle remain NOT TESTED.

## Validation

Unit tests cover provider/config/redaction, approval denial, unauthorized-device rejection, structured unsupported results, gateway intent/conflict, reconnect cancellation and Kill Switch. The full JVM suite requires an x86_64 Robolectric host; this ARM64 sandbox reports native-runtime failures in unrelated Robolectric tests, while the provider suite and protocol tests pass. Integrate only against a live self-hosted service and authorized test device. For the Galaxy M10 SM-M105F, separately record API 28 installation, ARM32 loading, real desktop stream/input, Tailscale/Headscale VPN registration and routing, DNS, conflict behavior and emergency teardown. Compilation is not live-functionality proof.

See [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md), [`REMOTE_DESKTOP_PROVIDERS.md`](REMOTE_DESKTOP_PROVIDERS.md), [`HEADSCALE_GATEWAY.md`](HEADSCALE_GATEWAY.md), and [`docs/remote/remote-internet-status.md`](remote/remote-internet-status.md).
