package com.smartinbox.processor.stocks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.stocks.gpt.StockGptService;
import com.smartinbox.processor.stocks.ibkr.StockIbkrService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StockPriceAnalysisServiceTest {
    private final Instant now=Instant.parse("2026-10-08T15:00:00Z");
    private StockService stocks;
    private StockIbkrService ibkr;
    private StockGptService gpt;
    private StockSecretStore store;
    private StockReportRepository reports;
    private StockPriceAnalysisService service;
    private final Map<String,Map<String,Object>> local=new HashMap<>();
    private Map<String,Object> holding;
    private StockWatchEntry watch;

    @BeforeEach void setup() {
        stocks=mock(StockService.class); ibkr=mock(StockIbkrService.class); gpt=mock(StockGptService.class);
        store=mock(StockSecretStore.class); reports=mock(StockReportRepository.class);
        when(store.read(anyString())).thenAnswer(call->Optional.ofNullable(local.get(call.getArgument(0))));
        doAnswer(call->{local.put(call.getArgument(0),call.getArgument(1));return null;}).when(store).write(anyString(),anyMap());
        when(stocks.withReportLock(any())).thenAnswer(call->call.<Supplier<?>>getArgument(0).get());
        when(ibkr.status()).thenReturn(Map.of("connected",true));
        holding=new LinkedHashMap<>(Map.of("contractId",1L,"symbol","DEMO","name","Demonstration","assetClass","STK","currency","USD","quantity",2,"averageCost",100,"accountId","PRIVATE_ACCOUNT"));
        when(stocks.portfolio(false)).thenReturn(Map.of("positions",List.of(holding),"stale",false));
        watch=new StockWatchEntry(); watch.id="watch-1";watch.symbol="WATCH";watch.exchange="NASDAQ";watch.name="Synthetic Watch";watch.notes="PRIVATE_NOTES";watch.version=0L;
        when(stocks.watchlist()).thenReturn(List.of(watch));
        when(ibkr.fetchPriceAnalysisHistory(anyMap())).thenAnswer(call->history(1L,"USD"));
        when(ibkr.fetchWatchPriceAnalysisHistory(anyString(),anyString())).thenAnswer(call->history(2L,null));
        when(gpt.analyze(anyString(),anyString())).thenReturn("历史均价参考解读");
        when(reports.saveAndFlush(any())).thenAnswer(call->call.getArgument(0));
        service=new StockPriceAnalysisService(stocks,ibkr,gpt,store,reports,new ObjectMapper(),Clock.fixed(now,ZoneOffset.UTC));
    }
    private StockPriceAnalysisService.Request holdingRequest() { return new StockPriceAnalysisService.Request("PORTFOLIO",1L,null,20,1d); }
    private StockPriceAnalysisService.Request watchRequest() { return new StockPriceAnalysisService.Request("WATCHLIST",null,"watch-1",20,1d); }
    private Map<String,Object> history(long id,String currency) {
        List<Map<String,Object>> bars=new ArrayList<>();
        for(int i=0;i<20;i++) bars.add(Map.of("time",LocalDate.parse("2026-10-08").minusDays(20-i).toString(),"close",100+i));
        Map<String,Object> result=new LinkedHashMap<>(Map.of("contractId",id,"asOf",now.toString(),"bars",bars,"stale",false));
        result.put("currency",currency);return result;
    }

    @Test void targetAndCalculationReadsNeverInvokeGptAndDoNotExposePrivateInputs() {
        String targets=service.targets().toString();
        assertTrue(targets.contains("PORTFOLIO:1"));assertTrue(targets.contains("WATCHLIST:watch-1"));
        assertFalse(targets.contains("PRIVATE"));assertFalse(targets.contains("quantity"));
        var result=service.calculate(holdingRequest()); assertEquals("READY",result.get("status"));
        assertFalse(result.toString().contains("PRIVATE")); assertEquals(1,((List<?>)service.saved().get("analyses")).size());
        verifyNoInteractions(gpt);
    }
    @Test void watchWithUnknownCurrencyStillHasBandsButNoAssumedCost() {
        var result=service.calculate(watchRequest());
        assertEquals("READY",result.get("status"));assertNull(result.get("currency"));assertNotNull(result.get("lowerBand"));assertNull(result.get("averageCost"));
    }
    @Test void watchCostOverlayRequiresExactContractAndKnownMatchingCurrency() {
        when(ibkr.fetchWatchPriceAnalysisHistory(anyString(),anyString())).thenAnswer(call->history(1L,null));
        var result=service.calculate(watchRequest()); assertEquals("USD",result.get("currency"));assertEquals(100d,result.get("averageCost"));
        when(ibkr.fetchWatchPriceAnalysisHistory(anyString(),anyString())).thenAnswer(call->history(1L,"CAD"));
        result=service.calculate(watchRequest());assertEquals("CAD",result.get("currency"));assertNull(result.get("averageCost"));
    }
    @Test void shortUnknownQuantityOrNonStockHoldingsNeverGetConventionalBuySellBands() {
        holding.put("quantity",-1);
        assertEquals("UNSUPPORTED",service.calculate(holdingRequest()).get("status"));
        holding.put("quantity",null); assertEquals("UNSUPPORTED",service.calculate(holdingRequest()).get("status"));
        holding.put("quantity",1);holding.put("assetClass","OPT"); assertEquals("UNSUPPORTED",service.calculate(holdingRequest()).get("status"));
        verify(ibkr,never()).fetchPriceAnalysisHistory(anyMap());
    }
    @Test void rejectsBadParametersBeforeFetchingData() {
        for(Double k:List.of(Double.NaN,Double.POSITIVE_INFINITY,0d,3.1)) assertThrows(ResponseStatusException.class,
                ()->service.calculate(new StockPriceAnalysisService.Request("PORTFOLIO",1L,null,20,k)));
        assertThrows(ResponseStatusException.class,()->service.calculate(new StockPriceAnalysisService.Request("PORTFOLIO",1L,null,21,1d)));
        assertThrows(ResponseStatusException.class,()->service.calculate(new StockPriceAnalysisService.Request("WATCHLIST",1L,"watch-1",20,1d)));
        verify(ibkr,never()).fetchPriceAnalysisHistory(anyMap()); verify(stocks,never()).portfolio(anyBoolean());
    }
    @Test void brokerFailureIsPerSecurityAndDoesNotLeakUpstreamBody() {
        when(ibkr.fetchPriceAnalysisHistory(anyMap())).thenThrow(new IllegalStateException("SECRET_TOKEN private provider body"));
        var result=service.calculate(holdingRequest());assertEquals("UNAVAILABLE",result.get("status"));assertFalse(result.toString().contains("SECRET"));
        assertEquals("READY",service.calculate(watchRequest()).get("status"));
    }
    @Test void explanationUsesExactSavedMetricsWithoutMarketRefetchOrPrivateNotes() {
        var result=service.calculate(holdingRequest());clearInvocations(ibkr);
        var report=service.explain((String)result.get("id"),new StockPriceAnalysisService.ExplainRequest("synthetic-model"));
        assertEquals("PRICE_ANALYSIS",report.scope);assertEquals(now.toEpochMilli(),report.dataAsOf);
        var prompt=org.mockito.ArgumentCaptor.forClass(String.class); verify(gpt).analyze(eq("synthetic-model"),prompt.capture());
        assertTrue(prompt.getValue().contains("109.5"));assertTrue(prompt.getValue().contains("100.0"));
        assertFalse(prompt.getValue().contains("PRIVATE"));assertFalse(prompt.getValue().contains("quantity"));assertFalse(prompt.getValue().contains("marketValue"));
        verify(ibkr,never()).fetchPriceAnalysisHistory(anyMap());
    }
    @Test void explanationRejectsModifiedOrDeletedWatchBeforeCallingGpt() {
        var result=service.calculate(watchRequest());watch.version=1L;
        assertThrows(ResponseStatusException.class,()->service.explain((String)result.get("id"),new StockPriceAnalysisService.ExplainRequest("synthetic-model")));
        when(stocks.watchlist()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class,()->service.explain((String)result.get("id"),new StockPriceAnalysisService.ExplainRequest("synthetic-model")));
        verifyNoInteractions(gpt);
    }
    @Test void oldSavedSnapshotBecomesStaleAndCannotBeSentForNewExplanation() {
        var result=service.calculate(holdingRequest());
        service=new StockPriceAnalysisService(stocks,ibkr,gpt,store,reports,new ObjectMapper(),Clock.fixed(now.plusSeconds(86401),ZoneOffset.UTC));
        Map<?,?> row=(Map<?,?>)((List<?>)service.saved().get("analyses")).get(0);
        assertEquals("STALE",row.get("status"));assertEquals("UNAVAILABLE",row.get("zone"));
        assertThrows(ResponseStatusException.class,()->service.explain((String)result.get("id"),new StockPriceAnalysisService.ExplainRequest("synthetic-model")));
        verifyNoInteractions(gpt);
    }
    @Test void brokerReconnectDuringCalculationCannotRepersistPreviousAccountSnapshot() {
        when(ibkr.priceAnalysisGeneration()).thenReturn(0L,1L);
        assertThrows(ResponseStatusException.class,()->service.calculate(holdingRequest()));
        verify(store,never()).write(anyString(),anyMap());
    }
    @Test void brokerReconnectDuringGptDoesNotSaveReport() {
        var generation=new AtomicLong();when(ibkr.priceAnalysisGeneration()).thenAnswer(call->generation.get());
        var result=service.calculate(holdingRequest());
        when(gpt.analyze(anyString(),anyString())).thenAnswer(call->{generation.incrementAndGet();return "Example report";});
        assertThrows(ResponseStatusException.class,()->service.explain((String)result.get("id"),new StockPriceAnalysisService.ExplainRequest("synthetic-model")));
        verify(reports,never()).saveAndFlush(any());
    }
    @Test void repeatSameSettingsReplacesSnapshotInsteadOfGrowingStorage() {
        var first=service.calculate(holdingRequest());var second=service.calculate(holdingRequest());
        var rows=(List<?>)service.saved().get("analyses");assertEquals(1,rows.size());
        assertNotEquals(first.get("id"),second.get("id"));
    }
    @Test void ambiguousHeldContractDoesNotSilentlyChooseCurrencyOrCost() {
        var second=new LinkedHashMap<>(holding);second.put("currency","CAD");second.put("averageCost",140);
        when(stocks.portfolio(false)).thenReturn(Map.of("positions",List.of(holding,second),"stale",false));
        assertEquals(1,((List<?>)service.targets().get("targets")).size()); // only watchlist remains
        assertThrows(ResponseStatusException.class,()->service.calculate(holdingRequest()));
        when(ibkr.fetchWatchPriceAnalysisHistory(anyString(),anyString())).thenAnswer(call->history(1L,null));
        var watchResult=service.calculate(watchRequest());assertNull(watchResult.get("currency"));assertNull(watchResult.get("averageCost"));
    }
    @Test void overlappingCalculationsAreRejectedWithoutStartingAnotherBrokerRead() throws Exception {
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        when(ibkr.fetchPriceAnalysisHistory(anyMap())).thenAnswer(call->{entered.countDown();assertTrue(release.await(3,TimeUnit.SECONDS));return history(1L,"USD");});
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try {
            Future<?> first=worker.submit(()->service.calculate(holdingRequest()));assertTrue(entered.await(3,TimeUnit.SECONDS));
            assertEquals(429,assertThrows(ResponseStatusException.class,()->service.calculate(watchRequest())).getStatusCode().value());
            release.countDown(); first.get(3,TimeUnit.SECONDS);
        } finally { release.countDown();worker.shutdownNow(); }
    }
}
