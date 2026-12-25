package demo.orders;
import java.math.BigDecimal;
public record OrderRequest(String customerId, BigDecimal amount) {}
