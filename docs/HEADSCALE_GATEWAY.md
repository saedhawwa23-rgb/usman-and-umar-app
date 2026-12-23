# Headscale gateway — design and status

## Decision

Headscale is a self-hosted coordination/control plane, not an Android VPN client. The repo has an existing custom WireGuard-based `GatewayTunnelService` / `InternetGatewayController` path with encrypted key handling, but this is a separate protocol and does not become a Headscale node merely because it uses WireGuard. Do not create a second `VpnService` or claim that this implementation connects to Headscale.

The selected fallback is **`HEADSCALE_VIA_TAILSCALE_CLIENT`**: the official Tailscale Android app owns VPN permission, node authentication, TUN, DNS, routes, exit-node selection, reconnect and teardown. The official Headscale Android instructions support entering a custom Headscale server under the Tailscale app's **Accounts → Use an alternate server** settings, then web registration or an auth key. The app now securely stores and validates the owner's Headscale URL, device name, intended exit-node, routes and DNS notes; its Gateway UI and `gateway.*` MCP tools expose that saved intent and manual guidance only. It does not authenticate, launch/configure, select a live route/exit node or control the external VPN. The user must complete those steps manually. A deep link or package installation check would not prove enrollment or tunnel health.

An embedded provider remains **BLOCKED / NOT IMPLEMENTED**. The official Android source contains a complete app/service plus Go `libtailscale` and VPN facade interfaces and requires Go plus Android SDK build tooling. No standalone AAR sufficient for a complete maintainable API-28/ARM32 `VpnService` has been established. `tsnet` or a generated Go binding alone is not proof of TUN ownership, DNS/routing, exit-node selection, teardown or Android lifecycle support.

## Existing app component boundary

The codebase has `InternetGatewayController`, `GatewayTunnelService`, `GatewayKeyStore`, `GatewayKeys`, `ExitIpVerifier`, and `TailscaleDetector`. `GatewayTunnelService` already represents the app's VPN service lifecycle; `GatewayKeyStore` uses existing encrypted secret storage. Keep this custom service distinct from any future external Tailscale status adapter. Do not silently stop the other VPN provider or imply that Tailscale status was observed if only the app's own service is queried.

Android permits one active VPN service per user/profile. Show a conflict and require explicit user action. For an external-client design, report the provider as externally managed and status as unknown unless an official supported API or a reliable, permission-compliant operating-system signal is available. Never infer active routes, DNS, exit node, or ACL state from a configured URL.

## Headscale server and registration

Versioned examples live in [`infra/headscale/`](../infra/headscale/). The sample follows Headscale v0.29.9's config example. Headscale manages node identity/control data and distributes coordination information; nodes still establish the data plane. Keep its public URL stable and HTTPS, protect the generated Noise private key and database, and use a publicly reachable server/relay plan suitable for the deployment's NAT conditions.

For ordinary registration, use the official Tailscale client alternate-server flow and complete the web auth. If key-based registration is necessary, mint a short-lived single-use pre-auth key, enter it only in the official app's auth-key interface, and revoke/expire unused credentials. Never put pre-auth keys in Android shared preferences, app logs, audit events, command history or checked-in config.

## Routes, exit nodes and DNS

Headscale route handling has at least two authorization gates: the router advertises a prefix, and an administrator approves it (or explicitly configured `autoApprovers` do so). The client must also accept routes. Exit-node selection requires an advertised and approved exit node and a client-side selection. Access-control policy then determines permitted flows; a listed route is not equivalent to ACL authorization. The sample deliberately avoids automatic route approval and broad wildcard grants.

MagicDNS/nameserver settings are control-plane policy. The client must accept DNS settings, Android may route DNS through the active VPN, and another VPN may conflict. Only show effective DNS when actual provider evidence is available. Report ACL denials rather than bypassing them.

## Current status and acceptance boundary

| Capability | Status |
|---|---|
| Headscale config/Compose/ACL examples | PARTIAL — authored against v0.29.9 reference; not deployed or validated against a running server |
| Official Tailscale Android can use Headscale | VERIFIED — official Headscale setup docs describe this external workflow |
| App provider ID and secure config/validation | IMPLEMENTED — `HEADSCALE_VIA_TAILSCALE_CLIENT`; Keystore-backed provider config, URL/device/route validation |
| Gateway UI, observed generic VPN-slot conflict, saved routes/DNS/exit-node intent | IMPLEMENTED / PARTIAL — displays stored intent and Android VPN observation; OS observation does not identify which VPN owns the slot |
| Gateway MCP `status`, `connect`, `disconnect`, `list_exit_nodes`, `select_exit_node`, `list_routes` | IMPLEMENTED / PARTIAL — registered and risk/approval-gated where mutating; connect returns manual guidance, disconnect clears local app state only, live mesh enumeration/selection is NOT_IMPLEMENTED |
| App-owned embedded Headscale VPN | BLOCKED — no complete integration in this repository |
| App-managed external Tailscale connection or authoritative provider status/actions | NOT IMPLEMENTED / NOT TESTED — external app owns VPN; no control API integrated |
| Exit-node and subnet routing end-to-end | NOT TESTED |
| Physical Galaxy M10/API 28/ARM32 behavior | NOT TESTED |

The `gateway.*` tools are executable only for the explicitly limited local operations above; they are not a verified Headscale control API. All mutating tools pass through the existing Human Approval gate. Live node status, mesh enumeration, actual exit-node selection, routes, DNS and ACL state remain unavailable unless observed by a supported external-client API. The app's current custom gateway functions remain separate and do not imply ACL-aware Headscale connectivity. `gateway.disconnect` never stops Tailscale or any other VPN app.

## Upstream references

- Headscale: https://github.com/juanfont/headscale
- Exact v0.29.9 config sample: https://raw.githubusercontent.com/juanfont/headscale/v0.29.9/config-example.yaml
- Official Android setup: https://headscale.net/stable/usage/connect/android/
- Client support: https://headscale.net/stable/about/clients/
- Route and exit-node approvals: https://headscale.net/stable/ref/routes/
- Official Tailscale Android source: https://github.com/tailscale/tailscale-android
- Tailscale login-server setting: https://tailscale.com/kb/1241/tailscale-android
