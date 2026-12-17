# OpenVPN 3 Android build notes

Pinned upstream revision: `736792f13868fe0a387c98f531a965e16ff4f173`

## Findings from source inspection

- The pinned OpenVPN 3 Core exposes its client API in `client/ovpncli.hpp` and implementation in `client/ovpncli.cpp`.
- The public client API includes `OpenVPNClient`, `TunBuilderBase`, event callbacks, profile evaluation and socket-protection callbacks.
- The core source enables its VPN-API-centric TUN path when compiled with `OPENVPN_PLATFORM_ANDROID`; this is the intended integration point for Android's `VpnService`.
- The pinned upstream tree contains `javacli/android/cpu.cpp`, but does not contain a complete Android Gradle app or a turnkey Android NDK build script. The Linux `ovpncli` smoke target is therefore not an Android native build.
- The upstream `client/CMakeLists.txt` only creates `ovpnclilib` when `BUILD_SWIG_LIB` is enabled, and its shown target is explicitly `LANGUAGE python`. The SWIG interface `client/ovpncli.i` has Java-specific sections guarded by `SWIGJAVA`, but that alone does not provide a ready-to-use Android Java binding or Gradle integration.
- The root CMake file unconditionally adds Linux/macOS/Windows-oriented test and agent subdirectories. Its dependency helper selects the `linux` dependency directory for Android unless the Android toolchain/platform handling is adapted. A direct invocation of the top-level CMake project with the NDK is therefore not yet a proven build recipe.

## Required Android build design

1. Build the pinned core for `arm64-v8a` with Android NDK and API level compatible with the app's minSdk.
2. Cross-compile and pin every native dependency for the same ABI (including Asio headers, fmt, LZ4 and the selected TLS provider). Do not link host Linux libraries into the Android target.
3. Build a shared native library that exports the Dariush JNI bridge and links the OpenVPN 3 client implementation.
4. Implement a Java/Kotlin `VpnService` and a C++ `TunBuilderBase` adapter. The pinned API explicitly provides `tun_builder_new`, `tun_builder_set_remote_address`, `tun_builder_add_address`, `tun_builder_reroute_gw`, `tun_builder_add_route`, `tun_builder_exclude_route`, `tun_builder_set_dns_options`, `tun_builder_set_mtu`, `tun_builder_establish` and `tun_builder_teardown`. The adapter must translate those callbacks into `VpnService.Builder` calls and return the established TUN file descriptor to the core.
5. Route socket-protection requests through `VpnService.protect(fd)` before the transport socket is used, preventing the VPN transport from routing into its own TUN.
6. Implement start, stop, pause/reconnect, authentication, log/event callbacks and cleanup. Report CONNECTED only after the core emits its connected event and the TUN has been established.
7. Test on a real ARM64 Android device: profile import, UDP and TCP profiles, authentication failure, certificate failure, network handover, stop/revoke, DNS, IPv4/IPv6 routes and leak behavior.

## Security and licensing gates

- Never define `OPENVPN_ALLOW_INSECURE_CERTPROFILE` in the production build. Certificate and hostname verification must remain enabled.
- Do not print profile contents, passwords, private keys or session tokens to Android logs or CI logs.
- Keep the selected MPL-2.0 notices for all included OpenVPN 3 files and separately audit every native dependency and generated binding.
- Do not copy third-party Android application UI or assume its license permits closed-source reuse.
- Keep the existing SSTP APK workflow separate until the Dariush-owned app and both engines are integrated and tested.

## Current status

The Linux Core smoke build is proven. Android NDK cross-compilation, JNI integration, Android VPN service integration, and a real OpenVPN connection are not yet proven. This document is a build/integration checklist, not a claim that an Android binary exists.
