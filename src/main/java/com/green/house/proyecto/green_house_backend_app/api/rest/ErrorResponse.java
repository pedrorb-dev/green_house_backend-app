package com.green.house.proyecto.green_house_backend_app.api.rest;

import java.time.Instant;

public record ErrorResponse(String error, String message, Instant timestamp) {}
