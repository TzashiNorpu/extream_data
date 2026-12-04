package com.extream.demo.controller;

import com.extream.demo.service.OrderDataGenService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/demo/datagen")
public class DataGenController {

    private final OrderDataGenService dataGenService;

    public DataGenController(OrderDataGenService dataGenService) {
        this.dataGenService = dataGenService;
    }

    @PostMapping("/start")
    public OrderDataGenService.DataGenStatus start(@RequestBody(required = false) DataGenRequest req) {
        long count = (req != null && req.itemCount() != null) ? req.itemCount() : 100_000L;
        int threads = (req != null && req.threads() != null) ? req.threads() : 6;
        boolean truncate = req != null && Boolean.TRUE.equals(req.truncateFirst());
        return dataGenService.startJdbcInsert(count, threads, truncate);
    }

    @PostMapping("/generate-csv")
    public OrderDataGenService.DataGenStatus generateCsv(@RequestBody(required = false) DataGenRequest req) {
        long count = (req != null && req.itemCount() != null) ? req.itemCount() : 10_000_000L;
        String dir = (req != null && req.outputDir() != null) ? req.outputDir() : "datagen_output";
        return dataGenService.startCsvGeneration(count, dir);
    }

    @PostMapping("/stop")
    public OrderDataGenService.DataGenStatus stop() {
        return dataGenService.stop();
    }

    @GetMapping("/status")
    public OrderDataGenService.DataGenStatus status() {
        return dataGenService.getStatus();
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> handleBusy(IllegalStateException ex) {
        return ResponseEntity.status(409).body(Map.of("code", 409, "message", ex.getMessage()));
    }

    public record DataGenRequest(
            Long itemCount,
            Integer threads,
            Boolean truncateFirst,
            String outputDir
    ) {}
}
