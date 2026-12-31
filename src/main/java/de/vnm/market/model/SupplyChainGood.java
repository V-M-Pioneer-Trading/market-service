package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * One good of a supply chain.
 *
 * @param madeFrom   empty for a raw good; null while the chain is not known
 * @param exportedBy waypoints of the asked system whose stored market exports it; null without a system
 * @param importedBy the same for imports
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SupplyChainGood(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String symbol,
        List<String> madeFrom,
        List<String> exportedBy,
        List<String> importedBy) {
}
