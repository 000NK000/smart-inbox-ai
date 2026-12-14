package com.smartinbox.processor.stocks;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.*;

/** Conditional, cash-funded research scenarios. No order object or broker mutation is produced. */
final class StockStrategyCalculator {
    private static final BigDecimal ZERO=BigDecimal.ZERO, HUNDRED=new BigDecimal("100");
    private StockStrategyCalculator() {}

    static Map<String,Object> calculate(Map<String,Object> portfolio, List<Map<String,Object>> positions,
            Map<Long,Map<String,Object>> statistics, StockStrategyService.Settings settings, Instant now) {
        Map<String,Object> plan=new LinkedHashMap<>();
        plan.put("id",UUID.randomUUID().toString());plan.put("generatedAt",now.toString());plan.put("asOf",portfolio.get("asOf"));
        plan.put("source","IBKR");plan.put("report",null);
        int cap=switch(settings.riskProfile()){case "AGGRESSIVE"->35;case "BALANCED"->25;default->20;};
        plan.put("settings",Map.of("riskProfile",settings.riskProfile(),"reservePercent",settings.reservePercent(),
                "horizonMonths",settings.horizonMonths(),"window",settings.window(),"concentrationCapPercent",cap,"bandMultiplier",1));
        List<String> warnings=new ArrayList<>();
        List<Map<String,Object>> balances=rows(portfolio.get("balances"));
        Map<?,?> summary=portfolio.get("accountSummary") instanceof Map<?,?> m?m:Map.of();
        boolean borrowing=balances.stream().anyMatch(b->negative(b.get("cashBalance"))||negative(b.get("settledCash")))||negative(summary.get("availableFunds"));
        if(borrowing)warnings.add("检测到负现金、负已结算现金或负可用资金，本方案不分配任何新增买入金额，避免扩大借款。");
        Set<String> currencies=new LinkedHashSet<>();
        for(Map<String,Object> balance:balances)if(currency(balance.get("currency"))!=null)currencies.add((String)balance.get("currency"));
        for(Map<String,Object> p:positions)if(currency(p.get("currency"))!=null)currencies.add((String)p.get("currency"));
        List<Map<String,Object>> budgets=new ArrayList<>();Map<String,Map<String,Object>> byCurrency=new LinkedHashMap<>();
        for(String currency:currencies){
            List<Map<String,Object>> matches=balances.stream().filter(b->currency.equals(b.get("currency"))).toList();
            Map<String,Object> balance=matches.size()==1?matches.get(0):Map.of();
            BigDecimal cash=decimal(balance.get("cashBalance")),settled=decimal(balance.get("settledCash"));
            BigDecimal available=currency.equals(summary.get("currency"))?decimal(summary.get("availableFunds")):null;
            BigDecimal reserve=cash==null?null:cash.max(ZERO).multiply(BigDecimal.valueOf(settings.reservePercent())).divide(HUNDRED,2,RoundingMode.UP).min(cash.max(ZERO));
            Map<String,Object> budget=new LinkedHashMap<>();budget.put("currency",currency);budget.put("cashBalance",cash);budget.put("settledCash",settled);
            budget.put("availableFunds",available);budget.put("reserveAmount",reserve);
            BigDecimal assetValue=cash==null?null:cash.max(ZERO);
            for(Map<String,Object> p:positions)if(currency.equals(p.get("currency"))&&supported(p)){
                BigDecimal value=nonnegative(p.get("marketValue"));
                if(value==null)assetValue=null;else if(assetValue!=null)assetValue=assetValue.add(value);
            }
            if(Boolean.TRUE.equals(portfolio.get("incompletePositions")))assetValue=null;
            budget.put("eligibleAssetValue",assetValue);
            String status="AVAILABLE",message="仅使用同币种现金与已结算资金，扣除现金预留和 1% 费用缓冲。";
            BigDecimal fee=null,spendable=null;
            if(matches.size()!=1||cash==null||settled==null){status="UNKNOWN";message="缺少唯一币种现金或已结算现金数据，暂不分配买入金额。";}
            else if(borrowing){status="BLOCKED";message="账户存在负资金，本方案禁止新增买入分配。";spendable=ZERO;fee=ZERO;}
            else{
                BigDecimal limit=cash.min(settled);if(available!=null)limit=limit.min(available);
                BigDecimal afterReserve=limit.subtract(reserve).max(ZERO);
                fee=afterReserve.multiply(new BigDecimal("0.01")).setScale(2,RoundingMode.UP).min(afterReserve);
                spendable=afterReserve.subtract(fee).max(ZERO).setScale(2,RoundingMode.DOWN);
                if(assetValue==null||assetValue.signum()<=0){status="UNKNOWN";message="同币种持仓市值不完整，无法核实集中度上限，暂不分配买入金额。";spendable=null;}
            }
            budget.put("status",status);budget.put("message",message);budget.put("feeBuffer",fee);budget.put("spendableBudget",spendable);
            budget.put("allocatedAmount",ZERO);budget.put("remainingBudget",spendable);
            budgets.add(budget);byCurrency.put(currency,budget);
        }
        List<Map<String,Object>> recommendations=new ArrayList<>();
        Map<Long,Long> occurrences=new HashMap<>();
        positions.forEach(p->{Long id=id(p);if(id!=null)occurrences.merge(id,1L,Long::sum);});
        for(int index=0;index<positions.size();index++){
            Map<String,Object> p=positions.get(index);Long id=id(p);Map<String,Object> stat=id==null?Map.of():statistics.getOrDefault(id,Map.of());
            Map<String,Object> r=new LinkedHashMap<>();r.put("key",Objects.toString(id,"unknown")+":"+index);r.put("contractId",id);
            for(String field:List.of("symbol","name","currency","averageCost","marketValue"))r.put(field,p.get(field));
            if(r.get("symbol")==null)r.put("symbol",Objects.toString(p.get("name"),"未识别合约"));
            r.put("quantityOwned",p.get("quantity"));r.put("concentrationCapPercent",cap);r.put("weightPercent",null);
            r.put("action","REVIEW");r.put("reason","历史数据或持仓资料不完整，请先核实后再规划。");
            r.put("proposedQuantity",ZERO);r.put("proposedAmount",ZERO);r.put("allocationStatus","NOT_APPLICABLE");
            r.put("warnings",stat.getOrDefault("warnings",List.of()));r.put("historyAsOf",stat.get("asOf"));
            for(String field:List.of("lastClose","lastDate","mean","lowerBand","upperBand","costReturnPercent"))r.put(field,stat.get(field));
            r.put("trailing20ReturnPercent",null);r.put("maxDrawdownPercent",null);
            r.put("buyReferencePrice",null);r.put("sellReferencePrice",null);r.put("scenarios",null);
            recommendations.add(r);
            if(!supported(p)||currency(p.get("currency"))==null||id==null||occurrences.getOrDefault(id,0L)!=1){
                r.put("reason","仅规划币种明确、数量为正且合约唯一的股票或 ETF；空头、期权及其他类型需单独核实。");continue;
            }
            if(!"READY".equals(stat.get("status"))||Boolean.TRUE.equals(stat.get("stale"))||!Objects.equals(p.get("currency"),stat.get("currency")))continue;
            BigDecimal lower=positive(stat.get("lowerBand")),upper=positive(stat.get("upperBand")),last=positive(stat.get("lastClose")),mean=positive(stat.get("mean"));
            if(lower==null||upper==null||last==null||mean==null||lower.compareTo(upper)>=0)continue;
            r.put("buyReferencePrice",lower);r.put("sellReferencePrice",upper);
            r.put("scenarios",Map.of("bear",lower,"base",mean,"bull",upper,"basis","HISTORICAL_BANDS",
                    "bearReturnPercent",relative(lower,last),"baseReturnPercent",relative(mean,last),"bullReturnPercent",relative(upper,last)));
            List<Map<String,Object>> points=rows(stat.get("points"));
            if(points.size()>=21){BigDecimal previous=positive(points.get(points.size()-21).get("close"));if(previous!=null)r.put("trailing20ReturnPercent",relative(last,previous));}
            BigDecimal peak=ZERO,drawdown=ZERO;
            for(Map<String,Object> point:points){BigDecimal close=positive(point.get("close"));if(close==null)continue;peak=peak.max(close);drawdown=drawdown.max(peak.subtract(close).multiply(HUNDRED).divide(peak,6,RoundingMode.HALF_UP));}
            if(!points.isEmpty())r.put("maxDrawdownPercent",drawdown);
            Map<String,Object> budget=byCurrency.get((String)p.get("currency"));
            BigDecimal assets=budget==null?null:positive(budget.get("eligibleAssetValue")),value=nonnegative(p.get("marketValue")),owned=positive(p.get("quantity"));
            if(assets!=null&&value!=null)r.put("weightPercent",value.multiply(HUNDRED).divide(assets,4,RoundingMode.HALF_UP));
            BigDecimal limit=assets==null?null:assets.multiply(BigDecimal.valueOf(cap)).divide(HUNDRED);
            if(limit!=null&&value!=null&&value.compareTo(limit)>0&&value.signum()>0){
                r.put("action","REDUCE");r.put("reason","同币种合格资产内该股票超过集中度上限，可考虑在参考卖出价附近分批降低集中度。");
                BigDecimal qty=owned.multiply(value.subtract(limit)).divide(value,6,RoundingMode.DOWN).min(owned);
                sell(r,qty,upper);
            }else if(last.compareTo(upper)>=0){
                r.put("action","TRIM");r.put("reason","最后有效收盘价位于历史区间上沿或以上，可观察卖出参考价，示例为减持现有数量的 25%。");
                sell(r,owned.multiply(new BigDecimal("0.25")).setScale(6,RoundingMode.DOWN),upper);
            }else if(last.compareTo(lower)<=0){
                r.put("action","BUY_WATCH");r.put("reason","最后有效收盘价位于历史区间下沿或以下；仅在重新核实价格和资料后观察买入机会。");
                r.put("allocationStatus","WATCH_ONLY");
                BigDecimal headroom=limit==null||value==null?ZERO:limit.subtract(value).max(ZERO).setScale(2,RoundingMode.DOWN);
                r.put("allocationHeadroom",headroom);
            }else{
                r.put("action","HOLD");r.put("reason","最后有效收盘价处于历史观察区间内，本规则没有触发新增买入或减持观察条件。");
            }
        }
        for(Map<String,Object> budget:budgets){
            if(!"AVAILABLE".equals(budget.get("status")))continue;
            List<Map<String,Object>> candidates=recommendations.stream().filter(r->"BUY_WATCH".equals(r.get("action"))&&Objects.equals(r.get("currency"),budget.get("currency"))&&positive(r.get("allocationHeadroom"))!=null).toList();
            BigDecimal remaining=(BigDecimal)budget.get("spendableBudget");
            Map<Map<String,Object>,BigDecimal> amounts=new IdentityHashMap<>();candidates.forEach(r->amounts.put(r,ZERO));
            // Water-fill equally, redistributing only unused headroom. Loop count is bounded by candidate count.
            for(int round=0;round<=candidates.size()&&remaining.compareTo(new BigDecimal("0.01"))>=0;round++){
                List<Map<String,Object>> open=candidates.stream().filter(r->((BigDecimal)r.get("allocationHeadroom")).subtract(amounts.get(r)).compareTo(new BigDecimal("0.01"))>=0).toList();
                if(open.isEmpty())break;
                BigDecimal share=remaining.divide(BigDecimal.valueOf(open.size()),2,RoundingMode.DOWN);if(share.signum()==0)break;
                for(Map<String,Object> r:open){BigDecimal add=share.min(((BigDecimal)r.get("allocationHeadroom")).subtract(amounts.get(r)));amounts.put(r,amounts.get(r).add(add));remaining=remaining.subtract(add);}
            }
            BigDecimal allocated=ZERO;
            for(Map<String,Object> r:candidates){
                BigDecimal price=(BigDecimal)r.get("buyReferencePrice"),amount=amounts.get(r);
                BigDecimal qty=amount.divide(price,6,RoundingMode.DOWN);
                // Reserve the rounded-up notional so qty * reference price never exceeds the displayed allocation.
                BigDecimal actual=qty.multiply(price).setScale(2,RoundingMode.UP);
                if(actual.compareTo(amount)>0){qty=qty.subtract(new BigDecimal("0.000001")).max(ZERO);actual=qty.multiply(price).setScale(2,RoundingMode.UP);}
                if(qty.signum()>0&&actual.signum()>0){r.put("proposedQuantity",qty);r.put("proposedAmount",actual);r.put("allocationStatus","ALLOCATED");allocated=allocated.add(actual);}
            }
            budget.put("allocatedAmount",allocated);budget.put("remainingBudget",((BigDecimal)budget.get("spendableBudget")).subtract(allocated));
        }
        recommendations.forEach(r->r.remove("allocationHeadroom"));
        plan.put("budgets",budgets);plan.put("recommendations",recommendations);
        boolean partial=budgets.isEmpty()||budgets.stream().anyMatch(b->!"AVAILABLE".equals(b.get("status")))||recommendations.stream().anyMatch(r->"REVIEW".equals(r.get("action")));
        plan.put("status",Boolean.TRUE.equals(portfolio.get("stale"))?"STALE":partial?"PARTIAL":"READY");
        if(Boolean.TRUE.equals(portfolio.get("stale")))disableAllocations(plan);
        plan.put("warnings",warnings);
        plan.put("assumptions",List.of(
                "这是基于当前持仓、现金和历史收盘价的条件研究方案，不是订单，也不预测股价一定达到某个目标。",
                "现金预留比例作用于当前现金余额；再以现金、已结算现金及同币种可用资金的较低者扣除预留，并保留 1% 费用缓冲。缓冲不是实际手续费报价。",
                "每个币种单独计算；不使用购买力、杠杆、尚未结算的卖出款或假设将来的卖出所得，也不自动换汇。",
                "集中度分母是同币种多头股票与 ETF 的已知市值加非负现金，不等于含期权、空头及汇率换算的完整账户净值。",
                "历史下沿、均值、上沿情景只是历史价格位置假设，没有概率或未来置信度。持有期限不会被机械外推成预测收益。",
                "数量只保留 6 位小数的规划示例；实际交易是否支持碎股、最小数量及手续费必须另行核实。所有买卖都需要你自己决定和执行。",
                "预算是条件情景，尚未核实未成交挂单占款或实际手续费；历史情景不一定跨越最后收盘价，不能理解为必然的上涨或下跌预测。",
                "成本仅作价格对比，不因低于成本就要求卖出；价格区间可能因趋势、财报、拆股和分红失效。"));
        int buy=0,sell=0,hold=0,review=0;for(var r:recommendations)switch((String)r.get("action")){case "BUY_WATCH"->buy++;case "REDUCE","TRIM"->sell++;case "HOLD"->hold++;default->review++;}
        plan.put("summary",Map.of("buyCount",buy,"sellCount",sell,"holdCount",hold,"reviewCount",review));
        return plan;
    }

    static void disableAllocations(Map<String,Object> plan){
        for(Map<String,Object> budget:rows(plan.get("budgets"))){budget.put("status","BLOCKED");budget.put("allocatedAmount",ZERO);budget.put("remainingBudget",budget.get("spendableBudget"));budget.put("message","方案已过期或数据不完整；请重新计算后使用分配金额。");}
        for(Map<String,Object> row:rows(plan.get("recommendations"))){row.put("proposedQuantity",ZERO);row.put("proposedAmount",ZERO);row.put("allocationStatus","NOT_APPLICABLE");row.put("action","REVIEW");row.put("reason","方案已过期，请重新读取持仓、现金和行情后计算。");}
        plan.put("summary",Map.of("buyCount",0,"sellCount",0,"holdCount",0,"reviewCount",rows(plan.get("recommendations")).size()));
    }
    private static BigDecimal relative(BigDecimal price,BigDecimal reference){return price.subtract(reference).multiply(HUNDRED).divide(reference,4,RoundingMode.HALF_UP);}
    private static void sell(Map<String,Object> r,BigDecimal quantity,BigDecimal price){r.put("proposedQuantity",quantity);r.put("proposedAmount",quantity.multiply(price).setScale(2,RoundingMode.DOWN));}
    static boolean supported(Map<String,Object> p){return "STK".equals(p.get("assetClass"))&&positive(p.get("quantity"))!=null;}
    static Long id(Map<String,Object> p){return p.get("contractId") instanceof Number n&&n.longValue()>0?n.longValue():null;}
    static String currency(Object value){return value instanceof String s&&s.matches("[A-Z]{3}")?s:null;}
    static BigDecimal decimal(Object value){try{return value instanceof Number n&&Double.isFinite(n.doubleValue())?new BigDecimal(n.toString()):null;}catch(RuntimeException invalid){return null;}}
    private static BigDecimal positive(Object value){BigDecimal n=decimal(value);return n!=null&&n.signum()>0?n:null;}
    private static BigDecimal nonnegative(Object value){BigDecimal n=decimal(value);return n!=null&&n.signum()>=0?n:null;}
    private static boolean negative(Object value){BigDecimal n=decimal(value);return n!=null&&n.signum()<0;}
    @SuppressWarnings("unchecked") static List<Map<String,Object>> rows(Object value){return value instanceof List<?> list?list.stream().filter(Map.class::isInstance).map(v->(Map<String,Object>)v).toList():List.of();}
}
