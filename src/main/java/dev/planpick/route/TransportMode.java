package dev.planpick.route;

public enum TransportMode {
    WALK("도보"), TRANSIT("대중교통"), TAXI("택시");

    private final String label;

    TransportMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
