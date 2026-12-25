package com.xuanshi.mtk.protocol

import com.xuanshi.mtk.model.UnlockInspection
import java.security.MessageDigest

/**
 * Backwards-compatible seccfg V4 facade. New code should use [SeccfgCodec], which also
 * understands V3, SEJ software AES, SEJ V2 and on-chip HACC signatures.
 */
object SeccfgV4 {
    const val MAGIC = SeccfgCodec.MAGIC
    const val END_FLAG = SeccfgCodec.END_FLAG
    const val LOCK_STATE_OFFSET = 12
    const val LOCKED = SeccfgCodec.LOCKED
    const val UNLOCKED = SeccfgCodec.UNLOCKED
    private const val HEADER_LEN = 28

    fun inspect(original: ByteArray): UnlockInspection =
        inspect(original, SeccfgCodec.CryptoContext())

    /** Full inspection used by the ViewModel with preloader keys and HACC available. */
    fun inspect(original: ByteArray, context: SeccfgCodec.CryptoContext): UnlockInspection {
        val analysis = SeccfgCodec.inspect(original, context)
        return UnlockInspection(
            partitionFound = analysis.found,
            version = analysis.version,
            hashMode = if (analysis.hashVerified) analysis.hashMode else analysis.hashMode.ifBlank { "—" },
            lockState = analysis.lockState,
            hashVerified = analysis.hashVerified,
            canUnlock = analysis.canUnlock,
            alreadyUnlocked = analysis.alreadyUnlocked,
            sizeBytes = original.size,
            message = analysis.message,
        )
    }

    /**
     * Returns the original image with the matched digest algorithm re-signed for UNLOCKED.
     * Supports plain SHA-256, SEJ SW/V2, HACC hardware hashes and the captured local profile.
     */
    fun buildUnlocked(original: ByteArray, context: SeccfgCodec.CryptoContext = SeccfgCodec.CryptoContext()): ByteArray? {
        val analysis = SeccfgCodec.inspect(original, context)
        if (!analysis.hashVerified || analysis.alreadyUnlocked) return null
        return SeccfgCodec.buildChange(original, analysis, unlock = true, context = context)
    }

    /** Creates a canonical locked V4 software-hash sample (used by demo mode and tests). */
    fun createSample(lockState: Int = LOCKED): ByteArray {
        val header = ByteArray(HEADER_LEN)
        p32le(MAGIC).copyInto(header, 0)
        p32le(4).copyInto(header, 4)
        p32le(60).copyInto(header, 8)
        p32le(lockState).copyInto(header, 12)
        p32le(0).copyInto(header, 16)
        p32le(0).copyInto(header, 20)
        p32le(END_FLAG).copyInto(header, 24)
        val hash = MessageDigest.getInstance("SHA-256").digest(header)
        return (header + hash).copyOf(512)
    }
}