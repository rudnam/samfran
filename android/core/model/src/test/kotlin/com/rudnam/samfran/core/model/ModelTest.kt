package com.rudnam.samfran.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.OffsetDateTime

class ShiftCodesTest {
    private val lengths = mapOf("F" to 9.0, "D" to 8.5)

    @Test
    fun `full-width codes read as ASCII, as the server reads them`() {
        assertEquals("13F", ShiftCodes.normalize(" １３ｆ "))
        assertEquals("有休", ShiftCodes.normalize("有　休"))
    }

    @Test
    fun `a working code gives its kind of shift and hours`() {
        assertEquals(ShiftCodes.Meaning(ShiftKind.Work, "Early", 7.0 to 16.0), ShiftCodes.explain("7F", lengths))
        assertEquals(ShiftCodes.Meaning(ShiftKind.Work, "Middle", 9.0 to 17.5), ShiftCodes.explain("9d", lengths))
        assertEquals("Late", ShiftCodes.explain("13F", lengths).label)
        assertEquals(22.0 to 31.0, ShiftCodes.explain("22F", lengths).hours)
        assertEquals("unknown length for Z", ShiftCodes.explain("13Z", lengths).problem)
        assertEquals("no such start hour", ShiftCodes.explain("25F", lengths).problem)
        // The December 2026 style: letters before the hour, two after it.
        assertEquals(ShiftCodes.Meaning(ShiftKind.Work, "Late", 13.0 to 22.0), ShiftCodes.explain("HPA 13LE", lengths + ("LE" to 9.0)))
        assertEquals("unknown length for OE", ShiftCodes.explain("7OE", lengths).problem)
    }

    @Test
    fun `a code is shown without the letters before the hour`() {
        assertEquals("22LE", ShiftCodes.shown("HPA22LE"))
        assertEquals("13LE", ShiftCodes.shown("HPA 13LE"))
        assertEquals("7F", ShiftCodes.shown("7F"))
        assertEquals("有休", ShiftCodes.shown("有休"))
    }

    @Test
    fun `days off, leave and training`() {
        assertEquals(ShiftKind.Off, ShiftCodes.explain("普", lengths).kind)
        assertEquals(ShiftKind.Leave, ShiftCodes.explain("有給", lengths).kind)
        assertEquals(ShiftTone.Leave, ShiftDay(LocalDate.of(2026, 11, 13), "有休", ShiftKind.Leave, "Paid leave").tone)
        assertEquals(ShiftKind.Training, ShiftCodes.explain("研修", lengths).kind)
        assertEquals(ShiftCodes.Meaning(ShiftKind.Other, "X"), ShiftCodes.explain("x", lengths))
    }

    @Test
    fun `clock writes the next morning as it is`() {
        assertEquals("13:00", ShiftCodes.clock(13.0))
        assertEquals("17:30", ShiftCodes.clock(17.5))
        assertEquals("7:00", ShiftCodes.clock(31.0))
    }

    @Test
    fun `a day's times are as written, in the shift's own time zone`() {
        val day = ShiftDay(
            LocalDate.of(2026, 11, 4), "22F", ShiftKind.Work, "Night",
            OffsetDateTime.parse("2026-11-04T22:00:00+09:00"), OffsetDateTime.parse("2026-11-05T07:00:00+09:00"),
        )
        assertEquals("22:00–7:00", day.times)
        assertEquals(ShiftTone.Night, day.tone)
        assertEquals("夜", day.mark)
        assertEquals("X9", ShiftDay(day.date, "X9", ShiftKind.Other, "X9").mark)
    }
}

class SharedTest {
    @Test
    fun `a place shared from Maps`() {
        assertEquals(Shared("Hanabi Grill", "https://maps.app.goo.gl/AbC123"), Shared.parse("Hanabi Grill\nhttps://maps.app.goo.gl/AbC123"))
        assertEquals(Shared("Ramen Ichi", "https://maps.app.goo.gl/x"), Shared.parse("Ramen Ichi · 4.5★ · Ramen\nhttps://maps.app.goo.gl/x"))
        assertEquals(Shared("Sushi Go", "https://maps.app.goo.gl/y"), Shared.parse("Check out this place:\nSushi Go\nhttps://maps.app.goo.gl/y"))
        assertEquals(Shared("", "https://maps.app.goo.gl/z"), Shared.parse("https://maps.app.goo.gl/z"))
    }

    @Test
    fun `the subject goes first when the text has only the link`() {
        assertEquals("Cafe\nhttps://maps.app.goo.gl/q", Shared.fromIntent("https://maps.app.goo.gl/q", "Cafe"))
        assertEquals("Cafe https://maps.app.goo.gl/q", Shared.fromIntent("Cafe https://maps.app.goo.gl/q", "Cafe"))
        assertNull(Shared.fromIntent("", "Cafe"))
    }

    @Test
    fun `maps links`() {
        assertTrue(Shared.isMapsLink("https://maps.app.goo.gl/AbC"))
        assertTrue(Shared.isMapsLink("https://www.google.co.jp/maps/place/x"))
        assertTrue(Shared.isMapsLink("https://goo.gl/maps/abc"))
        assertFalse(Shared.isMapsLink("https://example.com/maps"))
        assertFalse(Shared.isMapsLink("not a link"))
    }
}

class FoodTest {
    private fun place(id: Long, last: String? = null, visits: Int = if (last == null) 0 else 1, notes: List<VisitNote> = emptyList()) =
        Restaurant(id, "Place $id", area = "Station East", lastVisit = last?.let(LocalDate::parse), visitCount = visits, visitNotes = notes)

    @Test
    fun `been there is latest visit first, want to go newest first`() {
        val lists = FoodLists.of(listOf(place(1, "2026-10-01"), place(2), place(3, "2026-11-02"), place(4), place(5, "2026-11-02")))
        assertEquals(listOf(5L, 3L, 1L), lists.been.map { it.id })
        assertEquals(listOf(4L, 2L), lists.want.map { it.id })
    }

    @Test
    fun `search looks in the place, not in old visits' notes`() {
        val p = place(1, "2026-10-01", notes = listOf(VisitNote(LocalDate.parse("2026-10-01"), "Spicy miso ramen")))
        assertTrue(p.matches("station"))
        assertTrue(p.matches("PLACE"))
        assertFalse(p.matches("miso"))
        assertFalse(p.matches("pizza"))
    }

    @Test
    fun `map link searches for the name and area when there's no saved link`() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=Place%201%20Station%20East", place(1).mapLink)
        assertEquals("https://maps.app.goo.gl/x", place(1).copy(mapUrl = "https://maps.app.goo.gl/x").mapLink)
    }
}

class BusTest {
    @Test
    fun distances() {
        assertEquals("600 m", Distances.format(604f))
        assertEquals("1.5 km", Distances.format(1500f))
        assertEquals("葵西", stopNameFromMaps("葵西（バス）"))
        assertEquals("Aoi Nishi", stopNameFromMaps("Aoi Nishi (Bus)"))
        assertEquals(Early.RightBefore, Distances.early(400))
        assertEquals(Early.OneStop, Distances.early(800))
        assertEquals(Early.TwoStops, Distances.early(1500))
        assertEquals(Early.Plenty, Distances.early(2000))
        // A train: in minutes, and further.
        assertEquals(Early.OneMinute, Distances.early(1000, StopKind.Train))
        assertEquals(Early.OneToTwoMinutes, Distances.early(2000, StopKind.Train))
        assertEquals(Early.TwoToThreeMinutes, Distances.early(3000, StopKind.Train))
        assertEquals(Early.Plenty, Distances.early(5000, StopKind.Train))
        assertEquals(2000, Distances.default(StopKind.Train))
        assertTrue(Distances.default(StopKind.Train) in Distances.choices(StopKind.Train))
        assertTrue(Distances.default(StopKind.Bus) in Distances.choices(StopKind.Bus))
        assertEquals(StopKind.Bus, StopKind.from("ferry"))
        assertEquals(0.5f, Distances.progress(from = 2800f, now = 1800f, alert = 800))
        assertEquals(0f, Distances.progress(from = 2800f, now = -1f, alert = 800))
    }

    @Test
    fun `each person keeps their colour`() {
        val space = Space(listOf(Member("Fran", "f@x", true), Member("Sam", "s@x", false)), emptyList(), null)
        assertEquals(Tone.A, space.toneOf("Fran"))
        assertEquals(Tone.B, space.toneOf("Sam"))
        assertEquals("Sam", space.partner?.name)
        assertFalse(space.hasRoom)
    }
}

class KanaTest {
    @Test
    fun `kana, katakana and the ways of writing romaji all match`() {
        val cases = listOf(
            "matsuya" to "まつや", "matuya" to "まつや", "マツヤ" to "まつや", "まつ" to "まつや",
            "ramen" to "ラーメンたろう", "raamen" to "ラーメン", "らーめん" to "ラーメン",
            "tokyo" to "とうきょう", "toukyou" to "とうきょう", "tōkyō" to "とうきょう",
            "sushi" to "すし", "sush" to "すし", "shimbashi" to "しんばし", "matcha" to "まっちゃ",
            "ippudo" to "いっぷうどう", "cafe" to "カフェ", "jinja" to "じんじゃ", "tsukiji" to "つきじ",
            "gyoza" to "ぎょうざ", "coco ichi" to "ここいちばんや",
            "まつや" to "Matsuya", "はままつ" to "Hamamatsu", "ヨシノヤ" to "Yoshinoya", "とうきょう" to "Tokyo",
            // Kanji, by their readings.
            "matsuya" to "松屋", "まつや" to "松屋", "マツヤ" to "松屋", "hamamatsu" to "浜松市 中央区", "chuo" to "浜松市 中央区",
            "yoshinoya" to "吉野家", "ichiran" to "一蘭", "cocoichibanya" to "CoCo壱番屋", "tokyo" to "東京", "shinjuku" to "新宿",
            "nakajima" to "中島公園", "ippudo" to "一風堂", "ishimatsu" to "石松餃子", "gyoza" to "石松餃子", "ohsho" to "餃子の王将",
            "sasaki" to "佐々木", "sensoji" to "浅草寺", "fushimi inari" to "伏見稲荷大社", "soba" to "蕎麦処",
        )
        for ((q, text) in cases) assertTrue("$q in $text", Kana.matches(q, listOf(text)))
        assertFalse(Kana.matches("kyoto", listOf("おおさか")))
        assertFalse(Kana.matches("yoshinoya", listOf("松屋")))
        assertFalse(Kana.matches("ka", listOf("松屋"))) // too short to read kanji by
        assertTrue(Kana.matches("松", listOf("松屋")))
    }

    @Test
    fun `a place is found by its name's and area's readings`() {
        val p = Restaurant(1, "松屋", area = "浜松市")
        assertTrue(p.matches("Matsuya"))
        assertTrue(p.matches("はままつ"))
        assertTrue(p.matches("松屋"))
        assertFalse(p.matches("yoshinoya"))
    }

    @Test
    fun `a place is found by its English name and area too`() {
        val p = Restaurant(1, "スターバックス コーヒー", area = "浜松市", nameEn = "Starbucks Coffee", areaEn = "Hamamatsu")
        assertTrue(p.matches("starbucks"))
        assertTrue(p.matches("スターバックス"))
        assertTrue(p.matches("Hamamatsu"))
        assertFalse(p.matches("tullys"))
    }
}
