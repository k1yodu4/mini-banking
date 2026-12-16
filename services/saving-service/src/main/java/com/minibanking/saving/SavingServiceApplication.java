package com.minibanking.saving;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class SavingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(SavingServiceApplication.class, args);
    }
}
