package de.vnm.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** A good's price from {@code at} on: what a ship pays and what it gets. Written only on a change. */
public record PricePoint(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant at,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int purchasePrice,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sellPrice) {
}
