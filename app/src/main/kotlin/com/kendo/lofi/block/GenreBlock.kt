/*
 * Lofi (fork de ArchiveTune)
 * GPL-3.0 License
 */

package com.kendo.lofi.block

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.ArtistItem
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.models.PodcastItem
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.innertube.pages.HomePage
import java.text.Normalizer

/**
 * Lofi: géneros que nunca deben aparecer (corridos, reggaetón, banda y parecidos).
 * Se aplica siempre, en cualquier lista, búsqueda, inicio o cola de radio,
 * sin depender del ajuste de contenido explícito.
 */
object GenreBlock {
    // Palabras completas en título, artista, álbum o nombre de sección/playlist
    private val keywords =
        listOf(
            "corrido", "corridos", "corridos tumbados", "tumbado", "tumbados", "belico", "belicos",
            "corridos belicos", "reggaeton", "regueton", "reggaetton", "perreo", "dembow",
            "banda", "bandas", "norteno", "nortena", "nortenas", "nortenos", "sierreno", "sierrena",
            "sierrenas", "sierrenos", "regional mexicano", "regional mexican", "musica regional",
            "musica mexicana", "grupero", "duranguense", "urbano latino", "latin urbano",
            "tribal guarachero", "mariachi", "de la sierra",
        ).map { normalize(it) }

    // Artistas de esos géneros cuyos títulos no suelen decir el género
    private val artists =
        setOf(
            // corridos / regional mexicano
            "peso pluma", "natanael cano", "junior h", "fuerza regida", "grupo frontera",
            "eslabon armado", "lenin ramirez", "gabito ballesteros", "tito double p",
            "luis r conriquez", "oscar maydon", "chino pacas", "xavi", "grupo firme", "carin leon",
            "christian nodal", "gerardo ortiz", "calibre 50", "los tucanes de tijuana",
            "los tigres del norte", "ramon ayala", "julion alvarez", "eden munoz",
            "grupo marca registrada", "marca mp", "codiciado", "herencia de patrones",
            "jasiel nunez", "yahritza y su esencia", "ivan cornejo", "hernan y la mision",
            "los dareyes de la sierra", "alta consigna", "legado 7", "t3r elemento",
            "el fantasma", "el chapo de sinaloa", "larry hernandez", "alfredo olivas",
            "regulo caro", "ariel camacho", "los plebes del rancho", "los plebes del rancho de ariel camacho", "herencia de grandes", "alegres de la sierra", "los alegres de la sierra",
            "los altenos de la sierra", "los farmerz", "chikis ra", "luis alfonso partida el yaki", "remmy valenzuela",
            "pancho barraza", "la adictiva", "banda ms", "banda el recodo", "la arrolladora",
            "banda los recoditos", "el recodo", "intocable",
            "los cadetes de linares", "grupo laberinto", "uriel lozano", "kevin ac",
            "joel de la p", "neton vega", "edgardo nunez", "luis angel el flaco",
            "valentin elizalde", "chalino sanchez", "jenni rivera", "espinoza paz",
            "pepe aguilar", "angela aguilar", "vicente fernandez", "alejandro fernandez",
            "joan sebastian", "marco antonio solis", "los temerarios",
            // reggaetón / urbano latino
            "bad bunny", "karol g", "feid", "daddy yankee", "j balvin", "maluma", "ozuna",
            "anuel aa", "myke towers", "rauw alejandro", "arcangel", "nicky jam", "wisin",
            "yandel", "wisin & yandel", "wisin y yandel", "don omar", "farruko", "jhayco",
            "jhay cortez", "young miko", "ryan castro", "blessd", "manuel turizo", "sech",
            "tainy", "mora", "quevedo", "eladio carrion", "de la ghetto", "zion & lennox",
            "plan b", "tito el bambino", "ivy queen", "lunay", "justin quiles", "dalex",
            "lenny tavarez", "chencho corleone", "brray", "jowell & randy", "kevvo",
            "dei v", "omar courtz", "jay wheeler", "becky g", "natti natasha", "anitta", "j alvarez", "el alfa", "tokischa",
            "maria becerra", "tini", "emilia", "la joaquineta", "beele", "kris r", "dfzm", "jere klein",
        ).map { normalize(it) }.toSet()

    private val keywordRegex =
        Regex("(^|[^a-z0-9])(" + keywords.joinToString("|") { Regex.escape(it) } + ")($|[^a-z0-9])")

    /** Artistas bloqueados que se agregan en tiempo de ejecución (p. ej. por etiquetas de Last.fm). */
    val extraArtists: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Sube cada vez que se bloquea un artista nuevo, para que las pantallas vuelvan a filtrar. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** Quita un artista bloqueado a mano (en Ajustes); vuelve a aparecer salvo que Last.fm lo bloquee. */
    fun removeBlockedArtist(name: String) {
        if (extraArtists.remove(normalize(name))) version.value = version.value + 1
    }

    fun addBlockedArtists(names: Collection<String>) {
        val added = names.map { normalize(it) }.filter { it.isNotBlank() && extraArtists.add(it) }
        if (added.isNotEmpty()) version.value = version.value + 1
    }

    // Etiquetas de Last.fm que marcan a un artista como bloqueado
    private val blockedTags =
        setOf(
            "corridos", "corrido", "corridos tumbados", "corridos belicos", "corrido tumbado",
            "regional mexicano", "regional mexicana", "regional mexican", "mexican regional", "musica regional mexicana",
            "musica regional", "corridos mexicanos",
            "banda", "banda sinaloense", "norteno", "nortena", "nortenas", "nortenos", "norteno-banda",
            "sierreno", "sierrenas", "grupero", "duranguense", "ranchera", "rancheras", "mariachi",
            "reggaeton", "regueton", "reggaeton latino", "latin urban", "urbano latino", "urban latino",
            "dembow", "perreo", "latin trap", "trap latino", "neoperreo",
        )

    fun isBlockedTag(tag: String): Boolean = normalize(tag) in blockedTags

    // Etiquetas que no deciden nada por sí solas (artistas chicos de México/latinos):
    // en ese caso se revisan sus artistas similares
    private val ambiguousTags = setOf("mexico", "mexican", "mexicano", "latin", "latino", "latina", "mexico-american", "sinaloa", "sonora", "spanish", "espanol")

    fun needsSimilarCheck(tags: List<String>): Boolean = tags.size < 3 || tags.any { normalize(it) in ambiguousTags }

    // Compiladas una sola vez: antes se armaban en cada llamada y revisar 470 canciones tardaba ~1 s
    private val accentMarks = Regex("\\p{Mn}+")
    private val artistSeparators = Regex("\\s*(,|&| x | y | feat\\.? | ft\\.? )\\s*")

    fun normalize(text: String): String {
        val lower = text.lowercase()
        // Sin acentos ni letras raras (lo más común): no hace falta descomponer el texto
        if (lower.all { it.code < 0x80 }) return lower.trim()
        return Normalizer
            .normalize(lower, Normalizer.Form.NFD)
            .replace(accentMarks, "")
            .trim()
    }

    fun isBlockedArtist(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val n = normalize(name)
        if (n in artists || n in extraArtists) return true
        // "Peso Pluma, Natanael Cano" o "Bad Bunny & Feid"
        return n.split(artistSeparators).any { it in artists || it in extraArtists }
    }

    // «(feat. X)», «[con X]», «(with X & Y)» o « ft. X» al final del título
    private val featuring =
        Regex("""(?:[(\[]\s*(?:feat\.?|ft\.?|featuring|con|with|w/)\s+([^)\]]+)[)\]])|(?:\s(?:feat\.?|ft\.?|featuring)\s+(.+)$)""", RegexOption.IGNORE_CASE)

    /** Los invitados que dice el título («Tormenta (con Bad Bunny)» → Bad Bunny). */
    fun featuredArtists(title: String?): List<String> =
        if (title.isNullOrBlank()) emptyList() else featuring.findAll(title).mapNotNull { m -> m.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim() }.toList()

    /** ¿Algún invitado del título es de un artista bloqueado? (el artista principal puede no serlo) */
    fun hasBlockedFeature(title: String?): Boolean = featuredArtists(title).any { isBlockedArtist(it) }

    // Categorías de Explorar que en YouTube Music son casi todo reggaetón/regional
    private val categories = setOf("latina", "latin", "latino", "musica latina", "latin music", "urbano", "mexicana")

    fun isBlockedCategory(title: String?): Boolean =
        !title.isNullOrBlank() && (normalize(title) in categories || hasBlockedKeyword(title))

    fun hasBlockedKeyword(text: String?): Boolean = !text.isNullOrBlank() && keywordRegex.containsMatchIn(normalize(text))

    /** true si cualquiera de los textos es un artista o menciona un género bloqueado. */
    fun matches(
        title: String?,
        artistNames: List<String?> = emptyList(),
        extra: List<String?> = emptyList(),
    ): Boolean =
        hasBlockedKeyword(title) ||
            hasBlockedFeature(title) ||
            artistNames.any { isBlockedArtist(it) || hasBlockedKeyword(it) } ||
            extra.any { hasBlockedKeyword(it) }

    fun isBlocked(item: YTItem): Boolean =
        when (item) {
            is SongItem -> matches(item.title, item.artists.map { it.name }, listOf(item.album?.name))
            is AlbumItem -> matches(item.title, item.artists.orEmpty().map { it.name })
            is PlaylistItem -> matches(item.title, listOf(item.author?.name))
            is ArtistItem -> isBlockedArtist(item.title) || hasBlockedKeyword(item.title)
            is PodcastItem -> matches(item.title, listOf(item.author?.name))
            else -> hasBlockedKeyword(item.title)
        }
}

fun <T : YTItem> List<T>.filterBlockedGenres() = filterNot { GenreBlock.isBlocked(it) }

fun HomePage.Section.withoutBlockedGenres() =
    copy(items = items.filterBlockedGenres())

/** Quita chips, secciones e items de géneros bloqueados en la página de inicio. */
fun HomePage.withoutBlockedGenres() =
    copy(
        chips = chips?.filterNot { GenreBlock.hasBlockedKeyword(it.title) },
        sections =
            sections
                .filterNot { GenreBlock.hasBlockedKeyword(it.title) }
                .map { it.withoutBlockedGenres() }
                .filter { it.items.isNotEmpty() || it.featuredCards.isNotEmpty() },
    )
