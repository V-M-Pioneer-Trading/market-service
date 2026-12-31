package de.vnm.market.model;

import io.swagger.v3.oas.annotations.media.Schema;

/** A good a market exports, imports or exchanges. */
public record TradeGood(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) String symbol) {
}
