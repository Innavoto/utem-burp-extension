/*
 * IssueDedupe — fingerprint stability + filter behaviour.
 */
package com.innavoto.utem.burp.util

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IssueDedupeTest {

    @Test
    fun `fingerprint is case-insensitive on title and target`() {
        val a = IssueDedupe.fingerprint("XSS Reflected", "https://example.com/SEARCH", "high")
        val b = IssueDedupe.fingerprint("xss reflected", "https://example.com/search", "HIGH")
        assertEquals(a, b)
    }

    @Test
    fun `fingerprint normalises trailing slash`() {
        val a = IssueDedupe.fingerprint("t", "https://x.test/api/", "low")
        val b = IssueDedupe.fingerprint("t", "https://x.test/api", "low")
        assertEquals(a, b)
    }

    @Test
    fun `fingerprint drops query string and fragment`() {
        val a = IssueDedupe.fingerprint("t", "https://x.test/p?next=/abc#frag", "low")
        val b = IssueDedupe.fingerprint("t", "https://x.test/p", "low")
        assertEquals(a, b)
    }

    @Test
    fun `fingerprint strips default ports`() {
        val a = IssueDedupe.fingerprint("t", "https://x.test:443/p", "low")
        val b = IssueDedupe.fingerprint("t", "https://x.test/p", "low")
        assertEquals(a, b)
    }

    @Test
    fun `different severity yields different fingerprint`() {
        val a = IssueDedupe.fingerprint("t", "https://x/p", "high")
        val b = IssueDedupe.fingerprint("t", "https://x/p", "low")
        assertNotEquals(a, b)
    }

    @Test
    fun `filterDuplicates strips known fingerprints`() {
        val seenFp = IssueDedupe.fingerprint("Same finding", "https://x/p", "high")
        val incoming = listOf(
            "Same finding" to "https://x/p",         // dup
            "Other finding" to "https://x/q",         // unique
            "Same finding" to "https://x/p?cache=1",  // dup (querystring stripped)
        )

        val deduped = IssueDedupe.filterDuplicates(setOf(seenFp), incoming) {
            IssueDedupe.fingerprint(it.first, it.second, "high")
        }

        assertEquals(1, deduped.size)
        assertEquals("Other finding", deduped[0].first)
    }

    @Test
    fun `fingerprint output is hex sha1 (40 chars)`() {
        val fp = IssueDedupe.fingerprint("t", "https://x", "info")
        assertEquals(40, fp.length)
        assertTrue(fp.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
