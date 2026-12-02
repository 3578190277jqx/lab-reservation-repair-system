package com.lab.controller;

import cn.dev33.satoken.annotation.SaCheckRole;
import com.lab.common.BusinessException;
import com.lab.common.Result;
import com.lab.common.ResultCode;
import com.lab.observability.AssistantTelemetry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import javax.servlet.http.HttpServletResponse;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/assistant/diagnostics")
@SaCheckRole("admin")
public class AssistantDiagnosticsController {
    @GetMapping("/events")
    public Result<List<Map<String, Object>>> events(@RequestParam String traceId, HttpServletResponse response) {
        if (!traceId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new BusinessException(ResultCode.BAD_REQUEST, "请求编号格式不正确");
        }
        response.setHeader("Cache-Control", "no-store");
        return Result.success(AssistantTelemetry.recentEvents(traceId));
    }
}
