package vn.readit;

final class Voice {
    final String id;
    final String name;
    final String description;
    final String engineId;

    Voice(String id, String name, String description, String engineId) {
        this.id = id;
        this.name = name;
        this.description = description;
        this.engineId = engineId;
    }
}
