# Feat Cloud 双用户任务 API

使用 JDK 17、Maven 和 Python 3.9+。在本目录执行 `python3 verify.py`，脚本从 Maven 仓库解析发布版依赖，在端口 18089 启动服务，运行两次进程、20 次 HTTP 请求和一组端到端断言。无需 Python 第三方包。

## 手动启动

仅在隔离的本地环境中使用。以下 Bash 命令为两个演示账号设置本地密码，应用只将任务持久化到当前目录的 H2 文件。不要使用真实密码或生产数据。

```bash
read -rs -p 'alice password: ' TASK_ALICE_PASSWORD
read -rs -p 'bob password: ' TASK_BOB_PASSWORD
export TASK_ALICE_PASSWORD TASK_BOB_PASSWORD
mvn clean compile dependency:build-classpath -DincludeScope=runtime -Dmdep.outputFile=target/cp.txt
java -cp "target/classes:$(cat target/cp.txt)" com.example.tasks.Bootstrap
```

另开终端，向 `POST /login` 发送含 `username`、`password` 的 JSON，保留会话 Cookie。使用 `GET /tasks`、`POST /tasks` 和 `GET/PUT/DELETE /tasks/:id` 操作任务。创建需要 `title`，更新需要 `title` 和 `completed`。使用 `POST /logout` 退出。具体请求见 [verify.py](verify.py)。

[验收教程](https://smartboot.tech/feat/building/task-app/) · [Feat Cloud 授权](https://smartboot.tech/feat/sponsors/)
