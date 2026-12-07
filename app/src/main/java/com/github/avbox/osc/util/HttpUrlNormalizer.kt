package com.github.avbox.osc.util

import java.text.Normalizer
import java.util.Locale

/** Converts internationalized HTTP hosts to ASCII before validation and network access. */
object HttpUrlNormalizer {
    private val httpUrl = Regex("^(https?://)([^/?#]+)(.*)$", RegexOption.IGNORE_CASE)

    @JvmStatic
    fun normalize(value: String): String {
        val cleaned = value.filterNot { it.isISOControl() }.trim()
        val match = httpUrl.find(cleaned) ?: return cleaned
        val scheme = match.groupValues[1]
        val authority = match.groupValues[2]
        val suffix = match.groupValues[3]
        val at = authority.lastIndexOf('@')
        val userInfo = if (at >= 0) authority.substring(0, at + 1) else ""
        val hostPort = authority.substring(at + 1)
        if (hostPort.startsWith("[")) return cleaned // IPv6 literal

        val colon = hostPort.lastIndexOf(':')
        val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
        val port = if (colon >= 0) hostPort.substring(colon) else ""
        if (host.isEmpty() || host.all { it.code < 128 }) return cleaned

        val asciiHost = host.replace('。', '.').replace('．', '.').replace('｡', '.')
            .split('.')
            .joinToString(".") { label ->
                if (label.all { it.code < 128 }) label.lowercase(Locale.ROOT)
                else "xn--" + punycode(Normalizer.normalize(label, Normalizer.Form.NFC).lowercase(Locale.ROOT))
            }
        return scheme + userInfo + asciiHost + port + suffix
    }

    /** RFC 3492 Punycode encoder, kept local so Android/OkHttp version differences cannot alter the host. */
    private fun punycode(label: String): String {
        val input = mutableListOf<Int>()
        var offset = 0
        while (offset < label.length) {
            val cp = label.codePointAt(offset)
            input.add(cp)
            offset += Character.charCount(cp)
        }
        val output = StringBuilder()
        var basic = 0
        input.forEach { cp ->
            if (cp < 128) {
                output.append(cp.toChar())
                basic++
            }
        }
        var handled = basic
        if (basic > 0 && handled < input.size) output.append('-')
        var n = 128
        var delta = 0L
        var bias = 72
        while (handled < input.size) {
            val next = input.filter { it >= n }.minOrNull() ?: break
            delta += (next.toLong() - n) * (handled + 1)
            n = next
            input.forEach { cp ->
                if (cp < n) delta++
                if (cp == n) {
                    var q = delta
                    var k = 36
                    while (true) {
                        val threshold = when {
                            k <= bias -> 1
                            k >= bias + 26 -> 26
                            else -> k - bias
                        }
                        if (q < threshold) break
                        val baseMinusThreshold = 36 - threshold
                        output.append(digit(threshold + ((q - threshold) % baseMinusThreshold).toInt()))
                        q = (q - threshold) / baseMinusThreshold
                        k += 36
                    }
                    output.append(digit(q.toInt()))
                    bias = adapt(delta, handled + 1, handled == basic)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return output.toString()
    }

    private fun adapt(initialDelta: Long, points: Int, first: Boolean): Int {
        var delta = if (first) initialDelta / 700 else initialDelta / 2
        delta += delta / points
        var k = 0
        while (delta > 455) {
            delta /= 35
            k += 36
        }
        return k + ((36 * delta) / (delta + 38)).toInt()
    }

    private fun digit(value: Int): Char =
        if (value < 26) ('a' + value) else ('0' + value - 26)
}
