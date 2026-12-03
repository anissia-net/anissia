package anissia.search.semantic

import anissia.search.SearchText
import java.text.BreakIterator
import java.util.Locale

internal data class SemanticWikiPassage(val body: String, val input: String)

internal class SemanticWikiPassages(private val tokenCount: (String) -> Int) {
    fun split(source: SemanticWikiSource): List<SemanticWikiPassage> {
        val context = listOf(source.title, source.originalTitle, source.genres.joinToString(", "))
            .filter(String::isNotBlank).distinct().joinToString("\n")
        val prefix = takeFitting(context, 64).trim().let { if (it.isBlank()) "" else "$it\n" }
        fun input(body: String) = prefix + body
        val passages = mutableListOf<SemanticWikiPassage>()
        var current = ""
        for (paragraph in SearchText.wikiParagraphs(source.body)) {
            for (sentence in sentences(paragraph)) {
                val pieces = pieces(sentence, prefix)
                for (piece in pieces) {
                    val joined = if (current.isBlank()) piece else "$current\n$piece"
                    if (fits(input(joined), maxTokens)) {
                        current = joined
                    } else {
                        passages.add(SemanticWikiPassage(current, input(current)))
                        if (passages.size == maxPassages) return passages
                        val overlap = overlap(current)
                        val withOverlap = "$overlap\n$piece"
                        current = if (overlap.isNotBlank() && fits(input(withOverlap), maxTokens)) withOverlap else piece
                    }
                }
            }
        }
        if (current.isNotBlank()) passages.add(SemanticWikiPassage(current, input(current)))
        return passages
    }

    private fun sentences(block: String): Sequence<String> = sequence {
        val iterator = BreakIterator.getSentenceInstance(Locale.KOREAN)
        iterator.setText(block)
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            val sentence = block.substring(start, end).trim()
            if (sentence.isNotEmpty()) yield(sentence)
            start = end
            end = iterator.next()
        }
    }

    private fun pieces(sentence: String, prefix: String): Sequence<String> = sequence {
        var start = 0
        while (start < sentence.length) {
            var end = (start + 1536).coerceAtMost(sentence.length)
            if (end < sentence.length && Character.isLowSurrogate(sentence[end])) end--
            val candidate = sentence.substring(start, end)
            val fitting = takeFitting(candidate, maxTokens, prefix)
            check(fitting.isNotEmpty()) { "Wiki passage has no room for body tokens" }
            val lastSpace = fitting.lastIndexOf(' ')
            val take = if ((fitting.length < candidate.length || end < sentence.length) && lastSpace > fitting.length / 2) {
                fitting.substring(0, lastSpace)
            } else fitting
            val text = take.trim()
            if (text.isNotEmpty()) yield(text)
            start += take.length
            while (start < sentence.length && sentence[start].isWhitespace()) start++
        }
    }

    private fun overlap(body: String): String {
        val words = body.trim().split(whitespace)
        var suffix = ""
        for (word in words.asReversed()) {
            val extended = if (suffix.isEmpty()) word else "$word $suffix"
            if (!fits(extended, 24)) break
            suffix = extended
        }
        return suffix
    }

    private fun takeFitting(text: String, limit: Int, prefix: String = ""): String {
        if (fits(prefix + text, limit)) return text
        var low = 0
        var high = text.codePointCount(0, text.length)
        while (low < high) {
            val middle = (low + high + 1) / 2
            val candidate = text.substring(0, text.offsetByCodePoints(0, middle))
            if (fits(prefix + candidate, limit)) low = middle else high = middle - 1
        }
        return text.substring(0, text.offsetByCodePoints(0, low))
    }

    private fun fits(text: String, limit: Int): Boolean = tokenCount("passage: $text") <= limit

    companion object {
        private const val maxTokens = 224
        private const val maxPassages = 64
        private val whitespace = Regex("\\s+")
    }
}
