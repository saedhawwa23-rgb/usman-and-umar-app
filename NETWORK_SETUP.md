# Network Setup for Remote Access

This guide covers the optional self-hosted RustDesk server and Headscale control plane. It does not imply that either has been deployed or that the Android app currently connects to them. See the specific deployment guides in [`infra/rustdesk-server/`](infra/rustdesk-server/README.md) and [`infra/headscale/`](infra/headscale/README.md).

## RustDesk OSS server

The upstream server runs separate rendezvous/ID (`hbbs`) and relay (`hbbr`) processes. The example exposes TCP 21115 and TCP 21116, UDP 21116, and TCP 21117. TCP 21118 (hbbs) and 21119 (hbbr) are optional WebSocket ports for Web clients; do not publish them when not needed. Verify the selected server/client version's documentation and inspect firewall state before exposure. The ID host, relay host/port and public key must agree between server and clients. The public key is distributable; the server private key is not.

Use public DNS and forward only required ports to the intended server. Restrict host ingress to known source ranges where possible. UDP 21116 helps NAT traversal; if UDP is blocked, direct connections may fail and relay use may increase. Do not treat binary protocol ports as HTTP/TLS services; use TLS termination only for documented web/WebSocket paths.

## Headscale control plane and tailnet data plane

Headscale coordination typically uses HTTPS at a stable FQDN. Configure DNS, certificate/TLS, firewall and reverse ingress consistently with `server_url`. The current example binds its HTTP listener on host loopback and expects separately managed TLS ingress. Headscale's upstream project warns that containers and reverse proxies are unsupported/unenforced deployment patterns; see the deployment README before production use.

Control-plane HTTPS is not the same as peer transport. Tailscale nodes use WireGuard plus NAT traversal and DERP relays when direct peer paths cannot be established. Client networks may need UDP reachability; DERP generally uses TLS/TCP 443, while STUN may use UDP 3478 where a self-hosted DERP is configured. Exact needs depend on the selected DERP map and network; review upstream firewalls guidance instead of opening broad inbound ranges by default.

Headscale does not itself route packets or function as an Android VPN. A separate subnet router/exit node advertises routes and forwards/NATs traffic. A Headscale admin approves routes; clients must accept the route; ACL/grant policy still determines permitted flows. DNS only takes effect when the client accepts control-plane DNS and the active Android VPN can apply it.

## CGNAT and restrictive networks

If the Headscale or RustDesk server sits behind CGNAT without an inbound public route, ordinary inbound port forwarding will not make it reachable. Use a publicly reachable server, approved public relay, or a suitable managed networking path. Client-side CGNAT/symmetric NAT, mobile-carrier filtering, Wi-Fi client isolation and UDP restrictions may force relay transport or block connectivity. Diagnose each endpoint and observe actual provider-reported status; don't show a device online merely because a DNS name resolves.

## Credentials, logging and approval

Use long-lived server identity keys only in the protected server data directory. Generate short-lived, single-use enrollment keys; use them once and expire/revoke unused values. Keep client passwords and pre-authentication keys out of Compose, URLs, shell history, source control, app logs and audit records. Record remote actions and approvals without secrets. Require human approval before remote input, screen capture and VPN/network changes, and provide a way to disconnect/revoke.

Android permits one active VPN service per profile. A Headscale/Tailscale connection in the external Tailscale app conflicts with another VPN. Do not switch off another provider automatically; clearly identify the conflict and require the user to act.

## Verification checklist

Before use, independently verify public DNS, certificate chain, exposed TCP/UDP ports, server key/public-key identity, Headscale config validation, user/ACL policy, node registration, route approval, client-side route acceptance, DNS behavior and teardown. Run checks from a separate network and maintain a rollback path. Physical Galaxy M10, ARM32, end-to-end routing and live remote-control results remain NOT TESTED until documented evidence exists.
