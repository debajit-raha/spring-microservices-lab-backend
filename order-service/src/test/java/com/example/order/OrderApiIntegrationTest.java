package com.example.order;

import com.example.order.client.UserClient;
import com.example.order.dto.response.OrderWithUserResponse;
import com.example.order.scheduler.DynamicScheduler;
import com.example.order.scheduler.OrderCleanupScheduler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full-stack integration test: controller -> service -> repository -> H2 DB.
 *
 * The dynamic scheduler is mocked out because at startup it queries the
 * cron_config table to compute the next trigger; an empty test DB would throw.
 * The Feign UserClient is mocked so no network / discovery is required.
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "eureka.client.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:orderdb;DB_CLOSE_DELAY=-1;MODE=PostgreSQL",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password="
})
class OrderApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private UserClient userClient;

    @MockBean
    private DynamicScheduler dynamicScheduler;

    @MockBean
    private OrderCleanupScheduler orderCleanupScheduler;

    private static final UUID USER_ID = UUID.randomUUID();

    private String createOrderAndGetId() throws Exception {
        String body = "{\"userId\":\"" + USER_ID + "\",\"product\":\"Widget\",\"amount\":12.50}";
        String json = mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(json);
        return node.get("id").asText();
    }

    @Test
    void createOrder_thenList_andGetWithUser() throws Exception {
        when(userClient.getUserById(any())).thenReturn(
                new OrderWithUserResponse.UserDto(USER_ID.toString(), "john", "john@example.com"));

        String orderId = createOrderAndGetId();

        mockMvc.perform(get("/api/v1/orders"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id=='" + orderId + "')]").exists());

        mockMvc.perform(get("/api/v1/orders/{id}/with-user", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.username").value("john"))
                .andExpect(jsonPath("$.order.id").value(orderId));
    }

    @Test
    void createOrder_validationFailure_returns400() throws Exception {
        String body = "{\"product\":\"\",\"amount\":0}";
        mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.userId").exists())
                .andExpect(jsonPath("$.fieldErrors.product").exists())
                .andExpect(jsonPath("$.fieldErrors.amount").exists());
    }

    @Test
    void getOrderWithUser_unknownOrder_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/orders/{id}/with-user", UUID.randomUUID()))
                .andExpect(status().isNotFound());
    }
}