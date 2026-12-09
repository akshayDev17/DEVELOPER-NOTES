/**
 * Composite key (floor, number). The natural order is "floor first, then number", which is exactly
 * what a composite index on (floor, number) gives you in SQL. The record's equals/hashCode use both
 * fields, so they agree with compareTo (see OOP section 9 on the equals/hashCode contract).
 */
record SpotKey(int floor, int number) implements Comparable<SpotKey> {
    @Override
    public int compareTo(SpotKey other) {
        int byFloor = Integer.compare(floor, other.floor);
        return byFloor != 0 ? byFloor : Integer.compare(number, other.number);
    }
}
