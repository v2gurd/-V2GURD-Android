# V2GURD Android

Android VPN client scaffold using the Xray Android library (AndroidLibXrayLite).

## Current protocol URI import
- VLESS
- VMess
- Trojan
- Shadowsocks

The app requests Android VPN consent, creates a `VpnService` TUN interface, configures an Xray `tun` inbound, and passes its file descriptor to the Xray `CoreController`.

## Build
GitHub Actions downloads `libv2ray.aar` and geo databases from the upstream AndroidLibXrayLite release, then runs `gradle assembleDebug`.

## Important
This source has not yet been compiled or validated on a physical Android device in this environment. A successful build is not proof of a working tunnel; test with a valid server profile. Reality, TLS, transport variants, IPv6, subscriptions, and additional V2Box formats need compatibility testing and further implementation.

## Third-party notices
The Xray Android library is distributed by 2dust/AndroidLibXrayLite under LGPL-3.0. Review its license and preserve notices when distributing the app.
