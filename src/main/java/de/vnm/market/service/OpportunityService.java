package de.vnm.market.service;

import de.vnm.market.model.Opportunity;
import de.vnm.market.model.Position;
import de.vnm.market.model.SystemOpportunities;
import de.vnm.market.repository.OpportunityRepository;
import de.vnm.market.repository.WaypointRepository;
import java.util.Map;
import org.springframework.stereotype.Service;

/** The read of the opportunities, stored only and for everybody: never a game call. */
@Service
public class OpportunityService {

    static final int MAX_LIMIT = 1000;

    private final OpportunityRepository opportunities;
    private final WaypointRepository waypoints;

    public OpportunityService(OpportunityRepository opportunities, WaypointRepository waypoints) {
        this.opportunities = opportunities;
        this.waypoints = waypoints;
    }

    public SystemOpportunities inSystem(String systemSymbol, int limit) {
        Symbols.requireSystem(systemSymbol);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("Invalid limit: expected 1 to " + MAX_LIMIT);
        }
        OpportunityRepository.Top top = opportunities.inSystem(systemSymbol, limit);
        Map<String, Position> positions = waypoints.inSystem(systemSymbol);
        return new SystemOpportunities(systemSymbol, top.truncated(), top.opportunities().stream()
                .map(row -> withDistance(row, positions.get(row.buyWaypointSymbol()),
                        positions.get(row.sellWaypointSymbol())))
                .toList());
    }

    private static Opportunity withDistance(Opportunity row, Position buy, Position sell) {
        if (buy == null || sell == null) {
            return row;
        }
        return new Opportunity(row.good(), row.buyWaypointSymbol(), row.sellWaypointSymbol(), row.purchasePrice(),
                row.sellPrice(), row.difference(), row.buyTradeVolume(), row.sellTradeVolume(), row.buyReadAt(),
                row.sellReadAt(), buy.distanceTo(sell));
    }
}
