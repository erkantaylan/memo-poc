package com.erkantaylan.kitaplik.catalog

import java.text.Normalizer
import java.util.Locale

private val MARKS = Regex("\\p{Mn}+")

/**
 * Text as it is compared when searching: no case and no accents, so a phone
 * keyboard without the right letters still finds "Yaşar Kemal" and "Ibsen".
 */
fun String.folded(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(MARKS, "")
        .lowercase(Locale.ROOT)
        .replace('ı', 'i')
