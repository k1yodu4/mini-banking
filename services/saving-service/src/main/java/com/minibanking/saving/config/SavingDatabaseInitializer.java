package com.minibanking.saving.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(1)
public class SavingDatabaseInitializer implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(SavingDatabaseInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    public SavingDatabaseInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("""
                ALTER TABLE saving.saving_deposits
                ALTER COLUMN saving_account_id DROP NOT NULL;
                """);
            jdbcTemplate.execute("""
                ALTER TABLE saving.saving_deposits
                ALTER COLUMN saving_account_number DROP NOT NULL;
                """);
            jdbcTemplate.execute("""
                ALTER TABLE saving.saving_deposits
                ALTER COLUMN open_idempotency_key TYPE VARCHAR(160);
                """);
            jdbcTemplate.execute("""
                UPDATE saving.saving_deposits
                SET saga_status = status
                WHERE saga_status IS NULL;
                """);
            jdbcTemplate.execute("""
                UPDATE saving.saving_deposits
                SET updated_at = COALESCE(settled_at, created_at, NOW())
                WHERE updated_at IS NULL;
                """);
            log.info("Synchronized saving.saving_deposits schema constraints for Distributed Saga State Machine");
        } catch (Exception e) {
            log.warn("Note synchronizing saving_deposits Saga schema constraints: {}", e.getMessage());
        }
    }
}
