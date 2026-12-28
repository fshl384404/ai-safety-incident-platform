package edu.course.aisafety.platform;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** 前端使用标准路径路由，刷新或直达子页面时统一回退到单页入口。 */
@Controller
class SpaRouting {
    @GetMapping({
        "/home", "/events", "/events/**",
        "/reports", "/reports/**", "/posts", "/posts/**",
        "/stats", "/admin", "/admin/**", "/me", "/me/**",
        "/topics", "/notices", "/profile"
    })
    String index() {
        return "forward:/index.html";
    }
}
