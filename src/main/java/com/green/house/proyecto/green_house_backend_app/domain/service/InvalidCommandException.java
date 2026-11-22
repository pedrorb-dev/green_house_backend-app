package com.green.house.proyecto.green_house_backend_app.domain.service;

public class InvalidCommandException extends RuntimeException {

    public InvalidCommandException(String message) {
        super(message);
    }
}
