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
  P -. future, not integrated .-> RD[RustDesk]
  P -. future, not integrated .-> QD[QuickDesk]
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

Provider IDs requested by the product brief include `RUSTDESK_SELF_HOSTED`, `QUICKDESK`, and `EXISTING_DESKTOP_AGENT`. At this checkpoint, the existing agent/RDP code remains but there is no shared adapter registry connecting the new requested IDs to operational integrations. The separate QuickDesk Android project has upstream implementation evidence, but no build/test or interoperable app contract verified in this app. RustDesk Android remains unintegrated. New providers should report unavailable until their connection flow, pairing, status, revocation, error handling and teardown all exist.

## Approval and audit contract

Sensitive operations require explicit per-action approval through the existing Human Approval path: session starts, screenshots, mouse/keyboard/text input, file transfers, gateway connects/disconnects, route changes and exit-node changes. Validate the requesting principal, target device, provider capability, current device permission and operation before dispatch. ACL denials remain authoritative. Never allow automation or an LLM tool to approve itself or bypass a denial.

Existing audit persistence/logging should capture an event ID, provider, device, action, time, requesting principal, approval decision, result and redacted error detail. Do not record passwords, auth tokens, private keys, session secrets, clipboard contents or screenshot bytes in the audit record. The requested MCP names are proposals, not a claim that the operations are currently registered.

## Lifecycle and Kill Switch

Desktop pairing/session revocation and gateway node/VPN teardown are separate. Desktop reconnection must have bounded backoff, timeout and a cancel token. Gateway teardown must close the VPN service/TUN and restore ordinary routing; it must not stop an unrelated VPN. The shared Kill Switch should coordinate existing subsystem-specific stop methods, cancel reconnects and pending inputs, erase temporary session credentials, and record a redacted event. Its end-to-end behavior is not verified for the requested remote providers in this checkout.

## Validation

Unit test state transitions, provider capability reporting, approval denial, secret redaction, revocation, reconnect cancellation and Kill Switch. Integrate only against a live self-hosted service and authorized test device. For the Galaxy M10 SM-M105F, separately record API 28 installation, ARM32 loading, real desktop stream/input, Tailscale/Headscale VPN registration and routing, DNS, conflict behavior and emergency teardown. Compilation is not live-functionality proof.

See [`REMOTE_ACCESS_BASELINE_AUDIT.md`](REMOTE_ACCESS_BASELINE_AUDIT.md), [`REMOTE_DESKTOP_PROVIDERS.md`](REMOTE_DESKTOP_PROVIDERS.md), [`HEADSCALE_GATEWAY.md`](HEADSCALE_GATEWAY.md), and [`docs/remote/remote-internet-status.md`](remote/remote-internet-status.md).
