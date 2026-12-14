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
}
