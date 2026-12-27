package com.carelink.li.controller;

import com.carelink.li.common.Result;
import com.carelink.li.common.Trace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Instant;

/**
 * 轻量健康检查（不引入 Actuator 额外依赖）：GET /health。
 * <p>检查 Spring 应用可响应且能取得可用数据库连接（connection.isValid(1)）；
 * 数据库不可访问时返回 HTTP 503 + status=DOWN，便于部署脚本/网关探测。</p>
 * <p>路径 /health 是当前实现的默认约定，最终健康检查地址可与刘天明/网关确认后调整。</p>
 */
@RestController
public class HealthController {

    public static final String SERVICE_NAME = "carelink-li-medtech";
    private static final Logger log = LoggerFactory.getLogger(HealthController.class);

    private final DataSource dataSource;

    public HealthController(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    /** 健康检查返回体；status 与 database 均为 UP/DOWN。 */
    public record HealthView(String status, String service, String database) {
    }

    @GetMapping("/health")
    public ResponseEntity<Result<HealthView>> health() {
        boolean databaseUp = isDatabaseUp();
        HealthView view = new HealthView(databaseUp ? "UP" : "DOWN", SERVICE_NAME, databaseUp ? "UP" : "DOWN");
        if (databaseUp) {
            return ResponseEntity.ok(Result.ok(view));
        }
        return ResponseEntity.status(503).body(new Result<HealthView>(503, "服务依赖不可用：数据库连接失败",
                view, Trace.current(), Instant.now()));
    }

    private boolean isDatabaseUp() {
        try (Connection connection = dataSource.getConnection()) {
            return connection != null && connection.isValid(1);
        } catch (Exception e) {
            log.warn("Health check database probe failed: {}", e.getClass().getSimpleName());
            return false;
        }
    }
}
