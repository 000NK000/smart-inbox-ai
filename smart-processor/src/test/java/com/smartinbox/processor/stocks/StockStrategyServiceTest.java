package com.smartinbox.processor.stocks;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartinbox.processor.stocks.gpt.StockGptService;
import com.smartinbox.processor.stocks.ibkr.StockIbkrService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static com.smartinbox.processor.stocks.StockStrategyCalculatorTest.*;

class StockStrategyServiceTest {
    private StockService stocks;private StockIbkrService ibkr;private StockGptService gpt;private StockSecretStore store;private StockReportRepository reports;private StockStrategyService service;
    private Map<String,Object> portfolio;private final Map<String,Map<String,Object>> disk=new HashMap<>();private final Map<String,StockReport> reportRows=new HashMap<>();
    @BeforeEach void setup(){
        stocks=mock(StockService.class);ibkr=mock(StockIbkrService.class);gpt=mock(StockGptService.class);store=mock(StockSecretStore.class);reports=mock(StockReportRepository.class);
        portfolio=portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,1000)));portfolio.put("accountId","PRIVATE_ACCOUNT");portfolio.put("access_token","PRIVATE_TOKEN");
        when(stocks.portfolio(true)).thenAnswer(call->portfolio);when(stocks.withReportLock(any())).thenAnswer(call->call.<Supplier<?>>getArgument(0).get());
        when(ibkr.status()).thenReturn(Map.of("connected",true));when(ibkr.fetchPriceAnalysisHistory(anyMap())).thenAnswer(call->history((Map<?,?>)call.getArgument(0)));
        when(store.read(anyString())).thenAnswer(call->Optional.ofNullable(disk.get(call.getArgument(0))));
        doAnswer(call->{disk.put(call.getArgument(0),call.getArgument(1));return null;}).when(store).write(anyString(),anyMap());
        when(gpt.analyzeStrategy(anyString(),anyString())).thenReturn("条件方案解释");
        when(reports.saveAndFlush(any())).thenAnswer(call->{StockReport report=call.getArgument(0);reportRows.put(report.id,report);return report;});
        when(reports.findById(anyString())).thenAnswer(call->Optional.ofNullable(reportRows.get(call.getArgument(0))));
        service=new StockStrategyService(stocks,ibkr,gpt,store,reports,new ObjectMapper(),Clock.fixed(NOW,ZoneOffset.UTC));
    }
    private Map<String,Object> history(Map<?,?> position){List<Map<String,Object>> bars=new ArrayList<>();for(int i=0;i<65;i++)bars.add(Map.of("time",LocalDate.parse("2026-10-08").minusDays(65-i).toString(),"close",150-i));return new LinkedHashMap<>(Map.of("contractId",position.get("contractId"),"currency","USD","asOf",NOW.toString(),"bars",bars,"stale",false));}
    @Test void generationReadsOneFreshPortfolioAndDoesNotSendAnyDataToGpt(){
        var plan=service.generate(null);assertEquals("BALANCED",((Map<?,?>)plan.get("settings")).get("riskProfile"));
        assertFalse(plan.toString().contains("PRIVATE"));assertFalse(disk.toString().contains("PRIVATE"));verify(stocks,times(1)).portfolio(true);verify(stocks,never()).portfolio(false);verifyNoInteractions(gpt);
        assertNotNull(service.latest().get("plan"));
    }
    @Test void invalidSettingsAreRejectedBeforeReadingPrivateData(){
        for(double reserve:List.of(-1d,101d,Double.NaN,Double.POSITIVE_INFINITY))assertThrows(ResponseStatusException.class,()->service.generate(new StockStrategyService.Request("AGGRESSIVE",reserve,3,60)));
        assertThrows(ResponseStatusException.class,()->service.generate(new StockStrategyService.Request("UNKNOWN",10d,3,60)));
        assertThrows(ResponseStatusException.class,()->service.generate(new StockStrategyService.Request("AGGRESSIVE",10d,2,60)));
        assertThrows(ResponseStatusException.class,()->service.generate(new StockStrategyService.Request("AGGRESSIVE",10d,3,10)));
        verifyNoInteractions(stocks,ibkr,gpt);
    }
    @Test void staleOrUndatedPortfolioCannotDriveCashAllocation(){
        portfolio.put("stale",true);assertThrows(ResponseStatusException.class,()->service.generate(null));
        portfolio.put("stale",false);portfolio.remove("asOf");assertThrows(ResponseStatusException.class,()->service.generate(null));
        verify(ibkr,never()).fetchPriceAnalysisHistory(anyMap());verify(store,never()).write(anyString(),anyMap());
    }
    @Test void historyFailureIsPerPositionAndRemovesOnlyThatProposal(){
        portfolio.put("positions",List.of(holding(1,"USD",100,1),holding(2,"USD",100,1)));
        when(ibkr.fetchPriceAnalysisHistory(argThat(p->p.get("contractId") instanceof Number n&&n.longValue()==1))).thenThrow(new IllegalStateException("PRIVATE_UPSTREAM"));
        var result=service.generate(null);assertEquals("PARTIAL",result.get("status"));assertFalse(result.toString().contains("PRIVATE"));
        assertTrue(rows(result,"recommendations").stream().anyMatch(r->"REVIEW".equals(r.get("action"))));
    }
    @Test void moreThanTwentyStocksAreExplicitlyLeftForReviewAndMoreThanHundredDisablesBuyBudget(){
        List<Map<String,Object>> positions=new ArrayList<>();for(int i=1;i<=101;i++)positions.add(holding(i,"USD",1,1));portfolio.put("positions",positions);
        var plan=service.generate(null);assertEquals(1,plan.get("excludedCount"));assertEquals(20,plan.get("historyAttemptedCount"));
        assertEquals(100,rows(plan,"recommendations").size());assertEquals("PARTIAL",plan.get("status"));
        assertNull(rows(plan,"budgets").get(0).get("spendableBudget"));assertTrue(rows(plan,"recommendations").stream().allMatch(r->n(r.get("proposedAmount")).signum()==0));
    }
    @Test void brokerConnectionChangeBeforeCommitCannotRestoreDeletedPlan(){
        when(ibkr.priceAnalysisGeneration()).thenReturn(0L,1L);
        assertThrows(ResponseStatusException.class,()->service.generate(null));verify(store,never()).write(anyString(),anyMap());
    }
    @Test void manualExplanationUsesSavedPlanScopedGptAndReportIdOnly(){
        var plan=service.generate(null);clearInvocations(ibkr,stocks);
        var report=service.explain((String)plan.get("id"),new StockStrategyService.ExplainRequest("synthetic-model"));
        assertEquals("PORTFOLIO_STRATEGY",report.scope);
        var prompt=org.mockito.ArgumentCaptor.forClass(String.class);verify(gpt).analyzeStrategy(eq("synthetic-model"),prompt.capture());verify(gpt,never()).analyze(anyString(),anyString());
        assertFalse(prompt.getValue().contains("PRIVATE"));assertTrue(prompt.getValue().contains("spendableBudget"));verify(stocks,never()).portfolio(anyBoolean());
        assertTrue(disk.toString().contains("reportId"));assertFalse(disk.toString().contains("条件方案解释"));
        assertNotNull(((Map<?,?>)service.latest().get("plan")).get("report"));reportRows.clear();assertNull(((Map<?,?>)service.latest().get("plan")).get("report"));
    }
    @Test void expiredSavedPlanKeepsHistoricalNumbersButClearsProposalsAndDisablesGpt(){
        var plan=service.generate(null);
        service=new StockStrategyService(stocks,ibkr,gpt,store,reports,new ObjectMapper(),Clock.fixed(NOW.plusSeconds(86401),ZoneOffset.UTC));
        var old=(Map<String,Object>)service.latest().get("plan");assertEquals("STALE",old.get("status"));
        assertTrue(rows(old,"recommendations").stream().allMatch(r->r.get("action").equals("REVIEW")));
        assertThrows(ResponseStatusException.class,()->service.explain((String)plan.get("id"),new StockStrategyService.ExplainRequest("synthetic-model")));verifyNoInteractions(gpt);
    }
    @Test void newPlanOrBrokerChangeDuringGptPreventsAttachingOldResult(){
        var generation=new AtomicLong();when(ibkr.priceAnalysisGeneration()).thenAnswer(call->generation.get());var plan=service.generate(null);
        when(gpt.analyzeStrategy(anyString(),anyString())).thenAnswer(call->{generation.incrementAndGet();return "解读";});
        assertThrows(ResponseStatusException.class,()->service.explain((String)plan.get("id"),new StockStrategyService.ExplainRequest("synthetic-model")));
        verify(reports,never()).saveAndFlush(any());
    }
    @Test void replacementPlanDuringGptIsNotOverwrittenByPreviousReport(){
        var plan=service.generate(null);
        when(gpt.analyzeStrategy(anyString(),anyString())).thenAnswer(call->{service.generate(null);return "解读";});
        assertThrows(ResponseStatusException.class,()->service.explain((String)plan.get("id"),new StockStrategyService.ExplainRequest("synthetic-model")));
        verify(reports,never()).saveAndFlush(any());
    }
}
