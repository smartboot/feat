package notes;

import tech.smartboot.feat.cloud.annotation.*;
import tech.smartboot.feat.core.server.Session;

@Controller
public class NoteController {
    @Autowired
    private NoteService noteService;

    public void setNoteService(NoteService noteService) { this.noteService = noteService; }

    @RequestMapping(value = "/login", method = RequestMethod.POST)
    public Reply login(Session session, @Param("user") String user, @Param("password") String password) {
        String expected = "alice".equals(user) ? System.getenv("ALICE_PASSWORD")
                : "bob".equals(user) ? System.getenv("BOB_PASSWORD") : null;
        if (expected == null || expected.isBlank() || !expected.equals(password)) {
            session.invalidate();
            return Reply.status(false);
        }
        session.put("user", user);
        return Reply.status(true);
    }

    @RequestMapping(value = "/logout", method = RequestMethod.POST)
    public Reply logout(Session session) {
        session.invalidate();
        return Reply.status(true);
    }

    @RequestMapping(value = "/notes", method = RequestMethod.POST)
    public Reply create(Session session, @Param("title") String title) {
        return Reply.result(noteService.create(session.get("user"), title));
    }

    @RequestMapping(value = "/notes", method = RequestMethod.GET)
    public Reply list(Session session) {
        return Reply.result(noteService.list(session.get("user")));
    }

    @RequestMapping(value = "/notes/:id", method = RequestMethod.GET)
    public Reply find(Session session, @PathParam("id") String id) {
        return Reply.result(noteService.find(session.get("user"), id));
    }

    @RequestMapping(value = "/notes/:id", method = RequestMethod.DELETE)
    public Reply delete(Session session, @PathParam("id") String id) {
        return Reply.status(noteService.delete(session.get("user"), id));
    }
}
