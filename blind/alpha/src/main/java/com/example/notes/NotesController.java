package com.example.notes;

import java.util.Map;
import tech.smartboot.feat.cloud.annotation.Autowired;
import tech.smartboot.feat.cloud.annotation.Controller;
import tech.smartboot.feat.cloud.annotation.Param;
import tech.smartboot.feat.cloud.annotation.PathParam;
import tech.smartboot.feat.cloud.annotation.RequestMapping;
import tech.smartboot.feat.cloud.annotation.RequestMethod;
import tech.smartboot.feat.core.server.Session;

@Controller
public class NotesController {
    private static final String SESSION_USER = "notes.user";

    @Autowired
    private NoteService noteService;

    public void setNoteService(NoteService noteService) {
        this.noteService = noteService;
    }

    @RequestMapping(value = "/login", method = RequestMethod.POST)
    public Map<String, Object> login(Session session, @Param("user") String user,
                                     @Param("password") String password) {
        String expected = null;
        if ("alice".equals(user)) {
            expected = System.getenv("ALICE_PASSWORD");
        } else if ("bob".equals(user)) {
            expected = System.getenv("BOB_PASSWORD");
        }
        if (expected == null || expected.isEmpty() || !expected.equals(password)) {
            return failure("Invalid credentials");
        }
        session.put(SESSION_USER, user);
        return success(Map.of("user", user));
    }

    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public Map<String, Object> logout(Session session) {
        session.invalidate();
        return success(Map.of());
    }

    @RequestMapping(value = "/notes", method = RequestMethod.POST)
    public Map<String, Object> create(Session session, @Param("title") String title) {
        String owner = session.get(SESSION_USER);
        if (owner == null) {
            return failure("Login required");
        }
        Note note = noteService.create(owner, title);
        return note == null ? failure("Title is required") : success(note);
    }

    @RequestMapping(value = "/notes", method = RequestMethod.GET)
    public Map<String, Object> list(Session session) {
        String owner = session.get(SESSION_USER);
        return owner == null ? failure("Login required") : success(noteService.list(owner));
    }

    @RequestMapping(value = "/notes/:id", method = RequestMethod.GET)
    public Map<String, Object> find(Session session, @PathParam("id") String id) {
        String owner = session.get(SESSION_USER);
        if (owner == null) {
            return failure("Login required");
        }
        Note note = noteService.find(owner, id);
        return note == null ? failure("Note not found") : success(note);
    }

    @RequestMapping(value = "/notes/:id", method = RequestMethod.DELETE)
    public Map<String, Object> delete(Session session, @PathParam("id") String id) {
        String owner = session.get(SESSION_USER);
        if (owner == null) {
            return failure("Login required");
        }
        return noteService.delete(owner, id) ? success(Map.of()) : failure("Note not found");
    }

    private static Map<String, Object> success(Object data) {
        return Map.of("success", true, "data", data);
    }

    private static Map<String, Object> failure(String message) {
        return Map.of("success", false, "data", message);
    }
}
