package com.example.youtube.service;

import com.example.youtube.dto.VideoResponse;
import com.example.youtube.dto.VisitStatus;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Chạy việc truy cập video ở chế độ nền để UptimeRobot nhận phản hồi ngay,
 * không bị timeout trong lúc Chromium đang mở YouTube.
 */
@Service
public class YoutubeVisitService {

    private static final Logger log = LoggerFactory.getLogger(YoutubeVisitService.class);
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");

    public static final String ACCESS_OK = "ACCESS_OK";
    public static final String ACCESS_FAILED = "ACCESS_FAILED";
    public static final String PENDING = "PENDING";

    private final YoutubeVerificationService verificationService;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Map<String, VisitStatus.LastResult> lastResults = new ConcurrentHashMap<>();
    private final Set<String> running = ConcurrentHashMap.newKeySet();

    public YoutubeVisitService(YoutubeVerificationService verificationService) {
        this.verificationService = verificationService;
    }

    /** Kích hoạt một lần truy cập chạy nền (nếu video đó chưa đang chạy) và trả về kết quả gần nhất. */
    public VisitStatus trigger(String videoId) {
        validate(videoId);

        boolean triggered = running.add(videoId);
        if (triggered) {
            executor.submit(() -> {
                try {
                    runVisit(videoId);
                } finally {
                    running.remove(videoId);
                }
            });
        }

        return status(videoId, triggered);
    }

    /** Chạy đồng bộ và chờ kết quả (dùng để test thủ công). */
    public VisitStatus visitNow(String videoId) {
        validate(videoId);
        // Đang có lần truy cập khác cho video này: không mở thêm Chromium, trả trạng thái hiện tại.
        if (!running.add(videoId)) {
            log.info("Visit for {} already running, not starting another one", videoId);
            return status(videoId, false);
        }
        try {
            runVisit(videoId);
        } finally {
            running.remove(videoId);
        }
        return status(videoId, true);
    }

    public VisitStatus status(String videoId) {
        validate(videoId);
        return status(videoId, false);
    }

    private VisitStatus status(String videoId, boolean triggered) {
        VisitStatus.LastResult last = lastResults.get(videoId);
        String state = last == null ? PENDING : last.state();
        return new VisitStatus(state, videoId, triggered, running.contains(videoId), last);
    }

    private void runVisit(String videoId) {
        String url = "https://www.youtube.com/watch?v=" + videoId;
        log.info("Bắt đầu truy cập video {}", videoId);

        VisitStatus.LastResult result;
        try {
            VideoResponse response = verificationService.verify(url);
            if (response.videoAccessed()) {
                result = new VisitStatus.LastResult(
                        ACCESS_OK,
                        "✅ Truy cập thành công video \"" + response.title() + "\"",
                        response.title(),
                        response.accessedUrl(),
                        Instant.now()
                );
                log.info("✅ {} videoId={} title=\"{}\" url={}",
                        ACCESS_OK, videoId, response.title(), response.accessedUrl());
            } else {
                result = failed(response.title(), response.message());
                log.warn("❌ {} videoId={} reason={}", ACCESS_FAILED, videoId, response.message());
            }
        } catch (ResponseStatusException exception) {
            result = failed(null, exception.getReason());
            log.warn("❌ {} videoId={} reason={}", ACCESS_FAILED, videoId, exception.getReason());
        } catch (Exception exception) {
            Throwable root = exception;
            while (root.getCause() != null && root.getCause() != root) {
                root = root.getCause();
            }
            String reason = root == exception
                    ? exception.getMessage()
                    : exception.getMessage() + " (nguyên nhân: " + root + ")";
            result = failed(null, reason);
            log.error("❌ {} videoId={}", ACCESS_FAILED, videoId, exception);
        }

        lastResults.put(videoId, result);
    }

    private VisitStatus.LastResult failed(String title, String reason) {
        return new VisitStatus.LastResult(
                ACCESS_FAILED,
                "❌ Truy cập thất bại: " + reason,
                title,
                null,
                Instant.now()
        );
    }

    private void validate(String videoId) {
        if (videoId == null || !VIDEO_ID_PATTERN.matcher(videoId).matches()) {
            throw new IllegalArgumentException("Video ID không hợp lệ (phải gồm đúng 11 ký tự A-Z, a-z, 0-9, _ hoặc -).");
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
