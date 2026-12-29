package com.minibanking.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CoreLedgerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CoreLedgerServiceApplication.class, args);
    }
}
