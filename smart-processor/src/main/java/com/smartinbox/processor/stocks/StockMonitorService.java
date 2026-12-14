package com.smartinbox.processor.stocks;

import com.smartinbox.processor.stocks.ibkr.StockIbkrService;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Local, read-only price observations. The dedicated worker never sends orders or invokes an LLM. */
@Service
public class StockMonitorService {
    static final String STORE_KEY = "stock-monitor";
    static final int INTERVAL_SECONDS = 15;
    private final StockIbkrService ibkr;
    private final StockSecretStore store;
    private final Clock clock;
    private final Object lock = new Object();
    private final ScheduledExecutorService worker;
    private final boolean automaticWorker;
    private final AtomicBoolean queued = new AtomicBoolean();
    private final AtomicBoolean running = new AtomicBoolean();
    private boolean enabled, closed;
    private BigDecimal buyBelow = BigDecimal.valueOf(200), sellAbove = BigDecimal.valueOf(210);
    private String state = "DISABLED", message = "监控未开启。", lastZone = "MIDDLE";
    private long generation, revision;
    private int failures;
    private Instant checkedAt, nextCheckAt, lastSuccessAt, lastEventAt;
    private Instant lastAcceptedQuoteTime;
    private BigDecimal lastAcceptedPrice;
    private Map<String,Object> quote, contract = Map.of();
    private final List<Map<String,Object>> events = new ArrayList<>(), samples = new ArrayList<>();

    @Autowired public StockMonitorService(StockIbkrService ibkr, StockSecretStore store) {
        this(ibkr, store, Clock.systemUTC(), true);
    }
    StockMonitorService(StockIbkrService ibkr, StockSecretStore store, Clock clock, boolean startWorker) {
        this.ibkr = ibkr; this.store = store; this.clock = clock; this.automaticWorker = startWorker;
        generation = ibkr.monitorConnectionGeneration();
        worker = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "stock-price-monitor"); thread.setDaemon(true); return thread;
        });
        try {
            Map<String,Object> saved = store.read(STORE_KEY).orElse(Map.of());
            if (!saved.isEmpty()) {
                BigDecimal buy = decimal(saved.get("buyBelow")), sell = decimal(saved.get("sellAbove"));
                validate(buy, sell);
                buyBelow = buy; sellAbove = sell; enabled = Boolean.TRUE.equals(saved.get("enabled"));
                lastZone = Set.of("BUY_WATCH", "SELL_WATCH", "MIDDLE").contains(saved.get("lastZone")) ? String.valueOf(saved.get("lastZone")) : "MIDDLE";
                lastEventAt = instant(saved.get("lastEventAt"));
                lastAcceptedQuoteTime = instant(saved.get("lastAcceptedQuoteTime"));
                lastAcceptedPrice = decimal(saved.get("lastAcceptedPrice"));
                if (saved.get("events") instanceof List<?> rows) for (Object row : rows) {
                    if (row instanceof Map<?,?> event && events.size() < 50) {
                        Map<String,Object> safe = validSavedEvent(event);
                        if (safe != null) events.add(safe);
                    }
                }
            }
            if (enabled) { state = "STARTING"; message = "正在等待首次行情检查。"; nextCheckAt = clock.instant(); }
        } catch (RuntimeException failure) { enabled = false; state = "ERROR"; message = "监控配置无法读取，请重新保存设置。"; }
        if (startWorker) worker.scheduleWithFixedDelay(this::poll, 0, INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    /** No broker calls or disk reads: safe for multiple browser/device status polling. */
    public Map<String,Object> status() {
        synchronized (lock) {
            reconcileConnection();
            Map<String,Object> result = new LinkedHashMap<>();
            result.put("enabled", enabled); result.put("symbol", "MSFT"); result.put("exchange", "NASDAQ"); result.put("currency", "USD");
            result.put("contractId", contract.get("contractId")); result.put("name", contract.get("name"));
            result.put("buyBelow", buyBelow); result.put("sellAbove", sellAbove); result.put("intervalSeconds", INTERVAL_SECONDS);
            String displayState = state, displayMessage = message;
            Map<String,Object> displayQuote = quote == null ? null : new LinkedHashMap<>(quote);
            if (displayQuote != null) {
                Instant at = instant(displayQuote.get("quoteTime"));
                displayQuote.put("ageSeconds", at == null ? null : Duration.between(at, clock.instant()).getSeconds());
                if (enabled && "LIVE".equals(state) && !"LIVE".equals(quoteState(displayQuote, clock.instant()))) {
                    displayState = "STALE"; displayMessage = messageFor("STALE");
                }
            }
            result.put("state", displayState); result.put("message", displayMessage);
            result.put("checkedAt", iso(checkedAt)); result.put("nextCheckAt", enabled ? iso(nextCheckAt) : null);
            result.put("lastSuccessAt", iso(lastSuccessAt)); result.put("quote", displayQuote);
            result.put("events", List.copyOf(events)); result.put("samples", List.copyOf(samples));
            return result;
        }
    }

    public Map<String,Object> configure(Request request) {
        if (request == null || request.enabled() == null) throw bad("请填写监控开关和价格。");
        validate(request.buyBelow(), request.sellAbove());
        final long version, connection;
        final Map<String,Object> saved;
        synchronized (lock) {
            reconcileConnection();
            boolean changed = buyBelow.compareTo(request.buyBelow()) != 0 || sellAbove.compareTo(request.sellAbove()) != 0;
            buyBelow = request.buyBelow(); sellAbove = request.sellAbove(); enabled = request.enabled();
            if (changed) lastZone = "MIDDLE";
            revision++; version = revision; connection = generation; failures = 0;
            state = enabled ? "STARTING" : "DISABLED";
            message = enabled ? "正在等待首次行情检查。" : "监控已关闭。";
            if (!enabled) nextCheckAt = null;
            else if (checkedAt == null || !checkedAt.plusSeconds(INTERVAL_SECONDS).isAfter(clock.instant())) nextCheckAt = clock.instant();
            else nextCheckAt = checkedAt.plusSeconds(INTERVAL_SECONDS);
            saved = persisted();
        }
        save(connection, version, saved);
        if (request.enabled()) enqueue();
        return status();
    }

    /** A manual request shares the same cooldown and worker; no parallel provider requests. */
    public Map<String,Object> check() { enqueue(); return status(); }
    private void enqueue() {
        if (!automaticWorker) return;
        synchronized (lock) {
            reconcileConnection();
            if (closed || !enabled || running.get() || (nextCheckAt != null && nextCheckAt.isAfter(clock.instant()))) return;
        }
        if (queued.compareAndSet(false, true)) try { worker.execute(() -> { try { poll(); } finally { queued.set(false); } }); }
        catch (RejectedExecutionException ignored) { queued.set(false); }
    }

    void poll() {
        if (!running.compareAndSet(false, true)) return;
        long connection = -1, version = -1;
        try {
            synchronized (lock) {
                reconcileConnection();
                if (closed || !enabled || (nextCheckAt != null && nextCheckAt.isAfter(clock.instant()))) return;
                connection = generation; version = revision; checkedAt = clock.instant();
                nextCheckAt = checkedAt.plusSeconds(INTERVAL_SECONDS);
            }
            if (!Boolean.TRUE.equals(ibkr.status().get("connected"))) {
                applyFailure(connection, version, "DISCONNECTED"); return;
            }
            Map<String,Object> received = ibkr.fetchMonitorQuote(connection);
            Map<String,Object> toSave = null;
            synchronized (lock) {
                reconcileConnection();
                if (!current(connection, version)) return;
                if (!(received.get("quote") instanceof Map<?,?> data)) throw new IllegalStateException("Missing quote");
                Map<String,Object> copy = new LinkedHashMap<>(); data.forEach((key,value) -> copy.put(String.valueOf(key), value));
                String incomingState = quoteState(copy, clock.instant());
                Instant incomingTime = instant(copy.get("quoteTime"));
                BigDecimal incomingPrice = decimal(copy.get("last"));
                if ("LIVE".equals(incomingState) && lastAcceptedQuoteTime != null && !incomingTime.isAfter(lastAcceptedQuoteTime)) {
                    // Freshness alone is insufficient: a delayed response may replay an earlier zone.
                    // Equal timestamps with a conflicting price are also unverified; neither case can rearm alerts.
                    boolean repeated = incomingTime.equals(lastAcceptedQuoteTime) && lastAcceptedPrice != null
                            && lastAcceptedPrice.compareTo(incomingPrice) == 0;
                    nextCheckAt = clock.instant().plusSeconds(INTERVAL_SECONDS); failures = 0;
                    state = repeated && quote != null ? quoteState(quote, clock.instant()) : "UNVERIFIED";
                    message = messageFor(state);
                    return;
                }
                quote = Collections.unmodifiableMap(copy);
                Map<String,Object> identity = new LinkedHashMap<>();
                for (String key : List.of("symbol", "exchange", "currency", "contractId", "name")) identity.put(key, received.get(key));
                contract = Collections.unmodifiableMap(identity);
                failures = 0; lastSuccessAt = clock.instant(); nextCheckAt = lastSuccessAt.plusSeconds(INTERVAL_SECONDS);
                state = incomingState; message = messageFor(state);
                if ("LIVE".equals(state)) {
                    BigDecimal price = decimal(quote.get("last"));
                    lastAcceptedQuoteTime = incomingTime; lastAcceptedPrice = price;
                    String zone = price.compareTo(buyBelow) <= 0 ? "BUY_WATCH" : price.compareTo(sellAbove) >= 0 ? "SELL_WATCH" : "MIDDLE";
                    String quoteTime = String.valueOf(quote.get("quoteTime"));
                    if (samples.isEmpty() || !quoteTime.equals(samples.get(samples.size()-1).get("time"))) {
                        samples.add(Map.of("time", quoteTime, "price", price));
                        while (samples.size() > 480) samples.remove(0);
                    }
                    if (!zone.equals(lastZone)) {
                        if ("MIDDLE".equals(zone)) { lastZone = zone; toSave = persisted(); }
                        else if (lastEventAt == null || !lastEventAt.plusSeconds(INTERVAL_SECONDS).isAfter(clock.instant())) {
                            lastEventAt = clock.instant(); lastZone = zone;
                            Map<String,Object> event = Map.of("id", UUID.randomUUID().toString(), "side", zone, "symbol", "MSFT", "currency", "USD",
                                    "price", price, "threshold", zone.equals("BUY_WATCH") ? buyBelow : sellAbove,
                                    "quoteTime", quoteTime, "detectedAt", lastEventAt.toString());
                            events.add(0, event); while (events.size() > 50) events.remove(events.size()-1);
                            toSave = persisted();
                        }
                    }
                    // Persist only this deduplication watermark, never the raw quote. It prevents stale replays after restart too.
                    toSave = persisted();
                }
            }
            if (toSave != null) save(connection, version, toSave);
        } catch (RuntimeException ignored) { applyFailure(connection, version, "ERROR"); }
        finally { running.set(false); }
    }

    private void applyFailure(long connection, long version, String reason) {
        synchronized (lock) {
            reconcileConnection(); if (!current(connection, version)) return;
            failures = Math.min(6, failures + 1); state = reason; message = messageFor(reason);
            nextCheckAt = clock.instant().plusSeconds(Math.min(300, INTERVAL_SECONDS * (1L << failures)));
        }
    }
    private void save(long connection, long version, Map<String,Object> values) {
        try {
            boolean saved = ibkr.saveMonitorState(connection, () -> { synchronized (lock) { return generation == connection && revision == version && !closed; } }, values);
            if (!saved) { synchronized (lock) { reconcileConnection(); } }
        } catch (RuntimeException error) {
            synchronized (lock) { if (generation == connection && revision == version) {
                enabled = false; revision++; nextCheckAt = null; state = "ERROR"; message = "监控记录保存失败，已暂停监控，请检查本地存储后重新开启。";
            } }
            throw new IllegalStateException("监控设置保存失败，请检查本地存储后重试。");
        }
    }
    private boolean current(long connection, long version) { return !closed && enabled && generation == connection && revision == version; }
    private void reconcileConnection() {
        long actual = ibkr.monitorConnectionGeneration();
        if (generation == actual) return;
        generation = actual; revision++; enabled = false; failures = 0; quote = null; contract = Map.of();
        events.clear(); samples.clear(); lastZone = "MIDDLE"; checkedAt = nextCheckAt = lastSuccessAt = lastEventAt = null;
        lastAcceptedQuoteTime = null; lastAcceptedPrice = null;
        state = "DISABLED"; message = "IBKR 连接已改变，请确认账户后重新开启监控。";
    }
    private Map<String,Object> persisted() {
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("enabled", enabled); result.put("buyBelow", buyBelow); result.put("sellAbove", sellAbove);
        result.put("lastZone", lastZone); result.put("lastEventAt", iso(lastEventAt)); result.put("events", List.copyOf(events));
        result.put("lastAcceptedQuoteTime", iso(lastAcceptedQuoteTime)); result.put("lastAcceptedPrice", lastAcceptedPrice);
        return result;
    }
    static String quoteState(Map<String,Object> quote, Instant now) {
        if ("DELAYED".equals(quote.get("quality"))) return "DELAYED";
        if (!"REALTIME".equals(quote.get("quality")) || decimal(quote.get("last")) == null || decimal(quote.get("last")).signum() <= 0) return "UNVERIFIED";
        Instant timestamp = instant(quote.get("quoteTime"));
        if (timestamp == null) return "UNVERIFIED";
        long age = Duration.between(timestamp, now).getSeconds();
        if (age < -5 || age > 120) return "STALE";
        if (!Boolean.FALSE.equals(quote.get("halted")) || !Boolean.FALSE.equals(quote.get("isClose"))) return "UNVERIFIED";
        return "LIVE";
    }
    private static String messageFor(String state) {
        return switch (state) {
            case "LIVE" -> "已核实近期实时成交价；每 15 秒检查一次，达到观察价时提醒，不自动交易。";
            case "DELAYED" -> "IBKR 返回延迟行情；继续检查，但不触发到价提醒。";
            case "STALE" -> "最近成交价已过期或时间异常；可能处于休市，暂不触发提醒。";
            case "UNVERIFIED" -> "行情实时性、成交时间或交易状态无法核实，暂不触发提醒。";
            case "DISCONNECTED" -> "IBKR 尚未连接；监控会退避重试，请先恢复只读连接。";
            default -> "行情检查失败，正在降低频率重试；旧报价不触发提醒。";
        };
    }
    private static void validate(BigDecimal buy, BigDecimal sell) {
        if (buy == null || sell == null || buy.signum() <= 0 || sell.compareTo(buy) <= 0 || sell.compareTo(BigDecimal.valueOf(1_000_000_000L)) > 0
                || buy.scale() > 8 || sell.scale() > 8 || buy.precision() > 18 || sell.precision() > 18) throw bad("请输入有效价格，买入观察价必须小于卖出观察价。");
    }
    private static Map<String,Object> validSavedEvent(Map<?,?> row) {
        if (!Set.of("BUY_WATCH", "SELL_WATCH").contains(row.get("side")) || !(row.get("id") instanceof String id) || id.length() > 80
                || instant(row.get("quoteTime")) == null || instant(row.get("detectedAt")) == null || decimal(row.get("price")) == null || decimal(row.get("threshold")) == null) return null;
        return Map.of("id", id, "side", row.get("side"), "symbol", "MSFT", "currency", "USD", "price", decimal(row.get("price")),
                "threshold", decimal(row.get("threshold")), "quoteTime", row.get("quoteTime"), "detectedAt", row.get("detectedAt"));
    }
    private static BigDecimal decimal(Object value) { try { return value instanceof Number ? new BigDecimal(value.toString()) : null; } catch (NumberFormatException ignored) { return null; } }
    private static Instant instant(Object value) { try { return value == null ? null : Instant.parse(value.toString()); } catch (RuntimeException ignored) { return null; } }
    private static String iso(Instant value) { return value == null ? null : value.toString(); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    @PreDestroy public void close() { synchronized (lock) { closed = true; revision++; } worker.shutdownNow(); }
    public record Request(Boolean enabled, BigDecimal buyBelow, BigDecimal sellAbove) { }
}
