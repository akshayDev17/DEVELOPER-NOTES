# Phase 1 design exercise: solution

Back to the [module](../README.md#design-exercise). One reasonable answer, not the only one.

## 1. Principle, and what is not edited

| Requirement | Principle | Must not be edited |
| :--- | :--- | :--- |
| (a) EV spots with a surcharge | LSP and ISP | `ParkingLot` |
| (b) SMS, email or no receipt | DIP (and OCP for a new channel) | `ExitGate` |
| (c) hourly weekdays, flat weekends | OCP | the existing hourly rule |

## 2. Is `EvSpot` substitutable?

- **Yes, if** `assign(vehicle)` keeps the parent's contract
  - requires: the spot is free, and nothing more
  - guarantees: the spot is no longer free and holds that vehicle
  - raises: only what `ParkingSpot.assign` already raises (spot taken)
- **No, if** it accepts only electric vehicles
  - that is a stronger precondition
  - a petrol car handed a free `EvSpot` by the strategy would be refused
  - then `EvSpot` should not be a plain `ParkingSpot`: give strategies a way to ask which vehicles a spot accepts, and make it part of the parent's contract
- Charging goes behind `Chargeable`, not on `ParkingSpot`

## 3. The narrowest receipt interface

```python
class Notifier(Protocol):
    def notify(self, driver, message): ...

class NoReceipt:                                 # "nothing" is a notifier too
    def notify(self, driver, message): pass
```

- **Not in it:** phone numbers, email subjects, vendor retry settings, receipt layout
- `NoReceipt` is honest here: the contract is "do what this driver chose", so doing nothing keeps it

## 4. ADR: weekday and weekend pricing

- **Context:** pricing now has two behaviours that change for different reasons.
- **Decision:** `ExitGate` owns a `PricingRule` interface with `fee(hours)`. `Hourly` and `Flat` implement it. Start-up code creates them, and a small `ByDayOfWeek` rule holds both and picks one from the date of the stay.
- **Consequences:** a festival rate is a new class plus one line of wiring; the gate stays unchanged. The cost is one more layer to read, and a decision about stays that cross midnight, which `ByDayOfWeek` has to make explicit.
