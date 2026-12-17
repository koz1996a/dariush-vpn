# Dariush AutoFix — implementation plan

## Product goal

An Android app that accepts a subscription URL or pasted proxy configuration, imports supported profiles, measures real connectivity, checks YouTube reachability through the selected tunnel, and chooses the best verified profile. It must report measured results honestly and never label a profile as working based only on a successful TCP handshake.

## Proposed architecture

### 1. Import and parsing
- Accept subscription URLs and pasted configuration text.
- Support common share links and subscription payloads: VLESS, VMess, Trojan, Shadowsocks, SOCKS, HTTP(S), and sing-box JSON where supported by the selected engine.
- Decode Base64 subscriptions safely, enforce response-size and timeout limits, reject malformed or unsupported entries, and redact credentials from logs.
- Do not silently rewrite unknown fields or pretend unsupported protocols were imported.

### 2. Engine adapter
- Use a maintained Android-compatible proxy engine behind an interface, initially evaluate sing-box/libbox and Xray-core.
- Keep engine-specific configuration generation isolated from UI and test logic.
- Request Android `VpnService` consent before creating a tunnel. Never attempt to bypass Android's VPN permission dialog.
- Pin dependencies to reviewed releases and preserve their license notices. Do not bundle code until compatibility, ABI support, and license obligations are verified.

### 3. Diagnostics
For each profile, collect separately:
- Parse/validation result.
- DNS resolution and TCP/TLS handshake timings.
- Tunnel establishment result.
- HTTP(S) reachability through the tunnel to multiple independent endpoints.
- YouTube web/API/media endpoint checks through the tunnel; distinguish blocked, timeout, DNS failure, TLS failure, and HTTP rejection.
- Download/upload throughput with bounded test sizes, plus latency and packet-loss/stability samples.

A YouTube check is a reachability diagnostic, not a guarantee that every video, account, or region-specific feature will play.

### 4. Safe automatic repair and selection
- Apply only deterministic, reversible compatibility fixes supported by the protocol and engine (for example, normalize URI encoding or fill a documented default).
- Never invent credentials, alter unknown security parameters, disable TLS certificate verification, or silently change a server identity.
- Try alternate profiles and supported transports only when the imported profile explicitly provides enough information.
- Rank profiles by successful tunnel + YouTube reachability + stability + measured throughput; expose the reason for every failure and every change.
- Keep a backup of the original imported profile and allow one-tap rollback.

### 5. Privacy and security
- Treat subscription URLs and embedded credentials as secrets.
- Keep profiles on-device by default; do not upload them to CI, analytics, or public repositories.
- Do not log full URLs, passwords, UUIDs, private keys, or raw subscription contents.
- Warn that unknown public relays can observe traffic metadata and may be malicious.

## Delivery milestones

1. **Foundation:** document supported formats, engine decision, diagnostic definitions, security constraints, and CI requirements.
2. **Importer:** subscription fetch, Base64 decoding, parser tests, profile model, redacted error reporting.
3. **Engine integration:** select and pin one Android engine; integrate its supported ABIs and Android VpnService lifecycle.
4. **Diagnostics:** tunnel-aware YouTube checks, latency, throughput, stability, and structured result history.
5. **AutoFix:** reversible profile normalization, fallback orchestration, scoring, and rollback.
6. **Release:** reproducible APK build, license bundle, dependency review, and device testing on real Iranian mobile networks.

## Current repository findings

- The existing app module is a small Java placeholder and does not yet import profiles or create a VPN tunnel.
- The current Android Actions workflow clones and builds upstream Open-SSTP-Client; it does not build the repository's own app module.
- The repository contains SSTP server-list scripts and test code, but this is not yet a multi-protocol subscription checker.
- Therefore, the current APK workflow must be redesigned as part of engine integration; adding UI-only claims would be misleading.

## Acceptance criteria

- Importing a subscription reports the number of valid, invalid, and unsupported entries.
- Each candidate gets independent tunnel, YouTube, latency, speed, and stability results.
- The app never reports YouTube as working unless a request through the active VPN tunnel succeeds.
- AutoFix changes are listed, reversible, and never weaken TLS verification.
- The app selects only a profile that passes the configured checks, or clearly reports that none passed.
- CI builds the app module and archives the APK plus third-party license notices.
