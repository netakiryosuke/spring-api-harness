package example.domain;

import example.infrastructure.*;
import java.util.*;

public record Order(OrderDao dao, List<String> ids) {}
