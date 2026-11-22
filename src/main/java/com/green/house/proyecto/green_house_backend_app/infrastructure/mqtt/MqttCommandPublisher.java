package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.port.CommandPublisher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.integration.support.MessageBuilder;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class MqttCommandPublisher implements CommandPublisher {

    private final JsonMapper jsonMapper;
    private final MessageChannel mqttOutboundChannel;

    public MqttCommandPublisher(
            JsonMapper jsonMapper,
            @Qualifier(MqttConfig.MQTT_OUTBOUND_CHANNEL) MessageChannel mqttOutboundChannel) {
        this.jsonMapper = jsonMapper;
        this.mqttOutboundChannel = mqttOutboundChannel;
    }

    @Override
    public void publish(CommandDTO command) {
        final byte[] payload;
        try {
            payload = jsonMapper.writeValueAsBytes(command);
        } catch (JacksonException e) {
            throw new MqttPublishException("No se pudo serializar el comando a JSON: " + command, e);
        }

        try {
            Message<byte[]> message = MessageBuilder.withPayload(payload).build();
            boolean sent = mqttOutboundChannel.send(message);
            if (!sent) {
                throw new MqttPublishException("El canal MQTT rechazó el mensaje del comando");
            }
        } catch (RuntimeException e) {
            throw new MqttPublishException("Error publicando comando en MQTT: " + command, e);
        }
    }
}
