package com.minibanking.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class CoreLedgerServiceApplication {

    public static void main(String[] args) {
        // Must be set before java.net.http.HttpClient class is initialized so Basic auth works with HTTPS proxies
        System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        System.setProperty("jdk.http.auth.proxying.disabledSchemes", "");
        SpringApplication.run(CoreLedgerServiceApplication.class, args);
    }
}
