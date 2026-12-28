package app.aaps.plugins.source.libre2.decoding

internal actual fun goldenText(file: String): String =
    checkNotNull(GoldenLine::class.java.classLoader?.getResourceAsStream(file)) { "$file is missing" }.bufferedReader().use { it.readText() }
