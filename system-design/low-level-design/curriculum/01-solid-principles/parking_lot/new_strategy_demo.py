"""OCP demo on the existing parking lot: add a NEW slot-allocation strategy without editing
ParkingLot, ParkingFloor, ParkingSlot or NearestSlotStrategy.

Run from this folder:  python3 new_strategy_demo.py
"""
from models.floor import ParkingFloor
from models.slot import ParkingSlot
from models.vehicle import VehicleType
from services.parking_lot import ParkingLot
from services.parking_strategy import NearestSlotStrategy, SlotAllocationStrategy
from services.vehicle_factory import VehicleFactory


class FarthestSlotStrategy(SlotAllocationStrategy):
    """New requirement (e.g. keep the spots near the entrance free for visitors)."""

    def find_slot(self, floors, vehicle):
        free = [
            slot
            for floor in floors
            for slot in floor.slots
            if not slot.is_occupied and slot.slot_type == vehicle.vehicle_type
        ]
        return max(free, key=lambda slot: slot.distance_from_entry, default=None)


def build_floor() -> ParkingFloor:
    return ParkingFloor("F1", [ParkingSlot(f"S{i}", i, VehicleType.CAR) for i in range(1, 6)])


if __name__ == "__main__":
    car = VehicleFactory.create_vehicle("KA01AB1234", VehicleType.CAR)
    for strategy, expected_slot in ((NearestSlotStrategy(), "S1"), (FarthestSlotStrategy(), "S5")):
        lot = ParkingLot([build_floor()], strategy)
        ticket = lot.park(car)
        assert ticket.slot.slot_id == expected_slot, (type(strategy).__name__, ticket.slot.slot_id)
    print("new_strategy_demo: all checks passed")
