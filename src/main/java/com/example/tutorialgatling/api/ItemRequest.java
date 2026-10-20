package com.example.tutorialgatling.api;

/**
 * Input DTO used to create or update an item.
 * Mirrors what a client would send to a real CRUD application.
 */
public record ItemRequest(
        String name,
        String description,
        double price,
        String category,
        int stock
) {}

