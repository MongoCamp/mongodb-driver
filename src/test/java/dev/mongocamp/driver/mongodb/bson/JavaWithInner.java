package dev.mongocamp.driver.mongodb.bson;

public class JavaWithInner {
    private final String label = "outer";

    public class Inner {
        private final int size;

        public Inner(int size) {
            this.size = size;
        }

        public String outerLabel() {
            return label;
        }
    }

    public Inner inner(int size) {
        return new Inner(size);
    }
}
