package com.rudnam.samfran.core.model

import java.text.Normalizer

/**
 * Searching the list by kana or romaji, as the form's place search does:
 * "まつや", "マツヤ", "matsuya" and "matuya" all find 松屋 (by its English
 * name, "Matsuya", from Google: internal/restaurant/english.go), and "ramen"
 * finds ラーメン. Text is turned
 * into a loose romaji key: kana become romaji, the ways of spelling romaji
 * (shi/si, tsu/tu, chi/ti, fu/hu, ō/ou/oo) become one, and long vowels,
 * doubled letters, spaces and punctuation are dropped. Kanji stay as they
 * are. The web page does the same (web/src/features/restaurants/kana.ts);
 * keep them alike.
 */
object Kana {
    private val rows: Map<Char, String> = buildMap {
        fun row(kana: String, vararg romaji: String) = kana.forEachIndexed { i, c -> put(c, romaji[i]) }
        row("あいうえお", "a", "i", "u", "e", "o")
        row("かきくけこ", "ka", "ki", "ku", "ke", "ko")
        row("がぎぐげご", "ga", "gi", "gu", "ge", "go")
        row("さしすせそ", "sa", "si", "su", "se", "so")
        row("ざじずぜぞ", "za", "zi", "zu", "ze", "zo")
        row("たちつてと", "ta", "ti", "tu", "te", "to")
        row("だぢづでど", "da", "zi", "zu", "de", "do")
        row("なにぬねの", "na", "ni", "nu", "ne", "no")
        row("はひふへほ", "ha", "hi", "hu", "he", "ho")
        row("ばびぶべぼ", "ba", "bi", "bu", "be", "bo")
        row("ぱぴぷぺぽ", "pa", "pi", "pu", "pe", "po")
        row("まみむめも", "ma", "mi", "mu", "me", "mo")
        row("やゆよ", "ya", "yu", "yo")
        row("らりるれろ", "ra", "ri", "ru", "re", "ro")
        row("わゐゑをんゔゎゕゖ", "wa", "i", "e", "o", "n", "bu", "wa", "ka", "ke")
    }

    /** Small kana that change the one before: きゃ kya, ふぁ fa, てぃ ti. */
    private val smallVowels = mapOf('ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o")
    private val smallY = mapOf('ゃ' to "a", 'ゅ' to "u", 'ょ' to "o")
    private val sti = Regex("^[stz]i$")

    private fun romanize(s: String): String {
        val out = mutableListOf<String>()
        for (ch in s) {
            val prev = out.lastOrNull() ?: ""
            val y = ch in smallY
            val v = smallY[ch] ?: smallVowels[ch]
            if (v != null) {
                when {
                    prev.length > 1 && prev.endsWith("i") && (y || sti.matches(prev)) -> out[out.size - 1] = prev.dropLast(1) + "y" + v
                    !y && prev == "u" -> out[out.size - 1] = "w$v"
                    !y && prev.length > 1 -> out[out.size - 1] = prev.dropLast(1) + v
                    else -> out += if (y) "y$v" else v
                }
                continue
            }
            // っ and ー only lengthen; doubled letters are dropped below anyway.
            if (ch == 'っ' || ch == 'ー') continue
            out += rows[ch] ?: ch.toString()
        }
        return out.joinToString("")
    }

    private val marks = Regex("[\\u0300-\\u036f]")
    private val gaps = Regex("[\\s\\p{P}\\p{S}]")
    private val doubled = Regex("([a-z])\\1+")
    private val spelled = listOf(
        Regex("tch") to "tty",
        Regex("sh") to "sy",
        Regex("ch") to "ty",
        Regex("ts") to "t",
        Regex("dz") to "z",
        Regex("j") to "zy",
        Regex("([stz])y(i)") to "$1$2",
        Regex("m(?=[bpm])") to "n",
        Regex("f") to "h",
        Regex("v") to "b",
        Regex("l") to "r",
        Regex("c") to "k",
        Regex("wo") to "o",
        doubled to "$1",
        Regex("ou") to "o",
        Regex("ei") to "e",
        doubled to "$1",
    )

    /** The loose key: equal for the ways of writing the same sounds. */
    fun key(text: String): String {
        var s = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replace(marks, "") // ō → o
        s = Normalizer.normalize(s, Normalizer.Form.NFC)
        // katakana → hiragana
        s = buildString { for (c in s) append(if (c in 'ァ'..'ヶ') c - 0x60 else c) }
        s = romanize(s).replace(gaps, "")
        for ((re, to) in spelled) s = s.replace(re, to)
        return s
    }

    private val halfTyped = Regex("([stz])y$")

    /** Whether what was typed is in any of the texts, as written or as read. A half-typed "sush" still finds すし. */
    fun matches(query: String, texts: List<String>): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (texts.any { it.contains(q, ignoreCase = true) }) return true
        val k = key(q).replace(halfTyped, "$1")
        return k.isNotEmpty() && texts.any { it.isNotEmpty() && key(it).contains(k) }
    }
}
