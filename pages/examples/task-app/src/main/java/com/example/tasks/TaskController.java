package com.example.tasks;

import com.example.tasks.mapper.TaskMapper;
import com.example.tasks.model.Login;
import com.example.tasks.model.Task;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;
import tech.smartboot.feat.cloud.RestResult;
import tech.smartboot.feat.cloud.annotation.*;
import tech.smartboot.feat.core.common.HttpStatus;
import tech.smartboot.feat.core.server.Session;
import tech.smartboot.feat.router.Context;

@Controller
public class TaskController {
    @Autowired
    private TaskMapper taskMapper;

    public void setTaskMapper(TaskMapper taskMapper) {
        this.taskMapper = taskMapper;
    }

    private static <T> RestResult<T> denied(Context ctx) {
        ctx.Response.setHttpStatus(HttpStatus.UNAUTHORIZED);
        return RestResult.fail("Unauthorized");
    }

    private static boolean valid(Task task) {
        return task != null && task.getTitle() != null && !task.getTitle().trim().isEmpty()
                && task.getTitle().length() <= 255;
    }

    @RequestMapping(value = "/login", method = RequestMethod.POST)
    public RestResult<String> login(Context ctx, Session session, Login input) {
        String user = input == null ? null : input.getUsername();
        String secret = "alice".equals(user) ? System.getenv("TASK_ALICE_PASSWORD")
                : "bob".equals(user) ? System.getenv("TASK_BOB_PASSWORD") : null;
        if (secret == null || secret.trim().isEmpty() || input.getPassword() == null ||
                !MessageDigest.isEqual(secret.getBytes(StandardCharsets.UTF_8),
                        input.getPassword().getBytes(StandardCharsets.UTF_8))) {
            session.invalidate();
            return denied(ctx);
        }
        session.put("owner", user);
        return RestResult.ok(user);
    }

    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public RestResult<String> logout(Session session) {
        session.invalidate();
        return RestResult.ok("bye");
    }

    @RequestMapping(value = "/tasks", method = RequestMethod.GET)
    public RestResult<List<Task>> list(Context ctx, Session session) {
        String owner = session.get("owner");
        if (owner == null) return denied(ctx);
        return RestResult.ok(taskMapper.list(owner));
    }

    @RequestMapping(value = "/tasks/:id", method = RequestMethod.GET)
    public RestResult<Task> find(Context ctx, Session session, @PathParam("id") String id) {
        String owner = session.get("owner");
        if (owner == null) return denied(ctx);
        Task task = taskMapper.find(owner, id);
        return task == null ? RestResult.fail("Task not found") : RestResult.ok(task);
    }

    @RequestMapping(value = "/tasks", method = RequestMethod.POST)
    public RestResult<Task> create(Context ctx, Session session, Task input) {
        String owner = session.get("owner");
        if (owner == null) return denied(ctx);
        if (!valid(input)) return RestResult.fail("Invalid title");
        Task task = new Task(UUID.randomUUID().toString(), input.getTitle().trim(), false);
        taskMapper.insert(owner, task);
        return RestResult.ok(task);
    }

    @RequestMapping(value = "/tasks/:id", method = RequestMethod.PUT)
    public RestResult<Task> update(Context ctx, Session session, @PathParam("id") String id, Task input) {
        String owner = session.get("owner");
        if (owner == null) return denied(ctx);
        if (!valid(input)) return RestResult.fail("Invalid title");
        Task task = new Task(id, input.getTitle().trim(), input.isCompleted());
        return taskMapper.update(owner, task) == 1 ? RestResult.ok(task) : RestResult.fail("Task not found");
    }

    @RequestMapping(value = "/tasks/:id", method = RequestMethod.DELETE)
    public RestResult<String> delete(Context ctx, Session session, @PathParam("id") String id) {
        String owner = session.get("owner");
        if (owner == null) return denied(ctx);
        return taskMapper.delete(owner, id) == 1 ? RestResult.ok("deleted") : RestResult.fail("Task not found");
    }
}
