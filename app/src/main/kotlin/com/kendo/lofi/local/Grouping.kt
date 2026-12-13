package com.kendo.lofi.local

/** Para juntar nombres que solo cambian en mayúsculas, acentos o espacios («Yuragi» = «yuragi»). */
internal fun sameNameKey(text: String): String {
    // Sin acentos ni símbolos raros (lo más común) no hace falta descomponer el texto: es mucho más rápido
    val plain = if (text.all { it.code < 0x80 }) text else java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD).replace(MARKS, "")
    return plain.lowercase().replace(SPACES, " ").trim()
}

// Compiladas una vez (antes en cada llamada: se usa por cada canción al agrupar)
private val MARKS = Regex("\\p{Mn}+")
private val SPACES = Regex("\\s+")

/**
 * El artista principal: «J. Cole, Kendrick Lamar» y «J. Cole feat. Y» van con J. Cole (la coma de
 * «Tyler, The Creator» no separa: va seguida de «The»). «&» y « x » solo separan si la primera parte
 * también es un artista suelto en [known] (claves de [sameNameKey]): así «J. Cole & X» va con J. Cole
 * pero «Mumford & Sons» se queda entero.
 */
internal fun primaryArtist(
    artist: String,
    known: Set<String> = emptySet(),
): String {
    val strong = artist.split(STRONG).first().trim().ifBlank { return "Desconocido" }
    val weak = strong.split(WEAK).first().trim()
    return if (weak != strong && weak.isNotBlank() && sameNameKey(weak) in known) weak else strong
}

private val STRONG = Regex("""\s*(?:,(?!\s*the\b)|;|\s(?:feat\.?|ft\.?|featuring|with)\s)\s*""", RegexOption.IGNORE_CASE)
private val WEAK = Regex("""\s*(?:&|\sx\s)\s*""", RegexOption.IGNORE_CASE)
