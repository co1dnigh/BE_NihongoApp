package com.example.nihongo_app.cache;

import tools.jackson.databind.JsonNode;

public record OptionSnap(Long id, String text, String imageUrl, String audioUrl,
                         JsonNode metadataJson, Boolean correct, Integer orderIndex) {
}
