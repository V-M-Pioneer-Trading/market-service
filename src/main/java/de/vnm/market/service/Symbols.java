package de.vnm.market.service;

import java.util.regex.Pattern;

/**
 * Parsing and validation for SpaceTraders symbols (navigation-service's). They arrive as path
 * variables and go out as upstream path segments, so every entry point validates here; an invalid
 * one is the caller's error ({@link IllegalArgumentException}, 400).
 */
final class Symbols {

    /** Whitespace and URL delimiters have no place in a symbol. */
    private static final Pattern ILLEGAL = Pattern.compile("[\\s/?#%\\\\]");

    private Symbols() {
    }

    /** The system a waypoint belongs to: {@code X1-FQ86-B29} is in {@code X1-FQ86}. */
    static String systemOf(String waypointSymbol) {
        requireWellFormed(waypointSymbol, "waypoint");
        int lastDash = waypointSymbol.lastIndexOf('-');
        if (lastDash <= 0) {
            throw new IllegalArgumentException(
                    "Invalid waypoint symbol (expected format SECTOR-SYSTEM-ID): " + waypointSymbol);
        }
        return waypointSymbol.substring(0, lastDash);
    }

    static String requireSystem(String systemSymbol) {
        requireWellFormed(systemSymbol, "system");
        return systemSymbol;
    }

    private static void requireWellFormed(String symbol, String kind) {
        if (symbol == null || symbol.isBlank() || ILLEGAL.matcher(symbol).find()) {
            throw new IllegalArgumentException("Invalid " + kind + " symbol: " + symbol);
        }
    }
}
