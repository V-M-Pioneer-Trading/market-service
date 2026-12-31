package de.vnm.market.model;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * The opportunities inside one system, the largest difference first.
 *
 * @param truncated whether the limit left some out
 */
public record SystemOpportunities(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String systemSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Opportunity> opportunities) {
}
