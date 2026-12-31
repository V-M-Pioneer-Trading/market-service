package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/**
 * A good that is cheaper at one market than another pays for it.
 *
 * @param purchasePrice what a ship pays at the buying market
 * @param sellPrice     what a ship gets at the selling market
 * @param difference    {@code sellPrice - purchasePrice}, always above zero
 * @param buyReadAt     when the buying market's price was read
 * @param sellReadAt    when the selling market's price was read
 * @param distance      between the two waypoints, or null while the coordinates of one are unknown
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Opportunity(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String good,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String buyWaypointSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String sellWaypointSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int purchasePrice,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sellPrice,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int difference,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int buyTradeVolume,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sellTradeVolume,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant buyReadAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant sellReadAt,
        Double distance) {
}
