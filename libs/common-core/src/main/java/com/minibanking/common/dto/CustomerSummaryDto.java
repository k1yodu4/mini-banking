package com.minibanking.common.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CustomerSummaryDto {
    private UUID id;
    private UUID userId;
    private String customerCode;
    private String nationalId;
    private String fullName;
    private LocalDate dateOfBirth;
    private String phone;
    private String email;
    private String address;
    private String kycStatus;
    private Double faceMatchScore;
    private boolean hasEncryptedMedia;
}
