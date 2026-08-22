interface PaymentMethod {
    void pay(double amount);
}

class CreditCardPayment implements PaymentMethod {
    public void pay(double amount) {
        // credit card logic
    }
}

class UpiPayment implements PaymentMethod {
    public void pay(double amount) {
        // UPI logic
    }
}

class PaymentProcessor {

    public void processPayment(PaymentMethod method, double amount) {
        method.pay(amount);
    }
}

/*
NEW REQUIREMENT now no longer alters the PaymentProcessor code.
class BitcoinPayment implements PaymentMethod {
    public void pay(double amount) {
        // Bitcoin logic
    }
}
 */