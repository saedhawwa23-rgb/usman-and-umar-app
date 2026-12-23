# Remote UI dependency research

- WireGuard's official Android README says the embeddable tunnel library is published on Maven Central as `com.wireguard.android:tunnel:$wireguardTunnelVersion` and uses the userspace implementation through `GoBackend` when needed: https://github.com/WireGuard/wireguard-android/blob/master/README.md
- Sonatype metadata confirms `com.wireguard.android:tunnel:1.0.20230706` is an Apache-2.0 AAR: https://central.sonatype.com/artifact/com.wireguard.android/tunnel/1.0.20230706
- The app already uses `com.wireguard.android:tunnel:1.0.20260102`, which is newer than the requested 20230706 dependency and is retained.
- The iiordanov remote-desktop-clients repository contains application/source modules for aRDP rather than a stable Maven Central embeddable `RemoteCanvas` artifact. Its README documents building with project scripts and prebuilt native dependencies: https://github.com/iiordanov/remote-desktop-clients
- The iiordanov repository is GPL-3.0 licensed, so it is not added as an unreviewed dependency: https://github.com/iiordanov/remote-desktop-clients/blob/master/COPYRIGHT-bVNC
- Windows desktop access now uses the vendored aRDP/FreeRDP client over standard RDP (TCP 3389 by default). The host, port, username, and password are passed directly to the aRDP session; no custom desktop-agent service is required.
