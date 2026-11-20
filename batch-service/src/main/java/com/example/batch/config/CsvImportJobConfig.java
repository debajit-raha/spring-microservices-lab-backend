package com.example.batch.config;

import com.example.batch.dto.CustomerCsvRecord;
import com.example.batch.entity.CustomerStaging;
import com.example.batch.processor.CustomerItemProcessor;
import jakarta.persistence.EntityManagerFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.database.JpaItemWriter;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@RequiredArgsConstructor
@Slf4j
public class CsvImportJobConfig {

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;
    private final EntityManagerFactory entityManagerFactory;
    private final CustomerItemProcessor customerItemProcessor;

    @Value("${app.customer.csv-path}")
    private String csvPath;

    @Bean
    public Job importCustomerJob() {
        return new JobBuilder("importCustomerJob", jobRepository)
                .start(importCustomerStep())
                .build();
    }

    @Bean
    public Step importCustomerStep() {
        return new StepBuilder("importCustomerStep", jobRepository)
                .<CustomerCsvRecord, CustomerStaging>chunk(100, transactionManager)
                .reader(csvReader())
                .processor(customerItemProcessor)
                .writer(jpaWriter())
                .faultTolerant()
                .skip(IllegalArgumentException.class)
                .skipLimit(50)
                .build();
    }

    @Bean
    public FlatFileItemReader<CustomerCsvRecord> csvReader() {
        log.info("CSV reader configured with path: {}", csvPath);
        return new FlatFileItemReaderBuilder<CustomerCsvRecord>()
                .name("csvReader")
                .resource(new FileSystemResource(csvPath))
                .delimited()
                .delimiter(",")
                .names("fullName", "email", "phone")
                .linesToSkip(1)
                .targetType(CustomerCsvRecord.class)
                .build();
    }

    @Bean
    public JpaItemWriter<CustomerStaging> jpaWriter() {
        JpaItemWriter<CustomerStaging> writer = new JpaItemWriter<>();
        writer.setEntityManagerFactory(entityManagerFactory);
        return writer;
    }
}