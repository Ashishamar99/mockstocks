package com.mockstocks.common.symbols;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The 1,000 tradable symbols, loaded from {@code symbols.csv} in this jar.
 * Shared by the exchange simulator, ingest validation, market-data seeding and user-service checks.
 */
public final class SymbolCatalog {

    private static final String RESOURCE = "/symbols.csv";

    private final Map<String, SymbolInfo> bySymbol;

    private SymbolCatalog(Map<String, SymbolInfo> bySymbol) {
        this.bySymbol = Collections.unmodifiableMap(bySymbol);
    }

    public static SymbolCatalog load() {
        try (InputStream in = SymbolCatalog.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException(RESOURCE + " not found on classpath");
            }
            Map<String, SymbolInfo> map = new LinkedHashMap<>();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split(",", 3);
                map.put(parts[0], new SymbolInfo(parts[0], parts[1], new BigDecimal(parts[2])));
            }
            return new SymbolCatalog(map);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public boolean contains(String symbol) {
        return bySymbol.containsKey(symbol);
    }

    public Optional<SymbolInfo> find(String symbol) {
        return Optional.ofNullable(bySymbol.get(symbol));
    }

    public List<SymbolInfo> all() {
        return new ArrayList<>(bySymbol.values());
    }

    public int size() {
        return bySymbol.size();
    }
}
