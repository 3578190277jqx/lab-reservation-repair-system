# AI 运维诊断

操作助手的每次 HTTP 请求都带有服务端生成的请求编号。网页上的「复制请求编号」可把编号交给超级管理员。管理员在「AI 运维诊断」粘贴编号，即可查看最近的入口限流、上游响应或超时事件。

诊断接口为 `GET /api/assistant/diagnostics/events?traceId=...`。它需要已登录且角色为 `admin`。事件只包含 UTC 时间、请求编号、事件类型和可选 HTTP 状态码。当前进程最多保存 2,000 条、最长保留一小时，后端重启会清空内存查询记录。部署日志可另行按请求编号追溯。

如果本机已经运行独立的 InferOps 项目，可打开 `http://127.0.0.1:8765/trace/`。在管理端使用「复制证据」，将内容粘贴到诊断台，填写同一个请求编号和覆盖该调用的时间范围，即可检查限流来源与手册引用。管理端的事件查询可独立使用。

## 验证

- 后端运行 `mvn -Dtest=AssistantTelemetryIntegrationTest,AssistantHttpTraceIntegrationTest test`。HTTP 联调测试使用内存身份和模拟模型上游，覆盖匿名 401、学生 403、管理员查询成功与请求编号关联。
- 前端运行 `npm test`、`npm run lint`、`npm run format:check` 和 `npm run build`。
