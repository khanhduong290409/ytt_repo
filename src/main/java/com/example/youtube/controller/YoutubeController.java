package com.example.youtube.controller;

import com.example.youtube.dto.VideoRequest;
import com.example.youtube.dto.VideoResponse;
import com.example.youtube.dto.VisitStatus;
import com.example.youtube.service.YoutubeVerificationService;
import com.example.youtube.service.YoutubeVisitService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/youtube")
public class YoutubeController {

    private final YoutubeVerificationService verificationService;
    private final YoutubeVisitService visitService;

    public YoutubeController(
            YoutubeVerificationService verificationService,
            YoutubeVisitService visitService
    ) {
        this.verificationService = verificationService;
        this.visitService = visitService;
    }

    @PostMapping("/verify")
    public VideoResponse verifyVideo(@Valid @RequestBody VideoRequest request) {
        return verificationService.verify(request.url());
    }

    /**
     * Endpoint cho UptimeRobot: GET /api/youtube/visit/{videoId}
     * Trả về ngay, việc truy cập video chạy nền. Response chứa kết quả của lần chạy trước.
     * Thêm ?wait=true để chờ chạy xong mới trả về (dùng khi test tay).
     */
    @GetMapping("/visit/{videoId}")
    public VisitStatus visit(
            @PathVariable("videoId") String videoId,
            @RequestParam(name = "wait", defaultValue = "false") boolean wait
    ) {
        return wait ? visitService.visitNow(videoId) : visitService.trigger(videoId);
    }

    /** Chỉ xem kết quả gần nhất, không kích hoạt lần truy cập mới. */
    @GetMapping("/visit/{videoId}/status")
    public VisitStatus visitStatus(@PathVariable("videoId") String videoId) {
        return visitService.status(videoId);
    }
}
