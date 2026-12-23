package com.meetingnotes.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSourcesCodecTest {
    @Test
    fun roundTripsSourcesInOrder() {
        val sources = listOf(
            SearchSource("First source", "https://example.com/a", "Snippet A"),
            SearchSource("Second source", "https://example.org/b", ""),
        )
        val encoded = SearchSourcesCodec.encode(sources)
        assertEquals(sources, SearchSourcesCodec.decode(encoded))
    }

    @Test
    fun emptyOrBlankUrlsEncodeToNull() {
        assertNull(SearchSourcesCodec.encode(emptyList()))
        assertNull(SearchSourcesCodec.encode(listOf(SearchSource("No URL", "   "))))
        assertTrue(SearchSourcesCodec.decode(null).isEmpty())
        assertTrue(SearchSourcesCodec.decode("").isEmpty())
    }

    @Test
    fun invalidOrMalformedJsonDecodesSafely() {
        assertTrue(SearchSourcesCodec.decode("not json").isEmpty())
        assertTrue(SearchSourcesCodec.decode("{}").isEmpty())
        assertTrue(SearchSourcesCodec.decode("""[{"url":""},{"title":"x"}]""").isEmpty())
    }

    @Test
    fun blankTitleFallsBackToUrlAndSourcesAreCapped() {
        val sources = (1..12).map { i -> SearchSource("", "https://example.com/$i", "s$i") }
        val decoded = SearchSourcesCodec.decode(SearchSourcesCodec.encode(sources))
        assertEquals(8, decoded.size)
        assertEquals("https://example.com/1", decoded.first().title)
        assertEquals("https://example.com/8", decoded.last().url)
    }
}
