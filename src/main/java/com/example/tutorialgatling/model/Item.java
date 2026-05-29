package com.example.tutorialgatling.model;

import java.time.Instant;

/**
 * Entidad de dominio que representa un ítem en el "almacén" simulado.
 * Modela los campos típicos de un producto en un CRUD real.
 */
public record Item(
        String id,
        String name,
        String description,
        double price,
        String category,
        int stock,
        Instant createdAt,
        Instant updatedAt
) {}

