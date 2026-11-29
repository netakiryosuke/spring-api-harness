package example;

import jakarta.persistence.EntityManager;
import jakarta.persistence.NamedNativeQuery;
import jakarta.persistence.NamedQuery;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

@NamedNativeQuery(name = "orders.native", query = "SELECT orders.id FROM orders")
@NamedQuery(name = "orders.jpql", query = "select o from Order o")
class Queries {
    static final String ORDER_IDS = "SELECT orders.id FROM orders";
    static final boolean NATIVE = true;

    void queries(JdbcClient client, JdbcTemplate template, JdbcOperations operations,
                 NamedParameterJdbcTemplate namedTemplate, NamedParameterJdbcOperations named, EntityManager em) {
        client.sql("""
                SELECT orders.id
                FROM orders
                WHERE orders.id = :id
                """).param("id", 42);
        template.queryForList("SELECT orders.id FROM orders WHERE orders.id = ?", 42);
        String orderSql = ORDER_IDS;
        operations.queryForList(orderSql);
        namedTemplate.queryForList("SELECT orders.id FROM orders WHERE orders.id = :id", java.util.Map.of("id", 42));
        named.queryForList("SELECT orders.id FROM orders WHERE orders.id = :id", java.util.Map.of("id", 42));
        operations.batchUpdate("UPDATE orders SET id = 1", "UPDATE orders SET id = 2");
        em.createNativeQuery("SELECT orders.id FROM orders WHERE orders.id = ?1");
        em.createQuery("select o from Order o");
        sql("select x.id from unrelated x");
    }

    void sql(String unrelatedText) {}

    @Query(value = "SELECT orders.id FROM orders", nativeQuery = NATIVE,
            countQuery = "SELECT COUNT(*) FROM orders")
    void springData() {}

    @NativeQuery("SELECT orders.id FROM orders")
    void nativeAnnotation() {}

    @Query("select o from Order o")
    void jpql() {}
}
