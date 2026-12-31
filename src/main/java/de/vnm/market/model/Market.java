package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * A waypoint's market.
 *
 * @param readAt     when the game gave what is shown
 * @param tradeGoods the prices, or null when none is known (the game sends them only while one of
 *                   our ships is there); never empty
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Market(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String symbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant readAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TradeGood> imports,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TradeGood> exports,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<TradeGood> exchange,
        List<MarketTradeGood> tradeGoods) {

    public Market {
        tradeGoods = tradeGoods == null || tradeGoods.isEmpty() ? null : List.copyOf(tradeGoods);
    }
}
