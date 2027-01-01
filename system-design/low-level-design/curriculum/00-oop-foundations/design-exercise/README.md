# Design exercise: solution

🔙 [Back to the exercise](../README.md#design-exercise)

> **Task.** A food-delivery app needs `Restaurant`, `MenuItem`, `Order`, `DeliveryPartner`, `Payment`. Payments can be card, UPI or wallet, and new methods will keep arriving.

These are one reasonable set of answers. A different answer is fine if the lifetime question backs it up.

---

## 1. Relationships

Ask each time: *if the first is deleted, does the second go with it?*

| Pair | Relationship | Why |
| :--- | :--- | :--- |
| `Restaurant`–`MenuItem` | Composition `*--` | delete the restaurant and its menu items mean nothing |
| `Order`–`MenuItem` | Association `-->` | the order only refers to the item; the item lives on when the order is gone |
| `Order`–`DeliveryPartner` | Association `-->` | assigned after the order is placed, can be swapped, outlives it |
| `Order`–`Payment` | Association `-->` | assumption: payment records are kept for accounting, even if an order is removed |

* The price on a past order must not change when the menu changes
  * so the order keeps its own line: item, quantity, price at order time
  * that `OrderLine` **is** composed by the order (`Order *-- OrderLine`)

```mermaid
classDiagram
    direction LR
    Restaurant *-- MenuItem
    Order *-- OrderLine
    OrderLine --> MenuItem
    Order --> DeliveryPartner
    Order --> Payment
```

---

## 2. `Payment`: interface or abstract class?

| Method | State it needs |
| :--- | :--- |
| Card | card token |
| UPI | UPI id |
| Wallet | balance |

* **Shared state:** none. **Shared code for paying:** none
* **So: interface.** A parent class would have nothing to give them
* A new method is a new class, and no existing class is edited

```python
from abc import ABC, abstractmethod

class PaymentMethod(ABC):
    @abstractmethod
    def pay(self, amount): ...                  # amount in paise

class Card(PaymentMethod):
    def __init__(self, token):
        self._token = token

    def pay(self, amount):
        return f"card charged {amount}"

class Upi(PaymentMethod):
    def __init__(self, upi_id):
        self._upi_id = upi_id

    def pay(self, amount):
        return f"UPI request of {amount} sent to {self._upi_id}"
```

---

## 3. The guarded field: wallet balance

* It must never be negative
* `debit()` is the one method that reduces it

```python
class Wallet(PaymentMethod):
    def __init__(self, balance):
        if balance < 0:
            raise ValueError("balance cannot be negative")
        self._balance = balance                 # private by convention in Python

    @property
    def balance(self):                          # read-only
        return self._balance

    def debit(self, amount):
        if amount <= 0:
            raise ValueError("amount must be positive")
        if amount > self._balance:
            raise ValueError("insufficient balance")
        self._balance -= amount

    def pay(self, amount):
        self.debit(amount)
        return f"wallet paid {amount}"

wallet = Wallet(500)
print(wallet.pay(200))                          # wallet paid 200
print(wallet.balance)                           # 300
```

* Two threads calling `debit()` at once can still both pass the check; that needs a lock

---

## 4. ADR: retrying failed payments

* **Context:** card payments sometimes fail and should be tried again. Later UPI will need the same
* **Tempting:** `class RetryingCard(Card)`, overriding `pay()`
* **Problem:** one subclass per method (`RetryingCard`, `RetryingUpi`, ...), each tied to how its parent is written inside
* **Decision:** one wrapper that holds any `PaymentMethod` ([composition over inheritance](../../02-composition-over-inheritance/README.md))
* **Cost:** the wrapper must forward every method of the interface

```python
class Retrying(PaymentMethod):
    def __init__(self, inner, attempts=3):
        self._inner = inner
        self._attempts = attempts

    def pay(self, amount):
        for attempt in range(1, self._attempts + 1):
            try:
                return self._inner.pay(amount)
            except ConnectionError:
                if attempt == self._attempts:
                    raise

print(Retrying(Card("tok_1")).pay(200))         # card charged 200
```

* Retrying a real payment needs an idempotency key, or one order can be charged twice
