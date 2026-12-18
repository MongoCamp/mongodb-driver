package dev.mongocamp.driver.mongodb.bson;

public class JavaWithStatic {
    public static final String CONSTANT = "constant";
    public static int counter = 3;
    private final String name;
    private final int size;

    public JavaWithStatic(String name, int size) {
        this.name = name;
        this.size = size;
    }
}
