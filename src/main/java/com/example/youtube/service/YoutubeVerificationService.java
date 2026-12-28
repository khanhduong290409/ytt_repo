package com.example.youtube.service;

import com.example.youtube.dto.VideoResponse;
import com.example.youtube.util.YoutubeUrlParser;
import org.springframework.stereotype.Service;

@Service
public class YoutubeVerificationService {

    private final YoutubeMetadataService metadataService;
    private final YoutubeBrowserService browserService;

    public YoutubeVerificationService(
            YoutubeMetadataService metadataService,
            YoutubeBrowserService browserService
    ) {
        this.metadataService = metadataService;
        this.browserService = browserService;
    }

    public VideoResponse verify(String originalUrl) {
        String videoId = YoutubeUrlParser.extractVideoId(originalUrl);
        YoutubeMetadataService.VideoInfo info = metadataService.getVideoInfo(videoId);
        String title = info.title();

        YoutubeBrowserService.BrowserResult result =
                browserService.searchAndOpen(videoId, title, info.channelUrl());

        return new VideoResponse(
                result.videoAccessed(),
                videoId,
                title,
                originalUrl,
                result.searchCompleted(),
                result.videoFound(),
                result.videoAccessed(),
                result.accessedUrl(),
                result.browserPageTitle(),
                result.searchResultsChecked(),
                result.message()
        );
    }
}
