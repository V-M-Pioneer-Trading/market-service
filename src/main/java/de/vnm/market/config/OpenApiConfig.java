package de.vnm.market.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.servers.Server;
import io.swagger.v3.oas.models.tags.Tag;
import java.util.Comparator;
import java.util.List;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * What {@code /api-docs} says about itself, fixed so the committed {@code openapi.json} is the
 * same bytes on every machine. The one server is {@code /}: left alone, springdoc writes the URL
 * of whatever request came first. Tags are sorted; maps already are, by a property.
 */
@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI marketOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("market-service")
                        .description("Prices, price history and trade opportunities of SpaceTraders markets")
                        .version("v1"))
                .servers(List.of(new Server().url("/")));
    }

    @Bean
    public OpenApiCustomizer sortedTags() {
        return openApi -> {
            List<Tag> tags = openApi.getTags();
            if (tags != null) {
                tags.sort(Comparator.comparing(Tag::getName));
            }
        };
    }
}
