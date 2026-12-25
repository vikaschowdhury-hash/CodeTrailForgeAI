package demo.orders;
import java.math.BigDecimal;

public class OrderValidator {
    public void validate(OrderRequest request) {
        if (request == null || request.customerId() == null || request.customerId().isBlank())
            throw new IllegalArgumentException("Customer is required");
        if (request.amount() == null || request.amount().compareTo(BigDecimal.ZERO) <= 0)
            throw new IllegalArgumentException("Amount must be positive");
    }
}
