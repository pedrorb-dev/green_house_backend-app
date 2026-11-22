package com.green.house.proyecto.green_house_backend_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "greenhouse")
public record GreenhouseProperties(Cors cors, Mqtt mqtt, Influx influx, Simulator simulator) {

    public record Cors(List<String> allowedOriginPatterns) {}

    public record Mqtt(
        boolean enabled,
        String brokerUrl,
        String clientId,
        String telemetryTopic,
        String commandsTopic,
        int qos,
        int staleThresholdSec
    ) {}

    public record Influx(
        boolean enabled,
        String url,
        String token,
        String org,
        String bucket
    ) {}

    public record Simulator(boolean enabled) {}
}
