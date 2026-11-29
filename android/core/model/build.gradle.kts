// What the app is about (places, visits, shifts, the bus stop, the two of you), in plain Kotlin, with no Android in it.
plugins {
    alias(libs.plugins.samfran.jvm.library)
}

// The kanji's readings the Places search reads names by (Kana.kt), shared with the web page.
sourceSets["main"].resources.srcDir("../../../web/src/features/restaurants/kanji")
