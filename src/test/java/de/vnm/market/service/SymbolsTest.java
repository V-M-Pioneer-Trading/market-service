package de.vnm.market.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SymbolsTest {

    /** The refusal is logged: a symbol must not be able to start a log line of its own. */
    @ParameterizedTest
    @ValueSource(strings = {"X\nFAKE", "X\rFAKE", "X\u001bFAKE", "X\u0000FAKE", "X\u2028FAKE", "X\u0085FAKE"})
    void aSymbolWithAControlCharacterIsRefusedWithoutRepeatingIt(String symbol) {
        assertThatThrownBy(() -> Symbols.requireSystem(symbol))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid system symbol: X?FAKE");
    }

    @Test
    void anOrdinarySymbolPasses() {
        assertThat(Symbols.systemOf("X1-FQ86-B29")).isEqualTo("X1-FQ86");
    }
}
