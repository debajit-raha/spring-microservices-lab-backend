package com.example.order.dto.response;

public record OrderWithUserResponse(
        OrderResponse order,
        UserDto user
) {
    public record UserDto(
            String id,
            String username,
            String email
    ) {}
}