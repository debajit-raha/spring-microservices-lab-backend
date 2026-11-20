package com.example.batch.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;

@Entity
@Table(name = "customer_staging")
@Getter @Setter
@NoArgsConstructor @AllArgsConstructor
@Builder
public class CustomerStaging {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "full_name", nullable = false, length = 255)
    private String fullName;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(length = 50)
    private String phone;

    @Column(name = "imported_at", nullable = false)
    private Instant importedAt;

    @PrePersist
    void onCreate() {
        this.importedAt = Instant.now();
    }
}