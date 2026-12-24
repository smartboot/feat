# Feat Cloud 任务管理 API

本地教学工程，使用 JDK 17、Maven 3.6.3+、MyBatis 和 H2。无登录与权限控制，请勿暴露到公网。首次构建需联网下载依赖。

在解压后的 `task-app` 目录运行：

```bash
mvn clean package
java -jar target/app.jar
```

打包会运行 CloudApiTest 和 TaskApiTest，请留出 18081、18082 和服务端口 8080。开发时也可使用 `mvn clean compile exec:exec`。运行测试或切换启动方式前，先用 Ctrl+C 停掉旧进程。

另开终端创建任务：

```bash
curl -i http://localhost:8080/hello
curl -sS http://localhost:8080/tasks -H 'Content-Type: application/json' -d '{"title":"学习 Feat"}'
```

第一条返回 `hello Feat Cloud`。第二条应返回 `success: true`，复制 `data.id`。从同一目录重启 Jar，再访问 `http://localhost:8080/tasks/替换为任务ID`。数据保存在工作目录的 `feat-demo.mv.db`，不要与双用户工程共用。

[完整教程](https://smartboot.tech/feat/building/) · [双用户工程](https://smartboot.tech/feat/building/task-app/) · [Cloud 企业授权](https://smartboot.tech/feat/sponsors/)
