package com.green.house.proyecto.green_house_backend_app.domain.model;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CommandDTOContractTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    static Stream<Arguments> commandVariants() {
        return Stream.of(
            Arguments.of(new SetFanPwm(238), "SET_FAN_PWM"),
            Arguments.of(new SetLightPwm(128), "SET_LIGHT_PWM"),
            Arguments.of(new SetGateMode(GateMode.AUTO), "SET_GATE_MODE"),
            Arguments.of(new WaterPump(), "WATER_PUMP"),
            Arguments.of(new SetThresholds(65, 10), "SET_THRESHOLDS")
        );
    }

    @ParameterizedTest
    @MethodSource("commandVariants")
    void roundTripsEveryVariant(CommandDTO command, String expectedType) throws Exception {
        String json = mapper.writeValueAsString(command);
        JsonNode node = mapper.readTree(json);

        assertEquals(expectedType, node.get("type").asText());
        assertEquals(command, mapper.readValue(json, CommandDTO.class));
    }

    @Test
    void waterPumpRoundTripsEmptyPayload() throws Exception {
        String json = mapper.writeValueAsString(new WaterPump());

        assertEquals("{\"type\":\"WATER_PUMP\"}", json);
        assertEquals(new WaterPump(), mapper.readValue(json, CommandDTO.class));
        assertEquals(new WaterPump(), mapper.readValue("{\"type\":\"WATER_PUMP\"}", CommandDTO.class));
    }

    @Test
    void deserializesPayloadsFromReadmeContract() throws Exception {
        assertEquals(new SetFanPwm(238),
            mapper.readValue("{\"type\":\"SET_FAN_PWM\",\"value\":238}", CommandDTO.class));
        assertEquals(new SetLightPwm(128),
            mapper.readValue("{\"type\":\"SET_LIGHT_PWM\",\"value\":128}", CommandDTO.class));
        assertEquals(new SetGateMode(GateMode.AUTO),
            mapper.readValue("{\"type\":\"SET_GATE_MODE\",\"value\":\"AUTO\"}", CommandDTO.class));
        assertEquals(new SetThresholds(65, 10),
            mapper.readValue("{\"type\":\"SET_THRESHOLDS\",\"targetMoisturePct\":65,\"hysteresisPct\":10}",
                CommandDTO.class));
    }
}
