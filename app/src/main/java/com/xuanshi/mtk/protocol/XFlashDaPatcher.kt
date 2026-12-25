package com.xuanshi.mtk.protocol

import java.security.MessageDigest

/**
 * Runtime patches for the XFlash V5 DA pair, ported from the rules that mtkclient applies to
 * XFlash DA1/DA2 (and which 刷机匣's success log shows were applied to this exact MT6771 DA).
 *
 * The originals are never modified in place. Matching follows mtkclient's `find_binary`:
 * a 0x2E byte in a pattern matches any byte (used only for one optional hash-check pattern).
 * Patterns whose replacement changes the byte length are deliberately skipped because they
 * do not match this DA and shifting the image would invalidate the precomputed offsets.
 */
data class XFlashDaPatchResult(
    val da1: ByteArray,
    val da2: ByteArray,
    val da2SendLength: Int,
    val hashOffset: Int,
    val applied: List<String>,
)

object XFlashDaPatcher {
    private const val HASH_KIND_MD5 = 0
    private const val HASH_KIND_SHA1 = 1
    private const val HASH_KIND_SHA256 = 2

    private val HASH_ALGOS = arrayOf("MD5", "SHA-1", "SHA-256")

    /**
     * Patches one DA1/DA2 pair for the hardware entry we are about to run.
     * Returns null when no DA2 digest slot can be located in DA1 (caller keeps the stock flow).
     *
     * The returned DA2 is sent in full (da2SendLength == da2.size), including its trailing
     * signature, and DA1's stored digest is rewritten to cover that exact full region. This is
     * the combination the successful 刷机匣 log used for MT6771 (BOOT_TO length 0x5021C).
     */
    fun patch(da1: ByteArray, da2: ByteArray, da2SigLength: Int, log: (String) -> Unit = {}): XFlashDaPatchResult? {
        if (da1.isEmpty() || da2.isEmpty() || da2SigLength !in 0..da2.size) return null

        val candidates = intArrayOf(da2.size - da2SigLength, da2.size)
        var hashKind = -1
        var hashOffset = -1
        outer@ for (coveredLength in candidates) {
            if (coveredLength <= 0) continue
            for (kind in HASH_ALGOS.indices) {
                val digest = digestOf(da2, coveredLength, kind)
                val idx = indexOfExact(da1, digest)
                if (idx >= 0) {
                    hashKind = kind
                    hashOffset = idx
                    break@outer
                }
            }
        }
        if (hashKind < 0) {
            // mtkclient fallback: SHA256/SHA1 literal immediately before "MMU MAP: VA".
            val marker = indexOfExact(da1, "MMU MAP: VA".toByteArray(Charsets.ISO_8859_1))
            if (marker >= 0) {
                val sha256Candidate = marker - 0x30
                if (sha256Candidate >= 0 && sha256Candidate + 0x30 <= da1.size &&
                    (sha256Candidate + 0x2C until sha256Candidate + 0x30).all { da1[it] == 0.toByte() }
                ) {
                    hashKind = HASH_KIND_SHA256
                    hashOffset = sha256Candidate
                } else if (marker >= 0x14) {
                    hashKind = HASH_KIND_SHA1
                    hashOffset = marker - 0x14
                }
            }
        }
        if (hashKind < 0 || hashOffset < 0) {
            log("DA patch: no DA2 hash slot found in DA1; using stock flow")
            return null
        }

        val pDa1 = da1.copyOf()
        val pDa2 = da2.copyOf()
        val applied = ArrayList<String>()

        // mtkclient patch_preloader_security_da1 (fixed-length replacements only).
        patchWorkingSecurity(pDa1, DA1_SECURITY_PATTERNS, "DA1", applied, log)
        // mtkclient patch_da1: DA version check function -> force return 0.
        val verCheck = indexOfExact(da1, hex("1FB5002301A8009300F0"))
        if (verCheck >= 0 && verCheck + 4 <= pDa1.size) {
            hex("00207047").copyInto(pDa1, verCheck)
            applied += "DA1 version check"
        }

        // mtkclient patch_preloader_security_da2.
        patchWorkingSecurity(pDa2, DA2_SECURITY_PATTERNS, "DA2", applied, log)

        // mtkclient patch_da2 specific patches. They search the original image and edit the copy.
        patchFromOriginal(pDa2, da2, hex("012B03D10123"), hex("00000000"), "DA2 huawei rma", applied)
        val hashBind = indexOfWildcard(da2, hex("012303600020704770B5"))
        if (hashBind >= 0 && hashBind < pDa2.size) {
            pDa2[hashBind] = 0
            applied += "DA2 hash binding"
        }
        val hashCheckError = indexOfExact(da2, hex("040007C0"))
        if (hashCheckError >= 0 && hashCheckError + 4 <= pDa2.size) {
            hex("00000000").copyInto(pDa2, hashCheckError)
            applied += "DA2 hash-check error constant"
        }
        val securityCheck = indexOfWildcard(da2, hex("012303600020704770B5"))
        if (securityCheck >= 0 && securityCheck + 2 <= pDa2.size) {
            hex("0023").copyInto(pDa2, securityCheck)
            applied += "DA2 Security check patched"
        }
        val antiRollback = indexOfExact(da2, hex("530002C0"))
        if (antiRollback >= 0 && antiRollback + 4 <= pDa2.size) {
            hex("00000000").copyInto(pDa2, antiRollback)
            applied += "DA2 anti-rollback patch"
        }
        val sbc = indexOfWildcard(da2, hex("024B1868C0F340007047"))
        if (sbc >= 0 && sbc + 8 <= pDa2.size) {
            hex("4FF00000").copyInto(pDa2, sbc + 4)
            applied += "DA2 SBC disabled"
        }
        val motoSla = indexOfWildcard(da2, hex("010001C001207047"))
        if (motoSla >= 0 && motoSla + 6 <= pDa2.size) {
            hex("0020").copyInto(pDa2, motoSla + 4)
            applied += "DA2 moto SLA disabled"
        }
        val registerReadWrite = indexOfExact(da2, hex("0D0004C0"))
        if (registerReadWrite >= 0 && registerReadWrite + 4 <= pDa2.size) {
            hex("00000000").copyInto(pDa2, registerReadWrite)
            applied += "DA2 register read/write allowed"
        }

        // mtkclient's write-not-allowed loop. First try the 37 B5 ... pattern repeatedly, then
        // the newer 0C 23 CC F2 02 03 pattern pair.
        var writeFound = false
        var searchFrom = 0
        while (true) {
            val idx = indexOfExact(pDa2, hex("37B50023044602A8"), searchFrom)
            if (idx < 0) break
            hex("37B5002003B030BD").copyInto(pDa2, idx)
            searchFrom = idx + 8
            writeFound = true
        }
        if (!writeFound) {
            var pos = 0
            while (true) {
                val idx = indexOfExact(pDa2, hex("0C23CCF20203"), pos)
                if (idx < 0) break
                hex("002300230023").copyInto(pDa2, idx)
                pos = idx + 6
                val second = indexOfExact(pDa2, hex("2A23CCF20203"), pos)
                if (second >= 0) hex("002300230023").copyInto(pDa2, second)
                writeFound = true
            }
        }
        if (writeFound) applied += "DA2 write-not-allowed patched"

        // Recompute the digest over the full patched DA2 and write it into DA1's hash slot.
        val digest = digestOf(pDa2, pDa2.size, hashKind)
        if (hashOffset + digest.size > pDa1.size) {
            log("DA patch: hash slot out of bounds")
            return null
        }
        digest.copyInto(pDa1, hashOffset)

        val message = "DA patch applied (${applied.size}): ${applied.joinToString("; ")}; " +
            "hash=${HASH_ALGOS[hashKind]}@0x${hashOffset.toString(16)} over ${pDa2.size}B"
        log(message)
        return XFlashDaPatchResult(
            da1 = pDa1,
            da2 = pDa2,
            da2SendLength = pDa2.size,
            hashOffset = hashOffset,
            applied = applied,
        )
    }

    private fun patchWorkingSecurity(
        work: ByteArray,
        patterns: List<Pair<String, String>>,
        who: String,
        applied: MutableList<String>,
        log: (String) -> Unit,
    ) {
        for ((fromHex, toHex) in patterns) {
            val from = hex(fromHex)
            val to = hex(toHex)
            val idx = indexOfWildcard(work, from)
            if (idx < 0) continue
            if (from.size != to.size) {
                // None of these length-changing legacy rules match the MT6771 DA. Do not shift.
                log("$who patch skipped (length-changing rule): $fromHex")
                continue
            }
            to.copyInto(work, idx)
            applied += "$who rule ${fromHex.take(12)}…"
        }
    }

    private fun patchFromOriginal(
        work: ByteArray, original: ByteArray, from: ByteArray, to: ByteArray,
        label: String, applied: MutableList<String>,
    ) {
        if (from.size != to.size) return
        val idx = indexOfWildcard(original, from)
        if (idx >= 0 && idx + to.size <= work.size) {
            to.copyInto(work, idx)
            applied += label
        }
    }

    private fun digestOf(data: ByteArray, length: Int, kind: Int): ByteArray {
        val md = MessageDigest.getInstance(HASH_ALGOS[kind])
        md.update(data, 0, length)
        return md.digest()
    }

    /** Exact byte search (does not treat 0x2E specially). */
    private fun indexOfExact(data: ByteArray, needle: ByteArray, start: Int = 0): Int {
        if (needle.isEmpty()) return start.coerceAtMost(data.size)
        val last = data.size - needle.size
        var i = start.coerceAtLeast(0)
        while (i <= last) {
            var j = 0
            while (j < needle.size && data[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }

    /** mtkclient's find_binary semantics: a literal 0x2E in the pattern is a one-byte wildcard. */
    private fun indexOfWildcard(data: ByteArray, pattern: ByteArray, start: Int = 0): Int {
        if (pattern.isEmpty()) return start.coerceAtMost(data.size)
        val last = data.size - pattern.size
        var i = start.coerceAtLeast(0)
        while (i <= last) {
            var j = 0
            while (j < pattern.size) {
                val p = pattern[j].toInt() and 0xFF
                if (p != 0x2E && data[i + j] != pattern[j]) break
                j++
            }
            if (j == pattern.size) return i
            i++
        }
        return -1
    }

    private fun hex(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    // Rules from mtkclient patch_preloader_security_da1, in the same order.
    private val DA1_SECURITY_PATTERNS = listOf(
        "A3687BB12846" to "0123A3602846",
        "B3F5807F01D1" to "B3F5807F01D14FF000004FF000007047",
        "B3F5807F04BF4FF4807305F011B84FF0FF307047" to "B3F5807F04BF4FF480734FF000004FF000007047",
        "10B50C680268" to "10B5012010BD",
        "08B5104B7B441B681B68" to "00207047000000000000",
        "5072656C6F61646572205374617274" to "50617463686564204C205374617274",
        "F0B58BB002AE20250C460746" to "002070470000000000205374617274",
        "FFC0F3400008BD" to "FF4FF0000008BD",
        "040007C0" to "00000000",
        "CCF20709" to "4FF00009",
        "142CF62EFEE7" to "000000000000",
    )

    // Rules from mtkclient patch_preloader_security_da2, in the same order.
    private val DA2_SECURITY_PATTERNS = listOf(
        "A3687BB12846" to "0123A3602846",
        "B3F5807F01D1" to "B3F5807F01D14FF000004FF000007047",
        "B3F5807F04BF4FF4807305F011B84FF0FF307047" to "B3F5807F04BF4FF480734FF000004FF000007047",
        "10B50C680268" to "10B5012010BD",
        "08B5104B7B441B681B68" to "00207047000000000000",
        "5072656C6F61646572205374617274" to "50617463686564204C205374617274",
        "F0B58BB002AE20250C460746" to "002070470000000000205374617274",
        "FFC0F3400008BD" to "FF4FF0000008BD",
    )
}
