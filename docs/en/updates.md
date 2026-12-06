# App updates

[Русский](../ru/updates.md)

Open **Settings → App updates** to check manually, choose the update source, or disable automatic
checks. Automatic checking is enabled by default; automatic APK downloading and silent installation
are not.

## How the source is selected

An explicit selection in settings is saved and takes priority. Otherwise MegaProxy asks Android
which package installed it:

| Installer reported by Android | Update source |
| --- | --- |
| Official F-Droid (`org.fdroid.fdroid`) or its privileged installer | F-Droid |
| Another installer that handles `fdroidrepo://` or `fdroidrepos://` links | F-Droid |
| Another named installer without those handlers, including a browser or file manager | GitHub |
| Missing, empty, or unreadable installer information, or failed handler lookup | Ask the user to choose; no background requests until then |

Repository-link support is checked only in the installer package; an unrelated installed F-Droid
client does not change the source. This is a capability heuristic, not proof of the APK's origin.
Clients without these handlers need manual source selection. The installer identifies an app,
not the original download website. Installing an APK downloaded
from the F-Droid website through a browser also selects GitHub initially. Source changes do not
bypass signature checks.

## Automatic checks and notifications

Android schedules a network-only check about once per day, including after device restarts.
Battery restrictions, Doze, no network, force-stop, or disabled background work can delay checks;
these are not exact alarms. A check fetches release metadata. An eligible update can then start an opted-in download.
If the source is unknown, choose it in settings before automatic checks can start.

The update screen shows the time, source, and result of the latest background attempt, including
checks that have never run or were interrupted. Manual checks do not overwrite this diagnostic.
Network failures and HTTP 429/5xx responses request a retry after 30 minutes with exponential
backoff; Android can defer retries. Other failures wait for the next daily check. Error text,
URLs, and credentials are not stored in this diagnostic.

A detected newer version is saved even if notifications are blocked. On entering the app,
MegaProxy offers an update dialog: **Update** opens the GitHub update screen for a fresh check
and explicit download consent; **Update through F-Droid** opens the package link in a compatible
client or browser. **Remind me in a week** (also dismissing the dialog) postpones both the dialog
and notification for that version by a week. **Skip this version** suppresses both for that
version and source, but does not hide it from manual checks. A successful check with no update,
an installed newer version, or a different selected source prevents a stale dialog.

A new version produces a notification, subject to Android's notification permission and the
**App updates** notification channel. On Android 13 or newer, allow notifications when prompted,
or use the notification permission button on the update screen.

Tap the notification to open the update screen and check again. Its actions include:

- **View changelog** opens the release notes for the announced stable version or the English changelog for that exact Nightly build. The same link is available in the in-app update dialog and on the update screen before download or installation.
- **Skip this version**: suppress automatic notifications for this version in this source.
  Later versions can still notify. Manual checks still show a skipped update.
- **Disable auto-checks**: stop scheduled checks, remove the notification and suppress the automatic
  update dialog. Manual checks remain
  available; re-enable the switch in settings to resume.

Ignoring or dismissing a notification does not skip the version. The next successful scheduled
check at least seven days after the previous notification can remind you again. A newer version
can notify sooner. Reminder and skip state survive process/device restarts; they are cleared with
app data. A disabled notification permission/channel prevents reminders but does not disable checks.

On Android 12 and later, the in-app GitHub update dialog also lets you enable automatic installation for the announced channel. You can also enable it beside **Install update** after a manual download. When Android needs confirmation after a background download, tap the update notification to open the system installer. After a successful automatic update, a separate notification shows the installed version if update notifications are enabled.

## F-Droid

MegaProxy queries the official per-app API and compares its **suggested**, published version code
with the installed APK. It does not choose a higher experimental version just because one exists.
Installation is handled by F-Droid, including package selection and verification.

A missing listing is displayed as unavailable, not as
an up-to-date result. Network/API failures never silently switch the source to GitHub.

## GitHub

Under **GitHub update channel**, **Stable** (default) tracks stable releases. Choose **Nightly** to receive development builds. Both channels update the installed app in place and retain profiles. Switching back to Stable waits for a newer stable version. Choosing F-Droid hides the GitHub channel setting.

Read the [latest English Nightly changelog](https://github.com/andre487/AndroidMegaProxy/blob/published/github-nightly/CHANGELOG.md) or open the summary of a particular build in GitHub Actions.

Nightly APKs are retained as Actions artifacts for 30 days. After manual or channel-wide download consent, nightly.link directs the app to the archive. MegaProxy verifies its SHA-256 against GitHub before opening it. An expired or deleted build is shown as unavailable until another build is published.

**Automatically install updates for this channel** is off by default and saved separately for Stable and Nightly. Enable daily checks, choose the channel, then turn on the switch. If Android opens the install permission screen, allow MegaProxy to install apps and return. Declining keeps the switch off. By default, automatic installation waits until the VPN is disconnected. Enable **Allow updates while the VPN is connected** for the selected channel to allow installation during an active connection. The background check can then download, verify and submit the APK to Android while the VPN is active. Installation interrupts the connection. Android 8–11 requires confirmation. On Android 12 and later, installation may finish automatically. When Android requires confirmation, tap the notification or update manually from Settings if notifications are blocked. Disable the switch to return to manual installation. Swiping away the installation confirmation postpones that version for a week. With notifications blocked, Android 8–11 skips the automatic download. Android 12 and later can try silent installation once for each new version. If confirmation is required, open App updates to continue manually or enable notifications. On Android 12 and later, you can also enable this option in the manual APK download dialog. Checking the box and confirming the download enables daily checks for future updates once install access is granted. The same dialog lets you allow future updates while the VPN is connected.

Both GitHub channels preserve the installed APK variant:
`universal`, `arm64-v8a`, `armeabi-v7a`, `x86`, or `x86_64`. The variant is recorded at build time;
it is not inferred from the phone's CPU. If that release lacks the matching APK, the check fails
instead of silently choosing another variant. Existing version codes are unchanged.

1. Choose **Download** and review the selected channel and its verification steps. Canceling downloads nothing and leaves the installed app unchanged.
2. After confirmation, MegaProxy downloads the selected release asset over HTTPS into private
   cache. It checks size and SHA-256 against GitHub's asset metadata, package ID, release version,
   a higher version code with the same variant offset, and signing certificates matching the
   installed app. A build signed with a different key (including a debug build) cannot be replaced.
3. Tap **Install update**. If prompted, allow installations from MegaProxy, return to the update
   screen and tap again. Android's system installer verifies the APK and asks you to confirm.
   You can revoke the installation permission afterward.

**Samsung Galaxy:** before installing an APK update, turn off **Settings → Security and
privacy → Auto Blocker** if it blocks installation. Allow installation from **MegaProxy**
when prompted. You can turn Auto Blocker back on afterward; it will need to be turned off
again for the next APK update.
[Samsung installation instructions](installation.md).

Downloads survive screen rotation while the update screen remains in the navigation stack.
Leaving it can cancel the operation. Process death loses the pending installation state; check and
download again. The cache keeps the current APK and one previous APK; abandoned partial downloads
older than two days are removed during downloads. Android or clearing app data may also remove cached files.
No failed check or download uninstalls or replaces the working app. Do not uninstall to resolve
signature or downgrade errors: that would remove local profiles and settings.

## Network and implementation details

Only the selected source is queried; profiles, passwords, browsing destinations, and app inventories
are not sent. Providers see the request and its source IP under their own privacy policies.

- F-Droid metadata: `https://f-droid.org/api/v1/packages/net.megaproxy487`.
- GitHub metadata: `https://api.github.com/repos/andre487/AndroidMegaProxy/releases/latest`.
- GitHub Nightly metadata: the `published/github-nightly` branch reference, the index at `contents/nightly.json?ref=<index commit SHA>` and the corresponding run’s Actions artifact metadata via the same API.
- Consented stable APK downloads: the matching version-specific asset under
  `https://github.com/andre487/AndroidMegaProxy/releases/download/`, with HTTPS redirects to GitHub's
  release asset CDN (`release-assets.githubusercontent.com`).

Checks use Android's normal networking and follow applicable VPN routing. They are not sent through
an extra application-specific proxy connection. Metadata responses and APK downloads have size
limits and connection/read timeouts. No API key, account, or new dependency is required.

References: [F-Droid API](https://f-droid.org/docs/All_our_APIs/),
[F-Droid consent rules](https://f-droid.org/en/docs/Inclusion_Policy/),
[Android installer information](https://developer.android.com/reference/android/content/pm/InstallSourceInfo).
