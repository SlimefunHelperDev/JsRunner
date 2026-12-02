# JsRunner

Fabric 前置模组（mod id `jsrunner`）：独立的 JavaScript 运行库。沿用 JsMacros CE 的 GraalVM JS 驱动方式（共享 `Engine`、完全宿主访问、CommonJS `require`、额外 Graal 选项），但**不包含** JsMacros 的任何 helper、库、事件，只提供 JS 驱动本身。

- GraalVM 24.0.1 社区版（`polyglot` + `js-community`）以资源形式随模组发布，首次使用时解压到 `<游戏目录>/jsrunner/libs/<版本>/`，在独立的 `URLClassLoader`（父加载器为模组类加载器）中加载，脚本仍能通过 `Java.type(...)` 访问 Minecraft 与模组类。
- 其他模组通过公开 API `me.matl114.jsrunner.api.JsRunner` 调用；编译时只需依赖 `build/libs/jsrunner-<版本>-api.jar`（不含 Graal、不含 Minecraft 类型）。
- 配置 `config/jsrunner.json`：`preload`（启动后后台预加载引擎，默认 true）、`extraGraalOptions`（附加 Graal 选项）、`useFallbackRuntime`（默认 true：设置 JVM 系统属性 `truffle.UseFallbackRuntime`，使 JsRunner 与 JsMacros 等其他自带 Graal 的模组能共存——否则第二份 Truffle 加载原生 `truffleattach` 库会失败；普通 JDK 上本来就只解释执行，性能不变）。
- 已在 MC 1.21.11 `runClient` 中与 JsMacros CE 2.0.0 同时加载验证。

```java
JsResult r = JsRunner.eval(JsRequest.of("print('hi'); 1 + 2")
        .bind("mc", MinecraftClient.getInstance())   // JsRunner 自身不注入任何全局变量
        .session("my-session")                          // 可选：持久上下文
        .timeoutMillis(5000));
```

`JsResult`：`ok`、`value`（转换为 null/Boolean/Long/Double/String/List/Map，宿主对象保持原 Java 对象）、`valueType`、`output`（`print`/`console.*` 输出）、`error`、`errorStack`、`timedOut`、`millis`。

构建：`./gradlew.bat build` → `build/libs/jsrunner-0.1.0.jar`（模组）与 `jsrunner-0.1.0-api.jar`（API）。
