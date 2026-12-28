package com.example.youtube.dto;

public record VideoResponse(
        boolean success,
        String videoId,
        String title,
        String originalUrl,
        boolean searchCompleted,
        boolean videoFound,
        boolean videoAccessed,
        String accessedUrl,
        String browserPageTitle,
        int searchResultsChecked,
        String message
) {
}
