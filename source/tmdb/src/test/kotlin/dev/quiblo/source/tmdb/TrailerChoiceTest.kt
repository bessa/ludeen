package dev.quiblo.source.tmdb

import dev.quiblo.source.tmdb.dto.VideoDto
import dev.quiblo.source.tmdb.dto.VideosResponse
import dev.quiblo.source.tmdb.dto.bestTrailerKey
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TrailerChoiceTest {

    @Test
    fun `official English YouTube trailer wins`() {
        val videos = VideosResponse(
            listOf(
                VideoDto("teaser", "YouTube", "Teaser", true, "en"),
                VideoDto("vimeo", "Vimeo", "Trailer", true, "en"),
                VideoDto("fan", "YouTube", "Trailer", false, "en"),
                VideoDto("french", "YouTube", "Trailer", true, "fr"),
                VideoDto("best", "YouTube", "Trailer", true, "en"),
                VideoDto("clip", "YouTube", "Clip", true, "en"),
            ),
        )
        assertEquals("best", videos.bestTrailerKey())
    }

    @Test
    fun `no trailer or teaser gives nothing`() {
        assertNull(VideosResponse(listOf(VideoDto("clip", "YouTube", "Featurette", true, "en"))).bestTrailerKey())
    }
}
