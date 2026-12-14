package com.smartinbox.processor.stocks;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/api/stocks/board")
class StockBoardController {
    private static final String KEY = "manual-board-v1";
    private final StockSecretStore store;
    private final YahooBoardQuotes yahoo;
    private final ObjectMapper json;

    StockBoardController(StockSecretStore store, YahooBoardQuotes yahoo, ObjectMapper json) {
        this.store = store;
        this.yahoo = yahoo;
        this.json = json;
    }

    record Position(String shares, String cost, long version) {}
    record Edit(String symbol, String shares, String cost, Long version) {}
    record Row(String symbol, String name, Position position, YahooBoardQuotes.Quote quote) {}

    private Position position(Map<String,Object> saved, String symbol) {
        return saved.containsKey(symbol) ? json.convertValue(saved.get(symbol), Position.class)
            : new Position("", "", 0);
    }

    @GetMapping
    public List<Row> board() {
        var prices = yahoo.snapshot();
        var saved = store.read(KEY).orElse(Map.of());
        return YahooBoardQuotes.EQUITIES.stream().map(e ->
            new Row(e.symbol(), e.name(), position(saved,e.symbol()), prices.get(e.symbol()))).toList();
    }

    // Version each row independently so a phone edit cannot silently overwrite a desktop edit.
    @PutMapping
    public synchronized ResponseEntity<Position> update(@RequestBody Edit edit) {
        if (edit.version() == null || YahooBoardQuotes.EQUITIES.stream().noneMatch(e -> e.symbol().equals(edit.symbol()))
                || !decimal(edit.shares())) return ResponseEntity.badRequest().build();
        boolean clear = new BigDecimal(edit.shares()).signum() == 0;
        if (!clear && (!decimal(edit.cost()) || new BigDecimal(edit.cost()).signum() <= 0))
            return ResponseEntity.badRequest().build();
        var saved = new HashMap<>(store.read(KEY).orElse(Map.of()));
        var old = position(saved,edit.symbol());
        if (edit.version() != old.version()) return ResponseEntity.status(409).build();
        var updated = new Position(clear ? "" : edit.shares(), clear ? "" : edit.cost(), old.version()+1);
        saved.put(edit.symbol(),updated);
        store.write(KEY,saved);
        return ResponseEntity.ok(updated);
    }

    private static boolean decimal(String value) {
        return value != null && value.matches("[0-9]{1,9}(\\.[0-9]{1,8})?");
    }

    @ExceptionHandler(IllegalStateException.class)
    ResponseEntity<Void> unavailable() { return ResponseEntity.status(503).build(); }
}
