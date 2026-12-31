package de.vnm.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** Every stored market of a system, sorted by waypoint symbol. */
public record SystemMarkets(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String systemSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Market> markets) {
}
