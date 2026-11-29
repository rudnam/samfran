package com.rudnam.samfran.core.model

import java.text.Normalizer

/**
 * The Places list's search. What's typed, in kanji, kana or romaji, is looked
 * for in each place's texts: its name and area, each also in English (from
 * Google, internal/restaurant/english.go), its kind and notes. "まつや",
 * "マツヤ", "matsuya" and "matuya" all find 松屋, "hamamatsu" finds 浜松市,
 * "ramen" ラーメン, and "starbucks" スターバックス (by "Starbucks").
 *
 * Text is turned into a loose romaji key: kana become romaji, the ways of
 * spelling romaji (shi/si, tsu/tu, chi/ti, fu/hu, ō/ou/oo) become one, and
 * long vowels, doubled letters, spaces and punctuation are dropped. Kanji are
 * read by each one's readings (kanji-readings.txt, from KANJIDIC2, kept in
 * web/src/features/restaurants/kanji/ and packed into this module), so 松屋 is
 * まつ or しょう, then や or おく; any way of reading it matches. The web page
 * does the same (web/src/features/restaurants/kana.ts); keep them alike.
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
        Regex("oh(?![aeiouy])") to "o", // ohsho: おうしょう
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

    private class Readings(val kanji: Map<String, List<String>>, val words: List<Pair<String, List<String>>>)

    /** Each kanji's readings, as keys, and the words read as a whole (餃子 ぎょうざ); read on first use. */
    private val readings: Readings? by lazy {
        Kana::class.java.getResourceAsStream("/kanji-readings.txt")?.bufferedReader(Charsets.UTF_8)?.use { parse(it.readText()) }
    }

    private fun parse(text: String): Readings {
        val kanji = HashMap<String, List<String>>()
        val words = mutableListOf<Pair<String, List<String>>>()
        for (line in text.lineSequence()) {
            if (line.isEmpty() || line.startsWith("#")) continue
            val all = line.split(' ')
            val k = all[0]
            val rs = all.drop(1)
            if (k.codePointCount(0, k.length) > 1) {
                words += k to rs
            } else {
                kanji[k] = rs.map(::key).filter { it.isNotEmpty() }.distinct()
            }
        }
        return Readings(kanji, words)
    }

    /** The text, and the text with each word in it read as a whole: 石松餃子, 石松ぎょうざ. */
    private fun asWritten(text: String, r: Readings): List<String> {
        val out = mutableListOf(text)
        for ((w, rs) in r.words) {
            if (!text.contains(w)) continue
            for (t in out.toList()) for (reading in rs) out += t.replace(w, reading)
        }
        return out
    }

    private fun isHan(cp: Int) = Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN

    private val cache = object : LinkedHashMap<String, List<List<String>>>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<List<String>>>) = size > 5000
    }

    /** The text as a row of parts, each a list of ways to read it: a kanji's readings, or the text between kanji. */
    private fun parts(text: String, r: Readings): List<List<String>> = synchronized(cache) { cache.getOrPut(text) { split(text, r) } }

    private fun split(text: String, r: Readings): List<List<String>> {
        val out = mutableListOf<List<String>>()
        val plain = StringBuilder()
        fun flush() {
            val k = key(plain.toString())
            if (k.isNotEmpty()) out += listOf(k)
            plain.clear()
        }
        var last: List<String>? = null
        val s = Normalizer.normalize(text, Normalizer.Form.NFKC)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val ch = String(Character.toChars(cp))
            val found = if (ch == "々") last else if (isHan(cp)) r.kanji[ch] else null
            if (!found.isNullOrEmpty()) {
                flush()
                out += found
                last = found
            } else {
                plain.append(ch)
                last = null
            }
            i += Character.charCount(cp)
        }
        flush()
        return out
    }

    /** Whether q is in some way of reading the parts, one after another. */
    private fun readAs(q: String, ps: List<List<String>>): Boolean {
        var at = setOf<Int>() // how much of q the parts so far end with
        for (ways in ps) {
            val next = HashSet<Int>()
            for (w in ways) {
                for (p in at) {
                    // A letter both sides of the join is one letter in q (doubles are dropped).
                    val tries = if (p > 0 && w.isNotEmpty() && q[p - 1] == w[0]) listOf(w, w.substring(1)) else listOf(w)
                    for (b in tries) {
                        val rest = q.substring(p)
                        if (b.startsWith(rest)) return true
                        if (rest.startsWith(b)) next += p + b.length
                    }
                }
                for (j in w.indices) {
                    val b = w.substring(j)
                    if (b.startsWith(q)) return true
                    if (q.startsWith(b)) next += b.length
                }
            }
            at = next
        }
        return false
    }

    private val halfTyped = Regex("([stz])y$")

    /** Whether what was typed is in any of the texts, as written or as read. A half-typed "sush" still finds すし. */
    fun matches(query: String, texts: List<String>): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        if (texts.any { it.contains(q, ignoreCase = true) }) return true
        val k = key(q).replace(halfTyped, "$1")
        if (k.isEmpty()) return false
        if (texts.any { it.isNotEmpty() && key(it).contains(k) }) return true
        // From three letters: "ka" could be read in nearly any kanji.
        val r = readings ?: return false
        return k.length >= 3 &&
            texts.any { t -> t.codePoints().anyMatch(::isHan) && asWritten(t, r).any { readAs(k, parts(it, r)) } }
    }
}
