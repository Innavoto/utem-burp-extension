/*
 * IssueDedupe — fingerprint UTEM findings against Burp's existing
 * issue list so the Pull tab doesn't surface a finding the operator
 * has already triaged inside Burp.
 *
 * Fingerprint shape:
 *   sha1( title.lowercase() | normalised(target) | severity )
 *
 * Why not just match by id: Burp's issue ids are session-local, UTEM's
 * finding ids are probe-local ("DNS001") and repeat across scans.
 * A canonical fingerprint over the user-visible attributes lines them
 * up across systems.
 */
package com.innavoto.utem.burp.util

import java.security.MessageDigest

/**
 * Drop the URL fragment + querystring + trailing slash so
 * `https://x.com/login?next=/` and `https://x.com/login` collapse to
 * the same fingerprint. Default-port stripping handles `:443` /`:80`.
 */
internal fun normaliseTarget(raw: String): String {
    if (raw.isBlank()) return ""
    val cleaned = raw.trim()
    val noFragment = cleaned.substringBefore('#')
    val noQuery = noFragment.substringBefore('?')
    return noQuery
        .removeSuffix("/")
        .replace(Regex(":443(?=/|$)"), "")
        .replace(Regex(":80(?=/|$)"), "")
        .lowercase()
}

object IssueDedupe {
    /**
     * Stable hash for a (title, target, severity) triple. SHA-1 is
     * adequate for fingerprint use — we're not authenticating, only
     * collision-detecting on a corpus that will never exceed a few
     * thousand findings per engagement.
     */
    fun fingerprint(title: String, target: String, severity: String): String {
        val canon = "${title.trim().lowercase()}|${normaliseTarget(target)}|${severity.lowercase()}"
        val digest = MessageDigest.getInstance("SHA-1").digest(canon.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Filter `incoming` to drop any finding that fingerprint-matches
     * an entry in `existing`. Used by the Pull tab when refreshing.
     */
    fun <T> filterDuplicates(
        existing: Collection<String>,
        incoming: Iterable<T>,
        fingerprintOf: (T) -> String,
    ): List<T> {
        if (existing.isEmpty()) return incoming.toList()
        val seen = existing.toHashSet()
        return incoming.filter { fingerprintOf(it) !in seen }
    }
}
