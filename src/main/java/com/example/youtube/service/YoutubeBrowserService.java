package com.example.youtube.service;

import com.example.youtube.util.YoutubeUrlParser;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.LoadState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import com.microsoft.playwright.options.WaitForSelectorState;
import com.microsoft.playwright.options.WaitUntilState;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Service
public class YoutubeBrowserService {

    private static final Logger log = LoggerFactory.getLogger(YoutubeBrowserService.class);
    // Dò tối đa 20 video mỗi trang (kết quả tìm kiếm / trang kênh): ít cuộn hơn, ít RAM hơn.
    private static final int MAX_RESULTS_TO_CHECK = 20;
    private static final int MAX_SCROLL_ROUNDS = 3;

    // Giới hạn một Chromium job tại một thời điểm để tránh làm cạn RAM.
    private final Semaphore browserSemaphore = new Semaphore(1);

    public BrowserResult searchAndOpen(String videoId, String title, String channelUrl) {
        boolean acquired = false;

        try {
            acquired = browserSemaphore.tryAcquire(30, TimeUnit.SECONDS);
            if (!acquired) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Browser đang xử lý yêu cầu khác. Vui lòng thử lại."
                );
            }

            return runBrowserFlow(videoId, title, channelUrl);

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Yêu cầu mở trình duyệt bị gián đoạn."
            );
        } finally {
            if (acquired) {
                browserSemaphore.release();
            }
        }
    }

    private BrowserResult runBrowserFlow(String videoId, String title, String channelUrl) {
        try (Playwright playwright = Playwright.create()) {
            // Cách 1: mở thẳng trang kết quả tìm kiếm (giống hệt gõ tên vào ô search rồi Enter).
            log.info("Searching for \"{}\"", title);
            String searchUrl = "https://www.youtube.com/results?search_query="
                    + java.net.URLEncoder.encode(title, java.nio.charset.StandardCharsets.UTF_8);
            Attempt search = attempt(playwright, videoId, searchUrl, "kết quả tìm kiếm", 0);
            if (search.result() != null) {
                return search.result();
            }
            int checked = search.checked();

            // Cách 2: không thấy thì mở trang danh sách video của kênh, bằng một Chromium MỚI
            // (Chromium cũ đã tắt hẳn, nên không cộng dồn RAM của hai trang).
            if (channelUrl != null) {
                String channelVideosUrl = channelUrl.replaceAll("/+$", "") + "/videos";
                log.info("Not found in search ({} checked). Trying channel page {} with a fresh Chromium",
                        checked, channelVideosUrl);
                Attempt channel = attempt(playwright, videoId, channelVideosUrl, "trang kênh", checked);
                if (channel.result() != null) {
                    return channel.result();
                }
                checked += channel.checked();
            }

            return new BrowserResult(
                    true,
                    false,
                    false,
                    null,
                    null,
                    checked,
                    "Không tìm thấy đúng video trong " + checked
                            + " video đã kiểm tra (kết quả tìm kiếm"
                            + (channelUrl != null ? " + trang kênh" : "") + ")."
            );
        } catch (PlaywrightException exception) {
            log.warn("Playwright failed to start: {}", exception.getMessage());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Không khởi động được Playwright. Chi tiết: " + exception.getMessage()
            );
        }
    }

    /** Kết quả một lần thử: result != null nghĩa là đã tìm thấy và click (thành công hoặc không). */
    private record Attempt(BrowserResult result, int checked) {
    }

    /**
     * Mở một Chromium riêng, vào {@code url}, tìm video và click nếu thấy, rồi tắt hẳn Chromium.
     */
    private Attempt attempt(Playwright playwright, String videoId, String url, String via, int previouslyChecked) {
        String step = "khởi động Chromium cho " + via;
        try {
            Browser browser = playwright.chromium().launch(
                    new BrowserType.LaunchOptions()
                            .setHeadless(true)
                            .setArgs(java.util.List.of(
                                    "--no-sandbox",
                                    "--disable-dev-shm-usage",
                                    // Giảm RAM/CPU cho máy chủ nhỏ (Render free 512MB).
                                    "--disable-gpu",
                                    "--disable-extensions",
                                    "--disable-background-networking",
                                    "--renderer-process-limit=1",
                                    // Gộp mọi thứ vào một tiến trình: bớt vài chục MB mỗi tiến trình phụ.
                                    "--single-process",
                                    "--no-zygote",
                                    "--mute-audio"
                            ))
            );

            try {
                BrowserContext context = browser.newContext(
                        new Browser.NewContextOptions()
                                .setLocale("vi-VN")
                                .setViewportSize(1280, 720)
                );

                // Không tải ảnh, video, font: chỉ cần đọc link và click, tiết kiệm nhiều RAM.
                // Chặn luôn script quảng cáo/theo dõi: rất nặng mà không cần cho việc tìm và click video.
                context.route("**/*", route -> {
                    String type = route.request().resourceType();
                    String requestUrl = route.request().url();
                    if ("image".equals(type) || "media".equals(type) || "font".equals(type)
                            || isAdOrTracking(requestUrl)) {
                        route.abort();
                    } else {
                        route.resume();
                    }
                });

                Page page = context.newPage();
                try {
                    // Máy chủ CPU yếu: cho mỗi thao tác thêm thời gian.
                    page.setDefaultTimeout(60_000);
                    page.setDefaultNavigationTimeout(60_000);

                    step = "mở " + via + " (" + url + ")";
                    page.navigate(
                            url,
                            new Page.NavigateOptions()
                                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                                    .setTimeout(60_000)
                    );

                    step = "đọc danh sách video ở " + via;
                    ScanResult scan = scanForVideo(page, videoId);
                    if (!scan.found()) {
                        return new Attempt(null, scan.checked());
                    }
                    int count = previouslyChecked + scan.checked();

                    step = "click video và chờ trang xem video mở ra";
                    log.info("Target video found via {}. Clicking it.", via);
                    Locator target = page.locator(
                            "a#video-title[href*='" + videoId + "'], a[href*='/watch?v=" + videoId + "'], a[href*='/shorts/" + videoId + "']"
                    ).first();
                    target.scrollIntoViewIfNeeded();
                    // Bấm xong đi tiếp ngay, không chờ trang mới tải xong: trên máy chủ CPU yếu
                    // trang xem video có thể tải >20s. Bước dưới tự chờ URL đổi sang watch?v=...
                    target.click(new Locator.ClickOptions().setNoWaitAfter(true).setTimeout(60_000));

                    // YouTube là SPA; chờ URL chuyển sang trang watch rồi xác minh Video ID.
                    step = "chờ trang xem video mở ra sau khi click";
                    page.waitForFunction(
                            "id => window.location.href.includes('/watch') && " +
                                    "new URL(window.location.href).searchParams.get('v') === id",
                            videoId,
                            new Page.WaitForFunctionOptions().setTimeout(60_000)
                    );

                    page.waitForTimeout(2_000);

                    String accessedUrl = page.url();
                    String accessedId = extractIdSafely(accessedUrl);
                    if (!videoId.equals(accessedId)) {
                        return new Attempt(new BrowserResult(
                                true,
                                true,
                                false,
                                accessedUrl,
                                page.title(),
                                count,
                                "Đã click kết quả nhưng URL cuối cùng không khớp video yêu cầu."
                        ), count);
                    }

                    return new Attempt(new BrowserResult(
                            true,
                            true,
                            true,
                            accessedUrl,
                            page.title(),
                            count,
                            "Đã tìm thấy đúng video qua " + via + " và truy cập trang video thành công."
                    ), count);
                } catch (PlaywrightException exception) {
                    saveDebugScreenshot(page);
                    throw exception;
                }
            } finally {
                // Tắt hẳn Chromium: trả lại toàn bộ RAM trước lần thử tiếp theo.
                try {
                    browser.close();
                } catch (PlaywrightException ignored) {
                    // Chromium có thể đã tự thoát; không sao.
                }
            }

        } catch (PlaywrightException exception) {
            String detail = exception.getMessage() == null
                    ? exception.getClass().getSimpleName()
                    : exception.getMessage().lines().findFirst().orElse("");
            log.warn("Playwright failed at step [{}]: {}", step, exception.getMessage());
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Lỗi ở bước: " + step + ". Chi tiết: " + detail
            );
        }
    }

    private record ScanResult(boolean found, int checked) {
    }

    private static final java.util.List<String> AD_OR_TRACKING_PATTERNS = java.util.List.of(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "google-analytics.com",
            "googletagmanager.com",
            "/pagead/",
            "/ptracking",
            "/api/stats/",
            "/youtubei/v1/log_event",
            "play.google.com/log"
    );

    private static boolean isAdOrTracking(String url) {
        for (String pattern : AD_OR_TRACKING_PATTERNS) {
            if (url.contains(pattern)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Đọc mọi link video trên trang hiện tại (kết quả tìm kiếm hoặc trang kênh).
     * YouTube tải danh sách dần dần, nên nếu chưa thấy video thì cuộn xuống để tải thêm.
     */
    private ScanResult scanForVideo(Page page, String videoId) {
        Locator links = page.locator("a[href*='/watch?v='], a[href*='/shorts/']");
        links.first().waitFor(
                new Locator.WaitForOptions()
                        .setState(WaitForSelectorState.ATTACHED)
                        .setTimeout(30_000)
        );

        java.util.Set<String> seenIds = new java.util.LinkedHashSet<>();
        for (int round = 0; round < MAX_SCROLL_ROUNDS; round++) {
            page.waitForTimeout(1_500);

            @SuppressWarnings("unchecked")
            java.util.List<String> hrefs = (java.util.List<String>) links.evaluateAll(
                    "els => els.map(e => e.getAttribute('href'))"
            );
            for (String href : hrefs) {
                if (href == null || href.isBlank()) {
                    continue;
                }
                String candidateId = extractIdSafely(href);
                if (candidateId == null) {
                    continue;
                }
                // Dừng đúng ở giới hạn: không xét quá MAX_RESULTS_TO_CHECK video khác nhau.
                if (!seenIds.contains(candidateId) && seenIds.size() >= MAX_RESULTS_TO_CHECK) {
                    break;
                }
                seenIds.add(candidateId);
                if (videoId.equals(candidateId)) {
                    log.info("Scroll round {}: found target after {} distinct videos", round + 1, seenIds.size());
                    return new ScanResult(true, seenIds.size());
                }
            }

            log.info("Scroll round {}: {} distinct videos seen, not found yet", round + 1, seenIds.size());
            if (seenIds.size() >= MAX_RESULTS_TO_CHECK) {
                break;
            }
            page.mouse().wheel(0, 4_000);
        }
        return new ScanResult(false, seenIds.size());
    }

    /** Lưu ảnh chụp trang lúc lỗi vào thư mục tạm để xem YouTube thực sự hiển thị gì. */
    private void saveDebugScreenshot(Page page) {
        try {
            java.nio.file.Path file = java.nio.file.Path.of(
                    System.getProperty("java.io.tmpdir"), "youtube-fail.png");
            page.screenshot(new Page.ScreenshotOptions().setPath(file).setFullPage(false));
            log.warn("Saved failure screenshot to {} (page url: {})", file, page.url());
        } catch (Exception ignored) {
            // Chụp ảnh chỉ để debug, không được làm hỏng luồng xử lý lỗi chính.
        }
    }

    private String extractIdSafely(String url) {
        try {
            if (url.startsWith("/")) {
                url = "https://www.youtube.com" + url;
            }
            return YoutubeUrlParser.extractVideoId(url);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    public record BrowserResult(
            boolean searchCompleted,
            boolean videoFound,
            boolean videoAccessed,
            String accessedUrl,
            String browserPageTitle,
            int searchResultsChecked,
            String message
    ) {
    }
}
