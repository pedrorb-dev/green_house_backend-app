package com.green.house.proyecto.green_house_backend_app.domain.service;

public class CommandRejectedException extends RuntimeException {

    public CommandRejectedException(String message) {
        super(message);
    }
}
