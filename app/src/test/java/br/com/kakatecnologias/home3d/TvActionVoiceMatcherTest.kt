package br.com.kakatecnologias.home3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvActionVoiceMatcherTest {
    private val youtube = HomeItem("youtube", "YouTube", null, 0xffff1744.toInt())
    private val entries = listOf(
        TvActionVoiceMatcher.VoiceEntry(youtube, listOf("you tube", "videos")),
        TvActionVoiceMatcher.VoiceEntry(
            HomeItem("settings", "Configurações", null, 0xff607d8b.toInt()),
            listOf("ajustes", "settings"),
        ),
    )

    @Test
    fun stripsPortugueseCommandAndMatchesKnownApp() {
        assertEquals(youtube, TvActionVoiceMatcher.match("Por favor, abrir o YouTube", entries))
    }

    @Test
    fun unknownPhraseDoesNotCreateAnAction() {
        assertNull(TvActionVoiceMatcher.match("abrir um app desconhecido", entries))
    }
}
