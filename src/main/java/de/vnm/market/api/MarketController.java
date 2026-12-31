package de.vnm.market.api;

import de.vnm.market.auth.CallerAttributes;
import de.vnm.market.auth.Session;
import de.vnm.market.introspection.web.AllowPublic;
import de.vnm.market.model.Market;
import de.vnm.market.model.PriceHistory;
import de.vnm.market.model.SystemOpportunities;
import de.vnm.market.model.SystemMarkets;
import de.vnm.market.model.SystemPriceHistory;
import de.vnm.market.service.MarketService;
import de.vnm.market.service.OpportunityService;
import de.vnm.market.service.PriceHistoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/market/v1")
@Tag(name = "Market", description = "Market prices")
public class MarketController {

    private final MarketService markets;
    private final PriceHistoryService history;

    private final OpportunityService opportunities;

    public MarketController(MarketService markets, PriceHistoryService history, OpportunityService opportunities) {
        this.opportunities = opportunities;
        this.markets = markets;
        this.history = history;
    }

    @Operation(
            summary = "A waypoint's market",
            description = "A visitor gets the stored market at any age and never causes a game call. A "
                    + "signed-in caller gets the stored one if the game was asked within the last 60 seconds, "
                    + "else it is read live. `forceRefresh=true` always reads live. A live answer without "
                    + "prices has no `tradeGoods`; stored prices are not replaced by it.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The market",
                    content = @Content(mediaType = "application/json", schema = @Schema(implementation = Market.class))),
            @ApiResponse(responseCode = "400", description = "Malformed waypoint symbol", content = @Content),
            @ApiResponse(responseCode = "401", description = "Not stored and the caller is anonymous, or auth-service "
                    + "says a presented token is not active", content = @Content),
            @ApiResponse(responseCode = "404", description = "Waypoint has no marketplace", content = @Content),
            @ApiResponse(responseCode = "4XX", description = "Any other status st-gateway sent, relayed with its own "
                    + "message and its Retry-After / X-RateLimit-* headers", content = @Content),
            @ApiResponse(responseCode = "502", description = "st-gateway answered with something unreadable",
                    content = @Content),
            @ApiResponse(responseCode = "503", description = "The store or auth-service is unavailable, or relayed "
                    + "from st-gateway: no SpaceTraders credential configured", content = @Content),
            @ApiResponse(responseCode = "504", description = "st-gateway did not answer", content = @Content)
    })
    @AllowPublic
    @GetMapping("/waypoints/{symbol}/market")
    public Market market(
            @Parameter(description = "Waypoint symbol, e.g. X1-FQ86-B29")
            @PathVariable String symbol,
            @Parameter(description = "Read live from the game; needs a signed-in caller")
            @RequestParam(defaultValue = "false") boolean forceRefresh,
            @Parameter(hidden = true)
            @RequestAttribute(value = CallerAttributes.SESSION_ATTRIBUTE, required = false) Session session,
            @Parameter(hidden = true)
            @RequestAttribute(value = CallerAttributes.CALLER_AUTHORIZATION_ATTRIBUTE, required = false)
            String callerAuthorization) {
        return markets.market(symbol, session, forceRefresh, callerAuthorization);
    }

    @Operation(
            summary = "Every stored market of a system",
            description = "Stored data only, for everybody: never a game call. Sorted by waypoint symbol; "
                    + "empty when nothing is stored.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The stored markets",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = SystemMarkets.class))),
            @ApiResponse(responseCode = "400", description = "Malformed system symbol", content = @Content),
            @ApiResponse(responseCode = "401", description = "auth-service says a presented token is not active",
                    content = @Content),
            @ApiResponse(responseCode = "503", description = "The store or auth-service is unavailable",
                    content = @Content)
    })
    @AllowPublic
    @GetMapping("/systems/{systemSymbol}/markets")
    public SystemMarkets systemMarkets(
            @Parameter(description = "System symbol, e.g. X1-FQ86")
            @PathVariable String systemSymbol) {
        return markets.system(systemSymbol);
    }

    @Operation(
            summary = "The price history of a good at a market",
            description = "Stored data only, for everybody: never a game call. A point is written when a price "
                    + "changed, and points are kept until the game resets. Oldest first; the newest 1000 at "
                    + "most, and `truncated` says whether older ones were left out. `lastSeenAt` is when the "
                    + "stored current price was read, absent when none is stored. Empty when nothing is stored.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The history",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = PriceHistory.class))),
            @ApiResponse(responseCode = "400", description = "Malformed waypoint or good symbol",
                    content = @Content),
            @ApiResponse(responseCode = "401", description = "auth-service says a presented token is not active",
                    content = @Content),
            @ApiResponse(responseCode = "503", description = "The store or auth-service is unavailable",
                    content = @Content)
    })
    @AllowPublic
    @GetMapping("/waypoints/{symbol}/goods/{goodSymbol}/history")
    public PriceHistory priceHistory(
            @Parameter(description = "Waypoint symbol, e.g. X1-FQ86-B29")
            @PathVariable String symbol,
            @Parameter(description = "Trade good symbol, e.g. FUEL")
            @PathVariable String goodSymbol) {
        return history.atMarket(symbol, goodSymbol);
    }

    @Operation(
            summary = "The price history of a good across a system's markets",
            description = "Stored data only, for everybody: never a game call. For each market: its last point "
                    + "before `from` (the price in force at the start), then its points from `from` to `to`, "
                    + "oldest first. The window holds the newest 2000 points at most over all markets, and "
                    + "`truncated` says whether older ones were left out; the answer's `from` is then the time of "
                    + "the oldest kept one, and each market's price in force there is given. Markets are sorted by waypoint symbol; "
                    + "one with no point up to `to` is left out.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The history",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = SystemPriceHistory.class))),
            @ApiResponse(responseCode = "400", description = "Malformed system or good symbol, or window",
                    content = @Content),
            @ApiResponse(responseCode = "401", description = "auth-service says a presented token is not active",
                    content = @Content),
            @ApiResponse(responseCode = "503", description = "The store or auth-service is unavailable",
                    content = @Content)
    })
    @AllowPublic
    @GetMapping("/systems/{systemSymbol}/goods/{goodSymbol}/history")
    public SystemPriceHistory systemPriceHistory(
            @Parameter(description = "System symbol, e.g. X1-FQ86")
            @PathVariable String systemSymbol,
            @Parameter(description = "Trade good symbol, e.g. FUEL")
            @PathVariable String goodSymbol,
            @Parameter(description = "Start of the window, ISO-8601 instant; default 24 hours before `to`")
            @RequestParam(required = false) String from,
            @Parameter(description = "End of the window, ISO-8601 instant; default now")
            @RequestParam(required = false) String to) {
        return history.inSystem(systemSymbol, goodSymbol, from, to);
    }

    @Operation(
            summary = "The trade opportunities of a system",
            description = "Stored data only, for everybody: never a game call. A good bought where it is an "
                    + "`EXPORT` or `EXCHANGE` (at `purchasePrice`) and sold where it is an `IMPORT` or "
                    + "`EXCHANGE` (at `sellPrice`), with `difference` above zero. Largest difference first; "
                    + "`truncated` says whether the limit left some out. `buyReadAt` and `sellReadAt` say when "
                    + "the two prices were read: drop rows too old for you. `distance` is absent while the "
                    + "coordinates are unknown. Rows are recomputed when one of their two markets is read.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The opportunities",
                    content = @Content(mediaType = "application/json",
                            schema = @Schema(implementation = SystemOpportunities.class))),
            @ApiResponse(responseCode = "400", description = "Malformed system symbol or limit",
                    content = @Content),
            @ApiResponse(responseCode = "401", description = "auth-service says a presented token is not active",
                    content = @Content),
            @ApiResponse(responseCode = "503", description = "The store or auth-service is unavailable",
                    content = @Content)
    })
    @AllowPublic
    @GetMapping("/systems/{systemSymbol}/opportunities")
    public SystemOpportunities opportunities(
            @Parameter(description = "System symbol, e.g. X1-FQ86")
            @PathVariable String systemSymbol,
            @Parameter(description = "Most rows to answer, 1 to 1000")
            @RequestParam(defaultValue = "100") int limit) {
        return opportunities.inSystem(systemSymbol, limit);
    }
}
