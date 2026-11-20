package com.example.batch.processor;

import com.example.batch.dto.CustomerCsvRecord;
import com.example.batch.entity.CustomerStaging;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.stereotype.Component;

@Component
@Slf4j
public class CustomerItemProcessor implements ItemProcessor<CustomerCsvRecord, CustomerStaging> {

    @Override
    public CustomerStaging process(CustomerCsvRecord record) {
        // Validate email format
        if (record.getEmail() == null || !record.getEmail().contains("@")) {
            throw new IllegalArgumentException("Invalid email: " + record.getEmail());
        }

        // Transform: normalize name and trim email (Sanitization of data)
        CustomerStaging staging = new CustomerStaging();
        staging.setFullName(record.getFullName().trim());
        staging.setEmail(record.getEmail().trim().toLowerCase());
        staging.setPhone(record.getPhone() != null ? record.getPhone().trim() : null);

        return staging;
    }
}