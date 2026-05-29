package com.example.tutorialgatling.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class CrudControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private static final String ITEM_JSON = """
            {"name":"Test Widget","description":"A test description","price":29.99,"category":"electronics","stock":100}
            """;

    @BeforeEach
    void cleanUp() throws Exception {
        mockMvc.perform(delete("/api/crud/items"))
                .andExpect(status().isNoContent());
    }

    @Test
    void shouldCreateAndRetrieveItem() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(ITEM_JSON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.name").value("Test Widget"))
                .andExpect(jsonPath("$.category").value("electronics"))
                .andExpect(jsonPath("$.price").value(29.99))
                .andExpect(jsonPath("$.stock").value(100))
                .andExpect(jsonPath("$.createdAt").exists())
                .andReturn();

        // Extrae el ID del item creado
        String body = result.getResponse().getContentAsString();
        String id = body.replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        mockMvc.perform(get("/api/crud/items/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.name").value("Test Widget"));
    }

    @Test
    void shouldUpdateItem() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(ITEM_JSON))
                .andExpect(status().isCreated())
                .andReturn();

        String id = result.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        String updatedJson = """
                {"name":"Updated Widget","description":"Updated desc","price":49.99,"category":"sports","stock":50}
                """;

        mockMvc.perform(put("/api/crud/items/" + id)
                        .contentType("application/json")
                        .content(updatedJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated Widget"))
                .andExpect(jsonPath("$.price").value(49.99))
                .andExpect(jsonPath("$.category").value("sports"))
                // updatedAt debe existir y no coincidir con createdAt (puede ser igual en test rápidos)
                .andExpect(jsonPath("$.updatedAt").exists());
    }

    @Test
    void shouldAdjustStock() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(ITEM_JSON))
                .andExpect(status().isCreated())
                .andReturn();

        String id = result.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        // +10 → 110
        mockMvc.perform(patch("/api/crud/items/" + id + "/stock?delta=10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(110));

        // -30 → 80
        mockMvc.perform(patch("/api/crud/items/" + id + "/stock?delta=-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(80));
    }

    @Test
    void shouldNotAllowNegativeStock() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(ITEM_JSON))
                .andExpect(status().isCreated())
                .andReturn();

        String id = result.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        // -999 sobre stock=100 → debe quedar en 0, nunca negativo
        mockMvc.perform(patch("/api/crud/items/" + id + "/stock?delta=-999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(0));
    }

    @Test
    void shouldDeleteItem() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(ITEM_JSON))
                .andExpect(status().isCreated())
                .andReturn();

        String id = result.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        mockMvc.perform(delete("/api/crud/items/" + id))
                .andExpect(status().isNoContent());

        // El ítem ya no debe existir
        mockMvc.perform(get("/api/crud/items/" + id))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404ForNonExistentItem() throws Exception {
        mockMvc.perform(get("/api/crud/items/non-existent-id"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn404WhenDeletingNonExistentItem() throws Exception {
        mockMvc.perform(delete("/api/crud/items/non-existent-id"))
                .andExpect(status().isNotFound());
    }

    @Test
    void shouldReturn400ForInvalidRequest() throws Exception {
        String invalidJson = """
                {"name":"","description":"desc","price":-1.0,"category":"electronics","stock":-5}
                """;

        mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content(invalidJson))
                .andExpect(status().isBadRequest());
    }

    @Test
    void shouldListItemsPaginated() throws Exception {
        // Crea varios ítems
        for (int i = 0; i < 5; i++) {
            String json = String.format(java.util.Locale.US,
                    "{\"name\":\"Item %d\",\"description\":\"Desc\",\"price\":%.2f,\"category\":\"books\",\"stock\":%d}",
                    i, 10.0 + i, 10 + i);
            mockMvc.perform(post("/api/crud/items")
                            .contentType("application/json")
                            .content(json))
                    .andExpect(status().isCreated());
        }

        mockMvc.perform(get("/api/crud/items?page=0&size=3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").isArray())
                .andExpect(jsonPath("$.totalItems").value(5))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    void shouldFilterListByCategory() throws Exception {
        mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content("{\"name\":\"Electronics Item\",\"description\":\"Desc\",\"price\":99.0,\"category\":\"electronics\",\"stock\":10}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/crud/items")
                        .contentType("application/json")
                        .content("{\"name\":\"Books Item\",\"description\":\"Desc\",\"price\":15.0,\"category\":\"books\",\"stock\":5}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/crud/items?category=electronics"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(1))
                .andExpect(jsonPath("$.content[0].category").value("electronics"));
    }

    @Test
    void shouldExposePoolStats() throws Exception {
        mockMvc.perform(get("/api/crud/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.db.poolSize").exists())
                .andExpect(jsonPath("$.db.availablePermits").exists())
                .andExpect(jsonPath("$.db.storedItems").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }
}


