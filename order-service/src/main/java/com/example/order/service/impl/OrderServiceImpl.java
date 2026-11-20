package com.example.order.service.impl;

import com.example.order.client.UserClient;
import com.example.order.dto.request.CreateOrderRequest;
import com.example.order.dto.response.OrderResponse;
import com.example.order.dto.response.OrderWithUserResponse;
import com.example.order.entity.Order;
import com.example.order.exception.ResourceNotFoundException;
import com.example.order.mapper.OrderMapper;
import com.example.order.repository.OrderRepository;
import com.example.order.service.OrderService;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrderServiceImpl implements OrderService {

    /** Statuses from which an order may still be cancelled. */
    private static final Set<String> CANCELLABLE_STATUSES = Set.of("PENDING", "CONFIRMED");

    private final OrderRepository orderRepository;
    private final OrderMapper orderMapper;
    private final UserClient userClient;

    // ── Create ────────────────────────────────────────────────
    @Override
    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        // Validate the user exists before persisting. If user-service returns 404,
        // Feign throws FeignException.NotFound, which the GlobalExceptionHandler
        // translates into a 404 for the caller. If user-service is down, Feign
        // throws a connectivity exception that becomes a 502.
        //
        // NOTE: This is a cross-service call inside a transaction. It holds a
        // database connection open for the duration of the HTTP request to
        // user-service. Under load, a slow user-service exhausts the connection
        // pool. If that becomes a problem, do the validation outside the
        // transaction or cache user existence locally.
        log.debug("Creating order for user {} product={}", request.userId(), request.product());

        userClient.getUserById(request.userId());

        Order order = orderMapper.toEntity(request);
        Order saved = orderRepository.save(order);

        log.info("Order created id={} userId={}", saved.getId(), saved.getUserId());
        return orderMapper.toResponse(saved);
    }

    // ── Read one ──────────────────────────────────────────────
    @Override
    @Transactional(readOnly = true)
    public OrderResponse getOrderById(UUID id) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
        return orderMapper.toResponse(order);
    }

    // ── Read all ──────────────────────────────────────────────
    @Override
    @Transactional(readOnly = true)
    public List<OrderResponse> getAllOrders() {
        return orderRepository.findAll().stream()
                .map(orderMapper::toResponse)
                .toList();
    }

    // ── Read one with enrichment from user-service ────────────
    @Override
    @Transactional(readOnly = true)
    public OrderWithUserResponse getOrderWithUser(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        OrderWithUserResponse.UserDto user = fetchUserSafely(order.getUserId());

        return new OrderWithUserResponse(orderMapper.toResponse(order), user);
    }

    // ── Cancel ────────────────────────────────────────────────
    @Override
    @Transactional
    public void cancelOrder(UUID orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        if (!CANCELLABLE_STATUSES.contains(order.getStatus())) {
            throw new IllegalArgumentException(
                    "Order cannot be cancelled from status: " + order.getStatus());
        }

        order.setStatus("CANCELLED");
        orderRepository.save(order);

        log.info("Order cancelled id={}", orderId);
    }

    // ── Helpers ───────────────────────────────────────────────
    /**
     * Calls user-service for user details. If the user was deleted after the
     * order was created, we return a placeholder rather than failing the whole
     * request — the order itself is still valid data.
     *
     * Whether to fail or degrade gracefully is a business decision. Returning
     * a placeholder keeps the orders endpoint usable when user-service is
     * flaky; failing hard surfaces the inconsistency immediately. Pick one
     * and document it.
     */
    private OrderWithUserResponse.UserDto fetchUserSafely(UUID userId) {
        try {
            return userClient.getUserById(userId);
        } catch (FeignException.NotFound ex) {
            log.warn("User {} referenced by order no longer exists in user-service", userId);
            return new OrderWithUserResponse.UserDto(
                    userId.toString(),
                    "[deleted user]",
                    null
            );
        }
    }
}