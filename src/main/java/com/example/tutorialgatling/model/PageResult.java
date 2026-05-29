package com.example.tutorialgatling.model;

import java.util.List;

/**
 * Resultado paginado, análogo a lo que devolvería Spring Data JPA con Pageable.
 * Permite que la simulación de carga ejercite la paginación como lo haría una app real.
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

