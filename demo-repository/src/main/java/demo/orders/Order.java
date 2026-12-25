package demo.orders;
import java.math.BigDecimal;
public record Order(String id, String customerId, BigDecimal amount, String status) {}
