package demo.orders;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;

public class OrderRepository {
    private final Map<String, Order> orders = new ConcurrentHashMap<>();
    public Order save(Order order) {
        orders.put(order.id(), order);
        return order;
    }
}
