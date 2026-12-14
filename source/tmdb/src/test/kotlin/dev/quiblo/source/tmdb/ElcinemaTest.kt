/*
 * Quiblo — a free, open source IPTV player.
 * Copyright (C) 2026 The Quiblo Authors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package dev.quiblo.source.tmdb

import dev.quiblo.core.model.TitleMetadata
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ElcinemaTest {

    @Test
    fun `panel decoration is cleaned off the arabic name`() {
        assertEquals("تمر حنة", "تمر حنة (1957)".elcinemaQuery()?.text)
        assertEquals("سالم ابو اخته", "AR - فيلم سالم ابو اخته".elcinemaQuery()?.text)
        assertEquals("صقر وكناريا", "صقر وكناريا (2026)[HD]".elcinemaQuery()?.text)
        assertEquals("البكمة", "AR - الفيلم المغربي البكمة".elcinemaQuery()?.text)
        assertEquals("باص 22", "Yellow Bus (باص 22 )(2024)".elcinemaQuery()?.text)
        assertEquals("النجدين", "النجدين 2".elcinemaQuery()?.withoutNumber)
        assertNull("The Lion King (1994)[MOD-EG]".elcinemaQuery())
    }

    @Test
    fun `spelling variants compare equal`() {
        assertEquals("مسالة حياة او موت".normalisedArabic(), "مسألة حياة أو موت".normalisedArabic())
        assertEquals("ﺍﻟﺒﻴﻮﺕ".normalisedArabic(), "البيوت".normalisedArabic())
    }

    @Test
    fun `a search snippet gives id, kind, year and a large poster`() {
        val hit = parseSnippet(SNIPPET)!!
        assertEquals(1746298L, hit.id)
        assertEquals("تمر حنة", hit.arabicName)
        assertEquals("Movie", hit.kind)
        assertEquals(1957, hit.year)
        assertEquals("https://media0110.elcinema.com/uploads/_640x_abc.jpg", hit.posterUrl)
    }

    @Test
    fun `a title page gives the plot, director and score`() {
        val metadata = parseWorkPage(PAGE, TitleMetadata())
        assertEquals("A gypsy girl dances. She marries.", metadata.overview)
        assertEquals("Hussein Fawzy", metadata.author)
        assertEquals(listOf("Musical"), metadata.genres)
        assertEquals(7.7, metadata.rating)
    }

    private companion object {
        const val SNIPPET = "<div data-url=\"/en/work/1746298/\" data-id=\"1746298\" data-entity=\"Work\" " +
            "data-element=\"work_id\" data-text=\"Tamr Henna\" >\n<img width=\"50\" " +
            "src=\"https://media0110.elcinema.com/uploads/_75x75_abc.jpg\" alt=\"\" />\n" +
            "<div class=\"left\" dir=\"rtl\">تمر حنة</div>\n<div class=\"right\" dir=\"ltr\">Tamr Henna</div>\n" +
            "<ul class=\"list-separator\">\n<li>Movie</li>\n<li>Released</li>\n\n<li>1957</li>\n</ul>\n</div>\n"

        const val PAGE = "<div data-rating=\"\" class=\"stars-rating-lg\" title=\"التقييم : 7.7\">" +
            "<li>Genre:\n<a href=\"/en/index/work/genre/1\">Musical</a></li>\n" +
            "<p>A gypsy girl dances.<a href='#' id='read-more'>...Read more</a><span class='hide'> She marries.</span></p>\n" +
            "<ul class=\"list-separator list-title\">\n        <li>Director:</li>\n        <li>\n" +
            "          <a href=\"/en/person/1021580/\">Hussein Fawzy</a>"
    }
}
