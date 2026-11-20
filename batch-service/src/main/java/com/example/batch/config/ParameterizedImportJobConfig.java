package com.example.batch.config;

import com.example.batch.dto.CustomerCsvRecord;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.Job;
import org.springframework.batch.core.Step;
import org.springframework.batch.core.configuration.annotation.JobScope;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.item.file.FlatFileItemReader;
import org.springframework.batch.item.file.builder.FlatFileItemReaderBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.FileSystemResource;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
@RequiredArgsConstructor
public class ParameterizedImportJobConfig {

    private final JobRepository jobRepository;
    private final PlatformTransactionManager transactionManager;

    // Externalized CSV column names mapped automatically to String[]
    @Value("${app.customer.csv-names:fullName,email,phone}")
    private String[] csvNames;

    @Bean
    public Job parameterizedImportJob() {
        return new JobBuilder("parameterizedImportJob", jobRepository)
                .start(parameterizedImportStep(null, null))
                .build();
    }

    @Bean
    @JobScope
    public Step parameterizedImportStep(
            @Value("#{jobParameters['inputFile']}") String inputFile,
            @Value("#{jobParameters['batchDate']}") String batchDate) {

        return new StepBuilder("parameterizedImportStep", jobRepository)
                .<CustomerCsvRecord, CustomerCsvRecord>chunk(100, transactionManager)
                .reader(parameterizedReader(inputFile))
                .writer(items -> {
                    // In production, delegate to a proper ItemWriter
                    items.forEach(item -> { /* write logic */ });
                })
                .build();
    }

    @Bean
    @StepScope
    public FlatFileItemReader<CustomerCsvRecord> parameterizedReader(
            @Value("#{jobParameters['inputFile']}") String inputFile) {

        return new FlatFileItemReaderBuilder<CustomerCsvRecord>()
                .name("parameterizedReader")
                .resource(new FileSystemResource(inputFile))
                .delimited()
                .names(csvNames)
                .linesToSkip(1)
                .targetType(CustomerCsvRecord.class)
                .build();
    }
}