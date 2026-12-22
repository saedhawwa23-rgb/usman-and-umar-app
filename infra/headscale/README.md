# Headscale operator template

This is a **community-style operator example**, not a Headscale-author-supported production deployment. The Headscale repository explicitly says it does not support or encourage container and reverse-proxy deployments; Headscale's own container page labels its instructions unverified community documentation. The Compose file pins image `headscale/headscale:0.29.9` to match the versioned configuration schema in `config.yaml.example`. Re-check the official release and config example before upgrading.

Headscale is a coordination/control plane, not an Android VPN client. The supported fallback described here uses the separate official Tailscale Android app to establish/own the Android VPN.

## Configure and start

```sh
cp config.yaml.example config.yaml
cp acl.hujson.example acl.hujson
mkdir -p data
chmod 700 data
```

Edit `config.yaml` before startup: set `server_url` to the stable public HTTPS control-server URL; set a unique tailnet `dns.base_domain` distinct from that URL; and choose DNS/DERP settings appropriate to the deployment. Keep `listen_addr` reachable inside the Compose network. The sample binds the published HTTP listener only on host loopback (`127.0.0.1:8080`), so an operator must provide and secure the ingress/TLS arrangement. TLS must be valid and clients must access the exact HTTPS URL. The proxy/container path is not represented as upstream-supported. Do not expose the metrics listener, debug endpoint, or gRPC administration listener to the public Internet.

Replace `admin@example.net` in the HuJSON with actual trusted identities. The starter policy allows only that admin group to reach explicitly tagged servers on TCP 22 and 3389; all other paths remain ungranted by this sample. Review ACL/grant semantics with the official policy documentation before adding users, devices, routes, or broader permissions. This policy does not automatically approve advertised routes.

Validate the installed-version configuration before service startup. With the documented container command available, run `docker compose run --rm headscale configtest` or invoke `headscale configtest` using the matching v0.29.9 binary. If the Compose service has already started, inspect its health and logs. This template has not been started or validated against a live Headscale server in this task.

```sh
docker compose up -d
docker compose ps
docker compose logs --follow headscale
curl --fail http://127.0.0.1:8080/health
```

The bind mount `./data:/var/lib/headscale` holds the SQLite database, Noise private key, and other generated state. Back it up offline/encrypted with a consistent database procedure; restore and upgrade only after reading version-specific Headscale migration guidance. Never commit `config.yaml`, runtime data, private keys, or pre-authentication keys. The `.example` files contain placeholders only.

## Create a user and enroll the Android device

Use the CLI inside the service for local administration; exact CLI arguments can vary with version, so consult the v0.29.9 CLI help and documentation. Create a Headscale user, then mint a **single-use, short-lived** pre-authentication key only when web authentication is unsuitable. Display/copy the key directly into the official client; do not paste it into application logs, tickets, source control, or shell command arguments that may be recorded. Expire/revoke unused keys and remove departed nodes from the control server.

On the Android device, install the official Tailscale Android client from a trusted distribution channel. In that app, open **Settings → Accounts → menu → Use an alternate server**, enter the Headscale HTTPS URL, and complete the web registration flow. For key-based registration, use the app's **Use an auth key** flow and enter the generated key. Headscale's official instructions state that connection/registration does not complete merely by entering a URL; it requires node registration. This app does not own or directly observe the other application's VPN lifecycle, and opening an external app/link cannot guarantee authentication or connection.

Headscale's official Android setup is documented at https://headscale.net/stable/usage/connect/android/ . On Android, only one VPN service can be active per profile. Ask the user to resolve a competing VPN in Android settings; do not silently disconnect another VPN.

## DNS, routes, and exit nodes

MagicDNS and DNS settings in the sample are control-plane policy. Clients must accept Headscale/Tailscale DNS for those settings to take effect; verify actual Android DNS behavior in the Tailscale client and device before claiming it. Headscale itself does not forward user traffic.

To expose a subnet or exit node, configure the **separate router/exit-node device** to advertise only explicitly authorized prefixes. A tailnet administrator must approve advertised routes on Headscale (unless an intentionally configured `autoApprovers` policy grants that approval); clients must also accept routes. Exit-node use similarly requires advertisement and approval, and the client chooses the approved exit node. Configure IPv4/IPv6 forwarding and firewall/NAT on the router. Do not attempt to control the official Android client's routes or VPN by changing this app's custom `GatewayTunnelService`.

Use Headscale's ACL/grants policy to authorize traffic separately from route advertisement/approval. Never bypass ACL-denied routes, auto-elevate tags or users, or label a route reachable solely because it appears in UI. Device revocation is performed on the control plane and should be followed by reconnect/status verification.

## TLS, reachability, backup, and versioning

A public DNS name, valid TLS certificate, firewall allowance, and stable inbound control-plane connectivity are required. The sample leaves the HTTP service local so a separately operated TLS ingress can be used, but proxying a containerized Headscale deployment is not officially supported by upstream. For deployments avoiding that unsupported topology, run Headscale directly using its official installation guidance and configure its TLS options for the selected version.

Control-plane reachability does not guarantee peer-to-peer reachability: endpoints behind CGNAT, symmetric NAT, UDP blocks, or restrictive firewalls may rely on DERP relays. Configure/test the selected DERP deployment and expose only required ports. Keep Headscale and client versions in the documented support range. Back up the database, configuration, Noise private key and any custom DERP material as one sensitive recovery set; test restore before upgrade. Never share private server keys or long-lived reusable pre-auth keys.

## Upstream documentation

- Headscale versioned configuration example (v0.29.9): https://raw.githubusercontent.com/juanfont/headscale/v0.29.9/config-example.yaml
- Headscale Android setup: https://headscale.net/stable/usage/connect/android/
- Headscale routes/exit nodes and approvals: https://headscale.net/stable/ref/routes/
- Headscale container guidance and its community/unverified caveat: https://headscale.net/stable/setup/install/container/
- Headscale project support note for containers/reverse proxies: https://github.com/juanfont/headscale
- Tailscale Android client source and build: https://github.com/tailscale/tailscale-android
