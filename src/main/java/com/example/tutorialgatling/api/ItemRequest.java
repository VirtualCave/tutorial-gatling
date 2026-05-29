package com.example.tutorialgatling.api;

/**
 * DTO de entrada para crear o actualizar un ítem.
 * Refleja lo que enviaría un cliente en una app CRUD real.
 */
public record ItemRequest(
        String name,
        String description,
        double price,
        String category,
        int stock
) {}

