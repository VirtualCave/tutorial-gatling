package com.example.tutorialgatling.model;

import java.time.Instant;

/**
 * Domain entity representing an item in the simulated "warehouse".
 * Models the typical fields of a product in a real CRUD application.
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

