package example;

import static java.util.Objects.requireNonNull;

final class OrderFixture {
    java.lang.String id() {
        var value = "order";
        return requireNonNull(value);
    }
}
