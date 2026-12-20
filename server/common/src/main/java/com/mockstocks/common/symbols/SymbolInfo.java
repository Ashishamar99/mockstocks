package com.mockstocks.common.symbols;

import java.math.BigDecimal;

public record SymbolInfo(String symbol, String name, BigDecimal basePrice) {
}
