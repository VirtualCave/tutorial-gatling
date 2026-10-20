package com.example.tutorialgatling.model;

import java.util.List;

/**
 * Paginated result, similar to what Spring Data JPA returns for a Pageable query.
 * Lets the load simulation exercise pagination the way a real application would.
 */
public record PageResult<T>(
        List<T> content,
        int totalItems,
        int page,
        int size,
        int totalPages,
        boolean hasNext
) {
    public static <T> PageResult<T> of(List<T> allItems, int page, int size) {
        int safeSize = Math.max(1, size);
        int totalPages = (int) Math.ceil((double) allItems.size() / safeSize);
        int from = page * safeSize;
        List<T> content = (from >= allItems.size())
                ? List.of()
                : allItems.subList(from, Math.min(from + safeSize, allItems.size()));
        return new PageResult<>(content, allItems.size(), page, safeSize, totalPages, (page + 1) * safeSize < allItems.size());
    }
}

