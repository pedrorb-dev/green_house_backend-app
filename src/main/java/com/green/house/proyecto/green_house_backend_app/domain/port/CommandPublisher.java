package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;

public interface CommandPublisher {
    void publish(CommandDTO command);
}
