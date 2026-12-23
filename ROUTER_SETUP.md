# Router Setup for Headscale Subnet Routes and Exit Nodes

Headscale is a control plane. It does not turn a router into a gateway. A separate, authorized Linux host/router must run the Tailscale-compatible client, advertise routes, and forward traffic. Obtain network-owner approval before advertising any private LAN prefix or default route.

## Subnet-router procedure

1. Select a router with stable power, supported Tailscale client, and a fixed/reserved LAN address. Confirm the exact CIDRs to expose and check they do not overlap with common client LANs or the tailnet address space.
2. Install the official Tailscale client on the router and enroll it against the configured Headscale HTTPS `login-server`. Use a named, restricted Headscale user or tag. Do not put pre-authentication keys in shell history; use a short-lived single-use key or a controlled file/secret mechanism.
3. Advertise only approved internal routes from the router (for example, `192.168.50.0/24`). Enable IP forwarding on the router and configure firewall rules to allow only intended traffic from authorized tailnet identities to the required LAN destinations/ports. Consider SNAT/return-route requirements for the local network.
4. Review the node's advertised route in Headscale. Approve only the exact intended prefixes with the Headscale administration CLI/UI for the deployed version. A route is not available until advertised and approved; clients must also accept subnet routes.
5. Add a least-privilege ACL/grant for allowed source users/tags, destinations and ports. Route approval is not ACL authorization. Do not add global wildcard access as a convenience.
6. From an authorized client, test one allowed destination and one denied destination, verify route and DNS behavior, inspect actual traffic/forwarding counters, and then revoke the route/node to confirm access stops.

## Exit-node procedure

An exit node advertises a default route (`0.0.0.0/0` and optionally `::/0`) and routes client Internet traffic through the router. This is materially broader than a subnet route. Obtain explicit approval, review local law/acceptable-use/network policy, configure forwarding, firewall, NAT and DNS leak behavior, advertise the exit-node capability, then explicitly approve it in Headscale. Use policy to restrict which identities may use it and to which exit node; clients separately select the approved node. Verify actual public egress IP, IPv4/IPv6 behavior, DNS resolution, and fail-closed/ordinary-network restoration on disconnect. Do not promise a kill switch unless it has been implemented and tested for the actual client.

## Revoke and recover

Remove the node or revoke its keys from Headscale, withdraw/disable the advertised route, remove router firewall rules, and verify an already-connected client can no longer reach the network. For an exit node, unset client selection and confirm normal Internet egress has returned. Keep a console/onsite recovery path in case firewall changes cut off router administration.

## Android notes

The official Tailscale Android app owns the VPN. Its Headscale setup is a manual alternate-server flow and it applies accepted routes and DNS within its VPN service. The USMAN AND UMAR app's existing custom `GatewayTunnelService` is separate and does not advertise routes to Headscale. Android supports one active VPN per profile; never disrupt another VPN silently. See [`HEADSCALE_GATEWAY.md`](docs/HEADSCALE_GATEWAY.md) and [`infra/headscale/README.md`](infra/headscale/README.md).

## References

- Headscale routes, exit nodes and route approval: https://headscale.net/stable/ref/routes/
- Headscale Android registration: https://headscale.net/stable/usage/connect/android/
- Headscale ACL/grants docs: https://headscale.net/stable/ref/policy/
