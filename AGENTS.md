# MegaProxy project memory

This file records stable project decisions and collaboration conventions for future coding sessions.
Keep it concise and update it when a decision changes; do not add transient CI run IDs, temporary
branch names, credentials, signing material, or other secrets.

## Build and tooling

- JDK 21 is the project toolchain. CI and F-Droid builds must use JDK 21. Local configuration must
  discover a compatible JDK without hard-coding a Homebrew, macOS architecture, or user-specific
  installation path.
- Manage builds, checks, emulator tests and releases through the Click commands in `manage.py`.
  Use `uv run manage.py` locally and `uv run --locked manage.py` in CI. Keep the command reference
  in `docs/en/commands.md` in sync. Keep F-Droid listing files in `fastlane/metadata/android`.
- Launch local Android emulators with `HTTP_PROXY`, `HTTPS_PROXY`, `ALL_PROXY`, `NO_PROXY` and
  their lowercase variants unset, so emulator networking does not inherit the host proxy.

- Run all host-side project Python in the same uv-managed environment. Pin dependencies in
  `pyproject.toml` and `uv.lock`. Run `uv run manage.py python format` and `uv run manage.py python checks`.

## CI and artifacts

- Pull requests must run native tests, Android JVM unit/lint/build checks and independent
  Android emulator API 26/API 35 integration scenarios. Use Ubuntu 24.04 with explicit KVM
  permissions and acceleration checks, following BrowserMegaProxy. Both APIs cold boot without
  snapshot caches to avoid restored-state startup failures and ADB disconnects.
- Compare each suite against its last successful ancestor check in the same PR and base.
  Failed/skipped/cancelled jobs do not advance coverage. Fall back to the full PR diff when
  history is unavailable; unknown paths and shared build/CI inputs enable all suites. Require `Change scope`, `Python tests and style` and both emulator scenarios
  alongside native/Android JVM checks.
  Gate reusable emulator suites inside the called job, keeping the caller unconditional so
  skipped suites retain their required `Android emulator API 26/35 / Device tests` check names.
- Every push to main runs all suites without diff/history filtering. The README CI badge is
  pinned to main/push; selective checks apply to initial PR runs.
- A full CI rerun disables change filtering when Change scope executes on run attempt > 1,
  so previously skipped suites run too. Failed-only reruns reuse scope unless that job also reruns.
- PR builds may publish debug and unsigned APK artifacts. They must never have access to release
  signing material and must never produce or publish a signed release APK.
- Surface downloadable APK artifacts in the GitHub Actions job summary in addition to uploading
  them through `actions/upload-artifact`.
- Test commands produce JUnit XML. CI uploads separate `junit-*` artifacts on success or failure and
  publishes each suite's GitHub Check independently as soon as its job finishes; fork reports use trusted `workflow_run`
  without executing PR code. Keep original suite checks as merge requirements.
- Prefer extracting UI-facing decisions into small production contracts and testing those with
  deterministic JVM unit tests. Resource parity, navigation destination wiring, preference
  serialization/defaults, formatting, and state transitions should not require a device.
- Compose interaction tests may run in `app/src/test` using Robolectric with a pinned SDK and
  plain test Application. Inject platform operations; do not load Go JNI or real Keystore in
  those tests. Gradle resolves pinned API 26/35 Robolectric SDK jars before tests; the test
  runtime uses offline resolution. UI tests dispatch configuration work deterministically;
  a controlled worker test verifies the background-read boundary. They run through the project CLI
  Android checks without an emulator.
- Exercise real screens and ConfigStore with a test-only Keystore provider. Before asserting
  service commands or their absence, drain ordered configuration writes and check both completion
  and failure state; `pending == 0` alone does not prove success. Recorded service intents do not
  establish VPN lifecycle/JNI coverage.
- Keep device tests focused on real TUN/JNI traffic, service lifecycle, system permissions,
  Keystore process restarts and document providers. Keep deterministic logic in JVM/Go tests.
  Never fall back to unaccelerated software emulation or retry failed tests to obtain green CI.
- The native CI job also runs `native integration`: real GOST/OpenSSH containers and a private
  HTTP origin, using disposable credentials and the production dialers. Keep it separate from
  ordinary local Go tests and Android TUN/JNI coverage; never use a public or personal proxy.

- Vendor MegaProxyConfig schemas/examples with commit and SHA-256 in `config-schema/`. Update only
  through `uv run manage.py renew-config-schema [--ref FULL_SHA]`; CI never fetches upstream.
  JVM checks validate real exports against both schemas. Keep permissive legacy imports; omitted
  transport types default to HTTPS, and profiles with unknown transports are skipped with a warning. Reject snapshots with no usable profiles. Report
  ignored browser settings (except supported HTTPS `browser.knockHost`) and undocumented keys once each in the existing import result, without
  field values. Match existing profiles by ID on JSON import and subscription refresh. Preserve omitted optional settings, use defaults for new profiles, and apply explicit false or empty values. Omitted profile credentials clear stored values, including unreadable copies and passphrases for removed SSH keys. Feed authentication stays local on refresh. Unsupported fields are discarded and do not round-trip through Android.

## Releases and distribution

- Release builds and signing are separate from PR CI. Release artifacts are created only through
  the dedicated release workflow and CLI command.
- Release notes compare against the last reachable published stable release with all APKs and
  checksums; skip failed releases and bare tags. Use the actual Git diff and concise EN/RU bullets
  with one sentence per change.
  Keep GitHub notes in `release-notes/X.Y.Z.md` separate from F-Droid's 500-character summaries;
  preview existing releases through `release preview` without rewriting published history.
- Automated release PRs request a merge commit; finalization also accepts squash merges. Verify
  the tested base (and release head for two-parent merges) and exact tested tree before tagging
  the actual merged commit. Same-version preparation may resume the unique merged release PR
  only while its remote tag is absent; preserve versionCode and committed notes.
- Tagged releases publish signed APKs and `SHA256SUMS` to GitHub Releases. Google Play integration
  is removed. Document installation from release assets; PR APKs are for testing only.
- Tagged releases scan all signed APKs with VirusTotal before publication using the release-only
  `VIRUSTOTAL_API_KEY` secret. Wait for completed analyses; API errors, timeouts and malicious or
  suspicious verdicts block publication. Attach hash-addressed links and Markdown/JSON reports.
  PR CI never receives the key or submits APKs.
- GitHub updates default to stable. The opt-in Nightly channel uses signed, scanned Actions artifacts retained for 30 days.
  Publish the run index after all ABI uploads. Use nightly.link only with download consent and verify the archive digest from GitHub. Keep first-parent version codes
  ordered across both channels with the existing per-ABI offsets.
- Update checks default to daily background checks: official F-Droid installers and installer packages handling
  fdroidrepo/fdroidrepos links use its API; other named installers use GitHub. Unknown installers
  or failed capability lookup require a source choice. Preserve the installed APK variant and existing version-code offsets. Downloads require explicit consent per download or through the separate Stable/Nightly auto-install switches;
  ignored notifications repeat after a week, with skip-version and disable-checks actions.
- The app is available in F-Droid: https://f-droid.org/packages/net.megaproxy487/. Keep installation
  instructions for F-Droid and GitHub APKs in both English and Russian.
- After creating and verifying a release, update the corresponding F-Droid submission/build recipe
  when required. The repository's F-Droid-related files are for reproducible verification, not an
  excuse to maintain a duplicate unused build path.
- MegaProxyIdentity SVGs are the sole source for owned artwork; screenshots and the local GitHub
  download badge are exceptions. Regenerate committed PNG/XML with
  `uv run manage.py update-graphics [--ref FULL_SHA]`; keep source/output hashes in
  `assets/branding/identity-lock.json`. Normal builds must remain offline with respect to artwork.
- Store F-Droid listing metadata and current store artwork under `fastlane/metadata/android`.
  Obsolete artwork does not need an archive copy in the working tree because Git preserves history.

## Product and UI conventions

- MegaProxy is selected for split tunneling by default. Existing lists gain it once on upgrade;
  subsequent explicit exclusion must survive reloads, unrelated edits and profile changes.

- Keep UI labels and explanations concise in both languages. Put implementation details in the
  English technical documentation; retain actionable limits, security risks and privacy consequences in UI.
- All user-visible UI text must use Android string resources and be supplied in both the default
  English resources and Russian resources. The app language selects UI words; number, date and
  other data formatting follows the system locale. Do not localize standardized data-unit symbols.
- Traffic totals and rates share the selected unit system. IEC is the default and uses powers of
  1024 with Latin symbols (`KiB`, `MiB`, `GiB`, `TiB`, `PiB`); users can select SI powers of 1000
  with Latin symbols (`KB`, `MB`, `GB`, `TB`, `PB`).
- Traffic-limit inputs remain in `MiB` and must be labelled exactly with the Latin `MiB` symbol.
- In Russian UI, translate “samples” as “сэмплы”, not “попытки”. Relative latency timestamps belong
  on a separate line in smaller text.
- Connection diagnostics include exit IP and country, with fallback providers so one unavailable
  external service does not make the whole check fail. Keep presentation inputs and formatting
  covered by JVM tests.

- Keep screens usable on narrow windows and with enlarged system fonts. Let actions and status
  rows wrap or stack; constrain app-bar titles and field labels, and make long dialog content
  scrollable. Keep full visual configuration checks local; emulator CI covers the agreed integration scenarios.

- Configuration writes must outlive individual screens and expose pending/failure state.
  Editors save deliberate field edits against current storage, preserving untouched subscription
  updates and opaque secrets; retries retain unapplied edits. Keep transfer operations across configuration changes; never put credentials or export payloads into
  Android saved-state bundles, and reject a lost export before opening the output stream.
  Serialize profile read/modify/write operations and Keystore key creation across ConfigStore
  instances. Preserve unreadable ciphertext and malformed profile storage; recovery must be explicit.

## Privacy and documentation

- `PRIVACY.md` is the public privacy policy. Keep it consistent with actual app behavior and store
  metadata; put detailed diagnostic endpoint inventories and encryption implementation details in
  README instead of duplicating them in the policy.
- Support emails, including sender addresses, messages and attachments, are retained until the
  reported problem is fixed, then deleted. This is the developer's operational practice, not an
  app-enforced retention timer. Uninstalling the app does not remove email or exported/shared copies.
- Keep the privacy-policy link at the bottom of Settings, targeting the public policy on `main`,
  with localized labels and an error message when no browser can open it.
- Maintain user guides in both `docs/en` and `docs/ru`. Keep `docs/ru` focused on installation,
  settings, everyday use, troubleshooting, and user-facing privacy and compatibility limits.
  Write technical documentation only in English under `docs/en`, including build, CI, release,
  benchmarking, and implementation details. Link to it from user guides when useful.
  Preserve historical changelogs. Do not maintain `docs/reviews` or require committed review reports.
  Keep test policy in `docs/en/release-testing.md`. Select manual checks by changed risk.

- Regular HTTPS/TCP diagnostics may use an optional per-profile authentication probe hostname,
  imported/exported as `proxy.knockHost`, with legacy `browser.knockHost` fallback. Only an explicit 407 proves authentication rejection;
  200, timeouts and unexpected statuses do not prove absence/presence of a decoy. Keep probes
  bounded, always proxied despite LAN bypass, outside packet handling and normal VPN startup.
  Diagnostic-only changes do not require reconnects; live tests retain runtime credentials.
  Log only outcomes, status, timing and failure classes, never addresses or credentials.

- DNS security exceptions require local confirmation, persist per profile and never export. Plain TCP DNS uses the proxy even for LAN resolvers; UDP uses actual MASQUE/SOCKS5 capability, otherwise protected direct UDP for HTTPS/TCP or SSH, with no direct fallback after tunnel failure. DoH certificate exceptions never change proxy trust.

- MASQUE uses protected HTTP/3 QUIC sockets with Basic Auth; DNS defaults to DoH; optional plain DNS routing is documented in `docs/en/dns.md`. GOST uses the `http3` listener, not `h3`. Pinned uQUIC sources and compatibility patches live in `native/third_party/uquic`; keep packet-size and GOST IPv6 UDP limitations documented.

- Configuration subscriptions use the MegaProxyConfig HTTPS delivery contract and client ID
  `android`. Encrypt URLs/credentials and persist ownership/status locally. Scheduled jobs and
  manual refresh share validation, source failover and an atomic snapshot commit.
  Background changes affecting a running VPN offer a privacy-safe reconnect notification; stale
  actions must never restart a stopped VPN. Credential screens use `FLAG_SECURE`. Remote
  subscription definitions may replace HTTPS source URLs, retaining local credentials, interval
  and pause state; generation checks discard obsolete
  downloads. Keep local profiles/selections and current tunnels; effective live changes mark
  pending reconnect rather than starting/stopping VPN automatically.

- Source validation is device-local and Android 10+. With no saved choice, split routing enables Standard and global routing disables checks. Apply on reconnection.
  Disabled sessions retain the original native data path. Enabled sessions fail closed on
  unknown owners on lookup, validate TCP admission, and block TUN Echo while preserving ordinary
  ICMP error handling. Standard renews UDP admission for one second after each outgoing datagram of the same live flow;
  Strict checks every outgoing datagram. New opt-in defaults to Standard; legacy enabled settings
  migrate to Strict. Keep both levels local and preserve them across imports. Visibility reports
  the actual running level and pending changes, not proof of a separate-app bypass test.
  Bound all ownership JNI queries across sessions (including UDP rechecks), avoid ordinary payload copies and repeated prefix coalescing
  in the ICMP filter, and prepare numeric UDP endpoint strings once per flow.

## Architecture landmarks

- Validate networking optimizations against latency measurements. Prefer bounded racing of alternatives
  over waiting for one slow attempt; cancel losers and avoid third-party source changes where possible.

- SOCKS5 uses plain TCP CONNECT and UDP ASSOCIATE, with optional RFC 1929 credentials
  limited to 255 UTF-8 bytes each. DNS defaults to DoH through the proxy; TLS fingerprints do not apply.

- `ProxyVpnService` extends Android's standard `android.net.VpnService`. It owns VPN lifecycle,
  creates the TUN interface, coordinates profiles/reconnects/status, and hands the TUN file
  descriptor to the native networking layer. Native code performs the actual proxy forwarding.
  MTU is a device-wide local setting (1280–65535 bytes, default 1400), shared by Android TUN
  and the Go stack; changes apply on reconnection and do not alter portable subscriptions.
- VPN commands, recovery/failover and native teardown run on one process-owned background looper.
  Keep the foreground-service notification deadline on Main, preserve command tokens/session generations,
  and stop only the processed Android startId so delayed completion cannot stop a newer command.
- JNI calls use the generated gomobile types as a compile-time dependency. Native `Start` borrows
  the JVM TUN descriptor only for the call, duplicates it internally, and receives the Android MTU
  explicitly. Keep callback exceptions inside the JVM boundary and reject stale-session callbacks.
- Navigation uses a single activity/back stack. Keep route and settings-destination definitions in
  shared production contracts whose completeness and uniqueness can be checked by JVM tests.

## Collaboration workflow

- Put each new change on a branch based on the current `main` and normally deliver it as one focused
  GitHub pull request. After a PR is merged, start subsequent work from the updated `main` instead of
  continuing on the merged branch.
- Keep required CI deterministic. If a check depends on unreliable hosted-runner capabilities,
  replace it with JVM coverage where practical or move it to purpose-built infrastructure rather
  than normalizing repeated reruns. Emulator startup may retry once before the test runner starts;
  never retry runner/test failures or allow two failed startup attempts to pass. SDK installation
  may retry once for transient download failures.
