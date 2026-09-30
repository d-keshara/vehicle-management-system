package com.lankaautocare.api.dto;

import org.springframework.data.domain.Page;

import java.util.List;

// Stable JSON shape for paged lists. Serializing Spring's Page directly is
// discouraged (its JSON structure isn't guaranteed across versions).
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(page.getContent(), page.getNumber(), page.getSize(),
                page.getTotalElements(), page.getTotalPages());
    }
}
