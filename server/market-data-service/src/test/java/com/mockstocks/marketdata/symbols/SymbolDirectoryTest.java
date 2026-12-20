package com.mockstocks.marketdata.symbols;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SymbolDirectoryTest {

    private final SymbolDirectory directory = new SymbolDirectory(List.of(
            new SymbolDto("JIO", "Jio Platforms (demo)"),
            new SymbolDto("AJIOX", "Something Else"),
            new SymbolDto("TCS", "Jiotech Labs"),
            new SymbolDto("JIOF", "Jio Finance")));

    @Test
    void ranksSymbolPrefixThenSymbolSubstringThenName() {
        assertThat(directory.search("jio", 10)).extracting(SymbolDto::symbol)
                .containsExactly("JIO", "JIOF", "AJIOX", "TCS");
    }

    @Test
    void respectsLimit() {
        assertThat(directory.search("jio", 2)).extracting(SymbolDto::symbol).containsExactly("JIO", "JIOF");
    }

    @Test
    void noMatch() {
        assertThat(directory.search("zzz", 10)).isEmpty();
    }
}
