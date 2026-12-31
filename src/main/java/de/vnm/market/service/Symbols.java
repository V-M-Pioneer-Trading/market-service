package de.vnm.market.service;

import java.util.regex.Pattern;

/**
 * Parsing and validation for SpaceTraders symbols (navigation-service's). They arrive as path
 * variables and go out as upstream path segments, so every entry point validates here; an invalid
 * one is the caller's error ({@link IllegalArgumentException}, 400).
 */
final class Symbols {

    /** Characters that could break a log line. */
    private static final Pattern UNPRINTABLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

    /** Whitespace, URL delimiters and control characters have no place in a symbol. */
    private static final Pattern ILLEGAL = Pattern.compile("[\\s/?#%\\\\]|" + UNPRINTABLE.pattern());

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

    private static final Pattern GOOD = Pattern.compile("[A-Z0-9_]{1,64}");

    static void requireGood(String goodSymbol) {
        // The refused text is not repeated: the message is logged.
        if (!GOOD.matcher(goodSymbol).matches()) {
            throw new IllegalArgumentException("Invalid good symbol");
        }
    }

    static String requireSystem(String systemSymbol) {
        requireWellFormed(systemSymbol, "system");
        return systemSymbol;
    }

    private static void requireWellFormed(String symbol, String kind) {
        if (symbol == null || symbol.isBlank() || ILLEGAL.matcher(symbol).find()) {
            // The message is logged, so it never repeats such a character.
            throw new IllegalArgumentException("Invalid " + kind + " symbol: "
                    + (symbol == null ? null : UNPRINTABLE.matcher(symbol).replaceAll("?")));
        }
    }
}
