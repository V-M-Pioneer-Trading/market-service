package de.vnm.market.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * What a good is made from and what it is used for.
 *
 * @param known         false while no chain is stored: nothing is known, which is not "raw good"
 * @param systemSymbol  the asked system, or null
 * @param marketsStored how many markets of that system are stored; only they can be listed
 * @param truncated     whether the bounds on depth or size left goods out
 * @param goods         the asked good first, then everything it is made from, step by step, each once
 * @param usedFor       the goods made directly from the asked one; null while not known
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SupplyChain(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String goodSymbol,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean known,
        String systemSymbol,
        Integer marketsStored,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean truncated,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<SupplyChainGood> goods,
        List<SupplyChainGood> usedFor) {
}
