package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.service.CommandRejectedException;
import com.green.house.proyecto.green_house_backend_app.domain.service.InvalidCommandException;
import com.green.house.proyecto.green_house_backend_app.domain.service.TelemetryNotAvailableException;
import com.green.house.proyecto.green_house_backend_app.infrastructure.influx.HistoryQueryException;
import com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt.MqttPublishException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("BAD_REQUEST", "Cuerpo JSON no legible o 'type' desconocido", Instant.now()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("VALIDATION_FAILED", "Error de validación de campos", Instant.now()));
    }

    @ExceptionHandler(TelemetryNotAvailableException.class)
    ResponseEntity<ErrorResponse> handleTelemetryNotAvailable(TelemetryNotAvailableException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ErrorResponse("TELEMETRY_NOT_AVAILABLE", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(InvalidCommandException.class)
    ResponseEntity<ErrorResponse> handleInvalidCommand(InvalidCommandException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("INVALID_COMMAND", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(CommandRejectedException.class)
    ResponseEntity<ErrorResponse> handleCommandRejected(CommandRejectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ErrorResponse("COMMAND_REJECTED", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(MqttPublishException.class)
    ResponseEntity<ErrorResponse> handleMqttPublish(MqttPublishException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(new ErrorResponse("MQTT_PUBLISH_ERROR", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(HistoryQueryException.class)
    ResponseEntity<ErrorResponse> handleHistoryQuery(HistoryQueryException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(new ErrorResponse("INFLUX_QUERY_ERROR", ex.getMessage(), Instant.now()));
    }
}
