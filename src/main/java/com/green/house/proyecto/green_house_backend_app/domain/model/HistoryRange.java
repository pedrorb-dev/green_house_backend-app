package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.util.Optional;

public enum HistoryRange {
    ONE_HOUR("1h", "-1h", "1m"),
    SIX_HOURS("6h", "-6h", "5m"),
    TWENTY_FOUR_HOURS("24h", "-24h", "15m"),
    SEVEN_DAYS("7d", "-7d", "1h");

    private final String label;
    private final String start;
    private final String window;

    HistoryRange(String label, String start, String window) {
        this.label = label;
        this.start = start;
        this.window = window;
    }

    public String label() { return label; }
    public String start() { return start; }
    public String window() { return window; }

    public static Optional<HistoryRange> fromLabel(String label) {
        for (HistoryRange range : values()) {
            if (range.label.equals(label)) {
                return Optional.of(range);
            }
        }
        return Optional.empty();
    }
}
