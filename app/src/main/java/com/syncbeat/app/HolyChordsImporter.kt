package com.syncbeat.app

import org.jsoup.Jsoup
import java.net.URI
import java.util.Locale

data class ImportedHolySong(
    val title: String,
    val artist: String,
    val key: String,
    val bpm: Int,
    val meter: String,
    val content: String,
    val sourceUrl: String
)

object HolyChordsImporter {
    private val chordToken = Regex("""(?<![A-Za-zА-Яа-я0-9])(?:[A-G](?:#|b)?)(?:maj7|maj|m7b5|min7|min|m7|m|dim7|dim|aug|sus2|sus4|sus|add9|13|11|9|7|6|5)?(?:/[A-G](?:#|b)?)?(?![A-Za-zА-Яа-я0-9])""")
    private val chordLine = Regex("""^\s*(?:[A-G](?:#|b)?(?:maj7|maj|m7b5|min7|min|m7|m|dim7|dim|aug|sus2|sus4|sus|add9|13|11|9|7|6|5)?(?:/[A-G](?:#|b)?)?\s*){2,}$""")

    fun import(urlText: String): ImportedHolySong {
        val input = urlText.trim()
        require(input.isNotBlank()) { "Вставь ссылку на песню" }
        val uri = URI(input)
        require(uri.scheme.equals("https", true)) { "Нужна защищённая ссылка HTTPS" }
        val host = uri.host?.lowercase(Locale.ROOT) ?: ""
        require(host == "holychords.pro" || host == "www.holychords.pro") {
            "Поддерживаются ссылки только с holychords.pro"
        }

        val doc = Jsoup.connect(input)
            .userAgent("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36")
            .header("Accept-Language", "ru,en;q=0.8,uk;q=0.7")
            .timeout(20_000)
            .followRedirects(true)
            .get()

        val finalHost = doc.location().let { runCatching { URI(it).host?.lowercase(Locale.ROOT) }.getOrNull() }
        require(finalHost == "holychords.pro" || finalHost == "www.holychords.pro") {
            "Сайт перенаправил на другой адрес. Импорт остановлен."
        }

        val title = extractTitle(doc)
        val artist = extractArtist(doc)
        val content = extractSongText(doc)
        require(content.length >= 25) {
            "Не удалось найти текст песни на странице. Возможно, сайт требует входа или изменил разметку."
        }

        val pageText = doc.body()?.wholeText().orEmpty()
        val bpm = Regex("""(?i)(\d{2,3})\s*BPM""").find(pageText)?.groupValues?.get(1)?.toIntOrNull()
            ?.coerceIn(40, 300) ?: 120
        val key = extractKey(pageText, content)
        val meter = Regex("""(?<!\d)([2-9]|1[0-2])\s*/\s*([2-8])(?!\d)""")
            .find(pageText)?.value?.replace(" ", "") ?: "4/4"

        return ImportedHolySong(title, artist, key, bpm, meter, content, doc.location())
    }

    private fun extractTitle(doc: org.jsoup.nodes.Document): String {
        val h1 = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        if (h1.isNotBlank() && h1.length < 140) return h1
        val meta = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
            .ifBlank { doc.title() }
        return meta.substringBefore("|").trim()
            .replace(Regex("""\s*[|–-]\s*(Слова|Аккорды|Скачать|перевод песни).*""", RegexOption.IGNORE_CASE), "")
            .trim().ifBlank { "Новая песня" }
    }

    private fun extractArtist(doc: org.jsoup.nodes.Document): String {
        val selectors = listOf(
            "meta[name=author]", "meta[property=music:musician]",
            "[itemprop=byArtist]", ".artist", ".performer", ".song-artist"
        )
        for (selector in selectors) {
            val e = doc.selectFirst(selector) ?: continue
            val value = if (e.tagName() == "meta") e.attr("content").trim() else e.text().trim()
            if (value.isNotBlank() && value.length < 100) return value
        }
        val title = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty().ifBlank { doc.title() }
        val plain = title.substringBefore("|").trim()
        val h1 = doc.selectFirst("h1")?.text()?.trim().orEmpty()
        if (h1.isNotBlank() && plain.endsWith(h1)) return plain.removeSuffix(h1).trim()
        if (h1.isNotBlank() && plain.startsWith(h1)) return plain.removePrefix(h1).trim()
        return ""
    }

    private fun extractKey(pageText: String, content: String): String {
        val patterns = listOf(
            Regex("""(?i)(?:тональность|key)\s*[:：]\s*([A-G](?:#|b)?m?)"""),
            Regex("""(?i)\bKey\s+of\s+([A-G](?:#|b)?m?)\b""")
        )
        for (pattern in patterns) {
            val value = pattern.find(pageText)?.groupValues?.getOrNull(1)
            if (!value.isNullOrBlank()) return value
        }
        val firstChord = chordToken.findAll(content).firstOrNull()?.value
        return firstChord?.takeWhile { it.isLetter() || it == '#' || it == 'b' } ?: "C"
    }

    private fun extractSongText(doc: org.jsoup.nodes.Document): String {
        val selectors = listOf(
            "pre", "#song-text", "#song_text", ".song-text", ".song_text",
            ".song-content", ".song_content", ".lyrics", ".song-lyrics",
            ".text-song", ".music-text", "[itemprop=lyrics]", "article", "main"
        )
        val candidates = mutableListOf<String>()
        for (selector in selectors) {
            doc.select(selector).forEach { element ->
                element.select("script,style,noscript,button,form,nav,footer,header").remove()
                val text = normalizeLines(element.wholeText())
                if (text.length >= 25) candidates.add(text)
            }
        }
        val best = candidates.distinct().maxByOrNull { candidate ->
            val chords = chordToken.findAll(candidate).count()
            val lines = candidate.lines().size
            val chordRows = candidate.lines().count { chordLine.matches(it) }
            (chords * 5) + (chordRows * 8) + minOf(candidate.length, 6000) / 40 + lines
        }
        if (!best.isNullOrBlank()) return trimSongBoundaries(best)

        val body = doc.body() ?: return ""
        body.select("script,style,noscript,button,form,nav,footer,header").remove()
        return trimSongBoundaries(normalizeLines(body.wholeText()))
    }

    private fun normalizeLines(raw: String): String {
        return raw.replace('\u00a0', ' ')
            .replace("\r\n", "\n").replace('\r', '\n')
            .lines().joinToString("\n") { it.trimEnd() }
            .replace(Regex("""\n[ \t]*\n[ \t]*\n+"""), "\n\n")
            .trim()
    }

    private fun trimSongBoundaries(raw: String): String {
        val lines = raw.lines().toMutableList()
        val stop = listOf("Login form", "Current playlist", "Share track", "Metronome", "Editing a song", "Song themes")
        val stopAt = lines.indexOfFirst { line -> stop.any { line.trim().startsWith(it, true) } }
        if (stopAt >= 0) repeat(lines.size - stopAt) { lines.removeAt(lines.lastIndex) }
        return lines.joinToString("\n").trim()
    }
}
