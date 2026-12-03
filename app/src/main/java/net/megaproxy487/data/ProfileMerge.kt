package net.megaproxy487.data

import net.megaproxy487.model.ProxyType
import net.megaproxy487.model.ProxyProfile

/** Preserve local ordering without scanning the replacement list for every profile. */
internal fun mergeResolvedProfiles(
    existing: List<ProxyProfile>,
    resolved: List<ProxyProfile>,
    added: List<ProxyProfile>,
): List<ProxyProfile> {
    val byId = resolved.associateBy(ProxyProfile::id)
    return existing.map { byId[it.id] ?: it } + added
}

/** Apply optional JSON fields against the profile as it exists at review or commit time. */
internal fun PortableConfiguration.mergeProfileOptions(source: ProxyProfile, current: ProxyProfile?): ProxyProfile {
    val fields = profileFields[source.id] ?: return source
    if (current == null) return source
    fun <T> field(path: String, incoming: T, existing: T): T = if (path in fields) incoming else existing
    val incoming = source.config
    val old = current.config
    return source.copy(
        name = field("name", source.name, current.name),
        countryCode = field("countryCode", source.countryCode, current.countryCode),
        colorIndex = field("color", source.colorIndex, current.colorIndex),
        config = incoming.copy(
            authProbeHost = if (incoming.type == ProxyType.HTTPS) field("proxy.knockHost", incoming.authProbeHost, old.authProbeHost) else "",
            preferHttp3 = field("proxy.preferHttp3", incoming.preferHttp3, old.preferHttp3),
            sshProfile = field("proxy.sshProfile", incoming.sshProfile, old.sshProfile),
            trustedHostKey = field("proxy.trustedHostKey", incoming.trustedHostKey, old.trustedHostKey),
            acceptAnyHostKey = field("proxy.acceptAnyHostKey", incoming.acceptAnyHostKey, old.acceptAnyHostKey),
            allowInvalidProxyCertificate = field("proxy.allowInvalidProxyCertificate", incoming.allowInvalidProxyCertificate, old.allowInvalidProxyCertificate),
            sameJumpAuthentication = field("jump.sameAuthentication", incoming.sameJumpAuthentication, old.sameJumpAuthentication),
            jumpTrustedHostKey = field("jump.trustedHostKey", incoming.jumpTrustedHostKey, old.jumpTrustedHostKey),
            jumpAcceptAnyHostKey = field("jump.acceptAnyHostKey", incoming.jumpAcceptAnyHostKey, old.jumpAcceptAnyHostKey),
            jumpAllowInvalidProxyCertificate = field("jump.allowInvalidProxyCertificate", incoming.jumpAllowInvalidProxyCertificate, old.jumpAllowInvalidProxyCertificate),
            profile = field("tls.fingerprint", incoming.profile, old.profile),
            customJa3 = field("tls.customJa3", incoming.customJa3, old.customJa3),
            dnsProvider = field("dns.provider", incoming.dnsProvider, old.dnsProvider),
            customDohUrl = field("dns.customDohUrl", incoming.customDohUrl, old.customDohUrl),
            selectedPackages = field("routing.selectedPackages", incoming.selectedPackages, old.selectedPackages),
            routeAllApps = field("routing.routeAllApps", incoming.routeAllApps, old.routeAllApps),
            allowIpv6 = field("routing.allowIpv6", incoming.allowIpv6, old.allowIpv6),
            bypassLocalNetworks = field("routing.bypassLocalNetworks", incoming.bypassLocalNetworks, old.bypassLocalNetworks),
        ),
    )
}
