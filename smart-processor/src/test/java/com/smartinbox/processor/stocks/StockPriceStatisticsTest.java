package com.smartinbox.processor.stocks;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class StockPriceStatisticsTest {
    private static final Instant NOW=Instant.parse("2026-10-08T15:00:00Z");
    private Map<String,Object> target() { return new LinkedHashMap<>(Map.of("scope","PORTFOLIO","key","PORTFOLIO:1","contractId",1L,"symbol","DEMO","currency","USD","averageCost",100d)); }
    private List<Map<String,Object>> bars(int count) {
        List<Map<String,Object>> rows=new ArrayList<>();
        for(int i=0;i<count;i++) rows.add(new LinkedHashMap<>(Map.of("time", LocalDate.parse("2026-10-08").minusDays(count-i).toString(),"close",100d+i)));
        return rows;
    }
    private Map<String,Object> history(List<Map<String,Object>> bars) { return new LinkedHashMap<>(Map.of("asOf",NOW.toString(),"contractId",1L,"currency","USD","bars",bars,"stale",false,"delayed",false)); }
    private double number(Map<String,Object> result,String key) { return ((Number)result.get(key)).doubleValue(); }

    @Test void knownPopulationStatisticsAndCostAreCalculatedWithoutForecastClaims() {
        var result=StockPriceStatistics.calculate(target(),history(bars(20)),20,1,NOW);
        assertEquals("READY",result.get("status")); assertEquals(20,result.get("sampleSize"));
        assertEquals(109.5,number(result,"mean"),1e-6); assertEquals(Math.sqrt(33.25),number(result,"standardDeviation"),1e-6);
        assertEquals(109.5-Math.sqrt(33.25),number(result,"lowerBand"),1e-6);
        assertEquals(109.5+Math.sqrt(33.25),number(result,"upperBand"),1e-6);
        assertEquals(19,number(result,"costReturnPercent"),1e-6); assertEquals("ABOVE_UPPER",result.get("zone"));
        assertEquals((number(result,"lowerBand")/119-1)*100,number(result,"distanceToLowerPercent"),1e-6);
        assertFalse(result.containsKey("confidence")); assertEquals("UNKNOWN",result.get("adjustment"));
    }
    @Test void sortsAndUsesOnlyTheRequestedLastTradingObservations() {
        var rows=bars(40); Collections.reverse(rows);
        var result=StockPriceStatistics.calculate(target(),history(rows),20,2,NOW);
        assertEquals(129.5,number(result,"mean"),1e-6); assertEquals(20,result.get("sampleSize"));
        assertEquals("2026-09-18",result.get("firstDate"));
    }
    @Test void excludesTodayFutureAndOffsetTimestampsThatFallTodayInUtc() {
        var rows=bars(20);
        rows.add(Map.of("time","2026-10-08","close",99999));
        rows.add(Map.of("time","2026-10-09","close",99999));
        rows.add(Map.of("time","2026-10-07T23:30:00-12:00","close",88888));
        var result=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals(109.5,number(result,"mean"),1e-6); assertEquals(20,result.get("sampleSize"));
        assertTrue(result.get("warnings").toString().contains("3 条"));
    }
    @Test void duplicatesDoNotIncreaseSampleCountAndConflictingDailyClosesFailClosed() {
        var rows=bars(19); rows.add(new LinkedHashMap<>(rows.get(0)));
        var result=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals("INSUFFICIENT_DATA",result.get("status")); assertEquals(19,result.get("sampleSize")); assertNull(result.get("lowerBand"));
        rows.add(Map.of("time",rows.get(0).get("time"),"close",101));
        assertEquals("UNAVAILABLE",StockPriceStatistics.calculate(target(),history(rows),20,1,NOW).get("status"));
    }
    @Test void invalidPricesAreExcludedWithoutInterpolationOrShorteningTheWindow() {
        var rows=bars(24); rows.get(0).put("close",null); rows.get(1).put("close",0);
        rows.get(2).put("close",-2); rows.get(3).put("close",Double.NaN);
        var result=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals(20,result.get("sampleSize")); assertEquals(113.5,number(result,"mean"),1e-6);
        var insufficient=StockPriceStatistics.calculate(target(),history(rows),60,1,NOW);
        assertEquals("INSUFFICIENT_DATA",insufficient.get("status")); assertNull(insufficient.get("mean"));
        assertEquals(100d,insufficient.get("averageCost"));
    }
    @Test void constantOrSplitLikeSeriesDoNotProduceSignals() {
        var rows=bars(20); rows.forEach(row->row.put("close",100));
        var constant=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals("UNSUPPORTED",constant.get("status")); assertNull(constant.get("lowerBand"));
        rows.get(19).put("close",200);
        var jump=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals("UNSUPPORTED",jump.get("status")); assertNull(jump.get("lowerBand"));
    }
    @Test void roundingCannotCreateCollapsedOrNonpositiveBands() {
        var rows=bars(20); for(int i=0;i<20;i++) rows.get(i).put("close",.00000010+i*.000000001);
        var result=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals("UNSUPPORTED",result.get("status")); assertNull(result.get("lowerBand"));
    }
    @Test void staleInputsRemainHistoricalAndNeverEmitCurrentZone() {
        var old=history(bars(20)); old.put("stale",true);
        var result=StockPriceStatistics.calculate(target(),old,20,1,NOW);
        assertEquals("STALE",result.get("status")); assertEquals("UNAVAILABLE",result.get("zone")); assertNotNull(result.get("mean"));
        var oldDates=StockPriceStatistics.calculate(target(),history(bars(20)),20,1,NOW.plusSeconds(10*86400));
        assertEquals("STALE",oldDates.get("status"));
    }
    @Test void unknownOrMismatchedCurrencyNeverProducesCostComparison() {
        var data=history(bars(20)); data.put("currency",null);
        var result=StockPriceStatistics.calculate(target(),data,20,1,NOW);
        assertEquals("READY",result.get("status")); assertNull(result.get("currency")); assertNull(result.get("averageCost")); assertNull(result.get("costReturnPercent"));
        data.put("currency","CAD"); assertNull(StockPriceStatistics.calculate(target(),data,20,1,NOW).get("costReturnPercent"));
    }
    @Test void unparseableDatesFailClosed() {
        var rows=bars(20); rows.get(0).put("time","tomorrow");
        var result=StockPriceStatistics.calculate(target(),history(rows),20,1,NOW);
        assertEquals("UNAVAILABLE",result.get("status")); assertNull(result.get("lowerBand"));
    }
}
