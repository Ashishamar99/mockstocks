package com.mockstocks.marketdata.symbols;

import com.mockstocks.marketdata.web.BadRequestException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/symbols")
public class SymbolController {

    static final int MIN_QUERY = 3;
    static final int MAX_LIMIT = 50;

    private final SymbolDirectory directory;

    public SymbolController(SymbolDirectory directory) {
        this.directory = directory;
    }

    /**
     * The full list (~40 KB). The UI downloads it once per page load and searches locally. {@code no-cache} plus
     * an ETag (see {@code SymbolsEtagConfig}) makes the browser revalidate every time: a 304 when unchanged, and a
     * changed symbol list shows up immediately instead of after a max-age expires.
     */
    @GetMapping
    public ResponseEntity<List<SymbolDto>> all() {
        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(directory.all());
    }

    @GetMapping("/search")
    public List<SymbolDto> search(@RequestParam("q") String q, @RequestParam(value = "limit", defaultValue = "20") int limit) {
        if (q.trim().length() < MIN_QUERY) {
            throw new BadRequestException("q must be at least " + MIN_QUERY + " characters");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BadRequestException("limit must be between 1 and " + MAX_LIMIT);
        }
        return directory.search(q, limit);
    }
}
