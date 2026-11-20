package com.example.batch.dto;

import lombok.Data;

@Data
public class CustomerCsvRecord {
    private String fullName;
    private String email;
    private String phone;
}