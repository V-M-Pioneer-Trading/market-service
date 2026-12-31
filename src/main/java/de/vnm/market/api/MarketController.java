package de.vnm.market.api;

import de.vnm.market.auth.CallerAttributes;
import de.vnm.market.auth.Session;
import de.vnm.market.introspection.web.AllowPublic;
import de.vnm.market.model.Market;
import de.vnm.market.model.SystemMarkets;
import de.vnm.market.service.MarketService;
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

    public MarketController(MarketService markets) {
        this.markets = markets;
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
}
