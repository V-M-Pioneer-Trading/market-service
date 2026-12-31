package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** A good's price at a market: what a ship pays ({@code purchasePrice}) and gets ({@code sellPrice}). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MarketTradeGood(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String symbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String type,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int tradeVolume,
        String supply,
        String activity,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int purchasePrice,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int sellPrice) {
}
