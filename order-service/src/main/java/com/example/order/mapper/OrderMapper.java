package com.example.order.mapper;

import com.example.order.dto.request.CreateOrderRequest;
import com.example.order.dto.response.OrderResponse;
import com.example.order.entity.Order;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(
        componentModel = "spring",
        unmappedTargetPolicy = ReportingPolicy.ERROR
)
public interface OrderMapper {

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "status", ignore = true)      // Set by @PrePersist
    @Mapping(target = "createdAt", ignore = true)   // Set by @PrePersist
    Order toEntity(CreateOrderRequest request);

    OrderResponse toResponse(Order order);
}