package com.minibanking.audit.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class AuditSchemaMigration implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AuditSchemaMigration.class);
    private final JdbcTemplate jdbcTemplate;

    public AuditSchemaMigration(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute("ALTER TABLE IF EXISTS audit.audit_logs ALTER COLUMN description TYPE TEXT;");
            jdbcTemplate.execute("ALTER TABLE IF EXISTS audit.audit_logs ALTER COLUMN old_value TYPE TEXT;");
            jdbcTemplate.execute("ALTER TABLE IF EXISTS audit.audit_logs ALTER COLUMN new_value TYPE TEXT;");
            log.info("Verified audit.audit_logs TEXT columns");
        } catch (Exception e) {
            log.warn("Audit schema migration note: {}", e.getMessage());
        }
    }
}
