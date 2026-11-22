package com.green.house.proyecto.green_house_backend_app;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

@SpringBootTest
@TestPropertySource(properties = {
    "greenhouse.mqtt.enabled=false",
    "greenhouse.influx.enabled=false"
})
class GreenHouseBackendAppApplicationTests {

	@Test
	void contextLoads() {
	}

}
