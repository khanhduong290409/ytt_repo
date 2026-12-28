package com.example.youtube.util;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;
import java.util.regex.Pattern;

public final class YoutubeUrlParser {

    private static final Set<String> ALLOWED_HOSTS = Set.of(
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com",
            "music.youtube.com",
            "youtu.be",
            "www.youtu.be"
    );

    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{11}$");

    private YoutubeUrlParser() {
    }

    public static String extractVideoId(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            throw new IllegalArgumentException("YouTube URL không được để trống.");
        }

        final URI uri;
        try {
            uri = new URI(rawUrl.trim());
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("URL không hợp lệ.");
        }

        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            throw new IllegalArgumentException("URL phải bắt đầu bằng http:// hoặc https://.");
        }

        String host = uri.getHost();
        if (host == null || !ALLOWED_HOSTS.contains(host.toLowerCase())) {
            throw new IllegalArgumentException("URL phải thuộc youtube.com hoặc youtu.be.");
        }

        String videoId = null;
        String path = uri.getPath() == null ? "" : uri.getPath();

        if (host.toLowerCase().endsWith("youtu.be")) {
            String[] parts = path.split("/");
            if (parts.length > 1) {
                videoId = parts[1];
            }
        } else if ("/watch".equals(path)) {
            videoId = queryParameter(uri.getRawQuery(), "v");
        } else {
            String[] parts = path.split("/");
            for (int i = 1; i < parts.length - 1; i++) {
                if (Set.of("shorts", "embed", "live").contains(parts[i])) {
                    videoId = parts[i + 1];
                    break;
                }
            }
        }

        if (videoId == null || !VIDEO_ID_PATTERN.matcher(videoId).matches()) {
            throw new IllegalArgumentException("Không tìm thấy Video ID hợp lệ trong URL.");
        }

        return videoId;
    }

    private static String queryParameter(String query, String key) {
        if (query == null || query.isBlank()) {
            return null;
        }

        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts.length == 2 && parts[0].equals(key)) {
                return parts[1];
            }
        }
        return null;
    }
}
