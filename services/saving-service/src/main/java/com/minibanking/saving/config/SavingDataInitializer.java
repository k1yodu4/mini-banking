package com.minibanking.saving.config;

import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.repository.SavingProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;

@Component
public class SavingDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SavingDataInitializer.class);

    private final SavingProductRepository productRepository;

    public SavingDataInitializer(SavingProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedProduct("Tiết kiệm Kỳ hạn 1 Tháng", 1, "0.035000", "0.005000", "1000000.0000");
        seedProduct("Tiết kiệm Kỳ hạn 3 Tháng", 3, "0.042000", "0.005000", "1000000.0000");
        seedProduct("Tiết kiệm Kỳ hạn 6 Tháng", 6, "0.052000", "0.005000", "1000000.0000");
        seedProduct("Tiết kiệm Kỳ hạn 12 Tháng", 12, "0.062000", "0.005000", "1000000.0000");
    }

    private void seedProduct(String name, int months, String annualRate, String earlyRate, String minAmount) {
        if (!productRepository.existsByTermMonths(months)) {
            productRepository.save(SavingProduct.builder()
                    .name(name)
                    .termMonths(months)
                    .annualInterestRate(new BigDecimal(annualRate))
                    .earlySettlementRate(new BigDecimal(earlyRate))
                    .minAmount(new BigDecimal(minAmount))
                    .active(true)
                    .build());
            log.info("Seeded saving product: {} ({}%/year)", name, new BigDecimal(annualRate).multiply(BigDecimal.valueOf(100)));
        }
    }
}
