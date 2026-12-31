package de.vnm.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * One good across the markets of a system over a window.
 *
 * @param from      where the window starts: the asked time, or the oldest kept point's when truncated
 * @param truncated whether older points were left out
 * @param markets   sorted by waypoint symbol; a market with no point up to {@code to} is left out
 */
public record SystemPriceHistory(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String systemSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String goodSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant from,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant to,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PriceSeries> markets) {
}
