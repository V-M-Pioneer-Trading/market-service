package de.vnm.market.model;

/** Where a waypoint is in its system. */
public record Position(String symbol, int x, int y) {

    public double distanceTo(Position other) {
        return Math.hypot((double) x - other.x, (double) y - other.y);
    }
}
