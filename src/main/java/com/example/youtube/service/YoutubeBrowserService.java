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
    private static final int MAX_RESULTS_TO_CHECK = 40;
    private static final int MAX_SCROLL_ROUNDS = 8;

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
        String step = "khởi động Playwright/Chromium";
        try (Playwright playwright = Playwright.create()) {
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
                                    "--mute-audio"
                            ))
            );

            try {
                BrowserContext context = browser.newContext(
                        new Browser.NewContextOptions()
                                .setLocale("vi-VN")
                                .setViewportSize(1365, 900)
                );

                // Không tải ảnh, video, font: chỉ cần đọc link và click, tiết kiệm nhiều RAM.
                context.route("**/*", route -> {
                    String type = route.request().resourceType();
                    if ("image".equals(type) || "media".equals(type) || "font".equals(type)) {
                        route.abort();
                    } else {
                        route.resume();
                    }
                });

                Page page = context.newPage();
                try {
                    page.setDefaultTimeout(20_000);
                    page.setDefaultNavigationTimeout(45_000);

                    step = "mở trang chủ YouTube";
                    log.info("Opening YouTube home page");
                    page.navigate(
                            "https://www.youtube.com/",
                            new Page.NavigateOptions()
                                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                                    .setTimeout(45_000)
                    );

                    step = "tìm ô tìm kiếm (có thể bị trang cookie/consent che)";
                    log.info("Waiting for search box");
                    Locator searchBox = page.locator("input[name='search_query']");
                    searchBox.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
                    searchBox.fill(title);
                    submitSearch(page, searchBox, title);

                    step = "chờ kết quả tìm kiếm cho \"" + title + "\"";
                    log.info("Searching for \"{}\"", title);
                    // Cách 1: tìm trong kết quả tìm kiếm theo tên video.
                    ScanResult scan = scanForVideo(page, videoId);
                    int count = scan.checked();
                    String via = "kết quả tìm kiếm";

                    // Cách 2: không thấy thì vào trang danh sách video của kênh và tìm ở đó.
                    if (!scan.found() && channelUrl != null) {
                        step = "mở trang video của kênh " + channelUrl;
                        String channelVideosUrl = channelUrl.replaceAll("/+$", "") + "/videos";
                        log.info("Not found in search ({} checked). Trying channel page {}", count, channelVideosUrl);
                        page.navigate(
                                channelVideosUrl,
                                new Page.NavigateOptions()
                                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                                        .setTimeout(45_000)
                        );
                        scan = scanForVideo(page, videoId);
                        count += scan.checked();
                        via = "trang kênh";
                    }

                    if (!scan.found()) {
                        return new BrowserResult(
                                true,
                                false,
                                false,
                                null,
                                null,
                                count,
                                "Không tìm thấy đúng video trong " + count
                                        + " video đã kiểm tra (kết quả tìm kiếm"
                                        + (channelUrl != null ? " + trang kênh" : "") + ")."
                        );
                    }

                    step = "click video và chờ trang xem video mở ra";
                    log.info("Target video found via {}. Clicking it.", via);
                    Locator target = page.locator(
                            "a#video-title[href*='" + videoId + "'], a[href*='/watch?v=" + videoId + "'], a[href*='/shorts/" + videoId + "']"
                    ).first();
                    target.scrollIntoViewIfNeeded();
                    target.click();

                    // YouTube là SPA; chờ URL chuyển sang trang watch rồi xác minh Video ID.
                    page.waitForFunction(
                            "id => window.location.href.includes('/watch') && " +
                                    "new URL(window.location.href).searchParams.get('v') === id",
                            videoId,
                            new Page.WaitForFunctionOptions().setTimeout(30_000)
                    );

                    page.waitForTimeout(2_000);

                    String accessedUrl = page.url();
                    String accessedId = extractIdSafely(accessedUrl);
                    if (!videoId.equals(accessedId)) {
                        return new BrowserResult(
                                true,
                                true,
                                false,
                                accessedUrl,
                                page.title(),
                                count,
                                "Đã click kết quả nhưng URL cuối cùng không khớp video yêu cầu."
                        );
                    }

                    return new BrowserResult(
                            true,
                            true,
                            true,
                            accessedUrl,
                            page.title(),
                            count,
                            "Đã tìm thấy đúng video qua " + via + " và truy cập trang video thành công."
                    );
                } catch (PlaywrightException exception) {
                    saveDebugScreenshot(page);
                    throw exception;
                } finally {
                    context.close();
                }
            } finally {
                browser.close();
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

    /**
     * Gửi tìm kiếm. YouTube đôi khi bỏ qua phím Enter khi JavaScript của trang chưa sẵn sàng,
     * nên thử lần lượt: Enter → bấm nút tìm kiếm → mở thẳng trang kết quả.
     */
    private void submitSearch(Page page, Locator searchBox, String title) {
        searchBox.press("Enter");
        if (waitForResultsPage(page)) {
            return;
        }

        log.info("Enter did not submit the search, clicking the search button");
        try {
            searchBox.fill(title);
            page.locator("button[aria-label='Search'], button[aria-label='Tìm kiếm'], " +
                    "#search-icon-legacy, button.ytSearchboxComponentSearchButton").first().click(
                    new Locator.ClickOptions().setTimeout(5_000));
        } catch (PlaywrightException ignored) {
            // Không tìm thấy nút: chuyển sang cách cuối cùng bên dưới.
        }
        if (waitForResultsPage(page)) {
            return;
        }

        log.info("Search button did not work either, opening the results page directly");
        page.navigate(
                "https://www.youtube.com/results?search_query="
                        + java.net.URLEncoder.encode(title, java.nio.charset.StandardCharsets.UTF_8),
                new Page.NavigateOptions()
                        .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                        .setTimeout(45_000)
        );
        log.info("After direct navigation, page url = {}", page.url());
    }

    /** Chờ tối đa ~5 giây và kiểm tra URL thật có đang ở trang kết quả không. */
    private boolean waitForResultsPage(Page page) {
        for (int i = 0; i < 10; i++) {
            page.waitForTimeout(500);
            if (page.url().contains("/results")) {
                // Chờ thêm chút để chắc YouTube không đưa ngược về trang chủ.
                page.waitForTimeout(1_000);
                boolean stillOnResults = page.url().contains("/results");
                log.info("Results page reached, still there after 1s = {} ({})", stillOnResults, page.url());
                return stillOnResults;
            }
        }
        log.info("Not on results page after 5s, page url = {}", page.url());
        return false;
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
