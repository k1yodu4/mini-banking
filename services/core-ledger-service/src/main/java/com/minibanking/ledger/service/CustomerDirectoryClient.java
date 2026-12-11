package com.minibanking.ledger.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minibanking.common.dto.ApiResponse;
import com.minibanking.common.dto.CustomerSummaryDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.*;

@Component
public class CustomerDirectoryClient {

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String internalSecret;

    public CustomerDirectoryClient(
            ObjectMapper objectMapper,
            @Value("${app.services.customer-url:http://localhost:8082}") String customerUrl,
            @Value("${app.internal.secret:MiniBankingInternalSecret2026}") String internalSecret) {
        this.objectMapper = objectMapper;
        this.internalSecret = internalSecret;
        this.restClient = RestClient.builder().baseUrl(customerUrl).build();
    }

    public CustomerSummaryDto findByCustomerId(UUID customerId) {
        if (customerId == null) return null;
        try {
            String raw = restClient.get()
                    .uri("/api/v1/internal/customers/" + customerId)
                    .header("X-Internal-Secret", internalSecret)
                    .retrieve()
                    .body(String.class);
            ApiResponse<CustomerSummaryDto> res = objectMapper.readValue(
                    raw, new TypeReference<ApiResponse<CustomerSummaryDto>>() {});
            return res.getData();
        } catch (Exception e) {
            return null;
        }
    }

    public CustomerSummaryDto findByUserId(UUID userId) {
        if (userId == null) return null;
        try {
            String raw = restClient.get()
                    .uri("/api/v1/internal/customers/by-user/" + userId)
                    .header("X-Internal-Secret", internalSecret)
                    .retrieve()
                    .body(String.class);
            ApiResponse<CustomerSummaryDto> res = objectMapper.readValue(
                    raw, new TypeReference<ApiResponse<CustomerSummaryDto>>() {});
            return res.getData();
        } catch (Exception e) {
            return null;
        }
    }

    public Map<UUID, CustomerSummaryDto> batchByCustomerIds(Collection<UUID> customerIds) {
        List<UUID> clean = customerIds == null ? List.of() : customerIds.stream().filter(Objects::nonNull).distinct().toList();
        if (clean.isEmpty()) return Map.of();
        try {
            String raw = restClient.post()
                    .uri("/api/v1/internal/customers/batch-by-ids")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .body(clean)
                    .retrieve()
                    .body(String.class);
            ApiResponse<Map<UUID, CustomerSummaryDto>> res = objectMapper.readValue(
                    raw, new TypeReference<ApiResponse<Map<UUID, CustomerSummaryDto>>>() {});
            return res.getData() != null ? res.getData() : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }

    public Map<UUID, CustomerSummaryDto> batchByUserIds(Collection<UUID> userIds) {
        List<UUID> clean = userIds == null ? List.of() : userIds.stream().filter(Objects::nonNull).distinct().toList();
        if (clean.isEmpty()) return Map.of();
        try {
            String raw = restClient.post()
                    .uri("/api/v1/internal/customers/batch-by-users")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("X-Internal-Secret", internalSecret)
                    .body(clean)
                    .retrieve()
                    .body(String.class);
            ApiResponse<Map<UUID, CustomerSummaryDto>> res = objectMapper.readValue(
                    raw, new TypeReference<ApiResponse<Map<UUID, CustomerSummaryDto>>>() {});
            return res.getData() != null ? res.getData() : Map.of();
        } catch (Exception e) {
            return Map.of();
        }
    }
}
