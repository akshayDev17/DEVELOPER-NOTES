/** A row of the in-memory "ticket table". Immutable, so it is safe to use as a value in an index. */
record Ticket(long id, String plate, int spotId, long entryEpochSec) {
    Ticket withPlate(String newPlate) {
        return new Ticket(id, newPlate, spotId, entryEpochSec);
    }
}
