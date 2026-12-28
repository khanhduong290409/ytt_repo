package com.example.youtube.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class YoutubeUrlParserTest {

    private static final String VIDEO_ID = "jfKfPfyJRdk";

    @Test
    void extractsIdFromWatchUrl() {
        assertEquals(VIDEO_ID, YoutubeUrlParser.extractVideoId(
                "https://www.youtube.com/watch?v=" + VIDEO_ID + "&list=PL123"
        ));
    }

    @Test
    void extractsIdFromShortUrl() {
        assertEquals(VIDEO_ID, YoutubeUrlParser.extractVideoId(
                "https://youtu.be/" + VIDEO_ID
        ));
    }

    @Test
    void extractsIdFromShortsUrl() {
        assertEquals(VIDEO_ID, YoutubeUrlParser.extractVideoId(
                "https://www.youtube.com/shorts/" + VIDEO_ID
        ));
    }

    @Test
    void rejectsNonYoutubeHost() {
        assertThrows(IllegalArgumentException.class, () ->
                YoutubeUrlParser.extractVideoId("https://example.com/watch?v=" + VIDEO_ID)
        );
    }

    @Test
    void rejectsInvalidVideoId() {
        assertThrows(IllegalArgumentException.class, () ->
                YoutubeUrlParser.extractVideoId("https://www.youtube.com/watch?v=abc")
        );
    }
}
