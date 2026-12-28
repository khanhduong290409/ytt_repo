package com.example.youtube.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

@Service
public class YoutubeMetadataService {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public YoutubeMetadataService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /** Tên video, tên kênh và link kênh (lấy từ oEmbed của YouTube). */
    public record VideoInfo(String title, String channelName, String channelUrl) {
    }

    public VideoInfo getVideoInfo(String videoId) {
        String videoUrl = "https://www.youtube.com/watch?v=" + videoId;
        String encodedUrl = URLEncoder.encode(videoUrl, StandardCharsets.UTF_8);
        URI endpoint = URI.create(
                "https://www.youtube.com/oembed?url=" + encodedUrl + "&format=json"
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(endpoint)
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", "Mozilla/5.0")
                .GET()
                .build();

        try {
            HttpResponse<String> response = httpClient.send(
                    request,
                    HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() != 200) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Không lấy được tiêu đề. Video có thể riêng tư, bị xóa hoặc không hỗ trợ oEmbed."
                );
            }

            JsonNode json = objectMapper.readTree(response.body());
            String title = json.path("title").asText("");

            if (title.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "YouTube không trả về tiêu đề video."
                );
            }

            String channelName = json.path("author_name").asText("");
            String channelUrl = json.path("author_url").asText("");
            return new VideoInfo(
                    title,
                    channelName.isBlank() ? null : channelName,
                    channelUrl.isBlank() ? null : channelUrl
            );
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Request lấy metadata bị gián đoạn."
            );
        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Không thể kết nối YouTube để lấy metadata."
            );
        }
    }
}
