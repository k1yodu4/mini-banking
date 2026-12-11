package com.minibanking.saving.config;

import com.minibanking.saving.entity.SavingProduct;
import com.minibanking.saving.repository.SavingProductRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

@Component
public class SavingDataInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SavingDataInitializer.class);

    public static final BigDecimal DEFAULT_MIN_AMOUNT = new BigDecimal("10000.0000");       // 10,000 VND
    public static final BigDecimal DEFAULT_MAX_AMOUNT = new BigDecimal("5000000000.0000");  // 5,000,000,000 VND
    public static final BigDecimal DEFAULT_MULTIPLE = new BigDecimal("100.0000");           // Bội số 100 VND (47,500 hợp lệ!)

    private final SavingProductRepository productRepository;

    public SavingDataInitializer(SavingProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        upsertProduct("Tiết kiệm Kỳ hạn 1 Tháng", 1, "0.035000", "0.005000");
        upsertProduct("Tiết kiệm Kỳ hạn 3 Tháng", 3, "0.042000", "0.005000");
        upsertProduct("Tiết kiệm Kỳ hạn 6 Tháng", 6, "0.052000", "0.005000");
        upsertProduct("Tiết kiệm Kỳ hạn 12 Tháng", 12, "0.062000", "0.005000");
    }

    private void upsertProduct(String name, int months, String annualRate, String earlyRate) {
        Optional<SavingProduct> existingOpt = productRepository.findByTermMonths(months);
        if (existingOpt.isEmpty()) {
            productRepository.save(SavingProduct.builder()
                    .name(name)
                    .termMonths(months)
                    .annualInterestRate(new BigDecimal(annualRate))
                    .earlySettlementRate(new BigDecimal(earlyRate))
                    .minAmount(DEFAULT_MIN_AMOUNT)
                    .maxAmount(DEFAULT_MAX_AMOUNT)
                    .multipleAmount(DEFAULT_MULTIPLE)
                    .active(true)
                    .build());
            log.info("Seeded saving product: {} (min=10,000, max=5B, step=100)", name);
        } else {
            SavingProduct p = existingOpt.get();
            p.setMinAmount(DEFAULT_MIN_AMOUNT);
            p.setMaxAmount(DEFAULT_MAX_AMOUNT);
            p.setMultipleAmount(DEFAULT_MULTIPLE);
            productRepository.save(p);
        }
    }
}
