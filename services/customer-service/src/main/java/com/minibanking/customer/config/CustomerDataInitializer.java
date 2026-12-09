package com.minibanking.customer.config;

import com.minibanking.customer.entity.Customer;
import com.minibanking.customer.repository.CustomerRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.UUID;

@Component
public class CustomerDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(CustomerDataInitializer.class);

    public static final UUID CUSTOMER1_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public static final UUID CUSTOMER2_USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000003");

    private final CustomerRepository customerRepository;

    public CustomerDataInitializer(CustomerRepository customerRepository) {
        this.customerRepository = customerRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (customerRepository.findByUserId(CUSTOMER1_USER_ID).isEmpty()) {
            customerRepository.save(Customer.builder()
                    .id(UUID.fromString("10000000-0000-0000-0000-000000000001"))
                    .userId(CUSTOMER1_USER_ID)
                    .customerCode("CIF20260001")
                    .nationalId("001099012345")
                    .fullName("Nguyễn Văn An")
                    .dateOfBirth(LocalDate.of(1999, 5, 15))
                    .phone("0901234567")
                    .email("an.nguyen@minibanking.local")
                    .address("Cầu Giấy, Hà Nội")
                    .kycStatus("VERIFIED")
                    .build());
            log.info("Seeded KYC profile for customer1 (Nguyễn Văn An)");
        }

        if (customerRepository.findByUserId(CUSTOMER2_USER_ID).isEmpty()) {
            customerRepository.save(Customer.builder()
                    .id(UUID.fromString("10000000-0000-0000-0000-000000000002"))
                    .userId(CUSTOMER2_USER_ID)
                    .customerCode("CIF20260002")
                    .nationalId("079198067890")
                    .fullName("Trần Thị Bình")
                    .dateOfBirth(LocalDate.of(1998, 10, 20))
                    .phone("0912345678")
                    .email("binh.tran@minibanking.local")
                    .address("Quận 1, TP. Hồ Chí Minh")
                    .kycStatus("VERIFIED")
                    .build());
            log.info("Seeded KYC profile for customer2 (Trần Thị Bình)");
        }
    }
}
