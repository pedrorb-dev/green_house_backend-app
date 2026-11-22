package com.green.house.proyecto.green_house_backend_app.domain.model;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelemetryDTOContractTest {

    private static final String CONTRACT_JSON = """
        {
          "temperatureC": 25.4,
          "humidityPct": 60.0,
          "dhtOk": true,
          "soilMoisturePct": 62.0,
          "soilRaw": 1520,
          "photoperiodState": "DAY",
          "secondsToPhotoperiodChange": 46800,
          "proximityDistanceCm": 25,
          "gateMode": "AUTO",
          "gateOpen": false,
          "fanActive": true,
          "fanPwm": 235,
          "lightPwm": 128,
          "pumpActive": false,
          "pumpCooldownRemainingSec": 0,
          "targetMoisturePct": 65,
          "hysteresisPct": 10
        }
        """;

    private static TelemetryDTO contractTelemetry() {
        return new TelemetryDTO(
            25.4, 60.0, true, 62.0, 1520,
            PhotoperiodState.DAY, 46800,
            25.0, GateMode.AUTO, false,
            true, 235, 128,
            false, 0, 65, 10
        );
    }

    @Test
    void serializesExactlyThe17ContractFields() throws Exception {
        var mapper = JsonMapper.builder().build();
        JsonNode actual = mapper.readTree(mapper.writeValueAsString(contractTelemetry()));
        JsonNode expected = mapper.readTree(CONTRACT_JSON);

        assertEquals(17, actual.size());

        for (String name : expected.propertyNames()) {
            assertTrue(actual.has(name), "Falta el campo del contrato: " + name);
        }

        assertAll(
            () -> assertEquals(25.4, actual.get("temperatureC").asDouble(), 1e-9),
            () -> assertEquals(60.0, actual.get("humidityPct").asDouble(), 1e-9),
            () -> assertTrue(actual.get("dhtOk").asBoolean()),
            () -> assertEquals(62.0, actual.get("soilMoisturePct").asDouble(), 1e-9),
            () -> assertEquals(1520, actual.get("soilRaw").asInt()),
            () -> assertEquals("DAY", actual.get("photoperiodState").asText()),
            () -> assertEquals(46800, actual.get("secondsToPhotoperiodChange").asInt()),
            () -> assertEquals(25.0, actual.get("proximityDistanceCm").asDouble(), 1e-9),
            () -> assertEquals("AUTO", actual.get("gateMode").asText()),
            () -> assertTrue(!actual.get("gateOpen").asBoolean()),
            () -> assertTrue(actual.get("fanActive").asBoolean()),
            () -> assertEquals(235, actual.get("fanPwm").asInt()),
            () -> assertEquals(128, actual.get("lightPwm").asInt()),
            () -> assertTrue(!actual.get("pumpActive").asBoolean()),
            () -> assertEquals(0, actual.get("pumpCooldownRemainingSec").asInt()),
            () -> assertEquals(65, actual.get("targetMoisturePct").asInt()),
            () -> assertEquals(10, actual.get("hysteresisPct").asInt())
        );
    }

    @Test
    void deserializesContractJson() throws Exception {
        var mapper = JsonMapper.builder().build();

        TelemetryDTO telemetry = mapper.readValue(CONTRACT_JSON, TelemetryDTO.class);

        assertEquals(contractTelemetry(), telemetry);
    }
}
