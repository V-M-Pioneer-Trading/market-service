package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * The history of one good at one market.
 *
 * @param lastSeenAt when the stored current price was read, or null when the good has none
 * @param truncated  whether older points were left out
 * @param points     oldest first
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PriceHistory(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String waypointSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String goodSymbol,
        Instant lastSeenAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<PricePoint> points) {
}
