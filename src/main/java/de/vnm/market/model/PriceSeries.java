package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * One good at one market.
 *
 * @param lastSeenAt when the stored current price was read, or null when the good has none
 * @param points     oldest first
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PriceSeries(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String waypointSymbol,
        Instant lastSeenAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PricePoint> points) {
}
