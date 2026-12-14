package com.safar.hotels;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@OpenAPIDefinition(info = @Info(title = "BhramanKaro Hotel Supply API", version = "v1"))
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class HotelSupplyServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(HotelSupplyServiceApplication.class, args);
    }
}
