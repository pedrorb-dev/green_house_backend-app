package com.green.house.proyecto.green_house_backend_app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class GreenHouseBackendAppApplication {

	public static void main(String[] args) {
		SpringApplication.run(GreenHouseBackendAppApplication.class, args);
	}

}
