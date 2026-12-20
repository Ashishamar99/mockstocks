package com.mockstocks.marketdata.symbols;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The symbol list from {@code market.symbols} (seeded by Flyway), held in memory: 1,000 rows, never changes at runtime.
 * Search ranks symbol-prefix matches first, then symbol-substring matches, then name-substring matches.
 */
@Component
public class SymbolDirectory {

    private static final Logger log = LoggerFactory.getLogger(SymbolDirectory.class);

    private final List<SymbolDto> all;
    private final Map<String, SymbolDto> bySymbol;

    @Autowired
    public SymbolDirectory(JdbcTemplate jdbc) {
        this(jdbc.query("SELECT symbol, name FROM symbols ORDER BY symbol",
                (rs, i) -> new SymbolDto(rs.getString("symbol"), rs.getString("name"))));
        log.info("Loaded {} symbols", all.size());
    }

    SymbolDirectory(List<SymbolDto> symbols) {
        this.all = List.copyOf(symbols);
        this.bySymbol = all.stream().collect(Collectors.toUnmodifiableMap(SymbolDto::symbol, Function.identity()));
    }

    public List<SymbolDto> all() {
        return all;
    }

    public boolean contains(String symbol) {
        return bySymbol.containsKey(symbol);
    }

    public List<SymbolDto> search(String query, int limit) {
        String q = query.trim().toUpperCase(Locale.ROOT);
        List<SymbolDto> prefix = new ArrayList<>();
        List<SymbolDto> symbolContains = new ArrayList<>();
        List<SymbolDto> nameContains = new ArrayList<>();
        for (SymbolDto s : all) {
            if (s.symbol().startsWith(q)) {
                prefix.add(s);
            } else if (s.symbol().contains(q)) {
                symbolContains.add(s);
            } else if (s.name().toUpperCase(Locale.ROOT).contains(q)) {
                nameContains.add(s);
            }
        }
        List<SymbolDto> out = new ArrayList<>(prefix);
        out.addAll(symbolContains);
        out.addAll(nameContains);
        return out.size() > limit ? out.subList(0, limit) : out;
    }
}
