package com.smartinbox.processor.stocks;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Service
class YahooBoardQuotes {
    record Equity(String symbol, String name, String issuer) {}
    static final List<Equity> EQUITIES = List.of(
        new Equity("AMZN","Amazon","amazon.com"),
        new Equity("MSFT","Microsoft","microsoft"),
        new Equity("AAPL","Apple","apple inc")
    );
    record Quote(BigDecimal price, BigDecimal previous, Instant asOf, List<BigDecimal> trend, boolean cached) {
        Quote fallback() { return new Quote(price, previous, asOf, trend, true); }
    }

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r,"board-quotes");
        t.setDaemon(true);
        return t;
    });
    private Map<String,Quote> cache = Map.of();
    private Instant next = Instant.MIN;

    YahooBoardQuotes(ObjectMapper json) { this.json = json; }
    @PreDestroy void close() { pool.shutdownNow(); }

    // One shared batch across devices. Never send portfolio data to the price provider.
    synchronized Map<String,Quote> snapshot() {
        if (Instant.now().isBefore(next)) return cache;
        var prior = cache;
        var jobs = EQUITIES.stream().map(e -> CompletableFuture.supplyAsync(() -> {
            Quote old = prior.get(e.symbol());
            try {
                Quote q = fetch(e);
                if (old == null || !q.asOf().isBefore(old.asOf())) return q;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ignored) {
                // An unavailable instrument must not take the other rows down.
            }
            return old == null ? null : old.fallback();
        }, pool)).toList();
        var result = new HashMap<String,Quote>();
        for (int i=0; i<jobs.size(); i++) {
            Quote q = jobs.get(i).join();
            if (q != null) result.put(EQUITIES.get(i).symbol(), q);
        }
        next = Instant.now().plusSeconds(55);
        cache = Map.copyOf(result);
        return cache;
    }

    Quote fetch(Equity equity) throws Exception {
        URI url = URI.create("https://query1.finance.yahoo.com/v8/finance/chart/" + equity.symbol() + "?interval=5m&range=1d");
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(4))
            .header("User-Agent","Mozilla/5.0").header("Accept","application/json").GET().build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IllegalStateException();
        return parse(equity, json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .readTree(response.body()).at("/chart/result/0"));
    }

    static Quote parse(Equity equity, JsonNode data) {
        JsonNode m = data.path("meta");
        String venue = "TSM".equals(equity.symbol()) ? "NYQ" : "NMS";
        long timestamp = m.path("regularMarketTime").asLong();
        BigDecimal price = positive(m.path("regularMarketPrice"));
        if (!equity.symbol().equals(m.path("symbol").asText()) || !"USD".equals(m.path("currency").asText())
            || !"EQUITY".equals(m.path("instrumentType").asText()) || !venue.equals(m.path("exchangeName").asText())
            || !m.path("longName").asText().toLowerCase(Locale.ROOT).contains(equity.issuer())
            || timestamp <= 0 || price == null) throw new IllegalArgumentException();
        BigDecimal previous = positive(m.path("previousClose"));
        if (previous == null) previous = positive(m.path("chartPreviousClose"));
        List<BigDecimal> points = new ArrayList<>();
        for (JsonNode point : data.at("/indicators/quote/0/close")) {
            BigDecimal value = positive(point);
            if (value != null) points.add(value);
        }
        return new Quote(price, previous, Instant.ofEpochSecond(timestamp), List.copyOf(points), false);
    }

    private static BigDecimal positive(JsonNode value) {
        return value.isNumber() && value.decimalValue().signum() > 0 ? value.decimalValue() : null;
    }
}
