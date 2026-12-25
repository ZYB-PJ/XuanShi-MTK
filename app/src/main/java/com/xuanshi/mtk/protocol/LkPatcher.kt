package com.xuanshi.mtk.protocol

/**
 * Offline MediaTek LK (Little Kernel) warning patcher.
 *
 * The rule set and replacement semantics are ported from R0rt1z2/lkpatcher 4.3.0
 * (GPL-3.0-or-later).  LK is not Android boot.img: it is a raw binary containing ARM/Thumb
 * code.  The rules below are the signatures of small warning/authentication helpers; they
 * are not a generic "all MediaTek" bypass.  A rule is applied only when its exact byte
 * signature is present.  Like the upstream tool, only the first occurrence is replaced and
 * the replacement is written over the start of the signature (the upstream defaults replace
 * the first instruction with `mov r0, #0; bx lr`, leaving the remaining bytes untouched).
 */
object LkPatcher {
    data class Rule(
        val category: String,
        val needleHex: String,
        val replacementHex: String,
        val summary: String,
    ) {
        val needle: ByteArray get() = hex(needleHex)
        val replacement: ByteArray get() = hex(replacementHex)

        private fun hex(value: String): ByteArray {
            require(value.length % 2 == 0) { "invalid hex in LK rule" }
            return ByteArray(value.length / 2) { i ->
                value.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
        }
    }

    data class RuleResult(
        val rule: Rule,
        val found: Boolean,
        val offset: Int = -1,
    )

    data class Result(
        val original: ByteArray,
        val patched: ByteArray,
        val results: List<RuleResult>,
    ) {
        val appliedCount: Int get() = results.count { it.found }
        val skippedCount: Int get() = results.size - appliedCount
        val changed: Boolean get() = appliedCount > 0
        val appliedCategories: List<String>
            get() = results.filter { it.found }.map { it.rule.category }.distinct()
        val appliedNames: List<String>
            get() = results.filter { it.found }.map { "${it.rule.category}: ${it.rule.summary}" }
    }

    /**
     * Upstream lkpatcher DEFAULT_PATCHES (v4.3.0).  The JSON file shipped with upstream is not
     * used at runtime because it can be stale; these are the authoritative defaults.
     */
    val defaultRules: List<Rule> = listOf(
        Rule(
            category = "fastboot",
            needleHex = "2de9f04fadf5ac5d",
            replacementHex = "00207047",
            summary = "force OPlus unlock-bit helper to return 0",
        ),
        Rule(
            category = "fastboot",
            needleHex = "f0b5adf5925d",
            replacementHex = "00207047",
            summary = "force OPlus unlock-bit helper (alternate prologue) to return 0",
        ),
        Rule(
            category = "dm_verity",
            needleHex = "30b583b002ab0022",
            replacementHex = "00207047",
            summary = "skip dm-verity warning helper",
        ),
        Rule(
            category = "orange_state",
            needleHex = "08b50a4b7b441b681b68022b",
            replacementHex = "00207047",
            summary = "skip orange-state warning helper",
        ),
        Rule(
            category = "orange_state",
            needleHex = "08b50e4b7b441b681b68022b",
            replacementHex = "00207047",
            summary = "skip orange-state warning helper (alternate literal pool)",
        ),
        Rule(
            category = "red_state",
            needleHex = "f0b5002489b0",
            replacementHex = "00207047",
            summary = "skip red-state verification warning helper",
        ),
    )

    fun patch(input: ByteArray, rules: List<Rule> = defaultRules): Result {
        require(input.isNotEmpty()) { "LK 镜像为空" }
        require(input.size <= 32 * 1024 * 1024) { "LK 镜像异常大，拒绝当作 LK 修补" }
        val out = input.copyOf()
        val results = ArrayList<RuleResult>(rules.size)
        for (rule in rules) {
            val needle = rule.needle
            val replacement = rule.replacement
            require(needle.isNotEmpty() && replacement.isNotEmpty()) { "LK 规则不能为空" }
            require(replacement.size <= needle.size) { "LK 规则替换不得长于特征" }
            val offset = input.indexOfExact(needle)
            if (offset < 0) {
                results += RuleResult(rule, found = false)
            } else {
                replacement.copyInto(out, offset)
                results += RuleResult(rule, found = true, offset = offset)
            }
        }
        return Result(input, out, results)
    }

    private fun ByteArray.indexOfExact(needle: ByteArray): Int {
        if (needle.isEmpty()) return 0
        val last = size - needle.size
        var i = 0
        while (i <= last) {
            if (this[i] == needle[0]) {
                var j = 1
                while (j < needle.size && this[i + j] == needle[j]) j++
                if (j == needle.size) return i
            }
            i++
        }
        return -1
    }
}
