package com.example.batch.repository;

import com.example.batch.entity.CustomerStaging;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CustomerStagingRepository extends JpaRepository<CustomerStaging, Long> {

    List<CustomerStaging> findAllByOrderByImportedAtDesc(Pageable pageable);
}