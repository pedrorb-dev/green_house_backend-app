package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetGateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetLightPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetThresholds;
import com.green.house.proyecto.green_house_backend_app.domain.model.WaterPump;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MqttCommandPublisherTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    static Stream<Arguments> commandVariants() {
        return Stream.of(
            Arguments.of(new SetFanPwm(238), "SET_FAN_PWM"),
            Arguments.of(new SetLightPwm(128), "SET_LIGHT_PWM"),
            Arguments.of(new SetGateMode(GateMode.AUTO), "SET_GATE_MODE"),
            Arguments.of(new WaterPump(), "WATER_PUMP"),
            Arguments.of(new SetThresholds(65, 10), "SET_THRESHOLDS")
        );
    }

    private MqttCommandPublisher publisher(MessageChannel channel) {
        return new MqttCommandPublisher(jsonMapper, channel);
    }

    @ParameterizedTest
    @MethodSource("commandVariants")
    void publishesJsonWithTheExpectedType(CommandDTO command, String expectedType) {
        var channel = new CapturingChannel();

        publisher(channel).publish(command);

        String json = new String((byte[]) channel.last.getPayload(), StandardCharsets.UTF_8);
        JsonNode node = jsonMapper.readTree(json);
        assertAll(
            () -> assertEquals(expectedType, node.get("type").asText()),
            () -> assertEquals(command, jsonMapper.readValue(json, CommandDTO.class))
        );
    }

    @Test
    void aRejectingChannelRaisesMqttPublishException() {
        var channel = new CapturingChannel();
        channel.accept = false;

        assertThrows(MqttPublishException.class, () -> publisher(channel).publish(new WaterPump()));
    }

    @Test
    void aFailingChannelIsWrappedInMqttPublishException() {
        var channel = new FailingChannel();

        var exception = assertThrows(MqttPublishException.class,
            () -> publisher(channel).publish(new WaterPump()));

        assertInstanceOf(IllegalStateException.class, exception.getCause());
    }

    private static class CapturingChannel implements MessageChannel {

        private Message<?> last;
        private boolean accept = true;

        @Override
        public boolean send(Message<?> message) {
            if (!accept) {
                return false;
            }
            last = message;
            return true;
        }

        @Override
        public boolean send(Message<?> message, long timeout) {
            return send(message);
        }
    }

    private static final class FailingChannel implements MessageChannel {

        @Override
        public boolean send(Message<?> message) {
            throw new IllegalStateException("broker caído");
        }

        @Override
        public boolean send(Message<?> message, long timeout) {
            return send(message);
        }
    }
}
