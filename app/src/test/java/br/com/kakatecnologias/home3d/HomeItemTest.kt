package br.com.kakatecnologias.home3d

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeItemTest {
    @Test
    fun fixedFieldsArePreserved() {
        val item = HomeItem("voice", "Pesquisar", null, 0xff56d6c2.toInt())
        assertEquals("voice", item.id)
        assertEquals("Pesquisar", item.title)
        assertEquals(null, item.icon)
        assertEquals(0xff56d6c2.toInt(), item.accent)
    }
}
