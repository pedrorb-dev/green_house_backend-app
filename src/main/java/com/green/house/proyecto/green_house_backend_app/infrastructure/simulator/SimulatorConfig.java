package com.green.house.proyecto.green_house_backend_app.infrastructure.simulator;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "greenhouse.simulator", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "greenhouse.mqtt", name = "enabled", havingValue = "true")
public class SimulatorConfig {

    @Bean
    public Esp32MqttSimulator esp32MqttSimulator(GreenhouseProperties properties) throws MqttException {
        return new Esp32MqttSimulator(properties);
    }
}
