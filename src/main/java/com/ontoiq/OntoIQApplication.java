package com.ontoiq;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class OntoIQApplication {

    public static void main(String[] args) {
        SpringApplication.run(OntoIQApplication.class, args);
    }
}
