package com.example.youtube.dto;

import java.time.Instant;

public record VisitStatus(
        /* ACCESS_OK | ACCESS_FAILED | PENDING (chưa có kết quả nào) */
        String status,
        String videoId,
        /* true nếu request này vừa kích hoạt một lần truy cập mới */
        boolean triggered,
        /* true nếu đang có lần truy cập chạy nền cho video này */
        boolean running,
        LastResult lastResult
) {
    public record LastResult(
            String state,
            String message,
            String title,
            String accessedUrl,
            Instant finishedAt
    ) {
    }
}
