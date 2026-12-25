package demo.orders;
import java.util.UUID;

public class OrderService {
    private final OrderValidator validator;
    private final OrderRepository orderRepository;
    public OrderService(OrderValidator validator, OrderRepository orderRepository) {
        this.validator = validator;
        this.orderRepository = orderRepository;
    }

    public Order createOrder(OrderRequest request) {
        validator.validate(request);
        Order order = new Order(UUID.randomUUID().toString(),
            request.customerId(), request.amount(), "CREATED");
        return orderRepository.save(order);
    }
}
