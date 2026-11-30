package com.example.order.service;

import com.example.order.client.UserClient;
import com.example.order.dto.request.CreateOrderRequest;
import com.example.order.dto.response.OrderResponse;
import com.example.order.dto.response.OrderWithUserResponse;
import com.example.order.entity.Order;
import com.example.order.exception.ResourceNotFoundException;
import com.example.order.mapper.OrderMapper;
import com.example.order.repository.OrderRepository;
import com.example.order.service.impl.OrderServiceImpl;
import feign.FeignException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceImplTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private OrderMapper orderMapper;

    @Mock
    private UserClient userClient;

    @InjectMocks
    private OrderServiceImpl orderService;

    private UUID orderId;
    private UUID userId;
    private Order order;
    private OrderResponse orderResponse;
    private OrderWithUserResponse.UserDto userDto;

    @BeforeEach
    void setUp() {
        orderId = UUID.randomUUID();
        userId = UUID.randomUUID();
        order = Order.builder()
                .id(orderId)
                .userId(userId)
                .product("Widget")
                .amount(new BigDecimal("9.99"))
                .status("PENDING")
                .createdAt(Instant.now())
                .build();
        orderResponse = new OrderResponse(orderId, userId, "Widget", new BigDecimal("9.99"), "PENDING", order.getCreatedAt());
        userDto = new OrderWithUserResponse.UserDto(userId.toString(), "john", "john@example.com");
    }

    @Test
    void createOrder_success_validatesUserFirst() {
        CreateOrderRequest req = new CreateOrderRequest(userId, "Widget", new BigDecimal("9.99"));
        when(userClient.getUserById(userId)).thenReturn(userDto);
        when(orderMapper.toEntity(req)).thenReturn(order);
        when(orderRepository.save(order)).thenReturn(order);
        when(orderMapper.toResponse(order)).thenReturn(orderResponse);

        OrderResponse result = orderService.createOrder(req);

        assertThat(result).isEqualTo(orderResponse);
        verify(userClient).getUserById(userId);
        verify(orderRepository).save(order);
    }

    @Test
    void createOrder_userMissing_propagatesFeignNotFound() {
        CreateOrderRequest req = new CreateOrderRequest(userId, "Widget", new BigDecimal("9.99"));
        FeignException.NotFound notFound = mock(FeignException.NotFound.class);
        when(userClient.getUserById(userId)).thenThrow(notFound);

        assertThatThrownBy(() -> orderService.createOrder(req))
                .isInstanceOf(FeignException.NotFound.class);

        verify(orderRepository, never()).save(any());
    }

    @Test
    void getOrderById_found() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(orderMapper.toResponse(order)).thenReturn(orderResponse);

        assertThat(orderService.getOrderById(orderId)).isEqualTo(orderResponse);
    }

    @Test
    void getOrderById_notFound_throws() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.getOrderById(orderId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void getAllOrders_returnsMapped() {
        when(orderRepository.findAll()).thenReturn(List.of(order));
        when(orderMapper.toResponse(order)).thenReturn(orderResponse);

        assertThat(orderService.getAllOrders()).containsExactly(orderResponse);
    }

    @Test
    void getOrderWithUser_enrichesWithUser() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(userClient.getUserById(userId)).thenReturn(userDto);
        when(orderMapper.toResponse(order)).thenReturn(orderResponse);

        OrderWithUserResponse result = orderService.getOrderWithUser(orderId);

        assertThat(result.order()).isEqualTo(orderResponse);
        assertThat(result.user().username()).isEqualTo("john");
    }

    @Test
    void getOrderWithUser_deletedUser_returnsPlaceholder() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        FeignException.NotFound notFound = mock(FeignException.NotFound.class);
        when(userClient.getUserById(userId)).thenThrow(notFound);
        when(orderMapper.toResponse(order)).thenReturn(orderResponse);

        OrderWithUserResponse result = orderService.getOrderWithUser(orderId);

        assertThat(result.user().username()).isEqualTo("[deleted user]");
    }

    @Test
    void cancelOrder_fromPending_setsCancelled() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        orderService.cancelOrder(orderId);

        assertThat(order.getStatus()).isEqualTo("CANCELLED");
        verify(orderRepository).save(order);
    }

    @Test
    void cancelOrder_fromNonCancellableStatus_throws() {
        order.setStatus("SHIPPED");
        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> orderService.cancelOrder(orderId))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be cancelled");

        verify(orderRepository, never()).save(any());
    }

    @Test
    void cancelOrder_notFound_throws() {
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.cancelOrder(orderId))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}