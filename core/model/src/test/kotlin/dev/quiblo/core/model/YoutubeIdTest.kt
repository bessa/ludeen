package dev.quiblo.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class YoutubeIdTest {

    @Test
    fun `ids and links give the id`() {
        assertEquals("umDmASaXwyc", youtubeIdFrom("umDmASaXwyc"))
        assertEquals("umDmASaXwyc", youtubeIdFrom(" https://www.youtube.com/watch?v=umDmASaXwyc&t=4 "))
        assertEquals("umDmASaXwyc", youtubeIdFrom("https://youtu.be/umDmASaXwyc"))
        assertEquals("umDmASaXwyc", youtubeIdFrom("https://www.youtube.com/embed/umDmASaXwyc"))
    }

    @Test
    fun `junk gives nothing`() {
        assertNull(youtubeIdFrom(null))
        assertNull(youtubeIdFrom(""))
        assertNull(youtubeIdFrom("0"))
        assertNull(youtubeIdFrom("null"))
        assertNull(youtubeIdFrom("https://example.com/trailer.mp4"))
    }

    @Test
    fun `search text drops the panel's decoration`() {
        assertEquals("Inception 2010 trailer", trailerSearchQuery("EN - Inception (2010) [4K]"))
        assertEquals("Dune: Part Two 2024 trailer", trailerSearchQuery("Dune: Part Two (2024)"))
        assertEquals("Dear Albania trailer", trailerSearchQuery("AL - Dear Albania"))
        assertEquals("Dune 2021 trailer", trailerSearchQuery("|EN| Dune HD", 2021))
        assertEquals("الإرهاب والكباب 1992 اعلان", trailerSearchQuery("- الإرهاب والكباب", 1992))
    }
}
