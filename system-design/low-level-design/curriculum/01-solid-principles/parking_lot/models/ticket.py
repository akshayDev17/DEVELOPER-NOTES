"""
Details of a Ticket
"""
from uuid import uuid4
from datetime import datetime

from models.vehicle import Vehicle
from models.slot import ParkingSlot

class Ticket:
    def __init__(self, vehicle: Vehicle, slot: ParkingSlot) -> None:
        self.ticket_id = str(uuid4())
        self.vehicle = vehicle
        self.slot = slot
        self.entry_time = datetime.now()
        self.exit_time = None   # set by bill_ticket(); None while the vehicle is still parked
        self.bill = None

    def bill_ticket(self) -> None:
        self.exit_time = datetime.now()
        self.bill = 50

    def print_ticket(self) -> None:
        """
        print the bill of the ticket in a semi-visual format
        """
        rule = "-" * 100
        exit_text = self.exit_time if self.exit_time is not None else "still parked"
        charge_text = self.bill if self.bill is not None else "pending"
        print(
            f"\tTicket: {self.ticket_id}\n"
            f"VEHICLE: {self.vehicle.license_plate}\n\n"
            f"{rule}\n"
            f"Entry: {self.entry_time}\n"
            f"Exit: {exit_text}\n\n"
            f"Charge: {charge_text}\n"
            f"{rule}"
        )
