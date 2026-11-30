package com.example.batch.processor;

import com.example.batch.dto.CustomerCsvRecord;
import com.example.batch.entity.CustomerStaging;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CustomerItemProcessorTest {

    private final CustomerItemProcessor processor = new CustomerItemProcessor();

    @Test
    void process_normalizesNameAndEmail() {
        CustomerCsvRecord record = new CustomerCsvRecord();
        record.setFullName("  John Doe  ");
        record.setEmail("  John.Doe@Example.COM  ");
        record.setPhone(" +1-555-0100 ");

        CustomerStaging result = processor.process(record);

        assertThat(result.getFullName()).isEqualTo("John Doe");
        assertThat(result.getEmail()).isEqualTo("john.doe@example.com");
        assertThat(result.getPhone()).isEqualTo("+1-555-0100");
    }

    @Test
    void process_nullPhone_allowed() {
        CustomerCsvRecord record = new CustomerCsvRecord();
        record.setFullName("Jane");
        record.setEmail("jane@example.com");
        record.setPhone(null);

        CustomerStaging result = processor.process(record);

        assertThat(result.getPhone()).isNull();
    }

    @Test
    void process_invalidEmail_throws() {
        CustomerCsvRecord record = new CustomerCsvRecord();
        record.setFullName("Bob");
        record.setEmail("not-an-email");

        assertThatThrownBy(() -> processor.process(record))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid email");
    }

    @Test
    void process_nullEmail_throws() {
        CustomerCsvRecord record = new CustomerCsvRecord();
        record.setFullName("Bob");
        record.setEmail(null);

        assertThatThrownBy(() -> processor.process(record))
                .isInstanceOf(IllegalArgumentException.class);
    }
}