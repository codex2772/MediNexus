package com.clinova;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Clinova platform spine. Bounded contexts are the {@code com.clinova.*} sub-packages, wired as
 * Spring Modulith application modules (ADR-0002/0011). {@code @EnableAsync} powers the async
 * {@code @ApplicationModuleListener} audit consumer.
 */
@SpringBootApplication
@EnableAsync
@EnableScheduling
public class ClinovaApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClinovaApplication.class, args);
    }
}
