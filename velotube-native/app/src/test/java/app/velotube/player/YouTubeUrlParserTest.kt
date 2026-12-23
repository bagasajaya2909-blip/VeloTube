package app.velotube.player

import app.velotube.player.core.network.YouTubeUrlParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeUrlParserTest {

    @Test
    fun extractsVideoIdFromStandardFormats() {
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ&t=42"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("dQw4w9WgXcQ"))
    }

    @Test
    fun extractsChannelIdFromAllowedHosts() {
        val channelId = "UC_x5XG1OV2P6uZZ5FSM9Ttw"
        assertEquals(channelId, YouTubeUrlParser.extractChannelId("https://www.youtube.com/channel/$channelId"))
        assertEquals(channelId, YouTubeUrlParser.extractChannelId("https://m.youtube.com/channel/$channelId/videos"))
        assertEquals(channelId, YouTubeUrlParser.extractChannelId(channelId))
    }

    @Test
    fun rejectsSpoofedAndNonYouTubeUrls() {
        val spoofed = listOf(
            "https://evil.com/?r=youtube.com&v=dQw4w9WgXcQ",
            "https://youtube.com.evil.com/watch?v=dQw4w9WgXcQ",
            "https://notyoutube.com/watch?v=dQw4w9WgXcQ",
            "https://evil.com/shorts/dQw4w9WgXcQ",
            "https://evil.com/channel/UC_x5XG1OV2P6uZZ5FSM9Ttw",
            "javascript:alert(1)//youtube.com/watch?v=dQw4w9WgXcQ",
            "ftp://www.youtube.com/watch?v=dQw4w9WgXcQ",
            ""
        )
        for (url in spoofed) {
            assertFalse("Should reject host for: $url", YouTubeUrlParser.isAllowedYouTubeUrl(url))
            assertNull("Should not extract videoId for: $url", YouTubeUrlParser.extractVideoId(url))
            assertNull("Should not extract channelId for: $url", YouTubeUrlParser.extractChannelId(url))
        }
    }
}
