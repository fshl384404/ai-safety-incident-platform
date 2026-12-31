package edu.course.aisafety.connectivity;

import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/health")
public class ConnectivityController {

    private final ConnectivityService connectivityService;
    private final ApplicationAvailability availability;

    public ConnectivityController(ConnectivityService connectivityService, ApplicationAvailability availability) {
        this.connectivityService = connectivityService;
        this.availability = availability;
    }

    @GetMapping
    public DependencyStatus getStatus() {
        return connectivityService.check();
    }

    // 监控按 HTTP 状态码判断就绪，保留原有诊断接口的响应约定。
    @GetMapping(params = "ready")
    public ResponseEntity<DependencyStatus> readiness() {
        // 首次启动时端口会先开放，必须等管理员和事件数据初始化完成。
        if (availability.getReadinessState() != ReadinessState.ACCEPTING_TRAFFIC) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        var status = connectivityService.check();
        return ResponseEntity.status("UP".equals(status.status())
                ? HttpStatus.OK : HttpStatus.SERVICE_UNAVAILABLE).body(status);
    }
}
