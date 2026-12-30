package br.com.kakatecnologias.home3d

import java.text.Normalizer
import java.util.Locale

internal object TvActionVoiceMatcher {

    data class VoiceEntry(
        val item: HomeItem,
        val aliases: List<String>,
    )

    private val LOCALE_PT_BR = Locale("pt", "BR")
    private val DIACRITICS_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALNUM_REGEX = Regex("[^a-z0-9\\s]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val HDMI_PHRASE_REGEX = Regex("\\bhdmi\\s*(1|2|3|um|dois|tres)\\b")

    private val LEADING_FILLERS = listOf(
        "por favor ",
        "ok ",
        "ei ",
        "ola ",
        "tv ",
        "quero ",
        "pode ",
        "poderia ",
    )

    private val COMMAND_PREFIXES = listOf(
        "abrir o ",
        "abrir a ",
        "abrir ",
        "abra o ",
        "abra a ",
        "abra ",
        "iniciar o ",
        "iniciar a ",
        "iniciar ",
        "executar o ",
        "executar a ",
        "executar ",
        "colocar no ",
        "colocar na ",
        "colocar em ",
        "colocar ",
        "coloque no ",
        "coloque na ",
        "coloque ",
        "mudar para o ",
        "mudar para a ",
        "mudar para ",
        "mude para o ",
        "mude para a ",
        "mude para ",
        "trocar para o ",
        "trocar para a ",
        "trocar para ",
        "troque para o ",
        "troque para a ",
        "troque para ",
        "ir para o ",
        "ir para a ",
        "ir para ",
        "entrar no ",
        "entrar na ",
        "entrar em ",
        "entrar ",
        "selecionar o ",
        "selecionar a ",
        "selecionar ",
        "ativar o ",
        "ativar a ",
        "ativar ",
        "assistir o ",
        "assistir a ",
        "assistir ",
        "ver o ",
        "ver a ",
        "ver ",
        "ouvir o ",
        "ouvir a ",
        "ouvir ",
        "tocar ",
        "entrada ",
        "aplicativo ",
        "app ",
    )

    private val STOP_WORDS = setOf(
        "o", "a", "os", "as", "de", "do", "da", "em", "no", "na", "para", "pro", "pra", "por", "favor",
    )

    /**
     * Resolves a Portuguese spoken phrase to an item already present in [entries].
     * Never executes commands or constructs dynamic intents from free text.
     */
    fun match(rawText: String, entries: List<VoiceEntry>): HomeItem? {
        val normalizedRaw = normalize(rawText)
        if (normalizedRaw.isEmpty()) return null

        val query = stripCommandPrefixes(normalizedRaw)
        if (query.isEmpty()) return null

        // 1. Direct HDMI port phrase match (e.g. "mudar para hdmi 2", "hdmi dois")
        val hdmiMatch = HDMI_PHRASE_REGEX.find(normalizedRaw)
        if (hdmiMatch != null) {
            val targetId = when (hdmiMatch.groupValues[1]) {
                "1", "um" -> TvActions.ID_HDMI1
                "2", "dois" -> TvActions.ID_HDMI2
                "3", "tres" -> TvActions.ID_HDMI3
                else -> null
            }
            if (targetId != null) {
                entries.firstOrNull { it.item.id == targetId }?.let { return it.item }
            }
        }

        // Prepare normalized candidate phrases per entry
        val candidates = entries.map { entry ->
            val phrases = LinkedHashSet<String>()
            val normTitle = normalize(entry.item.title)
            if (normTitle.isNotEmpty()) phrases.add(normTitle)
            for (alias in entry.aliases) {
                val normAlias = normalize(alias)
                if (normAlias.isNotEmpty()) phrases.add(normAlias)
            }
            entry.item to phrases
        }

        // 2. Exact match on cleaned query or raw normalized text
        for ((item, phrases) in candidates) {
            if (query in phrases || normalizedRaw in phrases) {
                return item
            }
        }

        // 3. Whole-word containment: prefer the longest matching phrase
        //    (so "youtube music" wins over "youtube")
        var bestContainedItem: HomeItem? = null
        var bestContainedLength = 0
        for ((item, phrases) in candidates) {
            for (phrase in phrases) {
                if (phrase.length < 2) continue
                if (containsWholePhrase(query, phrase) && phrase.length > bestContainedLength) {
                    bestContainedLength = phrase.length
                    bestContainedItem = item
                }
            }
        }
        if (bestContainedItem != null) {
            return bestContainedItem
        }

        // 4. Token overlap fallback for multi-word app names or slight phrasing variations
        val queryTokens = meaningfulTokens(query)
        if (queryTokens.isEmpty()) return null

        var bestTokenItem: HomeItem? = null
        var bestScore = 0.0
        for ((item, phrases) in candidates) {
            for (phrase in phrases) {
                val phraseTokens = meaningfulTokens(phrase)
                if (phraseTokens.isEmpty()) continue
                val overlap = queryTokens.count { it in phraseTokens }
                if (overlap == 0) continue
                val score = overlap.toDouble() / maxOf(queryTokens.size, phraseTokens.size).toDouble()
                if (score >= 0.65 && score > bestScore) {
                    bestScore = score
                    bestTokenItem = item
                }
            }
        }

        return bestTokenItem
    }

    internal fun normalize(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val decomposed = Normalizer.normalize(trimmed.lowercase(LOCALE_PT_BR), Normalizer.Form.NFD)
        val noAccents = DIACRITICS_REGEX.replace(decomposed, "")
        val alnum = NON_ALNUM_REGEX.replace(noAccents, " ")
        return WHITESPACE_REGEX.replace(alnum, " ").trim()
    }

    private fun stripCommandPrefixes(text: String): String {
        var current = text
        var changed = true
        var guard = 0
        while (changed && guard < 4) {
            changed = false
            guard++
            for (filler in LEADING_FILLERS) {
                if (current.startsWith(filler)) {
                    current = current.removePrefix(filler).trim()
                    changed = true
                }
            }
            for (prefix in COMMAND_PREFIXES) {
                if (current.startsWith(prefix)) {
                    current = current.removePrefix(prefix).trim()
                    changed = true
                    break
                }
            }
        }
        return current
    }

    private fun containsWholePhrase(haystack: String, needle: String): Boolean {
        if (haystack == needle) return true
        val paddedHaystack = " $haystack "
        val paddedNeedle = " $needle "
        return paddedHaystack.contains(paddedNeedle)
    }

    private fun meaningfulTokens(text: String): Set<String> {
        return text.split(' ')
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .toSet()
    }
}
