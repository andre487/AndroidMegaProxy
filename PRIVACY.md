# Privacy Policy

**Last updated: November 22, 2026**

MegaProxy is an Android VPN client for proxy servers you choose. It does not provide a proxy
service, require an account, or automatically send usage data or crash reports to the developer.
It contains no advertising, analytics SDKs or tracking services.

## Data used on your device

MegaProxy stores your connection profiles, credentials, settings and trusted SSH host keys to
connect to your servers. Passwords, imported private keys, configuration-subscription URLs and subscription credentials are encrypted with a key held by Android Keystore. SSH key passphrases entered in the connection dialog stay in app memory. Passphrases entered in the profile editor are saved on the device with Android Keystore protection. All passphrases are excluded from configuration exports. Android backup and device transfer are disabled for app data.

For per-app routing, MegaProxy can look up any installed package on your device, including apps without a launcher icon selected through a configuration. It stores
which applications you select. This information is used locally to configure routing, not
uploaded as an application inventory. Profile exports can include these routing selections.
On Android 10 and later, source validation uses a local socket-owner lookup to check which app owns TCP/UDP traffic. Unless you choose otherwise, split tunneling uses Standard validation and routing all apps disables the checks. The lookup results and validation settings stay on the device.

Connection statistics and diagnostic/crash logs are processed locally to display connection
status and help troubleshoot failures. Logs contain operational events and error details;
filtering is designed to remove credentials and sensitive addresses. Review reports before sharing.

## Data sent to network services

MegaProxy forwards selected application traffic to your configured proxy servers and sends the
authentication information needed to connect. SSH authentication does not transmit private keys. Proxy
operators can see connection metadata and destinations, and unencrypted application content.
SOCKS5 does not encrypt its proxy connection, including credentials.
Choose operators you trust.

DNS providers receive the names being resolved. Before connecting, MegaProxy may resolve your
proxy's hostname directly through Cloudflare, Yandex, Google or Quad9; these resolvers can see
your source IP address and the proxy hostname. DNS queries intercepted by MegaProxy use the configured provider and permitted fallbacks.
DoH is the default. Optional TCP DNS is unencrypted after the proxy. Optional UDP DNS uses the
MASQUE or SOCKS5 UDP tunnel when available; HTTPS/TCP and SSH use direct UDP outside the VPN.
MASQUE encrypts the proxy hop; SOCKS5 and direct UDP add no encryption. Explicitly allowing invalid
DoH certificates (including self-signed certificates) weakens server authentication and can expose
DNS queries to interception. These exceptions require local confirmation and are not exported.
Applications can also use their own encrypted DNS connections; these follow normal routing.

When you run a connection test, MegaProxy contacts a test website and external IP/country lookup
services through the proxy; an optional profile-provided authentication check host is also contacted through the HTTPS proxy. Tests using MASQUE (including negotiated HTTP/3 for HTTPS profiles) or SOCKS5 also contact external HTTP/3 diagnostic services.
They receive the exit IP and test requests, including TLS/QUIC connection parameters, to check connectivity and
identify the proxy's apparent country, not your GPS location. The current services are listed in
[Network privacy details](README.md#privacy-and-security). These providers handle requests under
their own policies; MegaProxy does not control their retention practices.

The visibility screen obtains each public IP through the same fallback providers listed above,
then queries `https://proxycheck.io/v3/` when a fresh result for that IP is unavailable. The responding IP provider and ProxyCheck receive the
route's public source IP and connection metadata; ProxyCheck also receives that IP as the lookup
value and returns reputation data. MegaProxy displays the verdict, stores the IP, verdict and check time locally, and reuses the verdict for 24 hours. Expired entries can remain until app data is cleared or the app is uninstalled. These results are excluded from diagnostic logs.

When you explicitly start the speed test, MegaProxy contacts `https://h3.speed.cloudflare.com/`
through each available route. Cloudflare receives the route's public IP and connection metadata.
MegaProxy downloads and uploads the selected 10, 25 or 50 MB per route and displays the exit IP,
country, negotiated protocol, latency and transfer speeds. Diagnostics shares a bounded
in-memory log between connection and speed tests, including timing, protocol selection, HTTP status
and transfer measurements, without exit IPs or response payloads. Leaving Diagnostics cancels speed
transfers; the shared log remains until the next connection test or process restart. It is copied
or exported only when you choose that action. Diagnostic events are also written to the rotating
local diagnostic log, which you can clear in Settings → Diagnostic log.

If you configure a configuration subscription, MegaProxy downloads snapshots from the HTTPS
sources you configure or their trusted replacements, automatically at the interval you choose when Android permits background work,
or when you request an update. Each source receives its configured URL path/query, optional
subscription Basic Auth, app version, the common Android client identifier and the source IP.
These requests follow Android VPN routing for MegaProxy; they do not include your current profiles
or browsing history. All listed backup sources receive the same subscription credentials.
Only use trusted sources: downloaded snapshots can change subscribed profiles and supported
settings and replace the source URLs. Saved subscription credentials are also sent to those
replacement URLs; downloaded credentials, interval and pause state do not override your local choices.
You can pause or remove the subscription in Settings; removing it keeps existing profiles.
Exported JSON can disclose subscription URLs (including query tokens) and, if included, its password.

Automatic update checks are enabled by default and contact the selected source (F-Droid or GitHub)
about once a day when Android permits background work. If Android does not identify an installer,
no automatic check runs until you choose a source. These services receive update requests and the
source IP address, not your profiles, credentials, browsing history, or application inventory.
You can change the source or disable automatic checks in Settings → App updates. APK downloads
from GitHub require either confirmation for each download or opting into automatic installation for the selected GitHub channel.
For manual and opted-in automatic Nightly downloads, MegaProxy contacts nightly.link for a temporary download link. That service receives your IP address and the requested public artifact ID. Background checks contact GitHub directly.
See [update behavior](docs/en/updates.md) for scheduling, reminders, and source selection.

## Sharing and contacting support

Exporting or sharing a profile can disclose its settings and, if explicitly included, passwords
or private keys to the destination you choose. Copying diagnostics places them on the clipboard.

If you choose to share a feedback or crash report, MegaProxy passes it to the application you
select. The prepared report contains device model, Android/app versions, a summary of connection settings and
a diagnostic log attachment. You control whether to send it. The receiving application handles
the shared copy under its own policies.

If you email support, the developer receives your sender address, message and any attachments
you send for handling your request. Uninstalling MegaProxy does not delete that correspondence.

## Retention and deletion

Profiles and settings remain locally until you change/delete them or clear app data. Diagnostic
logs rotate within a configurable size limit; you can clear them in the diagnostic-log screen.
Clearing app data or uninstalling removes local app files, including cached report attachments, downloaded update APKs, and update preferences.
Exported files and copies shared with other applications must be deleted separately.

Support emails, including the sender address, message and attachments, are retained until the
reported problem is fixed, then deleted. You can contact the developer about your correspondence
at the address below.

## Contact

For privacy questions or requests about information you sent to support, contact the MegaProxy
developer at megaproxy-feedback@hotmail.com.
