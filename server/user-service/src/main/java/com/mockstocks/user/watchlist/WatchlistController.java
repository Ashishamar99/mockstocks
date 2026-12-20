package com.mockstocks.user.watchlist;

import com.mockstocks.common.tracing.TraceKeys;
import com.mockstocks.user.security.CurrentUser;
import com.mockstocks.user.watchlist.WatchlistDtos.AddRequest;
import com.mockstocks.user.watchlist.WatchlistDtos.WatchlistItem;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/watchlist")
public class WatchlistController {

    private final WatchlistService service;

    public WatchlistController(WatchlistService service) {
        this.service = service;
    }

    @GetMapping
    public List<WatchlistItem> list() {
        return service.list(CurrentUser.id());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WatchlistItem add(@Valid @RequestBody AddRequest req,
                             @RequestHeader(value = TraceKeys.HEADER_SESSION_ID, required = false) String sessionId) {
        return service.add(CurrentUser.id(), req.symbol(), sessionId);
    }

    @DeleteMapping("/{symbol}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable("symbol") String symbol,
                       @RequestHeader(value = TraceKeys.HEADER_SESSION_ID, required = false) String sessionId) {
        service.remove(CurrentUser.id(), symbol, sessionId);
    }
}
