package com.kendo.lofi.data

/** Limpieza de títulos de YouTube para que se vean como en YouTube Music (igual que titles.py). */
object Titles {
    // Paréntesis/corchetes con ruido: "(Official Video)", "[Audio]", "(Sub Esp)", "(Letra)", "(4K)"…
    private val noise =
        Regex(
            "\\s*[(\\[【][^)\\]】]*(official|oficial|video|vídeo|audio|lyric|letra|sub\\s|sub\\.|subt|sub esp|" +
                "visuali[sz]er|remaster|\\bhd\\b|\\bhq\\b|4k|en español|español|explicit|explícito|clip|" +
                "music video|full band|color coded)[^)\\]】]*[)\\]】]",
            RegexOption.IGNORE_CASE,
        )

    // Restos tipo " || Sub Español", " | Official Video", " // Letra"
    private val trailing =
        Regex(
            "\\s*(\\|\\||//|\\||;;|\\s-)\\s*(sub\\b|subtitulad|letra|lyrics?|official|oficial|audio\\b|video\\b).*$" +
                "|\\s+official\\s+(soundtrack|audio|video)$",
            RegexOption.IGNORE_CASE,
        )
    private val topic = Regex("\\s*-\\s*Topic$|VEVO$", RegexOption.IGNORE_CASE)

    fun clean(text: String?): String =
        noise
            .replace(text.orEmpty(), "")
            .let { trailing.replace(it, "") }
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', '-', '–', '|', '\'', '"')
            .ifEmpty { text.orEmpty().trim() }

    fun cleanArtist(artist: String?): String = topic.replace(artist.orEmpty(), "").trim()
}
