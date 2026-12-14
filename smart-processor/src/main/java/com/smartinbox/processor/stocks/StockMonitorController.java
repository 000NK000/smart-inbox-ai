package com.smartinbox.processor.stocks;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.util.Map;

@RestController
@RequestMapping("/api/stocks/monitor")
public class StockMonitorController {
    private final StockMonitorService monitor;
    public StockMonitorController(StockMonitorService monitor) { this.monitor = monitor; }
    @GetMapping public Object status() { return monitor.status(); }
    @PutMapping public Object configure(@RequestBody StockMonitorService.Request body) { return monitor.configure(body); }
    @PostMapping("/check") public Object check() { return monitor.check(); }
    @ExceptionHandler(ResponseStatusException.class) ResponseEntity<?> requested(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).body(Map.of("message", failure.getReason() == null ? "监控请求无效" : failure.getReason()));
    }
    @ExceptionHandler(HttpMessageNotReadableException.class) ResponseEntity<?> invalid() {
        return ResponseEntity.badRequest().body(Map.of("message", "请输入有效的监控开关和数字价格。"));
    }
    @ExceptionHandler(Exception.class) ResponseEntity<?> unavailable() {
        return ResponseEntity.status(503).body(Map.of("message", "监控设置暂不可用，请检查本地服务后重试。"));
    }
}
