package com.smartinbox.processor.stocks;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Descriptive price-level statistics, not a forecast, fair valuation, or probability model. */
final class StockPriceStatistics {
    private StockPriceStatistics() {}

    static Map<String, Object> calculate(Map<String, Object> target, Map<String, Object> history,
                                         int window, double multiplier, Instant now) {
        Map<String, Object> result = empty(target, window, multiplier, now);
        result.put("asOf", history.get("asOf"));
        result.put("delayed", history.get("delayed"));
        result.put("currency", history.get("currency"));
        result.put("contractId", history.get("contractId"));
        Double cost = positive(target.get("averageCost"));
        boolean comparableCost = cost != null && history.get("currency") != null && history.get("currency").equals(target.get("currency"));
        if (comparableCost) result.put("averageCost", cost);
        List<String> warnings = new ArrayList<>(List.of(
                "区间 = 最近 N 个已结束日期的收盘价均值 ± k × 价格总体标准差；不是公允价值、预测区间或买卖指令。",
                "仅使用历史收盘价判断位置，不代表当前实时价格；价格可能长期偏离均值。",
                "IBKR 未确认本序列的拆股、分红复权口径；重大公司行动可能使均价失真。",
                "交易所收盘状态未确认，保守排除 UTC 今天及未来日期；不会补齐休市或缺失价格。"));
        if (history.get("currency") == null) warnings.add("报价币种未提供；数值仅沿用该合约的原始报价单位，不进行持仓成本或跨币种比较。");
        if (history.get("delayed") == null) warnings.add("数据源未提供延迟标记，不能确认行情实时性。");
        else if (Boolean.TRUE.equals(history.get("delayed"))) warnings.add("IBKR 将历史行情标记为延迟数据。");
        result.put("warnings", warnings);
        if (!(history.get("bars") instanceof List<?> bars)) return unavailable(result, "UNAVAILABLE", "历史数据格式暂不支持");
        TreeMap<LocalDate, Double> dates = new TreeMap<>();
        int omitted = 0, duplicates = 0;
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        for (Object raw : bars) {
            if (!(raw instanceof Map<?, ?> bar)) return unavailable(result, "UNAVAILABLE", "历史数据格式暂不支持");
            LocalDate date = date(bar.get("time"));
            if (date == null) return unavailable(result, "UNAVAILABLE", "历史日期格式暂不支持，未猜测时间");
            Double close = positive(bar.get("close"));
            if (!date.isBefore(today) || close == null) { omitted++; continue; }
            Double previous = dates.putIfAbsent(date, close);
            if (previous != null) {
                if (Double.compare(previous, close) != 0) return unavailable(result, "UNAVAILABLE", "同一日期返回了相互冲突的收盘价，未任选一个价格");
                duplicates++;
            }
        }
        if (omitted > 0) warnings.add("已排除 " + omitted + " 条尚未确认结束日期、缺失或无效价格，未插值。");
        if (duplicates > 0) warnings.add("已去除 " + duplicates + " 条日期和收盘价完全相同的重复记录。");
        List<Map.Entry<LocalDate, Double>> all = new ArrayList<>(dates.entrySet());
        List<Map.Entry<LocalDate, Double>> selected = all.subList(Math.max(0, all.size() - window), all.size());
        result.put("sampleSize", selected.size());
        result.put("points", selected.stream().map(row -> Map.of("date", row.getKey().toString(), "close", row.getValue())).toList());
        if (selected.isEmpty()) return unavailable(result, "INSUFFICIENT_DATA", "暂无已结束日期的有效收盘价");
        result.put("firstDate", selected.get(0).getKey().toString());
        LocalDate lastDate = selected.get(selected.size() - 1).getKey();
        result.put("lastDate", lastDate.toString());
        double last = selected.get(selected.size() - 1).getValue();
        result.put("lastClose", last);
        if (comparableCost) result.put("costReturnPercent", rounded((last/cost-1)*100));
        boolean stale = Boolean.TRUE.equals(history.get("stale")) || Boolean.TRUE.equals(target.get("stale"))
                || lastDate.isBefore(today.minusDays(7));
        result.put("stale", stale);
        if (stale) warnings.add("历史价格或持仓快照已过期／刷新失败，仅供回看；请成功更新后再判断区间位置。");
        if (selected.size() < window) return unavailable(result, "INSUFFICIENT_DATA", "需要 " + window + " 个有效日收盘价，目前只有 " + selected.size() + " 个；可缩短窗口");
        double mean = 0, m2 = 0; int n = 0;
        for (var row : selected) { n++; double delta = row.getValue() - mean; mean += delta/n; m2 += delta * (row.getValue()-mean); }
        double sigma = Math.sqrt(m2/n);
        if (!Double.isFinite(mean) || !Double.isFinite(sigma)) return unavailable(result, "UNAVAILABLE", "数值范围异常，无法可靠计算");
        result.put("mean", rounded(mean)); result.put("standardDeviation", rounded(sigma));
        for (int i=1; i<selected.size(); i++) {
            if (Math.abs(selected.get(i).getValue()/selected.get(i-1).getValue()-1) > 0.4) {
                warnings.add("观察到相邻有效日超过 40% 的价格跳变；可能是拆股、公司行动或剧烈波动，需先核实原始数据。");
                return unavailable(result, "UNSUPPORTED", "价格序列存在显著跳变，暂不生成买卖参考区间");
            }
            if (selected.get(i).getKey().isAfter(selected.get(i-1).getKey().plusDays(10)))
                warnings.add("样本日期间存在超过 10 天的空档，均价可能不能反映连续交易情况。");
        }
        if (sigma <= Math.ulp(mean)*4) return unavailable(result, "UNSUPPORTED", "样本价格没有可辨识波动，无法形成有意义的区间");
        double lower = mean - multiplier*sigma, upper = mean + multiplier*sigma;
        if (lower <= 0 || !Double.isFinite(upper) || rounded(lower) <= 0 || rounded(lower) >= rounded(upper))
            return unavailable(result, "UNSUPPORTED", "当前参数得到无效或精度不足的价格边界，请调整参数或核实数据");
        result.put("lowerBand", rounded(lower)); result.put("upperBand", rounded(upper));
        result.put("deviationPercent", rounded((last/mean-1)*100));
        result.put("distanceToLowerPercent", rounded((lower/last-1)*100));
        result.put("distanceToUpperPercent", rounded((upper/last-1)*100));
        if (comparableCost) {
            warnings.add("成本对比是历史收盘价相对 IBKR 平均成本的价格差，未额外计入手续费、税费、分红或汇率，不能当作总回报。");
        }
        result.put("status", stale ? "STALE" : "READY");
        result.put("zone", stale ? "UNAVAILABLE" : last <= lower ? "BELOW_LOWER" : last >= upper ? "ABOVE_UPPER" : "WITHIN_BAND");
        result.put("message", stale ? "显示上次可用的历史区间；请更新数据" : "参考区间已按历史数据计算；观察位置以最后一个有效收盘价为准");
        return result;
    }

    static Map<String, Object> empty(Map<String, Object> target, int window, double multiplier, Instant now) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : List.of("key", "scope", "contractId", "watchId", "symbol", "name", "currency", "exchange")) result.put(key, target.get(key));
        result.put("id", UUID.randomUUID().toString()); result.put("generatedAt", now.toString());
        result.put("window", window); result.put("bandMultiplier", multiplier); result.put("source", "IBKR");
        result.put("asOf", now.toString()); result.put("stale", false); result.put("delayed", null);
        result.put("adjustment", "UNKNOWN"); result.put("sampleSize", 0); result.put("zone", "UNAVAILABLE");
        result.put("warnings", List.of()); result.put("points", List.of());
        for (String key : List.of("firstDate", "lastDate", "lastClose", "mean", "standardDeviation", "lowerBand", "upperBand",
                "deviationPercent", "distanceToLowerPercent", "distanceToUpperPercent", "averageCost", "costReturnPercent")) result.put(key, null);
        return result;
    }

    static Map<String, Object> unavailable(Map<String, Object> result, String status, String message) {
        result.put("status", status); result.put("message", message); result.put("zone", "UNAVAILABLE"); return result;
    }
    static Double positive(Object value) {
        return value instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue() > 0 ? n.doubleValue() : null;
    }
    private static Double rounded(double value) { return BigDecimal.valueOf(value).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
    private static LocalDate date(Object value) {
        if (!(value instanceof String text)) return null;
        try {
            if (text.matches("\\d{8}")) return LocalDate.parse(text, DateTimeFormatter.BASIC_ISO_DATE);
            if (text.matches("\\d{4}-\\d{2}-\\d{2}")) return LocalDate.parse(text);
            return OffsetDateTime.parse(text).atZoneSameInstant(ZoneOffset.UTC).toLocalDate();
        } catch (RuntimeException invalid) { return null; }
    }
}
