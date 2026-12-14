package com.smartinbox.processor.stocks;

import com.smartinbox.processor.stocks.ibkr.StockIbkrService;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StockMonitorServiceTest {
    private StockIbkrService ibkr;
    private StockSecretStore store;
    private StockMonitorService monitor;
    private final MutableClock clock = new MutableClock();
    private final Map<String,Map<String,Object>> disk = new HashMap<>();
    private final AtomicLong generation = new AtomicLong();
    private Map<String,Object> broker;
    @BeforeEach void setup() {
        ibkr = mock(StockIbkrService.class); store = mock(StockSecretStore.class);
        when(ibkr.monitorConnectionGeneration()).thenAnswer(call -> generation.get());
        when(ibkr.status()).thenReturn(Map.of("connected", true));
        when(store.read(anyString())).thenAnswer(call -> Optional.ofNullable(disk.get(call.getArgument(0))));
        when(ibkr.saveMonitorState(anyLong(), any(), anyMap())).thenAnswer(call -> {
            if (call.<Long>getArgument(0) != generation.get() || !call.<BooleanSupplier>getArgument(1).getAsBoolean()) return false;
            disk.put(StockMonitorService.STORE_KEY, new LinkedHashMap<>(call.getArgument(2))); return true;
        });
        broker = snapshot(199);
        when(ibkr.fetchMonitorQuote(anyLong())).thenAnswer(call -> broker);
        monitor = create();
    }
    @AfterEach void close() { monitor.close(); }
    private StockMonitorService create() { return new StockMonitorService(ibkr, store, clock, false); }
    private StockMonitorService.Request request(boolean enabled) { return new StockMonitorService.Request(enabled, BigDecimal.valueOf(200), BigDecimal.valueOf(210)); }
    private Map<String,Object> snapshot(double price) {
        Map<String,Object> quote = new LinkedHashMap<>(Map.of("last", BigDecimal.valueOf(price), "bid", BigDecimal.valueOf(price-.1), "ask", BigDecimal.valueOf(price+.1),
                "quoteTime", clock.instant().toString(), "receivedAt", clock.instant().toString(), "quality", "REALTIME", "halted", false, "isClose", false));
        return Map.of("symbol", "MSFT", "exchange", "NASDAQ", "currency", "USD", "contractId", 987654L, "name", "MICROSOFT CORP", "quote", quote);
    }
    private Map<String,Object> quote() { return (Map<String,Object>) broker.get("quote"); }
    private List<Map<String,Object>> events() { return (List<Map<String,Object>>) monitor.status().get("events"); }
    private void tick(double price) { clock.advance(15); broker = snapshot(price); monitor.poll(); }

    @Test void disabledDefaultAndGetNeverReadBroker() {
        assertEquals("DISABLED", monitor.status().get("state")); monitor.poll(); monitor.check();
        verify(ibkr, never()).fetchMonitorQuote(anyLong()); verify(ibkr, never()).status();
    }
    @Test void invalidThresholdsDoNotChangeConfiguration() {
        for (StockMonitorService.Request invalid : List.of(new StockMonitorService.Request(null, BigDecimal.ONE, BigDecimal.TEN),
                new StockMonitorService.Request(true, BigDecimal.ZERO, BigDecimal.TEN), new StockMonitorService.Request(true, BigDecimal.TEN, BigDecimal.ONE),
                new StockMonitorService.Request(true, null, BigDecimal.TEN), new StockMonitorService.Request(true, BigDecimal.ONE, new BigDecimal("1e30")))) {
            assertThrows(ResponseStatusException.class, () -> monitor.configure(invalid));
        }
        assertTrue(disk.isEmpty()); assertEquals(false, monitor.status().get("enabled"));
    }
    @Test void thresholdBoundariesRearmOnlyAfterLeavingZoneAndRepeatIsSuppressed() {
        monitor.configure(request(true)); broker = snapshot(200); monitor.poll();
        assertEquals(1, events().size()); assertEquals("BUY_WATCH", events().get(0).get("side"));
        tick(199); tick(200); assertEquals(1, events().size());
        tick(202); tick(200); assertEquals(2, events().size());
        tick(210); tick(211); assertEquals(3, events().size()); assertEquals("SELL_WATCH", events().get(0).get("side"));
        assertEquals("USD", events().get(0).get("currency"));
    }
    @Test void staleDelayedUnknownHaltedClosedAndMissingFlagsNeverAlert() {
        monitor.configure(request(true));
        for (String variant : List.of("delayed", "unknown", "stale", "future", "halted", "close", "missingFlag", "missingTime", "missingPrice")) {
            clock.advance(15); broker = snapshot(199);
            switch (variant) {
                case "delayed" -> quote().put("quality", "DELAYED");
                case "unknown" -> quote().put("quality", "UNKNOWN");
                case "stale" -> quote().put("quoteTime", clock.instant().minusSeconds(121).toString());
                case "future" -> quote().put("quoteTime", clock.instant().plusSeconds(60).toString());
                case "halted" -> quote().put("halted", true);
                case "close" -> quote().put("isClose", true);
                case "missingFlag" -> quote().remove("isClose");
                case "missingTime" -> quote().remove("quoteTime");
                case "missingPrice" -> quote().remove("last");
            }
            monitor.poll(); assertTrue(events().isEmpty(), variant); assertNotEquals("LIVE", monitor.status().get("state"), variant);
        }
        tick(199); assertEquals(1, events().size());
    }
    @Test void quoteBecomesStaleOnStatusWithoutNetworkCalls() {
        monitor.configure(request(true)); monitor.poll(); clearInvocations(ibkr); clock.advance(121);
        assertEquals("STALE", monitor.status().get("state")); verify(ibkr, never()).fetchMonitorQuote(anyLong()); verify(ibkr, never()).status();
    }
    @Test void outOfOrderFreshQuoteCannotRearmRepeatAlertOrMoveChartBackward() {
        monitor.configure(request(true)); broker = snapshot(199); Map<String,Object> old = broker; monitor.poll();
        tick(202); var accepted = monitor.status().get("quote"); var chart = monitor.status().get("samples");
        clock.advance(15); broker = old; monitor.poll();
        assertEquals(1, events().size()); assertEquals(accepted, withoutCurrentAge(monitor.status().get("quote")));
        assertEquals(chart, monitor.status().get("samples")); assertEquals("UNVERIFIED", monitor.status().get("state"));
        tick(199); assertEquals(2, events().size());
    }
    @Test void sameTimestampConflictingPriceDoesNotAlterZoneOrTriggerAlert() {
        monitor.configure(request(true)); broker = snapshot(199); monitor.poll(); tick(202);
        String acceptedTime = clock.instant().toString(); var chart = monitor.status().get("samples");
        clock.advance(15); broker = snapshot(199); quote().put("quoteTime", acceptedTime); monitor.poll();
        assertEquals(1, events().size()); assertEquals(chart, monitor.status().get("samples"));
        assertEquals(new BigDecimal("202.0"), ((Map<?,?>)monitor.status().get("quote")).get("last"));
        assertEquals("UNVERIFIED", monitor.status().get("state")); tick(199); assertEquals(2, events().size());
    }
    @Test void watermarkSurvivesRestartAndEqualQuoteIsNotReprocessedAfterThresholdEdit() {
        monitor.configure(request(true)); broker = snapshot(199); Map<String,Object> old = broker; monitor.poll(); tick(202);
        monitor.close(); monitor = create(); clock.advance(15); broker = old; monitor.poll();
        assertEquals(1, events().size()); assertTrue(((List<?>)monitor.status().get("samples")).isEmpty());
        assertNull(monitor.status().get("quote")); tick(203); assertEquals(1, events().size());
        monitor.configure(new StockMonitorService.Request(true, BigDecimal.valueOf(204), BigDecimal.valueOf(215)));
        clock.advance(15); monitor.poll(); assertEquals(1, events().size()); tick(203); assertEquals(2, events().size());
    }
    private Map<?,?> withoutCurrentAge(Object data) {
        Map<Object,Object> copy = new LinkedHashMap<>((Map<?,?>)data); copy.put("ageSeconds", 0L); return copy;
    }
    @Test void restartRetainsZoneAndNoQuoteIsPersisted() {
        monitor.configure(request(true)); monitor.poll(); assertEquals(1, events().size());
        assertFalse(disk.toString().contains("receivedAt")); assertFalse(disk.toString().contains("bid="));
        monitor.close(); clock.advance(15); broker = snapshot(199); monitor = create(); monitor.poll();
        assertEquals(1, events().size()); tick(202); tick(199); assertEquals(2, events().size());
    }
    @Test void pauseStopsPollingAndResumeDoesNotRepeatAnExistingZone() {
        monitor.configure(request(true)); monitor.poll(); monitor.configure(request(false)); clock.advance(15); monitor.poll();
        verify(ibkr, times(1)).fetchMonitorQuote(anyLong()); assertEquals("DISABLED", monitor.status().get("state"));
        monitor.configure(request(true)); broker = snapshot(199); monitor.poll(); assertEquals(1, events().size());
    }
    @Test void errorsBackOffWithoutMakingOldQuoteFreshOrEmittingNewEvent() {
        monitor.configure(request(true)); monitor.poll(); clock.advance(15);
        when(ibkr.fetchMonitorQuote(anyLong())).thenThrow(new IllegalStateException("private-token-and-account")); monitor.poll();
        assertEquals("ERROR", monitor.status().get("state")); assertFalse(monitor.status().toString().contains("private-token"));
        assertEquals(clock.instant().plusSeconds(30).toString(), monitor.status().get("nextCheckAt"));
        clock.advance(15); monitor.poll(); verify(ibkr, times(2)).fetchMonitorQuote(anyLong()); assertEquals(1, events().size());
        for (int i=0; i<8; i++) { clock.advance(300); monitor.poll(); }
        assertEquals(clock.instant().plusSeconds(300).toString(), monitor.status().get("nextCheckAt"));
    }
    @Test void connectionChangesClearCachedContextAndPauseWithoutDiskWrites() {
        monitor.configure(request(true)); monitor.poll(); generation.incrementAndGet(); disk.clear();
        Map<String,Object> status = monitor.status(); assertEquals(false, status.get("enabled")); assertNull(status.get("quote"));
        assertTrue(((List<?>)status.get("events")).isEmpty()); monitor.poll(); assertTrue(disk.isEmpty());
    }
    @Test void connectionChangeDuringNetworkCannotResurrectOldConfigOrAlerts() {
        monitor.configure(request(true)); when(ibkr.fetchMonitorQuote(anyLong())).thenAnswer(call -> { generation.incrementAndGet(); disk.clear(); return broker; });
        monitor.poll(); assertEquals(false, monitor.status().get("enabled")); assertTrue(events().isEmpty()); assertTrue(disk.isEmpty());
    }
    @Test void disableDuringNetworkDiscardsResultAndGetIsNonBlocking() throws Exception {
        monitor.configure(request(true)); CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        when(ibkr.fetchMonitorQuote(anyLong())).thenAnswer(call -> { started.countDown(); finish.await(3, TimeUnit.SECONDS); return broker; });
        Thread thread = new Thread(monitor::poll); thread.start(); assertTrue(started.await(2, TimeUnit.SECONDS));
        try { assertTimeoutPreemptively(Duration.ofMillis(200), () -> monitor.status()); monitor.configure(request(false)); }
        finally { finish.countDown(); thread.join(3000); }
        assertEquals("DISABLED", monitor.status().get("state")); assertTrue(events().isEmpty()); assertNull(monitor.status().get("quote"));
    }
    @Test void failedPersistencePausesMonitorInsteadOfContinuingUnsaved() {
        doThrow(new IllegalStateException("private error")).when(ibkr).saveMonitorState(anyLong(), any(), anyMap());
        assertThrows(IllegalStateException.class, () -> monitor.configure(request(true)));
        assertEquals(false, monitor.status().get("enabled")); monitor.poll(); verify(ibkr, never()).fetchMonitorQuote(anyLong());
    }
    @Test void shutdownDuringNetworkDiscardsResultAndNeverPersistsAfterClosure() throws Exception {
        monitor.configure(request(true)); CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        when(ibkr.fetchMonitorQuote(anyLong())).thenAnswer(call -> { started.countDown(); finish.await(3, TimeUnit.SECONDS); return broker; });
        Thread thread = new Thread(monitor::poll); thread.start(); assertTrue(started.await(2, TimeUnit.SECONDS));
        try { monitor.close(); clearInvocations(ibkr); }
        finally { finish.countDown(); thread.join(3000); }
        assertTrue(events().isEmpty()); assertNull(monitor.status().get("quote"));
        verify(ibkr, never()).saveMonitorState(anyLong(), any(), anyMap());
        assertTrue(((List<?>)disk.get(StockMonitorService.STORE_KEY).get("events")).isEmpty());
    }
    @Test void alertHistoryIsBoundedAndReadDoesNotExposeMutableState() {
        monitor.configure(request(true)); for (int i=0; i<110; i++) tick(i%2==0 ? 199 : 202);
        assertEquals(50, events().size()); assertThrows(UnsupportedOperationException.class, () -> events().clear());
        assertEquals(50, ((List<?>)disk.get(StockMonitorService.STORE_KEY).get("events")).size());
    }
    @Test void disconnectedDoesNotAttemptQuotes() {
        when(ibkr.status()).thenReturn(Map.of("connected", false)); monitor.configure(request(true)); monitor.poll();
        assertEquals("DISCONNECTED", monitor.status().get("state")); verify(ibkr, never()).fetchMonitorQuote(anyLong());
    }
    static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-10-09T20:53:30Z");
        void advance(long seconds) { now = now.plusSeconds(seconds); }
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now; }
    }
}
