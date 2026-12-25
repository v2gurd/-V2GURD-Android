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

## VIP backend migration
Before enabling the new account/VIP features, review and run `supabase/v2g_vip_system.sql` in the Supabase SQL Editor. Then mark the intended Supabase Auth administrator with `app_metadata.role = 'admin'` using the final SQL comment in that migration. Do not place a Supabase service-role key in the Android app or `admin.html`.

The account login uses a custom phone/password account table and opaque server-side sessions; it does not verify ownership of the phone number because SMS verification is intentionally not used. Password recovery requires an administrator to verify the requester outside the app before approving the request.

The app requests ad display eligibility from the backend. The backend enforces a maximum of seven ad impressions per rolling 24 hours and a minimum interval of 135 minutes. This ZIP has not been built with Gradle or tested against the live Supabase project in this environment; apply the migration to a staging project first and validate all RPCs and RLS policies before production.
