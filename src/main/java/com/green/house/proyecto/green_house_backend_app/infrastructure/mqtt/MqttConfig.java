package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.integration.annotation.ServiceActivator;
import org.springframework.integration.channel.DirectChannel;
import org.springframework.integration.mqtt.core.DefaultMqttPahoClientFactory;
import org.springframework.integration.mqtt.core.MqttPahoClientFactory;
import org.springframework.integration.mqtt.inbound.MqttPahoMessageDrivenChannelAdapter;
import org.springframework.integration.mqtt.outbound.MqttPahoMessageHandler;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;

import java.time.Clock;

@Configuration
public class MqttConfig {

    public static final String MQTT_INPUT_CHANNEL = "mqttInputChannel";
    public static final String MQTT_OUTBOUND_CHANNEL = "mqttOutboundChannel";

    /** Reloj inyectable para que isOnline() sea determinista y testeable con Clock.fixed(...). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public MqttPahoClientFactory mqttClientFactory(GreenhouseProperties properties) {
        var options = new MqttConnectOptions();
        options.setServerURIs(new String[] { properties.mqtt().brokerUrl() });
        options.setCleanSession(true);       // MQTT v3.1.1
        options.setAutomaticReconnect(true); // reconexión automática gestionada por Paho

        var factory = new DefaultMqttPahoClientFactory();
        factory.setConnectionOptions(options);
        return factory;
    }

    @Bean
    public MessageChannel mqttInputChannel() {
        return new DirectChannel();
    }

    @Bean
    public MessageChannel mqttOutboundChannel() {
        return new DirectChannel();
    }

    @Bean
    public MqttPahoMessageDrivenChannelAdapter mqttInbound(
            MqttPahoClientFactory clientFactory, GreenhouseProperties properties) {
        var adapter = new MqttPahoMessageDrivenChannelAdapter(
                properties.mqtt().clientId(),
                clientFactory,
                properties.mqtt().telemetryTopic());
        adapter.setCompletionTimeout(5000);
        adapter.setQos(properties.mqtt().qos());
        adapter.setOutputChannel(mqttInputChannel());
        // DefaultPahoMessageConverter entrega el payload como String (payloadAsBytes=false por defecto).
        adapter.setAutoStartup(properties.mqtt().enabled()); // desactiva la conexión en tests sin broker
        return adapter;
    }

    @Bean
    @ServiceActivator(inputChannel = MQTT_OUTBOUND_CHANNEL,
            autoStartup = "${greenhouse.mqtt.enabled:true}")
    public MessageHandler mqttOutbound(
            MqttPahoClientFactory clientFactory, GreenhouseProperties properties) {
        var handler = new MqttPahoMessageHandler(
                properties.mqtt().clientId() + "-publisher", clientFactory);
        handler.setDefaultTopic(properties.mqtt().commandsTopic());
        handler.setDefaultQos(properties.mqtt().qos());
        handler.setAsync(false); // publicación síncrona: fallo de broker → excepción
        return handler;
    }
}
