package de.vnm.market;

import com.fasterxml.jackson.core.util.DefaultIndenter;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.core.util.Separators;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.vnm.market.support.TestEnvironment;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Writes {@code openapi.json} in the repository root from the whole application context, through
 * MockMvc: no container and no external network (the store's address is a port nothing listens
 * on).
 *
 * <p>Not a test of anything. It is tagged {@code openapi}, which {@code ./gradlew test} excludes
 * and {@code ./gradlew openapi} runs alone; CI runs the latter and fails on any {@code git diff}
 * of the file. The file is re-printed here with LF line endings and a trailing newline, so the
 * bytes do not depend on the machine.
 */
@Tag("openapi")
@SpringBootTest
@AutoConfigureMockMvc
class OpenApiSpecWriter {

    @DynamicPropertySource
    static void environment(DynamicPropertyRegistry registry) {
        TestEnvironment.register(registry, "mongodb://127.0.0.1:" + TestEnvironment.closedPort());
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    @Test
    void writeSpec() throws Exception {
        String served = mvc.perform(get("/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        JsonNode spec = mapper.readTree(served);
        DefaultPrettyPrinter printer = new DefaultPrettyPrinter()
                .withSeparators(Separators.createDefaultInstance()
                        .withObjectFieldValueSpacing(Separators.Spacing.AFTER))
                .withObjectIndenter(new DefaultIndenter("  ", "\n"))
                .withArrayIndenter(new DefaultIndenter("  ", "\n"));
        String json = mapper.writer(printer).writeValueAsString(spec) + "\n";

        Path target = Path.of(System.getProperty("openapi.output", "openapi.json"));
        Files.writeString(target, json, StandardCharsets.UTF_8);
    }
}
