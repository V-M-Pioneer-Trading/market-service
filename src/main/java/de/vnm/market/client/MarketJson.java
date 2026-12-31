package de.vnm.market.client;

import com.fasterxml.jackson.databind.JsonNode;
import de.vnm.market.exception.ApiException;
import de.vnm.market.model.Market;
import de.vnm.market.model.MarketTradeGood;
import de.vnm.market.model.TradeGood;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;

/** The game's market object as this service's {@link Market}. */
final class MarketJson {

    private MarketJson() {
    }

    /** A price or volume that is not a whole {@code int} is a 502: stored as 0 it would read as free. */
    static Market market(String waypointSymbol, JsonNode data, Instant readAt) {
        List<MarketTradeGood> prices = new ArrayList<>();
        for (JsonNode good : data.path("tradeGoods")) {
            prices.add(new MarketTradeGood(good.path("symbol").asText(), good.path("type").asText(),
                    number(good, "tradeVolume", waypointSymbol), good.path("supply").asText(null),
                    good.path("activity").asText(null), number(good, "purchasePrice", waypointSymbol),
                    number(good, "sellPrice", waypointSymbol)));
        }
        return new Market(waypointSymbol, readAt,
                goods(data, "imports"), goods(data, "exports"), goods(data, "exchange"), prices);
    }

    private static int number(JsonNode good, String field, String waypointSymbol) {
        JsonNode value = good.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY,
                    "market at " + waypointSymbol + " has a good without a whole number " + field);
        }
        return value.intValue();
    }

    private static List<TradeGood> goods(JsonNode data, String field) {
        List<TradeGood> goods = new ArrayList<>();
        data.path(field).forEach(good -> goods.add(new TradeGood(good.path("symbol").asText())));
        return goods;
    }
}
