package com.xuanshi.mtk.protocol

import java.security.MessageDigest

/**
 * Unified MediaTek seccfg V3/V4 reader, verifier and unlock builder.
 *
 * V4 layout (little endian):
 *   0x00 magic "MMMM", 0x04 version=4, 0x08 declared size, 0x0C lock_state,
 *   0x10 dm_verity_state, 0x14 sboot_runtime, 0x18 endflag "EEEE",
 *   declaredSize-32..declaredSize: 32-byte digest.
 *
 * V3 layout (little endian):
 *   0x00 "AND_SECCFG_v\0\0\0\0", 0x10 magic "MMMM", 0x14 version=3,
 *   0x18 declared size (0x1860), 0x2C..declaredSize-4 encrypted segment,
 *   declaredSize-4: endflag "EEEE".  The decrypted segment contains the
 *   lock attribute at 0x828 (0x33333333 locked / 0x44444444 unlocked).
 *
 * The digest/segment can be protected by one of the algorithms used by
 * mtkclient / GeekFlashCore: plain SHA-256, SEJ software AES-256-CBC,
 * SEJ V2 AES-128-CBC + XOR, or the on-chip SEJ/HACC engine.  A configuration
 * is only ever modified after its existing value decrypts to a valid digest
 * or valid V3 structure.
 */
object SeccfgCodec {
    const val MAGIC = 0x4D4D4D4DL
    const val END_FLAG = 0x45454545L
    const val V4_VERSION = 4
    const val V3_VERSION = 3
    const val V3_PREFIX = "AND_SECCFG_v"
    const val V3_SIZE = 0x1860
    const val MIN_V4_SIZE = 60
    const val MAX_SIZE = 65536
    const val LOCKED = 1
    const val UNLOCKED = 3

    data class Header(val v3: Boolean, val version: Int, val declaredSize: Int)

    enum class CipherKind { SHA256, SEJ_SW_AES256, SEJ_V2_AES128_XOR, SEJ_HW_HACC, KNOWN_SEJ_PROFILE }

    data class CipherMatch(
        val kind: CipherKind,
        val label: String,
        val key: ByteArray? = null,
        val legacy: Boolean = false,
        val xor: Boolean = false,
        val sejBase: Int = 0,
        /** Present only for KNOWN_SEJ_PROFILE, selecting the matching per-device hash pair. */
        val profile: KnownSejProfile? = null,
    )

    /**
     * A real-device SEJ hardware hash pair captured from a verified 刷机匣 write. The OTP/SEJ
     * hardware binds these values to a model/firmware, so a profile is only a compatibility
     * bridge for exactly matching locked bytes; it is never guessed for another device.
     */
    data class KnownSejProfile(
        val id: String,
        val label: String,
        val lockedHashHex: String,
        val unlockedHashHex: String,
    ) {
        val lockedHash: ByteArray get() = hashFromHex(lockedHashHex)
        val unlockedHash: ByteArray get() = hashFromHex(unlockedHashHex)
    }

    val knownSejProfiles: List<KnownSejProfile> = listOf(
        KnownSejProfile(
            id = "xuanshi_mt6771_original",
            label = "SEJ-HW · 刷机匣本机配置",
            lockedHashHex = "8EFF69EF9314B76E260D7AD8264ADE17C97A08D946F3F3A7247DF7A7C565AB01",
            unlockedHashHex = "8F222D47000C2D453739D5CC009B4A3A2896350BF8E05E2D4CBEED841CB126CC",
        ),
        KnownSejProfile(
            id = "mt6768_p30_zpd1203",
            label = "SEJ-HW · 刷机匣 P30/ZPD1203（MT6768）",
            lockedHashHex = "7CD161EB265D5447A142A7DF80A9DB870688ADA5379497A25B06D67397672AED",
            unlockedHashHex = "D1B981FEE46B93CE62CD84BCB0DE78DB2288C759F33D2D7B973F3F4DED8BB69F",
        ),
        KnownSejProfile(
            id = "mt6771_zpd1201",
            label = "SEJ-HW · 刷机匣 ZPD1201（MT6771）",
            lockedHashHex = "F97044B89EF2A4249D45C8E7D6F512A6D9448D5AFFF7D4B3C75A27B500761BAB",
            unlockedHashHex = "6AB2D08A871D82663EEF96C7B502D67304E346C11F525BA6453CE4CE97017111",
        ),
    )

    /**
     * Everything the codec may use to identify the seccfg digest algorithm.
     * [hacc] performs raw AES-128-CBC through the on-chip SEJ/HACC engine;
     * [preloaders] supplies preloader images from which the SEJ-SW AES-256 key
     * may be extracted.
     */
    class CryptoContext(
        val preloaders: List<ByteArray> = emptyList(),
        val hacc: ((data: ByteArray, encrypt: Boolean, legacy: Boolean, base: Int) -> ByteArray)? = null,
        val sejBases: List<Int> = listOf(0x1000A000, 0x1C009000),
    )

    data class Analysis(
        val found: Boolean,
        val v3: Boolean,
        val declaredSize: Int,
        val version: String,
        val lockState: Int?,
        val dmVerityState: Int?,
        val sbootRuntime: Int?,
        val hashVerified: Boolean,
        val alreadyUnlocked: Boolean,
        val canUnlock: Boolean,
        val match: CipherMatch?,
        val hashMode: String,
        val message: String,
        val diagnostics: String = "",
    )

    /** Parses just the fixed header; does not require the whole declared window. */
    fun parseHeader(data: ByteArray): Header? {
        if (data.size >= 44 && isV3Prefix(data)) {
            if (u32le(data, 16) != MAGIC || u32le(data, 20).toInt() != V3_VERSION) return null
            val size = u32le(data, 24).toInt()
            if (size != V3_SIZE) return null
            return Header(true, V3_VERSION, size)
        }
        if (data.size >= 28 && u32le(data, 0) == MAGIC) {
            val version = u32le(data, 4).toInt()
            if (version != V4_VERSION) return null
            val size = u32le(data, 8).toInt()
            if (size < MIN_V4_SIZE || size > MAX_SIZE) return null
            return Header(false, version, size)
        }
        return null
    }

    fun isV3Prefix(data: ByteArray): Boolean {
        if (data.size < 16) return false
        val prefix = V3_PREFIX.toByteArray(Charsets.US_ASCII)
        for (i in prefix.indices) if (data[i] != prefix[i]) return false
        for (i in prefix.size until 16) if (data[i] != 0.toByte()) return false
        return true
    }

    fun inspect(original: ByteArray, context: CryptoContext = CryptoContext()): Analysis {
        if (original.isEmpty()) {
            return Analysis(
                found = false, v3 = false, declaredSize = 0, version = "—", lockState = null,
                dmVerityState = null, sbootRuntime = null, hashVerified = false, alreadyUnlocked = false,
                canUnlock = false, match = null, hashMode = "—", message = "seccfg 分区为空或尚未读取",
            )
        }
        val header = parseHeader(original)
        if (header == null) {
            val v3Prefix = original.size >= 12 && String(original, 0, minOf(12, original.size), Charsets.ISO_8859_1).startsWith(V3_PREFIX)
            return Analysis(
                found = true, v3 = v3Prefix, declaredSize = 0,
                version = if (v3Prefix) "V3" else "未知", lockState = null,
                dmVerityState = null, sbootRuntime = null, hashVerified = false,
                alreadyUnlocked = false, canUnlock = false, match = null, hashMode = "—",
                message = if (v3Prefix) {
                    "检测到 seccfg V3 标记，但头部版本/长度或结束标记不符合 AND_SECCFG_v 结构，已拒绝写入。"
                } else {
                    "未检测到受支持的 seccfg V3/V4 结构，已拒绝写入。"
                },
                diagnostics = diagnosticHex(original),
            )
        }
        if (original.size < header.declaredSize) {
            return Analysis(
                found = true, v3 = header.v3, declaredSize = header.declaredSize,
                version = if (header.v3) "V3" else "V4 (${header.version})", lockState = null,
                dmVerityState = null, sbootRuntime = null, hashVerified = false,
                alreadyUnlocked = false, canUnlock = false, match = null, hashMode = "—",
                message = "seccfg 声明长度 ${header.declaredSize} 大于已读取数据 ${original.size}，已拒绝写入",
            )
        }
        if (header.v3) {
            if (u32le(original, header.declaredSize - 4) != END_FLAG) {
                return Analysis(
                    found = true, v3 = true, declaredSize = header.declaredSize,
                    version = "V3", lockState = null, dmVerityState = null, sbootRuntime = null,
                    hashVerified = false, alreadyUnlocked = false, canUnlock = false, match = null,
                    hashMode = "—", message = "V3 seccfg 结束标记不匹配，已拒绝写入",
                    diagnostics = diagnosticHex(original),
                )
            }
            return inspectV3(original, header, context)
        }
        // V4
        val lockState = u32le(original, 12).toInt()
        val dmVerity = u32le(original, 16).toInt()
        val sboot = u32le(original, 20).toInt()
        if (u32le(original, 24) != END_FLAG) {
            return Analysis(
                found = true, v3 = false, declaredSize = header.declaredSize,
                version = "V4 (${header.version})", lockState = lockState, dmVerityState = dmVerity,
                sbootRuntime = sboot, hashVerified = false, alreadyUnlocked = false, canUnlock = false,
                match = null, hashMode = "—", message = "V4 结束标记不匹配，已拒绝写入",
                diagnostics = diagnosticHex(original),
            )
        }
        if (lockState !in 1..6 || dmVerity !in 0..2) {
            return Analysis(
                found = true, v3 = false, declaredSize = header.declaredSize,
                version = "V4 (${header.version})", lockState = lockState, dmVerityState = dmVerity,
                sbootRuntime = sboot, hashVerified = false, alreadyUnlocked = false, canUnlock = false,
                match = null, hashMode = "未知",
                message = "V4 锁状态字段异常（lock_state=$lockState，dm_verity_state=$dmVerity），已拒绝写入",
                diagnostics = diagnosticHex(original),
            )
        }
        return inspectV4(original, header, context, lockState, dmVerity, sboot)
    }

    private fun inspectV4(
        original: ByteArray,
        header: Header,
        context: CryptoContext,
        lockState: Int,
        dmVerity: Int,
        sboot: Int,
    ): Analysis {
        val size = header.declaredSize
        val hashPos = size - 32
        val stored = original.copyOfRange(hashPos, size)
        val digest = MessageDigest.getInstance("SHA-256").digest(original.copyOfRange(0, 28))
        val already = lockState == UNLOCKED
        var lastError: String? = null

        // 1) Plain SHA-256.
        if (stored.contentEquals(digest)) {
            return v4Verified(
                header, lockState, dmVerity, sboot, already,
                CipherMatch(CipherKind.SHA256, "SW · SHA-256"),
                if (already) "seccfg V4 软哈希校验通过，当前已经是 UNLOCKED 状态。"
                else if (lockState == LOCKED) "V4 软哈希校验通过，当前为 LOCKED，可执行免清数据解锁。"
                else "V4 软哈希校验通过，当前 lock_state=$lockState（非标准 LOCKED），请谨慎确认。",
            )
        }

        // 2) SEJ software AES-256-CBC (default key and keys extracted from preloaders).
        for (key in SejSoftware.candidateKeys(context.preloaders)) {
            val dec = runCatching { SejSoftware.cbc(stored, key, false) }.getOrNull() ?: continue
            if (dec.size >= 32 && dec.copyOfRange(0, 32).contentEquals(digest)) {
                return v4Verified(
                    header, lockState, dmVerity, sboot, already,
                    CipherMatch(CipherKind.SEJ_SW_AES256, "SEJ-SW · AES-256", key = key),
                    "SEJ SW AES-256-CBC 解密校验通过：存储哈希等于 AES-256-CBC(SHA-256(头))。",
                )
            }
        }

        // 3) SEJ V2 (AES-128-CBC with zero key + g_HACC_CFG_1 XOR on the first block).
        runCatching { SejSoftware.v2Decrypt(stored) }.getOrNull()?.let { dec ->
            if (dec.size >= 32 && dec.copyOfRange(0, 32).contentEquals(digest)) {
                return v4Verified(
                    header, lockState, dmVerity, sboot, already,
                    CipherMatch(CipherKind.SEJ_V2_AES128_XOR, "SEJ-V2 · AES-128/XOR"),
                    "SEJ V2 (AES-128-CBC 零密钥 + g_HACC_CFG_1 XOR) 解密校验通过。",
                )
            }
        }

        // 4) Exact per-device profiles captured from real successful 刷机匣 V4 writes. They are
        //    checked before driving HACC: exact known bytes already have a verified unlock image,
        //    so they avoid depending on register-sequence details for those models. Each pair
        //    preserves the logged dm_verity_state=0 layout when unlocking.
        for (profile in knownSejProfiles) {
            if (matchesKnownProfile(original, buildKnownHeader(LOCKED), profile.lockedHash)) {
                return v4Verified(
                    header, lockState, dmVerity, sboot, false,
                    CipherMatch(CipherKind.KNOWN_SEJ_PROFILE, profile.label, profile = profile),
                    "已匹配 ${profile.label} 的真实锁定样本（刷机匣成功写入日志）。可用该设备的已记录解锁哈希切换到 UNLOCKED。",
                )
            }
            if (matchesKnownProfile(original, buildKnownHeader(UNLOCKED), profile.unlockedHash)) {
                return v4Verified(
                    header, lockState, dmVerity, sboot, true,
                    CipherMatch(CipherKind.KNOWN_SEJ_PROFILE, profile.label, profile = profile),
                    "已匹配 ${profile.label} 的真实解锁样本（刷机匣成功写入日志），当前为 UNLOCKED。",
                )
            }
        }

        // 5) SEJ/HACC hardware variants.  Try the legacy/non-legacy key-feedback
        //    sequences and the XOR variant; remember exactly which one matched so the
        //    same transform is used to sign the new header.
        val hacc = context.hacc
        if (hacc != null) {
            val variants = listOf(
                Triple(false, false, "SEJ-HW-V3 · HACC"),
                Triple(false, true, "SEJ-HW · XOR · HACC"),
                Triple(true, false, "SEJ-HW-V4 · HACC"),
                Triple(true, true, "SEJ-HW-V4 · XOR · HACC"),
            )
            for (base in context.sejBases.distinct()) {
                for ((legacy, xor, label) in variants) {
                    val raw = runCatching { hacc(stored, false, legacy, base) }.onFailure {
                        lastError = it.message ?: it.javaClass.simpleName
                    }.getOrNull() ?: continue
                    val dec = if (xor) SejSoftware.xorHaccCfg1(raw) else raw
                    if (dec.size >= 32 && dec.copyOfRange(0, 32).contentEquals(digest)) {
                        return v4Verified(
                            header, lockState, dmVerity, sboot, already,
                            CipherMatch(CipherKind.SEJ_HW_HACC, label, legacy = legacy, xor = xor, sejBase = base),
                            "HACC 解密校验通过：本机 seccfg 的 SEJ 硬件哈希与头部匹配（$label，base=0x${base.toString(16)}）。",
                        )
                    }
                }
            }
        }

        val baseMsg = buildString {
            append("哈希不是可直接重算的 SHA-256，SEJ-SW / V2 / HACC 均未匹配。")
            if (hacc == null) append(" DA Extensions 未启用，无法调用 HACC 硬件签名。")
            else if (!lastError.isNullOrBlank()) append(" 最近一次 HACC 错误：$lastError。")
            append(" 已拒绝改写该结构。")
        }
        return Analysis(
            found = true, v3 = false, declaredSize = size, version = "V4 (${header.version})",
            lockState = lockState, dmVerityState = dmVerity, sbootRuntime = sboot,
            hashVerified = false, alreadyUnlocked = false, canUnlock = false,
            match = null, hashMode = "SEJ / 未知", message = baseMsg,
            diagnostics = diagnosticHex(original),
        )
    }

    private fun inspectV3(original: ByteArray, header: Header, context: CryptoContext): Analysis {
        val size = header.declaredSize
        val encStart = 44
        val encLen = size - 48
        if (encLen <= 0 || encLen % 16 != 0) {
            return Analysis(
                found = true, v3 = true, declaredSize = size, version = "V3", lockState = null,
                dmVerityState = null, sbootRuntime = null, hashVerified = false, alreadyUnlocked = false,
                canUnlock = false, match = null, hashMode = "—",
                message = "V3 seccfg 加密段长度异常（$encLen），已拒绝写入",
            )
        }
        val stored = original.copyOfRange(encStart, encStart + encLen)
        var lastError: String? = null

        fun accept(match: CipherMatch, plain: ByteArray): Analysis? {
            if (!validV3Plain(plain)) return null
            val unlocked = u32le(plain, 0x828) == 0x44444444L
            val attr = u32le(plain, 0x828)
            return Analysis(
                found = true, v3 = true, declaredSize = size, version = "V3 (AND_SECCFG_v)",
                lockState = if (unlocked) UNLOCKED else LOCKED,
                dmVerityState = null, sbootRuntime = null, hashVerified = true,
                alreadyUnlocked = unlocked, canUnlock = !unlocked, match = match,
                hashMode = match.label,
                message = if (unlocked) {
                    "V3 seccfg 加密段校验通过（${match.label}），锁属性 0x${attr.toString(16)} 已为 UNLOCKED。"
                } else {
                    "V3 seccfg 加密段校验通过（${match.label}），锁属性 0x${attr.toString(16)} 为 LOCKED，可执行免清解锁。"
                },
            )
        }

        // SEJ software AES-256-CBC.
        for (key in SejSoftware.candidateKeys(context.preloaders)) {
            val dec = runCatching { SejSoftware.cbc(stored, key, false) }.getOrNull() ?: continue
            accept(CipherMatch(CipherKind.SEJ_SW_AES256, "SEJ-SW · AES-256", key = key), dec)?.let { return it }
        }
        // SEJ V2 (kept as an extra candidate even though GeekFlashCore's V3 list only uses SW/HW).
        runCatching { SejSoftware.v2Decrypt(stored) }.getOrNull()?.let { dec ->
            accept(CipherMatch(CipherKind.SEJ_V2_AES128_XOR, "SEJ-V2 · AES-128/XOR"), dec)?.let { return it }
        }
        // HACC hardware variants.
        val hacc = context.hacc
        if (hacc != null) {
            val variants = listOf(
                Triple(false, false, "SEJ-HW-V3 · HACC"),
                Triple(false, true, "SEJ-HW · XOR · HACC"),
                Triple(true, false, "SEJ-HW-V4 · HACC"),
                Triple(true, true, "SEJ-HW-V4 · XOR · HACC"),
            )
            for (base in context.sejBases.distinct()) {
                for ((legacy, xor, label) in variants) {
                    val raw = runCatching { hacc(stored, false, legacy, base) }.onFailure {
                        lastError = it.message ?: it.javaClass.simpleName
                    }.getOrNull() ?: continue
                    val dec = if (xor) SejSoftware.xorHaccCfg1(raw) else raw
                    accept(CipherMatch(CipherKind.SEJ_HW_HACC, label, legacy = legacy, xor = xor, sejBase = base), dec)?.let { return it }
                }
            }
        }
        val msg = buildString {
            append("V3 seccfg 已识别，但现有加密段未能通过 SEJ-SW / V2 / HACC 校验，已拒绝写入。")
            if (hacc == null) append(" DA Extensions 未启用，无法调用 HACC。")
            else if (!lastError.isNullOrBlank()) append(" 最近一次 HACC 错误：$lastError。")
        }
        return Analysis(
            found = true, v3 = true, declaredSize = size, version = "V3 (AND_SECCFG_v)",
            lockState = null, dmVerityState = null, sbootRuntime = null,
            hashVerified = false, alreadyUnlocked = false, canUnlock = false,
            match = null, hashMode = "SEJ / 未知", message = msg,
            diagnostics = diagnosticHex(original),
        )
    }

    private fun v4Verified(
        header: Header, lockState: Int, dmVerity: Int, sboot: Int, already: Boolean,
        match: CipherMatch, message: String,
    ) = Analysis(
        found = true, v3 = false, declaredSize = header.declaredSize,
        version = "V4 (${header.version})", lockState = lockState, dmVerityState = dmVerity,
        sbootRuntime = sboot, hashVerified = true, alreadyUnlocked = already, canUnlock = !already,
        match = match, hashMode = match.label, message = message,
    )

    private fun validV3Plain(plain: ByteArray): Boolean {
        if (plain.size < 0x82C) return false
        val marker = u32le(plain, 0x824)
        val attr = u32le(plain, 0x828)
        if (marker != 0x43434343L && marker != 0x49494949L) return false
        return attr == 0x33333333L || attr == 0x44444444L ||
            attr == 0x6000L || attr == 0x6001L || attr == 0x6002L || attr == 0x6003L
    }

    /**
     * Builds the toggled image. [unlock] = true writes UNLOCKED; false writes LOCKED.
     * Returns null unless [analysis] verified the original image and carries a usable match.
     */
    fun buildChange(
        original: ByteArray,
        analysis: Analysis,
        unlock: Boolean,
        context: CryptoContext = CryptoContext(),
    ): ByteArray? {
        if (!analysis.hashVerified || !analysis.found || analysis.match == null) return null
        if (analysis.alreadyUnlocked == unlock) return null
        val header = parseHeader(original) ?: return null
        if (original.size < header.declaredSize) return null
        val match = analysis.match
        val out = original.copyOf()

        if (match.kind == CipherKind.KNOWN_SEJ_PROFILE) {
            val profile = match.profile ?: return null
            if (!header.v3 && header.declaredSize == 60 && out.size >= 60) {
                buildKnownHeader(if (unlock) UNLOCKED else LOCKED).copyInto(out, 0)
                (if (unlock) profile.unlockedHash else profile.lockedHash).copyInto(out, 28)
                // 刷机匣's create() zero-fills the 512-byte seccfg window after the 60-byte structure.
                for (i in 60 until minOf(out.size, 512)) out[i] = 0
                return out
            }
            return null
        }

        if (!header.v3) {
            val size = header.declaredSize
            p32le(if (unlock) UNLOCKED else LOCKED).copyInto(out, 12)
            p32le(if (unlock) 1 else 0).copyInto(out, 16)
            // sboot_runtime is deliberately preserved; GeekFlashCore leaves it unchanged.
            val digest = MessageDigest.getInstance("SHA-256").digest(out.copyOfRange(0, 28))
            val encrypted = encryptBlock(digest, match, context) ?: return null
            if (encrypted.size < 32) return null
            System.arraycopy(encrypted, 0, out, size - 32, 32)
            return out
        }

        val size = header.declaredSize
        val encStart = 44
        val encLen = size - 48
        if (encLen <= 0 || encLen % 16 != 0) return null
        val stored = original.copyOfRange(encStart, encStart + encLen)
        val plain = decryptBlock(stored, match, context) ?: return null
        if (plain.size != encLen) return null
        p32le(if (unlock) 0x07F20000 else 0x01000000).copyInto(out, 32)
        p32le(if (unlock) 0x44444444 else 0x33333333).copyInto(plain, 0x828)
        val encrypted = encryptBlock(plain, match, context) ?: return null
        if (encrypted.size != encLen) return null
        System.arraycopy(encrypted, 0, out, encStart, encLen)
        return out
    }

    private fun decryptBlock(data: ByteArray, match: CipherMatch, context: CryptoContext): ByteArray? = when (match.kind) {
        CipherKind.SHA256 -> data.copyOf()
        CipherKind.SEJ_SW_AES256 -> runCatching { SejSoftware.cbc(data, match.key ?: return null, false) }.getOrNull()
        CipherKind.SEJ_V2_AES128_XOR -> runCatching { SejSoftware.v2Decrypt(data) }.getOrNull()
        CipherKind.SEJ_HW_HACC -> {
            val hacc = context.hacc ?: return null
            val raw = runCatching { hacc(data, false, match.legacy, match.sejBase) }.getOrNull() ?: return null
            if (match.xor) SejSoftware.xorHaccCfg1(raw) else raw
        }
        CipherKind.KNOWN_SEJ_PROFILE -> null
    }

    private fun encryptBlock(data: ByteArray, match: CipherMatch, context: CryptoContext): ByteArray? = when (match.kind) {
        CipherKind.SHA256 -> data.copyOf()
        CipherKind.SEJ_SW_AES256 -> runCatching { SejSoftware.cbc(data, match.key ?: return null, true) }.getOrNull()
        CipherKind.SEJ_V2_AES128_XOR -> runCatching { SejSoftware.v2Encrypt(data) }.getOrNull()
        CipherKind.SEJ_HW_HACC -> {
            val hacc = context.hacc ?: return null
            val input = if (match.xor) SejSoftware.xorHaccCfg1(data) else data
            runCatching { hacc(input, true, match.legacy, match.sejBase) }.getOrNull()
        }
        CipherKind.KNOWN_SEJ_PROFILE -> null
    }

    private fun diagnosticHex(data: ByteArray): String =
        data.copyOfRange(0, minOf(96, data.size)).toHex()

    private fun matchesKnownProfile(data: ByteArray, header: ByteArray, hash: ByteArray): Boolean {
        if (data.size < 60) return false
        for (i in 0 until 28) if (data[i] != header[i]) return false
        for (i in 0 until 32) if (data[28 + i] != hash[i]) return false
        return true
    }

    private fun buildKnownHeader(lockState: Int): ByteArray {
        val header = ByteArray(28)
        p32le(MAGIC).copyInto(header, 0)
        p32le(4).copyInto(header, 4)
        p32le(60).copyInto(header, 8)
        p32le(lockState).copyInto(header, 12)
        p32le(0).copyInto(header, 16)
        p32le(0).copyInto(header, 20)
        p32le(END_FLAG).copyInto(header, 24)
        return header
    }

    private fun hashFromHex(hex: String): ByteArray =
        ByteArray(32) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
