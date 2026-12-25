package demo.orders;
/** Illustrative entry point for POST /orders. */
public class OrderController {
    private final OrderService orderService;
    public OrderController(OrderService orderService) { this.orderService = orderService; }
    public Order createOrder(OrderRequest request) {
        return orderService.createOrder(request);
    }
}
