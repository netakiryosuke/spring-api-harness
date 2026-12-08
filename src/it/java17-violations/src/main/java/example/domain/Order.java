package example.domain;

import example.infrastructure.*;
import java.util.*;

public record Order(OrderDao dao, List<String> ids) {
    public String firstId() {
        var first = ids.get(0);
        return dao.findLabel(first);
    }
}
