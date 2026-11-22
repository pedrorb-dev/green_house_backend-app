package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.InfluxDBClientFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class InfluxConfig {

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public InfluxDBClient influxDBClient(GreenhouseProperties properties) {
        GreenhouseProperties.Influx influx = properties.influx();
        return InfluxDBClientFactory.create(
            influx.url(),
            influx.token().toCharArray(),
            influx.org(),
            influx.bucket());
    }
}
