package example.domain;

import jakarta.validation.constraints.NotBlank;

public record Order(@NotBlank String id) {}
