package com.example.youtube.dto;

import jakarta.validation.constraints.NotBlank;

public record VideoRequest(
        @NotBlank(message = "YouTube URL không được để trống")
        String url
) {
}
