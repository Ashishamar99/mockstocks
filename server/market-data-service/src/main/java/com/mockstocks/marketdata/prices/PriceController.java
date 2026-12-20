package com.mockstocks.marketdata.prices;

import com.mockstocks.common.model.PriceSnapshot;
import com.mockstocks.common.ws.ServerMessages;
import com.mockstocks.marketdata.symbols.SymbolDirectory;
import com.mockstocks.marketdata.web.BadRequestException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * {@code /api/prices} is public through api-gateway; {@code /internal/prices} is the same lookup for the
 * stream-gateway's last-resort snapshot and is not routed by api-gateway.
 */
@RestController
public class PriceController {

    private final PriceService prices;
    private final SymbolDirectory directory;

    public PriceController(PriceService prices, SymbolDirectory directory) {
        this.prices = prices;
        this.directory = directory;
    }

    @GetMapping("/api/prices")
    public List<PriceSnapshot> prices(@RequestParam("symbols") String symbols) {
        return prices.latest(parse(symbols));
    }

    @GetMapping("/internal/prices")
    public List<PriceSnapshot> internalPrices(@RequestParam("symbols") String symbols) {
        return prices.latest(parse(symbols));
    }

    private List<String> parse(String csv) {
        List<String> symbols = Arrays.stream(csv.split(","))
                .map(s -> s.trim().toUpperCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .distinct()
                .toList();
        if (symbols.isEmpty()) {
            throw new BadRequestException("symbols must list at least one symbol");
        }
        if (symbols.size() > ServerMessages.MAX_SUBSCRIPTIONS) {
            throw new BadRequestException("at most " + ServerMessages.MAX_SUBSCRIPTIONS + " symbols per request");
        }
        List<String> unknown = symbols.stream().filter(s -> !directory.contains(s)).toList();
        if (!unknown.isEmpty()) {
            throw new BadRequestException("unknown symbols: " + String.join(",", unknown));
        }
        return symbols;
    }
}
