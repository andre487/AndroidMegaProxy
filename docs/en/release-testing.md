# Testing policy

[Commands and setup](commands.md)

Use the smallest layer that observes the real behaviour. Do not require every feature on
four devices for every release, duplicate CI locally without a reason, or maintain committed
review reports. Historical release notes remain unchanged. Record material failures and the
scope of verification in the relevant PR/release; never include credentials or private captures.

## Local checks by change

IPv6 regression tests cover editor inputs, JSON/URL exports, native configuration and literal
bootstrap. Real GOST/OpenSSH tests vary IPv4/IPv6 proxy, jump and TCP destination addresses;
SOCKS5 UDP covers both destination families. GOST 3.3.0 MASQUE IPv6 CONNECT-UDP is an expected
rejection, not a supported round trip. A controlled MASQUE relay separately forwards datagrams to
a real IPv6 UDP origin to test client support. API 26/35 tests exercise IPv6 destinations through all six
proxy types via TUN/JNI with both IPv4 and IPv6 proxy/jump endpoints, including SOCKS5 UDP and
MASQUE UDP rejection. Bootstrap tests cover A preference, AAAA-only fallback, malformed/error
responses and use of a resolved IPv6 address. Physical-device
IPv6 uplinks need a separate check. Adding tests is not evidence of passing runs; record CI results.

| Change | Check |
| --- | --- |
| Documentation / artwork only | Local links, images, EN/RU consistency and claims against source; no APK build |
| Kotlin/UI/configuration | Relevant JVM/Robolectric tests during development; `uv run manage.py android checks` before delivery |
| Go transport/DNS | `uv run manage.py native tests`; add `native integration` for dialer/auth/trust/server changes |
| Python/automation | `uv run manage.py python checks` (stdlib runtime, pinned style/test tools; Node.js for workflow JS tests) |
| TUN/JNI/service/permissions/Keystore/SAF | Existing API 26/35 integration suites in CI; local disposable emulator only when needed to reproduce |
| Broad or shared build change | All affected commands; `test` alone excludes Python, Docker integration and devices |

Keep parsers, formatting, resource parity, navigation and state transitions in deterministic JVM/Go
tests. Compose interactions use the existing Robolectric harness with injected platform operations
and test Keystore; recorded service intents do not prove real service/JNI behaviour. Drain ordered
configuration writes and check failure state, not only `pending == 0`. Native tests use controlled
servers, never a personal/public proxy. Do not write tests that merely mirror trivial presentation code.

Threading changes need a controlled slow-worker test that keeps the main looper responsive,
including native teardown and subscription scheduling. Service callbacks must retain command/session
ordering after moving off Main. UI automation waits for Compose's accessibility tree before choosing
whether to scroll; a runtime state update alone does not prove the matching control is rendered.

## Required CI

- PRs select suites against each suite's last successful ancestor in the same PR/base. Failed,
  cancelled and skipped jobs do not advance coverage. Missing history/API errors fall back to the
  whole PR diff; unknown/shared build inputs enable all suites. A diff error fails scope selection.
- Docs skip test jobs. Python-only changes run Python; Go test-only changes run Go. Native production
  and Android changes enable Android and both device suites. See `scripts/ci_changes.py` for exact paths.
- Every push to `main` and every release PR runs all suites. A full rerun reruns Change scope and
  forces all suites; failed-only reruns retain scope unless Change scope itself reruns.
- Keep `Change scope`, `Python tests and style`, `Native Go tests`, `Android tests and checks`,
  and `Android emulator API 26/35 / Device tests` as merge requirements. Native includes race tests
  and real GOST/OpenSSH Docker integration. Android includes JVM, lint, debug and unsigned release.
- API 26/35 run independently on Ubuntu 24.04 with KVM, cold boots and no snapshot cache. No software
  fallback or retry of runner/test failures. SDK installation and emulator startup may retry once
  before tests start. Go tool installation and gomobile builds retry recognized dependency transport
  errors after 2, 4 and 8 seconds. SDK package downloads use a single 2-second delay. A failed download before the runner is infrastructure failure, not a test verdict;
  inspect it before a manual retry. Do not disable checksum/certificate verification to unblock CI.
- JUnit reports publish per suite immediately. A missing report or skipped suite is not a pass.
  Check publication retries only a 404 on the same Check update, twice after 1 and 3 seconds;
  it never reruns tests or creates another Check. An exhausted retry still fails publication.
  PR APKs use no release secrets. Commands, artifacts and emulator prerequisites: [Project commands](commands.md).

The device suites exercise real TUN/JNI TCP/UDP, HTTPS/SOCKS5/MASQUE, HTTPS preference/fallback,
all four Jump HTTP/3 availability pairs, QUIC presets/size/auth/trust, split routing, failover,
stop/restart and stop during SSH startup, VPN/notification permissions, real Keystore process
restart, subscription persistence and system DocumentsUI. The runner invokes cases in separate
instrumentation processes; Keystore seed/verify must remain separate. These tests do not establish
physical network handover, OEM power policy, every Always-on/lockdown mode or real IPv6 uplink support.

The disposable emulator disables public captive-portal probes, reconnects Wi-Fi on API 35 (the API 26 `svc wifi` client exits with 137) and waits for it to become the validated default network. Before starting VPN scenarios it must receive the local SSH fixture banner through `10.0.2.2`; failure saves network diagnostics and stops the suite without retrying tests.

Each case waits for the previous app process and activities to finish, then reads the precise device timestamp of its unique Logcat start marker, without clearing global buffers. Success and failure outputs include a sanitized diagnostic tail (up to 64 KiB), collected after VPN cleanup. Setup, body and cleanup failures retain failure evidence; evidence collection cannot hide the original error. The local TCP/UDP fixture retries only port-allocation collisions, before starting containers or tests.

## Release acceptance: smoke first, expand by risk

Identify the exact candidate commit, version/ABI, APK SHA-256 and signer. Use full successful CI for
the candidate; a skipped PR suite is insufficient. Debug instrumentation supports but does not
replace signed-APK smoke testing. Publication/signing/VirusTotal are separate [release operations](release-automation.md).

A normal manual smoke should fit roughly 20–30 minutes on one suitable phone; this is a planning
budget, not a deadline that turns missing evidence into a pass. API-minimum/35 platform coverage
comes from CI. Use extra phones/APIs only for platform-specific changes or a reproducer.

| Scope | Required observations |
| --- | --- |
| Every release | Install/upgrade matching signed variant without uninstalling; profiles/secrets/routing survive. Connect, send real data from an ordinary app, stop and reconnect. Exercise the changed screen; scan app crashes/ANRs. |
| Routing, DNS, IPv6 or VPN lifecycle | Included/excluded ordinary app UIDs, global/split and MegaProxy shortcut/list synchronization; LAN bypass. Controlled DNS/UDP targets with positive/negative controls and origin/capture evidence. Stop during start/failover must not revive VPN. Real IPv6, network handover and Always-on/lockdown need suitable extra environments when affected. |
| Protected SSH keys | Import a disposable passphrase-protected OpenSSH key and select key-only authentication. Leave the editor passphrase empty. Tap Connect and cancel the prompt. Verify the VPN stays stopped. Connect again, try a wrong phrase, then the correct one and transfer traffic. Restart the process and verify the prompt returns. Fill the editor field, restart and connect without a prompt. Clear the field and verify the prompt returns. For SSH Jump use distinct keys and phrases. Export with passwords and keys included, verify both protected key files survive and neither phrase appears. Import with a key omitted, then replace that key and verify only its phrase is cleared. |
| Transport/auth/trust | Affected transports/hops only: binary payload round trip, correct/wrong/restored credentials, hostname/CA/SSH pin rejection, EOF/half-close, timeouts/cancellation, fallback. No direct fallback around a failed hop. Preserve documented GOST packet-size/IPv6/half-close limits. |
| Storage/subscriptions/import/export | Upgrade or changed-format migration, existing and new profiles with omitted options, explicit false and empty lists, omitted destination and jump credentials clearing saved keys and passphrases, cancelled/failed transfer without truncation, fresh subscription versus editor changes, process death/Keystore failure where affected. Preserve malformed/unreadable data; recovery is explicit. Never store credentials in saved-state bundles. |
| Test / Speed / VPN visibility | Test exit IP/country and independent UDP outcomes with accessible labels; copy IP. Speed on underlying/VPN routes: partial table/progress, flag/code, HTTP and TLS lines, download/upload and log. Use 10 MB for smoke, h3→h2→h1 fallback only where permitted; Back cancels, Home continues. RTT here is median TTFB of three requests, not passive proxy RTT. ProxyCheck daily-limit/failure/cache states use deterministic fixtures, no live quota consumption in unit tests. |
| UI/accessibility | Changed screens in EN/RU at 320 dp and 1280 dp, including 200% fonts; readable banner actions, correct switches versus multi-select checkboxes, TalkBack status labels, copy/select and working links. Full theme/orientation/device permutations only for a relevant defect. |
| Updates/releases | Exercise Stable → Nightly → next newer Stable on the same ABI with profiles intact. Check that F-Droid hides the GitHub channel selector. Verify affected consent/signature/ABI/version checks, download cancellation and installer result; use fixtures for malformed metadata/APKs. Verify tag/merge tree, signed APK hashes and completed VirusTotal reports when publishing. F-Droid recipe/reproducibility checks apply when that recipe/release changes. |

For changes to startup or transfer cancellation, exercise these failure cases on a disposable device:

- Stop during initial proxy DNS resolution and reconnect with a working profile. The new connection should start without waiting for the previous DNS timeout.
- Try importing and exporting on an image without a file picker. The screen should show an error and remain usable.
- Use a subscription fixture that stalls before the response headers. The next configured source should be tried after the request deadline.
- Export a diagnostic log to a slow document provider. New diagnostic entries should remain visible while the export is pending.

Use synthetic profiles and disposable fixtures. Back up and restore a phone's original app/network,
permissions and Always-on settings; destructive cases belong on disposable emulators. Network
success requires returned data and controlled origin evidence, not only “Connected”. Negative tests
need working controls before/after. Inspect code paths and use regression tests for dangerous cases
that cannot safely be reproduced on a personal device. Mark outcomes PASS, FAIL, BLOCKED,
NOT TESTED or N/A with a concrete reason; do not silently substitute source inspection for a device run.

Stop release acceptance for unexplained crashes, data loss, authentication/trust bypass, wrong
signer/ABI, broken forwarding or unverified affected migration/lockdown. Preserve the original failure,
fix the shared cause with a regression test, then rerun the reproducer and adjacent affected paths.
Restore devices and remove temporary access/files even after failure. No separate report directory is required.

## Keeping manual testing short

Budget about 20–30 minutes for the usual signed-APK smoke: upgrade and preserved settings,
real traffic, stop/reconnect, the changed screen and crash/ANR inspection. This is a planning
budget, not permission to skip a failed or blocked critical check.

- Use one suitable phone. Add another device/API only for an affected platform-specific path.
- Select only the affected rows above; exercise affected transports/hops rather than their full cross-product.
- Reuse exact-candidate CI for deterministic logic, transport matrices and API 26/35 integration;
  do not manually repeat those checks without a concrete gap or reproducer.
- Use 10 MB for speed smoke and synthetic fixtures for quota/error states; no repeated public
  speed/reputation requests just to fill a report. Reserve long soaks and physical network changes
  for changes that can affect them.
- Stop at a reproducible failure, retain the evidence and investigate. After the fix, rerun the
  reproducer and adjacent affected paths, not the entire manual matrix.
- No separate committed report or four-device inventory is required. State the tested scope,
  failures and material limitations in the relevant PR/release; always restore the device.

CI is unchanged: retain all existing suites, scope rules and independent API checks.

### Local keyboard checks on emulators and phones

Use `KeyboardInsetsDeviceTest` for real-IME geometry checks. It refuses to run against
`net.megaproxy487`: build its isolated `net.megaproxy487.keyboardreview` app first.
The isolated app uses synthetic profiles and never starts a VPN. Keep these visual
configuration checks local; they are not part of the VPN integration CI scenarios.

Unlock phones before starting. The test Activity keeps the screen on without changing the system timeout.

```sh
./gradlew --no-daemon -I scripts/keyboard-review.gradle assembleDebug assembleDebugAndroidTest
adb -s SERIAL install app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s SERIAL shell am instrument -w -r -e class net.megaproxy487.KeyboardInsetsDeviceTest -e language en -e orientation landscape -e fontScale 2.0 net.megaproxy487.keyboardreview.test/androidx.test.runner.AndroidJUnitRunner
```

Check API 26 and 35 emulators and connected phones with their usual keyboards:
portrait, landscape, and landscape with 200% font; include EN/RU. The checks cover
app search, DoH, an invalid port with a validation notice, subscription interval,
and a multiline private key. They require a real keyboard to open, enough visible
field height above it, and navigation returning when the keyboard closes. Inspect typing, cursor visibility
and scrolling as well. In short windows the app bar disappears while typing; notices
move into the scrollable form. Orientation and font arguments affect only the test Activity. Afterward uninstall only `net.megaproxy487.keyboardreview.test` and `net.megaproxy487.keyboardreview`.

For source validation changes, check that split routing defaults to Standard on Android 10+, all-app routing defaults to off, and explicit choices persist across mode changes and reconnection,
API 26 unavailability, and API 35 real TCP/UDP/DNS through JNI at both levels. Check unknown/stale UID denial,
UDP source-port reuse (immediate denial in Strict; sliding 1-second idle window in Standard), both Echo families and preserved MTU errors with deterministic native/JVM
tests. Verify disabled sessions install no filtering wrappers. A visibility status is not a
separate-UID bypass test; use a controlled excluded helper app for manual attack reproduction.

On API 35 the device suite also checks a separate package with no launcher activity.
Its UID must reach the private echo origin when selected under Standard and Strict,
and lose access when excluded while the VPN remains connected.

### GitHub automatic installation

For GitHub automatic installation, test Stable and Nightly independently with a newer APK signed
by the installed key. Selecting a channel must leave install access untouched. Toggle the option,
deny access, then enable it again and grant access. Run the scheduled check with the VPN disconnected.
On API 26 confirm through the notification. On API 35 verify the installed version after completion
or system confirmation. Repeat with the VPN connected. With the default settings the check must skip
the download. Enable **Allow updates while the VPN is connected** for the selected channel and
verify the upgrade completes. Switch channels and verify the other channel still requires its own
consent. With automatic installation disabled or F-Droid selected, the check must skip installation.

After a successful automatic installation, verify the notification names the installed version and the confirmation prompt is gone.
Dismiss the install confirmation and verify that the same version can be offered again after a week. With update notifications blocked, API 26 must skip the download. On API 35, if Android requires confirmation, verify that further checks do not download the same APK until notifications are enabled.
