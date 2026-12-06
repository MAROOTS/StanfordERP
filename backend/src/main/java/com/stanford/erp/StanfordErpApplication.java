package com.stanford.erp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class StanfordErpApplication {
    public static void main(String[] args) {
        SpringApplication.run(StanfordErpApplication.class, args);
    }
}