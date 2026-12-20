package com.mockstocks.exchange;

import com.mockstocks.common.model.ExchangeTick;
import com.mockstocks.common.symbols.SymbolInfo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Produces ticks: picks a symbol (Zipf-skewed, so some are hot and some barely trade) and moves its
 * price by a bounded random walk. Not thread-safe; driven by a single emitter thread.
 *
 * <p>Per-symbol {@code seq} starts at {@code startupEpochMillis * 1000} so it keeps increasing across
 * simulator restarts and downstream order guards never mistake new ticks for old ones (DESIGN.md §3.1).
 */
final class TickGenerator {

    private static final double TICK_SIZE = 0.05;
    private static final double MAX_MOVE = 0.02;

    private final String[] symbols;
    private final double[] prices;
    private final long[] seqs;
    private final double[] cumulativeWeights;
    private final Random random;
    private final double volatility;

    TickGenerator(List<SymbolInfo> catalog, double volatility, double skew, long seed, long startupEpochMillis) {
        int n = catalog.size();
        this.symbols = new String[n];
        this.prices = new double[n];
        this.seqs = new long[n];
        this.random = new Random(seed);
        this.volatility = volatility;

        for (int i = 0; i < n; i++) {
            symbols[i] = catalog.get(i).symbol();
            prices[i] = catalog.get(i).basePrice().doubleValue();
            seqs[i] = startupEpochMillis * 1000;
        }

        // Popularity rank is a seeded shuffle, so the hot symbols are stable between runs.
        List<Integer> ranks = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            ranks.add(i + 1);
        }
        Collections.shuffle(ranks, new Random(seed));
        this.cumulativeWeights = new double[n];
        double total = 0;
        for (int i = 0; i < n; i++) {
            total += 1.0 / Math.pow(ranks.get(i), skew);
            cumulativeWeights[i] = total;
        }
        for (int i = 0; i < n; i++) {
            cumulativeWeights[i] /= total;
        }
    }

    ExchangeTick next() {
        int i = pickSymbol();
        double move = Math.clamp(random.nextGaussian() * volatility, -MAX_MOVE, MAX_MOVE);
        double price = Math.max(TICK_SIZE, roundToTick(prices[i] * (1 + move)));
        prices[i] = price;
        long seq = ++seqs[i];
        return new ExchangeTick(symbols[i], BigDecimal.valueOf(price).setScale(2, RoundingMode.HALF_UP),
                System.currentTimeMillis(), seq);
    }

    int symbolCount() {
        return symbols.length;
    }

    private int pickSymbol() {
        int idx = Arrays.binarySearch(cumulativeWeights, random.nextDouble());
        int i = idx >= 0 ? idx : -idx - 1;
        return Math.min(i, symbols.length - 1);
    }

    private static double roundToTick(double price) {
        return Math.round(price / TICK_SIZE) * TICK_SIZE;
    }
}
