class PaymentProcessor {

    public void processPayment(String type, double amount) {

        if (type.equals("CREDIT_CARD")) {
            // process credit card
        }
        else if (type.equals("UPI")) {
            // process UPI
        }
        else if (type.equals("PAYPAL")) {
            // process PayPal
        }
        /*
        New requirement: bitcoin, makes you touch this paymentprocessor code,
        which should've not been the case.
        else if (type.equals("BITCOIN")) {
            // ...
        }
         */
    }
}