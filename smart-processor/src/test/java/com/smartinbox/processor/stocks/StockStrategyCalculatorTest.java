package com.smartinbox.processor.stocks;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StockStrategyCalculatorTest {
    static final Instant NOW=Instant.parse("2026-10-08T18:00:00Z");
    static Map<String,Object> holding(long id,String currency,double value,double quantity){return new LinkedHashMap<>(Map.of("contractId",id,"symbol","DEMO"+id,"currency",currency,"assetClass","STK","marketValue",value,"quantity",quantity,"averageCost",100d));}
    static Map<String,Object> balance(String currency,Object cash,Object settled){Map<String,Object> b=new LinkedHashMap<>();b.put("currency",currency);b.put("cashBalance",cash);b.put("settledCash",settled);return b;}
    static Map<String,Object> portfolio(List<Map<String,Object>> positions,List<Map<String,Object>> balances){return new LinkedHashMap<>(Map.of("asOf",NOW.toString(),"stale",false,"positions",positions,"balances",balances));}
    static Map<String,Object> stats(String currency,double last){return new LinkedHashMap<>(Map.of("status","READY","stale",false,"asOf",NOW.toString(),"currency",currency,"lastClose",last,"mean",100d,"lowerBand",80d,"upperBand",120d,"lastDate","2026-10-07","warnings",List.of()));}
    static StockStrategyService.Settings defaults(){return new StockStrategyService.Settings("AGGRESSIVE",10,3,60);}
    static Map<String,Object> plan(Map<String,Object> p,Map<Long,Map<String,Object>> stats){return StockStrategyCalculator.calculate(p,StockStrategyCalculator.rows(p.get("positions")),stats,defaults(),NOW);}
    static List<Map<String,Object>> rows(Map<String,Object> plan,String key){return StockStrategyCalculator.rows(plan.get(key));}
    static BigDecimal n(Object value){return new BigDecimal(value.toString());}
    static void equal(String expected,Object actual){assertEquals(0,new BigDecimal(expected).compareTo(n(actual)));}

    @Test void distributesCashEquallyAmongCandidatesWithoutExceedingBudgetOrHeadroom(){
        var positions=List.of(holding(1,"USD",100,1),holding(2,"USD",100,1),holding(3,"USD",100,1));
        var result=plan(portfolio(positions,List.of(balance("USD",1000,1000))),Map.of(1L,stats("USD",75),2L,stats("USD",75),3L,stats("USD",75)));
        var budget=rows(result,"budgets").get(0);equal("100",budget.get("reserveAmount"));equal("9",budget.get("feeBuffer"));equal("891",budget.get("spendableBudget"));
        equal("891",budget.get("allocatedAmount"));equal("0",budget.get("remainingBudget"));
        for(var r:rows(result,"recommendations")){assertEquals("BUY_WATCH",r.get("action"));equal("297",r.get("proposedAmount"));assertTrue(n(r.get("proposedQuantity")).multiply(n(r.get("buyReferencePrice"))).compareTo(n(r.get("proposedAmount")))<=0);}
    }
    @Test void reserveUsesCurrentCashAndSettledCapRatherThanBuyingPower(){
        var p=portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,200)));
        p.put("accountSummary",Map.of("currency","USD","availableFunds",150,"buyingPower",100000));
        var b=rows(plan(p,Map.of(1L,stats("USD",75))),"budgets").get(0);
        equal("100",b.get("reserveAmount"));equal("0.5",b.get("feeBuffer"));equal("49.5",b.get("spendableBudget"));
    }
    @Test void fractionalCentReserveDisplayAndSpendableNeverExceedActualCash(){
        var b=rows(plan(portfolio(List.of(holding(1,"USD",0,1)),List.of(balance("USD",new BigDecimal("10.001"),new BigDecimal("10.001")))),Map.of(1L,stats("USD",75))),"budgets").get(0);
        equal("1.01",b.get("reserveAmount"));
        assertTrue(n(b.get("reserveAmount")).add(n(b.get("feeBuffer"))).add(n(b.get("spendableBudget"))).compareTo(new BigDecimal("10.001"))<=0);
    }
    @Test void missingSettlementOrCashNeverFallsBackToAccountTotals(){
        var p=portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,null)));
        p.put("accountSummary",Map.of("currency","USD","availableFunds",1000,"totalCash",1000,"buyingPower",10000));
        var result=plan(p,Map.of(1L,stats("USD",75)));var b=rows(result,"budgets").get(0);
        assertEquals("UNKNOWN",b.get("status"));assertNull(b.get("settledCash"));assertNull(b.get("spendableBudget"));equal("0",rows(result,"recommendations").get(0).get("proposedAmount"));
        assertEquals("PARTIAL",result.get("status"));
    }
    @Test void negativeFundsDisableAllCurrencyBuyAllocations(){
        var positions=List.of(holding(1,"USD",100,1),holding(2,"CAD",100,1));
        var result=plan(portfolio(positions,List.of(balance("USD",1000,1000),balance("CAD",-1,-1))),Map.of(1L,stats("USD",75),2L,stats("CAD",75)));
        for(var b:rows(result,"budgets")){assertEquals("BLOCKED",b.get("status"));equal("0",b.get("allocatedAmount"));}
    }
    @Test void currenciesRemainIndependentAndAvailableFundsOnlyCapsMatchingCurrency(){
        var positions=List.of(holding(1,"USD",100,1),holding(2,"CAD",100,1));
        var p=portfolio(positions,List.of(balance("USD",1000,1000),balance("CAD",200,200)));
        p.put("accountSummary",Map.of("currency","USD","availableFunds",100));var result=plan(p,Map.of(1L,stats("USD",75),2L,stats("CAD",75)));
        var usd=rows(result,"budgets").get(0);var cad=rows(result,"budgets").get(1);equal("0",usd.get("spendableBudget"));equal("178.2",cad.get("spendableBudget"));
    }
    @Test void reductionsAreLimitedToOwnedQuantityAndNeverFundTheBuyBudget(){
        var positions=List.of(holding(1,"USD",900,9),holding(2,"USD",10,1));
        var result=plan(portfolio(positions,List.of(balance("USD",100,100))),Map.of(1L,stats("USD",130),2L,stats("USD",75)));
        var sell=rows(result,"recommendations").get(0);assertEquals("REDUCE",sell.get("action"));assertTrue(n(sell.get("proposedQuantity")).compareTo(new BigDecimal("9"))<=0);
        var budget=rows(result,"budgets").get(0);equal("89.1",budget.get("spendableBudget"));assertTrue(n(budget.get("allocatedAmount")).compareTo(new BigDecimal("89.1"))<=0);
    }
    @Test void upperBandTrimIsTwentyFivePercentAndLowCostAloneDoesNotCauseSale(){
        var p=portfolio(List.of(holding(1,"USD",100,4)),List.of(balance("USD",1000,1000)));
        var trim=rows(plan(p,Map.of(1L,stats("USD",130))),"recommendations").get(0);assertEquals("TRIM",trim.get("action"));equal("1",trim.get("proposedQuantity"));
        var loss=holding(1,"USD",100,4);loss.put("averageCost",1000);
        var hold=rows(plan(portfolio(List.of(loss),List.of(balance("USD",1000,1000))),Map.of(1L,stats("USD",100))),"recommendations").get(0);assertEquals("HOLD",hold.get("action"));
    }
    @Test void unsupportedShortsOptionsMissingHistoryAndDuplicateContractsRequireReview(){
        var shortPosition=holding(1,"USD",100,-1);var option=holding(2,"USD",100,1);option.put("assetClass","OPT");
        var positions=List.of(shortPosition,option,holding(3,"USD",100,1),holding(4,"USD",100,1),holding(4,"CAD",100,1));
        var result=plan(portfolio(positions,List.of(balance("USD",1000,1000),balance("CAD",100,100))),Map.of(1L,stats("USD",75),2L,stats("USD",75),4L,stats("USD",75)));
        assertTrue(rows(result,"recommendations").stream().allMatch(r->r.get("action").equals("REVIEW")));
    }
    @Test void incompletePortfolioOrUnknownMarketValuesCannotAllocateUsingPartialConcentration(){
        var p=portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,1000)));p.put("incompletePositions",true);
        var result=plan(p,Map.of(1L,stats("USD",75)));var b=rows(result,"budgets").get(0);assertNull(b.get("eligibleAssetValue"));assertNull(b.get("spendableBudget"));
        equal("0",rows(result,"recommendations").get(0).get("proposedAmount"));
    }
    @Test void stalePlanClearsAllProposalsAndSummary(){
        var p=portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,1000)));p.put("stale",true);
        var result=plan(p,Map.of(1L,stats("USD",75)));assertEquals("STALE",result.get("status"));
        var r=rows(result,"recommendations").get(0);equal("0",r.get("proposedQuantity"));assertEquals("REVIEW",r.get("action"));
        assertEquals(0,((Map<?,?>)result.get("summary")).get("buyCount"));
    }
    @Test void horizonDoesNotInventForecastAndScenarioReturnsCanAllBeNegative(){
        var s=stats("USD",130);List<Map<String,Object>> points=new ArrayList<>();for(int i=0;i<21;i++)points.add(Map.of("close",i==0?200:i==20?130:150));s.put("points",points);
        var result=plan(portfolio(List.of(holding(1,"USD",100,1)),List.of(balance("USD",1000,1000))),Map.of(1L,s));
        var r=rows(result,"recommendations").get(0);equal("-35",r.get("trailing20ReturnPercent"));equal("35",r.get("maxDrawdownPercent"));
        var scenarios=(Map<?,?>)r.get("scenarios");assertTrue(n(scenarios.get("bullReturnPercent")).signum()<0);assertFalse(scenarios.containsKey("probability"));
    }
    @Test void cashReserveHundredPercentAndPricePrecisionNeverCreatePositiveOverspend(){
        var positions=List.of(holding(1,"USD",1,1));var p=portfolio(positions,List.of(balance("USD",new BigDecimal("1.009"),new BigDecimal("1.009"))));
        var result=StockStrategyCalculator.calculate(p,positions,Map.of(1L,stats("USD",75)),new StockStrategyService.Settings("AGGRESSIVE",100,3,60),NOW);
        equal("0",rows(result,"budgets").get(0).get("spendableBudget"));
    }
}
