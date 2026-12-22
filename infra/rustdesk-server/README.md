# RustDesk OSS server deployment template

This directory contains an operator-managed Compose example for the upstream RustDesk OSS `hbbs` rendezvous/ID server and `hbbr` relay. It does not bundle a RustDesk Android client, and a running server does not prove that this application can connect to it.

## Deploy

1. Copy `.env.example` to `.env`. Set `RUSTDESK_RELAY_HOST` to the public DNS name of the relay. The sample pins upstream server tag `1.1.16`; before production, verify the selected image and preferably pin its registry digest. This example has not been started or integration-tested in this task.
2. Create and restrict persistent storage: `mkdir -p data && chmod 700 data`. Keep `data/` private and outside version control; it contains the generated server identity key.
3. Start with `docker compose up -d` and inspect `docker compose logs --follow hbbs hbbr`. The official server documents `hbbs` as generating a key by default. With the shared `./data:/root` mount, the private key is normally `data/id_ed25519`, and the distributable public key is `data/id_ed25519.pub`. Verify the actual files and output for the selected server image before using it.
4. Securely distribute only the public key (`id_ed25519.pub`) to clients. Never upload, log, or commit `id_ed25519`. Back up the server data directory encrypted and restrict restore access.
5. Configure clients with the same ID/rendezvous server hostname, relay hostname/port `21117`, and public key. Confirm connectivity from a separate network before relying on remote sessions.

The official upstream sample maps TCP `21115`, TCP/UDP `21116`, TCP `21117`, and WebSocket TCP ports `21118`/`21119`. This example maps `21115/tcp`, `21116/tcp+udp`, and `21117/tcp`; `21118/tcp` is optional and `21119/tcp` is exposed by the relay container. Open only the ports your selected client/version needs. Preserve UDP `21116` for rendezvous/NAT traversal; restrictive networks may force relayed traffic and higher latency. Firewall rules should allow these ports to the server host only; do not expose Docker's control socket.

## Addressing, NAT, and transport security

The public hostname must resolve to this server and any host/cloud firewall and NAT device must forward the chosen ports to it. If the server is itself behind CGNAT without a public inbound path, inbound clients cannot reach it through ordinary port forwarding; deploy on a publicly reachable host or an approved tunnel/VPS arrangement. Client-side symmetric NAT, carrier filtering, UDP blocking, or endpoint firewalls may prevent direct peer connectivity and increase relay dependence. Do not assume a relay fixes an unreachable rendezvous server.

RustDesk uses its own encrypted remote-session protocol and key verification; the ports above are not all HTTPS endpoints. Do not put arbitrary TLS reverse-proxy assumptions in front of the binary TCP/UDP ports. For any WebSocket/web-client path, follow the upstream deployment documentation for TLS termination and proxying and test it independently. Do not disable key validation to work around certificate, routing, or identity errors.

## Credentials, access, and observability

Server key generation is separate from per-device identity, user authorization, and any unattended-session password/PIN configured at the endpoint. This Compose service does not set a device password or grant unattended access. Pair each target explicitly, keep unattended access disabled unless its owner authorizes it, and revoke access on the host when no longer required. Never put a session password in Compose, shell history, or logs.

`docker compose logs` provides server process diagnostics, not an authoritative record of screenshots, remote input, file transfers, human approvals, or the requesting principal. The Android application's approval/audit boundary must record those actions without secrets; retain server logs with access controls and an explicit retention policy. Test emergency disconnection and key rotation as separate procedures.

## Licensing and distribution

The upstream `rustdesk/rustdesk` and `rustdesk/rustdesk-server` repositories identify themselves as AGPL-3.0. Using a self-hosted server is distinct from incorporating or distributing a modified client. Before bundling, modifying, or redistributing client components, review the exact component and dependency notices, preserve required notices, determine whether modified corresponding source and build instructions must be offered to recipients, and obtain legal review for the intended distribution model. This repository currently does not include a RustDesk Android client integration.

## References

- Upstream server README and flags: https://github.com/rustdesk/rustdesk-server
- Upstream server Compose and port mapping: https://github.com/rustdesk/rustdesk-server/blob/master/docker-compose.yml
- Upstream server environment variables: https://github.com/rustdesk/rustdesk-server/blob/master/docs/environment-variables.md
- RustDesk upstream client and license: https://github.com/rustdesk/rustdesk
- Official server deployment guide: https://rustdesk.com/docs/en/self-host/rustdesk-server-oss/
