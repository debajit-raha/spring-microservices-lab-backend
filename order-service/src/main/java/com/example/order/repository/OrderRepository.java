package com.example.order.repository;

import com.example.order.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface OrderRepository extends JpaRepository<Order, UUID> {

    List<Order> findByUserId(UUID userId);

    List<Order> findByStatus(String status);

    List<Order> findByUserIdAndStatus(UUID userId, String status);

    long countByStatus(String status);

    boolean existsByIdAndUserId(UUID id, UUID userId);

    /**
     * Bulk-cancels orders that have remained in PENDING beyond the given cutoff.
     * Used by OrderCleanupScheduler (see Part 3).
     *
     * Returns the number of rows affected.
     */
    @Modifying
    @Transactional
    @Query("""
            UPDATE Order o
            SET o.status = 'CANCELLED'
            WHERE o.status = 'PENDING'
              AND o.createdAt < :cutoff
            """)
    int cancelStaleOrders(@Param("cutoff") Instant cutoff);
}